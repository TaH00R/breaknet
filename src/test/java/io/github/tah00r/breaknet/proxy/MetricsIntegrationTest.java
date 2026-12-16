package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpServer;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;
import io.github.tah00r.breaknet.metrics.FaultType;
import io.github.tah00r.breaknet.metrics.MetricsSnapshot;
import io.github.tah00r.breaknet.metrics.RequestOutcome;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class MetricsIntegrationTest {

    private HttpServer upstream;
    private ReverseProxy proxy;
    private HttpClient client;
    private FaultConfigStore store;

    private final CountDownLatch entered =
            new CountDownLatch(1);

    private final CountDownLatch release =
            new CountDownLatch(1);

    private final byte[] responseBody =
            "Hello BreakNet".getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() throws Exception {
        upstream = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        upstream.createContext("/", exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();

                if (exchange.getRequestURI()
                        .getPath().equals("/hold")) {
                    entered.countDown();

                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                }

                exchange.sendResponseHeaders(
                        200,
                        responseBody.length
                );

                exchange.getResponseBody()
                        .write(responseBody);

            } finally {
                exchange.close();
            }
        });

        upstream.start();

        store = new FaultConfigStore();

        proxy = new ReverseProxy(
                new ProxyConfig(
                        URI.create(
                                "http://127.0.0.1:"
                                        + upstream.getAddress().getPort()
                        ),
                        "127.0.0.1",
                        0,
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(10),
                        1
                ),
                store,
                new FaultEngine(42L, CorruptionMode.INVALID_JSON)
        );

        proxy.start();

        client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @AfterEach
    void tearDown() {
        release.countDown();

        if (client != null) {
            client.shutdownNow();
        }

        if (proxy != null) {
            proxy.close();
        }

        if (upstream != null) {
            upstream.stop(0);
        }
    }

    private HttpRequest request(String path, String body) {
        return HttpRequest.newBuilder(
                URI.create(
                        "http://127.0.0.1:"
                                + proxy.port()
                                + path
                )
        )
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private HttpResponse<byte[]> send(
            String path,
            String body
    ) throws Exception {
        return client.send(
                request(path, body),
                HttpResponse.BodyHandlers.ofByteArray()
        );
    }

    private MetricsSnapshot awaitCompleted(long expected)
            throws InterruptedException {

        long deadline = System.nanoTime()
                + Duration.ofSeconds(5).toNanos();

        while (System.nanoTime() - deadline < 0) {
            var snapshot = proxy.metrics().snapshot();

            if (snapshot.completedRequests() >= expected
                    && snapshot.activeRequests() == 0
                    && proxy.metrics().recentEvents(
                            (int) expected
                    ).size() >= expected) {

                return proxy.metrics().snapshot();
            }

            Thread.sleep(10);
        }

        throw new AssertionError(
                "Requests did not finish before deadline"
        );
    }

    @Test
    void recordsSuccessfulRequestAndBytes() throws Exception {
        var response = send("/api?secret=123", "hello");

        assertEquals(200, response.statusCode());

        var snapshot = awaitCompleted(1);

        assertEquals(1, snapshot.totalRequests());
        assertEquals(1, snapshot.completedRequests());
        assertEquals(5, snapshot.uploadedBytes());
        assertEquals(
                responseBody.length,
                snapshot.downloadedBytes()
        );

        var event = proxy.metrics()
                .recentEvents(1)
                .getFirst();

        assertEquals("/api", event.path());
        assertEquals("POST", event.method());
        assertEquals(200, event.status());
        assertEquals(RequestOutcome.FORWARDED, event.outcome());
        assertFalse(event.faulted());
    }

    @Test
    void recordsInjectedHttpFailure() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withFailure(1, 503)
        );

        assertEquals(503, send("/", "hello").statusCode());

        var snapshot = awaitCompleted(1);

        assertEquals(1, snapshot.faultedRequests());
        assertEquals(100.0, snapshot.faultRate());

        assertEquals(1L, snapshot.faultCounts()
                .get(FaultType.HTTP_ERROR));

        assertEquals(0, snapshot.uploadedBytes());
        assertEquals(0, snapshot.downloadedBytes());
    }

    @Test
    void recordsCorruptionAndModifiedByteCount()
            throws Exception {

        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withCorruption(1)
        );

        var response = send("/", "");

        var snapshot = awaitCompleted(1);

        assertEquals(200, response.statusCode());

        assertEquals(1L, snapshot.faultCounts()
                .get(FaultType.CORRUPTION));

        assertEquals(
                response.body().length,
                snapshot.downloadedBytes()
        );

        assertEquals(10, snapshot.downloadedBytes());
    }

    @Test
    void recordsResponseDrop() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withDisconnect(1)
        );

        assertThrows(
                IOException.class,
                () -> send("/", "hello")
        );

        var snapshot = awaitCompleted(1);

        assertTrue(snapshot.faultCounts()
                .get(FaultType.RESPONSE_DROP) >= 1);

        var event = proxy.metrics()
                .recentEvents(1)
                .getFirst();

        assertEquals(RequestOutcome.DROPPED, event.outcome());
        assertEquals(-1, event.status());
        assertEquals(0, event.downloadedBytes());
    }

    @Test
    void recordsAdmissionRejectionAndRecovers()
            throws Exception {

        var first = client.sendAsync(
                request("/hold", "first"),
                HttpResponse.BodyHandlers.ofByteArray()
        );

        try {
            assertTrue(
                    entered.await(5, TimeUnit.SECONDS)
            );

            assertTrue(
                    proxy.metrics().snapshot().activeRequests() >= 1
            );

            assertEquals(
                    503,
                    send("/", "second").statusCode()
            );

        } finally {
            release.countDown();
        }

        assertEquals(
                200,
                first.get(10, TimeUnit.SECONDS).statusCode()
        );

        awaitCompleted(2);

        assertEquals(
                200,
                send("/", "third").statusCode()
        );

        var snapshot = awaitCompleted(3);

        assertEquals(3, snapshot.completedRequests());
        assertEquals(0, snapshot.activeRequests());

        assertEquals(1L, snapshot.outcomeCounts()
                .get(RequestOutcome.REJECTED));

        assertEquals(2L, snapshot.outcomeCounts()
                .get(RequestOutcome.FORWARDED));
    }

    @Test
    void recordsCombinedFaults() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withLatency(100, 0)
                        .withCorruption(1)
                        .withBandwidth(1024, 1024)
        );

        assertEquals(200, send("/", "hello").statusCode());

        var snapshot = awaitCompleted(1);

        assertEquals(1, snapshot.faultedRequests());

        assertEquals(1L, snapshot.faultCounts()
                .get(FaultType.LATENCY));

        assertEquals(1L, snapshot.faultCounts()
                .get(FaultType.CORRUPTION));

        assertEquals(1L, snapshot.faultCounts()
                .get(FaultType.UPLOAD_THROTTLE));

        assertEquals(1L, snapshot.faultCounts()
                .get(FaultType.DOWNLOAD_THROTTLE));

        var event = proxy.metrics()
                .recentEvents(1)
                .getFirst();

        assertEquals(100, event.injectedDelayMs());
        assertTrue(event.durationMs() >= 99);
        assertEquals(4, event.faults().size());
    }
}