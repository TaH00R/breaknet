package io.github.tah00r.breaknet.fault;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FaultConfigTest {

    @Test
    void defaultsAreDisabled() {
        var config = FaultConfig.defaults();

        assertFalse(config.enabled());
        assertFalse(config.hasActiveFaults());
    }

    @Test
    void configurationIsImmutable() {
        var original = FaultConfig.defaults();
        var updated = original.withLatency(500, 100);

        assertEquals(0, original.latencyMs());
        assertEquals(500, updated.latencyMs());
        assertEquals(100, updated.jitterMs());
    }

    @Test
    void rejectsNegativeLatency() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults().withLatency(-1, 0)
        );
    }

    @Test
    void rejectsNegativeJitter() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults().withLatency(0, -1)
        );
    }

    @Test
    void rejectsExcessiveLatency() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults()
                        .withLatency(60_001, 0)
        );
    }

    @Test
    void rejectsInvalidFailureProbability() {
        for (double value : new double[]{
                -0.1, 1.1, Double.NaN,
                Double.POSITIVE_INFINITY
        }) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> FaultConfig.defaults()
                            .withFailure(value, 503)
            );
        }
    }

    @Test
    void rejectsInvalidFailureStatus() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults().withFailure(0.5, 200)
        );
    }

    @Test
    void rejectsNegativeBandwidth() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults().withBandwidth(-1, 0)
        );
    }

    @Test
    void rejectsInvalidCorruptionRate() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults().withCorruption(1.5)
        );
    }

    @Test
    void rejectsInvalidDisconnectRate() {
        assertThrows(
                IllegalArgumentException.class,
                () -> FaultConfig.defaults().withDisconnect(-0.5)
        );
    }

    @Test
    void masterSwitchControlsActiveFaults() {
        var config = FaultConfig.defaults()
                .withLatency(500, 100);

        assertFalse(config.hasActiveFaults());
        assertTrue(config.withEnabled(true).hasActiveFaults());
    }

    @Test
    void allPresetsAreValid() {
        for (var preset : FaultPreset.values()) {
            assertNotNull(preset.config());
        }

        assertFalse(
                FaultPreset.IDEAL.config().hasActiveFaults()
        );

        assertTrue(
                FaultPreset.BLACKOUT.config().blackout()
        );
    }
}