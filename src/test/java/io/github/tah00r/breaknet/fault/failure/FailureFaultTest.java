package io.github.tah00r.breaknet.fault.failure;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultEngine;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class FailureFaultTest {

    @Test
    void disabledConfigurationNeverFails() {
        var config = FaultConfig.defaults()
                .withFailure(1, 503)
                .withDisconnect(1)
                .withBlackout(true);

        var random = new SplittableRandom(42);

        assertFalse(FailureFault.shouldFail(config, random));
        assertFalse(FailureFault.shouldDisconnect(config, random));
        assertFalse(FailureFault.isBlackout(config));
    }

    @Test
    void zeroProbabilityNeverFails() {
        var config = FaultConfig.defaults()
                .withEnabled(true);

        var random = new SplittableRandom(42);

        for (int i = 0; i < 1000; i++) {
            assertFalse(FailureFault.shouldFail(config, random));
        }
    }

    @Test
    void fullProbabilityAlwaysFails() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withFailure(1, 503);

        var random = new SplittableRandom(42);

        for (int i = 0; i < 1000; i++) {
            assertTrue(FailureFault.shouldFail(config, random));
        }
    }

    @Test
    void failureDistributionMatchesProbability() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withFailure(0.3, 503);

        var random = new SplittableRandom(42);

        int failures = 0;
        int samples = 100_000;

        for (int i = 0; i < samples; i++) {
            if (FailureFault.shouldFail(config, random)) {
                failures++;
            }
        }

        assertEquals(0.3, failures / (double) samples, 0.01);
    }

    @Test
    void disconnectDistributionMatchesProbability() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withDisconnect(0.2);

        var random = new SplittableRandom(42);

        int failures = 0;
        int samples = 100_000;

        for (int i = 0; i < samples; i++) {
            if (FailureFault.shouldDisconnect(config, random)) {
                failures++;
            }
        }

        assertEquals(0.2, failures / (double) samples, 0.01);
    }

    @Test
    void blackoutRejectsRequests() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withBlackout(true);

        assertTrue(FailureFault.isBlackout(config));
    }

    @Test
    void seededFailureSequenceIsRepeatable() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withFailure(0.4, 503);

        var first = new FaultEngine(42);
        var second = new FaultEngine(42);

        for (int i = 0; i < 1000; i++) {
            assertEquals(
                    first.shouldFail(config, first.randomForRequest()),
                    second.shouldFail(config, second.randomForRequest())
            );
        }
    }

    @Test
    void seededPerRequestDistributionIsValid() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withFailure(0.3, 503);

        var engine = new FaultEngine(42);

        int failures = 0;
        int samples = 100_000;

        for (int i = 0; i < samples; i++) {
            if (engine.shouldFail(
                    config,
                    engine.randomForRequest()
            )) {
                failures++;
            }
        }

        assertEquals(0.3, failures / (double) samples, 0.01);
    }
}