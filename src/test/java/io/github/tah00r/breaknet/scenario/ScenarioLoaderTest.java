package io.github.tah00r.breaknet.scenario;

import io.github.tah00r.breaknet.fault.FaultPreset;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class ScenarioLoaderTest {

    private final ScenarioLoader loader = new ScenarioLoader();

    @Test
    void parsesValidScenario() throws Exception {
        var scenario = loader.parse("""
                name: test-scenario
                repeat: true
                steps:
                  - duration: 5s
                    preset: IDEAL
                  - duration: 10s
                    preset: MOBILE_3G
                """);

        assertEquals("test-scenario", scenario.name());
        assertTrue(scenario.repeat());
        assertEquals(2, scenario.steps().size());
        assertEquals(Duration.ofSeconds(15), scenario.totalDuration());

        assertEquals(
                FaultPreset.MOBILE_3G.config(),
                scenario.steps().get(1).config()
        );
    }

    @Test
    void supportsPresetOverrides() throws Exception {
        var scenario = loader.parse("""
                name: custom
                steps:
                  - duration: 5s
                    preset: MOBILE_3G
                    latencyMs: 900
                    failureRate: 0.5
                """);

        var config = scenario.steps().getFirst().config();

        assertEquals(900, config.latencyMs());
        assertEquals(0.5, config.failureRate());

        assertEquals(
                FaultPreset.MOBILE_3G.config().downloadBytesPerSecond(),
                config.downloadBytesPerSecond()
        );
    }

    @Test
    void automaticallyEnablesCustomFaults() throws Exception {
        var scenario = loader.parse("""
                name: custom
                steps:
                  - duration: 1s
                    latencyMs: 500
                """);

        assertTrue(
                scenario.steps().getFirst().config().enabled()
        );
    }

    @Test
    void respectsExplicitDisable() throws Exception {
        var scenario = loader.parse("""
                name: disabled
                steps:
                  - duration: 1s
                    latencyMs: 500
                    enabled: false
                """);

        assertFalse(
                scenario.steps().getFirst().config().enabled()
        );
    }

    @Test
    void rejectsUnknownFields() {
        assertThrows(
                IllegalArgumentException.class,
                () -> loader.parse("""
                        name: invalid
                        steps:
                          - duration: 5s
                            latncyMs: 500
                        """)
        );
    }

    @Test
    void rejectsInvalidProbability() {
        assertThrows(
                IllegalArgumentException.class,
                () -> loader.parse("""
                        name: invalid
                        steps:
                          - duration: 5s
                            failureRate: 1.5
                        """)
        );
    }

    @Test
    void rejectsEmptyScenario() {
        assertThrows(
                IllegalArgumentException.class,
                () -> loader.parse("""
                        name: empty
                        steps: []
                        """)
        );
    }

    @Test
    void rejectsUnknownPreset() {
        assertThrows(
                IllegalArgumentException.class,
                () -> loader.parse("""
                        name: invalid
                        steps:
                          - duration: 5s
                            preset: UNKNOWN
                        """)
        );
    }

    @Test
    void rejectsDuplicateFields() {
        assertThrows(
                IOException.class,
                () -> loader.parse("""
                        name: duplicate
                        name: repeated
                        steps:
                          - duration: 5s
                        """)
        );
    }

    @Test
    void rejectsIncorrectFieldTypes() {
        assertThrows(
                IllegalArgumentException.class,
                () -> loader.parse("""
                        name: invalid
                        repeat: 123
                        steps:
                          - duration: 5s
                        """)
        );
    }

    @Test
    void parsesDurationUnits() {
        assertEquals(
                Duration.ofMillis(500),
                DurationParser.parse("500ms")
        );

        assertEquals(
                Duration.ofSeconds(10),
                DurationParser.parse("10s")
        );

        assertEquals(
                Duration.ofMinutes(5),
                DurationParser.parse("5m")
        );

        assertEquals(
                Duration.ofHours(2),
                DurationParser.parse("2h")
        );
    }

    @Test
    void rejectsInvalidDurations() {
        for (String value : new String[]{
                "0s", "-1s", "five", "10x",
                "25h", "999999999999999999999s"
        }) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> DurationParser.parse(value)
            );
        }
    }
}