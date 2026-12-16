package io.github.tah00r.breaknet.playground;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.SplittableRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static io.github.tah00r.breaknet.playground.ExperimentConfig.Profile.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class PlaygroundTest {
    private ExperimentConfig config(ExperimentConfig.Profile profile, int delay, int timeout, int deadline) {
        return new ExperimentConfig(profile, 1, 1, 1, 256, 42, 2,
                5, 25, timeout, deadline, 1, 500, true, delay, 0);
    }

    private Experiment.Result run(ExperimentConfig config) throws InterruptedException {
        Experiment experiment = new Experiment(config);
        try {
            while (experiment.running()) Thread.sleep(5);
            var result = experiment.result();
            assertEquals("COMPLETED", result.state());
            return result;
        } finally {
            experiment.stop();
        }
    }

    @Test
    void retryClassification() {
        for (int code : new int[]{0,408,429,500,502,503,504}) assertTrue(RetryPolicy.retryable(code,false));
        for (int code : new int[]{200,400,401,403,404,501}) assertFalse(RetryPolicy.retryable(code,false));
        assertTrue(RetryPolicy.retryable(200,true));
    }

    @Test
    void equalJitterStaysWithinExponentialCap() {
        var random = new SplittableRandom(3);
        for (int retry = 0; retry < 5; retry++) {
            int cap = Math.min(350, 100 << retry);
            for (int i = 0; i < 100; i++) {
                long delay = RetryPolicy.delay(100,350,retry,random);
                assertTrue(delay >= cap / 2 && delay <= cap);
            }
        }
        assertEquals(0, RetryPolicy.delay(0,0,2,random));
    }

    @Test
    void breakerRejectsLateCompletionsAndRecovers() {
        var time = new AtomicLong();
        var breaker = new CircuitBreaker(2,100,time::get);
        long stale = breaker.acquire();
        breaker.complete(breaker.acquire(),false);
        breaker.complete(breaker.acquire(),false);
        breaker.complete(stale,true);
        assertEquals(-1,breaker.acquire());
        time.set(100);
        long trial = breaker.acquire();
        assertTrue(trial >= 0);
        breaker.complete(trial,false);
        assertEquals(-1,breaker.acquire());
        time.set(200);
        breaker.complete(breaker.acquire(),true);
        assertEquals(CircuitBreaker.State.CLOSED,breaker.snapshot().state());
        assertEquals(5,breaker.snapshot().transitions().size());
    }

    @Test
    void concurrentHalfOpenHasOneProbe() {
        var time = new AtomicLong();
        var breaker = new CircuitBreaker(1,10,time::get);
        breaker.complete(breaker.acquire(),false);
        time.set(10);
        var start = new CountDownLatch(1);
        var accepted = new AtomicInteger();
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 64; i++) tasks.submit(() -> {
                start.await();
                if (breaker.acquire() >= 0) accepted.incrementAndGet();
                return null;
            });
            start.countDown();
        }
        assertEquals(1,accepted.get());
    }

    @Test
    void syntheticEndpointsAndSocketCleanup() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var service = new SyntheticService(ExperimentConfig.defaults());
            var request = HttpRequest.newBuilder(service.uri().resolve("/json")).build();
            try (service) {
                assertEquals("{\"ok\":true}", client.send(request,HttpResponse.BodyHandlers.ofString()).body());
                for (String path : new String[]{"/payload","/delay","/validate/a/1/0","/failure"}) {
                    var response = client.send(HttpRequest.newBuilder(service.uri().resolve(path)).build(),
                            HttpResponse.BodyHandlers.ofByteArray());
                    assertEquals(path.equals("/failure") ? 503 : 200,response.statusCode());
                    assertTrue(service.valid(response.body()));
                    response.body()[0]++;
                    assertFalse(service.valid(response.body()));
                }
            }
            assertThrows(IOException.class,()->client.send(request,HttpResponse.BodyHandlers.discarding()));
        }
    }

    @Test
    void blackoutCountsAttemptsSeparatelyFromFallbacks() throws Exception {
        var r = run(config(COMPLETE_BLACKOUT,0,500,2000));
        assertEquals(1,r.naive().requests());
        assertEquals(1,r.naive().failures());
        assertEquals(1,r.resilient().operations());
        assertEquals(3,r.resilient().requests());
        assertEquals(2,r.resilient().retries());
        assertEquals(0,r.resilient().successes());
        assertEquals(1,r.resilient().fallbacks());
        assertEquals("offline",r.resilient().lastFallback().response());
        assertEquals(CircuitBreaker.State.OPEN,r.breaker().state());
        var mapper = new ObjectMapper();
        assertEquals(503,mapper.readTree(mapper.writeValueAsBytes(r)).at("/naive/events/0/status").asInt());
    }

    @Test
    void firstAttemptValidationAndRetryUseRealProxy() throws Exception {
        long seed = 0;
        while (new SplittableRandom(seed).nextDouble() >= .5 ||
                new SplittableRandom(seed+1).nextDouble() < .5) seed++;
        var r = run(new ExperimentConfig(CORRUPTED_RESPONSES,1,1,1,64,seed,
                1,0,0,1000,2500,2,300,false,0,0));
        assertEquals(1,r.naive().corruptions());
        assertEquals(1,r.resilient().corruptions());
        assertEquals(1,r.resilient().recovered());
        assertEquals(1,r.resilient().successes());
        assertEquals(2,r.resilient().requests());
    }

    @Test
    void attemptTimeoutRetriesWithinDeadline() throws Exception {
        var r = run(config(RATE_LIMITED_API,500,50,1500));
        assertEquals("TIMEOUT",r.naive().events().getFirst().result());
        assertEquals(3,r.resilient().requests());
        assertEquals(0,r.resilient().deadlines());
    }

    @Test
    void totalDeadlineBoundsFirstAttempt() throws Exception {
        var r = run(config(RATE_LIMITED_API,500,800,50));
        assertEquals(1,r.resilient().requests());
        assertEquals(1,r.resilient().deadlines());
        assertEquals(1,r.naive().deadlines());
        for (var client : java.util.List.of(r.naive(), r.resilient())) {
            assertEquals(1, client.requests());
            assertEquals("TIMEOUT", client.events().getFirst().result());
            assertTrue(client.p50() >= 50, "Timed out before the total deadline");
        }
    }

    @Test
    void cancellationInterruptsBackoffAndAllowsRestart() throws Exception {
        var experiment = new Experiment(new ExperimentConfig(COMPLETE_BLACKOUT,30,30,1,64,3,
                5,2000,5000,1000,10000,3,500,true,0,0));
        try {
            while (experiment.result().resilient().events().isEmpty()) Thread.sleep(5);
            assertTimeout(Duration.ofSeconds(1),experiment::stop);
            var r = experiment.result();
            assertFalse(experiment.running());
            assertEquals("CANCELLED",r.state());
            assertEquals(1,r.resilient().requests());
            assertEquals(0,r.resilient().running());
            assertEquals(1,r.resilient().cancelled());
        } finally {
            experiment.stop();
        }
    }

    @Test
    void limitsRejectOutOfRangeWorkloads() {
        assertThrows(IllegalArgumentException.class,()->config(null,0,100,200));
        assertThrows(IllegalArgumentException.class,()->config(UNSTABLE_WIFI,0,0,200));
        assertThrows(IllegalArgumentException.class,()->config(UNSTABLE_WIFI,0,10,20000));
        assertThrows(IllegalArgumentException.class,()->new ExperimentConfig(UNSTABLE_WIFI,1,2000,1,
                1,1,1,10,80,100,200,1,1,true,0,0));
    }
}
