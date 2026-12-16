package io.github.tah00r.breaknet.metrics;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class MetricsEngineTest {

    @Test
    void emptyEngineHasZeroMetrics() {
        var snapshot = new MetricsEngine().snapshot();

        assertEquals(0, snapshot.totalRequests());
        assertEquals(0, snapshot.completedRequests());
        assertEquals(0, snapshot.activeRequests());
        assertEquals(0, snapshot.p99LatencyMs());
        assertEquals(0, snapshot.faultRate());
    }

    @Test
    void tracksActiveRequests() {
        var engine = new MetricsEngine();

        var trace = engine.begin("GET", "/");

        assertEquals(1, engine.snapshot().totalRequests());
        assertEquals(1, engine.snapshot().activeRequests());

        trace.finish(200, RequestOutcome.FORWARDED);

        assertEquals(0, engine.snapshot().activeRequests());
        assertEquals(1, engine.snapshot().completedRequests());
    }

    @Test
    void tracksTransferredBytes() {
        var engine = new MetricsEngine();

        var trace = engine.begin("POST", "/upload");

        trace.recordUpload(1024);
        trace.recordUpload(512);
        trace.recordDownload(4096);

        assertEquals(1536, engine.snapshot().uploadedBytes());
        assertEquals(4096, engine.snapshot().downloadedBytes());

        trace.finish(200, RequestOutcome.FORWARDED);

        var event = engine.recentEvents(1).getFirst();

        assertEquals(1536, event.uploadedBytes());
        assertEquals(4096, event.downloadedBytes());
    }

    @Test
    void tracksMultipleFaultsWithoutDoubleCountingRequests() {
        var engine = new MetricsEngine();

        var trace = engine.begin("GET", "/");

        trace.recordDelay(500);
        trace.mark(FaultType.CORRUPTION);
        trace.mark(FaultType.CORRUPTION);

        trace.finish(200, RequestOutcome.FORWARDED);

        var snapshot = engine.snapshot();

        assertEquals(1, snapshot.faultedRequests());
        assertEquals(1L, snapshot.faultCounts().get(FaultType.LATENCY));
        assertEquals(1L, snapshot.faultCounts().get(FaultType.CORRUPTION));
        assertEquals(100.0, snapshot.faultRate());
    }

    @Test
    void tracksOutcomes() {
        var engine = new MetricsEngine();

        engine.begin("GET", "/")
                .finish(200, RequestOutcome.FORWARDED);

        engine.begin("GET", "/")
                .finish(503, RequestOutcome.INJECTED_ERROR);

        engine.begin("GET", "/")
                .finish(-1, RequestOutcome.DROPPED);

        var snapshot = engine.snapshot();

        assertEquals(3, snapshot.completedRequests());
        assertEquals(1L, snapshot.outcomeCounts()
                .get(RequestOutcome.FORWARDED));
        assertEquals(1L, snapshot.outcomeCounts()
                .get(RequestOutcome.INJECTED_ERROR));
        assertEquals(1L, snapshot.outcomeCounts()
                .get(RequestOutcome.DROPPED));
    }

    @Test
    void completionIsIdempotent() {
        var engine = new MetricsEngine();

        var trace = engine.begin("GET", "/");

        trace.finish(200, RequestOutcome.FORWARDED);
        trace.finish(503, RequestOutcome.INJECTED_ERROR);

        assertEquals(1, engine.snapshot().completedRequests());
        assertEquals(0, engine.snapshot().activeRequests());
        assertEquals(1, engine.recentEvents(10).size());
    }

    @Test
    void historyRemainsBounded() {
        var engine = new MetricsEngine(5);

        for (int i = 0; i < 100; i++) {
            engine.begin("GET", "/" + i)
                    .finish(200, RequestOutcome.FORWARDED);
        }

        var events = engine.recentEvents(100);

        assertEquals(5, events.size());
        assertEquals(100, events.getFirst().id());
        assertEquals(96, events.getLast().id());
        assertEquals(100, engine.snapshot().completedRequests());
        assertEquals(5, engine.snapshot().latencySamples());
    }

    @Test
    void computesLatencyPercentiles() throws Exception {
        var engine = new MetricsEngine();

        for (int i = 0; i < 20; i++) {
            var trace = engine.begin("GET", "/");

            Thread.sleep(i + 1);

            trace.finish(200, RequestOutcome.FORWARDED);
        }

        var snapshot = engine.snapshot();

        assertTrue(snapshot.p50LatencyMs() > 0);
        assertTrue(snapshot.p95LatencyMs()
                >= snapshot.p50LatencyMs());
        assertTrue(snapshot.p99LatencyMs()
                >= snapshot.p95LatencyMs());
        assertEquals(20, snapshot.latencySamples());
    }

    @Test
    void concurrentUpdatesDoNotLoseCounters() throws Exception {
        var engine = new MetricsEngine(10000);

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            for (int i = 0; i < 10000; i++) {
                executor.submit(() -> {
                    var trace = engine.begin("POST", "/");

                    trace.recordUpload(128);
                    trace.recordDownload(256);
                    trace.mark(FaultType.LATENCY);

                    trace.finish(200, RequestOutcome.FORWARDED);
                });
            }

            executor.shutdown();

            assertTrue(
                    executor.awaitTermination(
                            20,
                            TimeUnit.SECONDS
                    )
            );
        }

        var snapshot = engine.snapshot();

        assertEquals(10000, snapshot.totalRequests());
        assertEquals(10000, snapshot.completedRequests());
        assertEquals(10000, snapshot.faultedRequests());
        assertEquals(0, snapshot.activeRequests());

        assertEquals(1280000, snapshot.uploadedBytes());
        assertEquals(2560000, snapshot.downloadedBytes());

        var ids = new HashSet<Long>();

        for (var event : engine.recentEvents(10000)) {
            ids.add(event.id());
        }

        assertEquals(10000, ids.size());
    }

    @Test
    void countingStreamPreservesData() throws Exception {
        byte[] payload = {1, 2, 3, 4, 5};

        var bytes = new AtomicLong();

        try (var input = new CountingInputStream(
                new ByteArrayInputStream(payload),
                bytes::addAndGet
        )) {
            assertArrayEquals(payload, input.readAllBytes());
        }

        assertEquals(5, bytes.get());
    }

    @Test
    void ignoresUpdatesAfterCompletion() {
        var engine = new MetricsEngine();

        var trace = engine.begin("GET", "/");

        trace.finish(200, RequestOutcome.FORWARDED);

        trace.recordUpload(100);
        trace.recordDownload(100);
        trace.mark(FaultType.CORRUPTION);

        assertEquals(0, engine.snapshot().uploadedBytes());
        assertEquals(0, engine.snapshot().downloadedBytes());
        assertEquals(0, engine.snapshot().faultedRequests());
    }

    @Test
    void throughputReflectsRecentActivity() {
        var engine = new MetricsEngine();

        var trace = engine.begin("POST", "/");

        trace.recordUpload(1024);
        trace.recordDownload(2048);

        trace.finish(200, RequestOutcome.FORWARDED);

        var snapshot = engine.snapshot();

        assertTrue(snapshot.requestsPerSecond() > 0);
        assertTrue(snapshot.uploadBytesPerSecond() > 0);
        assertTrue(snapshot.downloadBytesPerSecond() > 0);
    }
}