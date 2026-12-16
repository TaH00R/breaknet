package io.github.tah00r.breaknet.fault.latency;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultEngine;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class LatencyFaultTest {

    @Test
    void disabledFaultProducesNoDelay() {
        var config = FaultConfig.defaults()
                .withLatency(500, 100);

        assertEquals(
                0,
                LatencyFault.calculateDelay(config, new Random(42))
        );
    }

    @Test
    void fixedLatencyIsExact() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withLatency(500, 0);

        assertEquals(
                500,
                LatencyFault.calculateDelay(config, new Random(42))
        );
    }

    @Test
    void jitterRemainsWithinBounds() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withLatency(500, 200);

        var random = new Random(42);

        for (int i = 0; i < 100_000; i++) {
            long delay = LatencyFault.calculateDelay(
                    config,
                    random
            );

            assertTrue(delay >= 300 && delay <= 700);
        }
    }

    @Test
    void delayNeverBecomesNegative() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withLatency(100, 500);

        var random = new Random(42);

        for (int i = 0; i < 10_000; i++) {
            assertTrue(
                    LatencyFault.calculateDelay(config, random) >= 0
            );
        }
    }

    @Test
    void distributionMeanApproachesBaseLatency() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withLatency(500, 200);

        var random = new Random(42);

        long sum = 0;
        int samples = 100_000;

        for (int i = 0; i < samples; i++) {
            sum += LatencyFault.calculateDelay(config, random);
        }

        double mean = (double) sum / samples;

        assertEquals(500.0, mean, 2.0);
    }

    @Test
    void seededEnginesProduceIdenticalSequences() {
        var first = new FaultEngine(42);
        var second = new FaultEngine(42);

        for (int i = 0; i < 1000; i++) {
            assertEquals(
                    first.randomForRequest().nextLong(),
                    second.randomForRequest().nextLong()
            );
        }
    }

    @Test
    void appliesRealDelay() throws Exception {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withLatency(100, 0);

        long start = System.nanoTime();

        long injected = LatencyFault.apply(
                config,
                new Random(42)
        );

        double elapsed =
                (System.nanoTime() - start) / 1_000_000.0;

        assertEquals(100, injected);
        assertTrue(elapsed >= 99);
    }

    @Test
    void delaySupportsInterruption() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withLatency(1000, 0);

        Thread.currentThread().interrupt();

        try {
            assertThrows(
                    InterruptedException.class,
                    () -> LatencyFault.apply(config, new Random(42))
            );
        } finally {
            Thread.interrupted();
        }
    }
}