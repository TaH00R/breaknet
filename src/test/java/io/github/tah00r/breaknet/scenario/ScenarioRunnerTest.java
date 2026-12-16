package io.github.tah00r.breaknet.scenario;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ScenarioRunnerTest {

    private final FaultConfig baseline =
            FaultConfig.defaults();

    private final FaultConfig degraded = baseline
            .withLatency(500, 100)
            .withEnabled(true);

    private final FaultConfig blackout = baseline
            .withBlackout(true)
            .withEnabled(true);

    private ScenarioStep step(
            String name,
            long milliseconds,
            FaultConfig config
    ) {
        return new ScenarioStep(
                name,
                Duration.ofMillis(milliseconds),
                config
        );
    }

    private void await(BooleanSupplier condition)
            throws InterruptedException {

        long deadline = System.nanoTime()
                + Duration.ofSeconds(5).toNanos();

        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline >= 0) {
                fail("Scenario transition timed out");
            }

            Thread.sleep(5);
        }
    }

    @Test
    void startsInIdleState() {
        var store = new FaultConfigStore();

        try (var runner = new ScenarioRunner(store)) {
            assertEquals(
                    ScenarioState.IDLE,
                    runner.status().state()
            );

            assertEquals(-1, runner.status().stepIndex());
        }
    }

    @Test
    void appliesFirstStepImmediately() {
        var store = new FaultConfigStore();

        try (var runner = new ScenarioRunner(store)) {
            runner.start(new Scenario(
                    "test",
                    false,
                    List.of(step("slow", 10000, degraded))
            ));

            assertEquals(degraded, store.snapshot());

            assertEquals(
                    ScenarioState.RUNNING,
                    runner.status().state()
            );

            assertEquals(0, runner.status().stepIndex());
            assertEquals("slow", runner.status().stepName());
        }
    }

    @Test
    void transitionsToNextStep() throws Exception {
        var store = new FaultConfigStore();

        try (var runner = new ScenarioRunner(store)) {
            runner.start(new Scenario(
                    "transition",
                    false,
                    List.of(
                            step("slow", 100, degraded),
                            step("offline", 10000, blackout)
                    )
            ));

            await(() -> runner.status().stepIndex() == 1);

            assertEquals(blackout, store.snapshot());
            assertEquals("offline", runner.status().stepName());
        }
    }

    @Test
    void restoresBaselineAfterCompletion() throws Exception {
        var store = new FaultConfigStore();

        try (var runner = new ScenarioRunner(store)) {
            runner.start(new Scenario(
                    "completion",
                    false,
                    List.of(step("slow", 100, degraded))
            ));

            await(() -> runner.status().state()
                    == ScenarioState.COMPLETED);

            assertEquals(baseline, store.snapshot());
            assertEquals(1, runner.status().completedCycles());
        }
    }

    @Test
    void repeatsScenario() throws Exception {
        var store = new FaultConfigStore();

        try (var runner = new ScenarioRunner(store)) {
            runner.start(new Scenario(
                    "repeat",
                    true,
                    List.of(
                            step("slow", 40, degraded),
                            step("offline", 40, blackout)
                    )
            ));

            await(() -> runner.status().completedCycles() >= 2);

            assertEquals(
                    ScenarioState.RUNNING,
                    runner.status().state()
            );
        }
    }

    @Test
    void cancellationRestoresOriginalConfiguration() {
        var store = new FaultConfigStore(degraded);

        try (var runner = new ScenarioRunner(store)) {
            runner.start(new Scenario(
                    "cancel",
                    true,
                    List.of(step("offline", 10000, blackout))
            ));

            assertEquals(blackout, store.snapshot());
            assertTrue(runner.cancel());
            assertEquals(degraded, store.snapshot());

            assertEquals(
                    ScenarioState.CANCELLED,
                    runner.status().state()
            );

            assertFalse(runner.cancel());
        }
    }

    @Test
    void rejectsOverlappingScenarios() {
        var store = new FaultConfigStore();

        var scenario = new Scenario(
                "test",
                true,
                List.of(step("slow", 10000, degraded))
        );

        try (var runner = new ScenarioRunner(store)) {
            runner.start(scenario);

            assertThrows(
                    IllegalStateException.class,
                    () -> runner.start(scenario)
            );
        }
    }

    @Test
    void cancelledTaskCannotModifyNewScenario()
            throws Exception {

        var store = new FaultConfigStore();

        try (var runner = new ScenarioRunner(store)) {
            runner.start(new Scenario(
                    "old",
                    false,
                    List.of(
                            step("slow", 100, degraded),
                            step("offline", 10000, blackout)
                    )
            ));

            runner.cancel();

            runner.start(new Scenario(
                    "new",
                    false,
                    List.of(step("healthy", 10000, baseline))
            ));

            Thread.sleep(250);

            assertEquals(baseline, store.snapshot());
            assertEquals("new", runner.status().scenarioName());
            assertEquals(0, runner.status().stepIndex());
        }
    }

    @Test
    void closingRunnerRestoresBaseline() {
        var store = new FaultConfigStore();
        var runner = new ScenarioRunner(store);

        try (runner) {
            runner.start(new Scenario(
                    "close",
                    true,
                    List.of(step("offline", 10000, blackout))
            ));
        }

        assertEquals(baseline, store.snapshot());

        assertThrows(
                IllegalStateException.class,
                () -> runner.start(new Scenario(
                        "closed",
                        false,
                        List.of(step("slow", 1000, degraded))
                ))
        );
    }
}