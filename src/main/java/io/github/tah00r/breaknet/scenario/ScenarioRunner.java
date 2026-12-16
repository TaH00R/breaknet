package io.github.tah00r.breaknet.scenario;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;

import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class ScenarioRunner implements AutoCloseable {

    private final FaultConfigStore store;
    private final ScheduledThreadPoolExecutor scheduler;

    private Scenario scenario;
    private java.util.List<ScenarioStatus.Step> timeline = java.util.List.of();
    private FaultConfig baseline;
    private ScheduledFuture<?> pending;

    private ScenarioState state = ScenarioState.IDLE;

    private int stepIndex = -1;
    private long completedCycles;
    private long deadlineNanos;
    private long generation;

    private boolean closed;

    public ScenarioRunner(FaultConfigStore store) {
        this.store = Objects.requireNonNull(store);

        this.scheduler =
                new ScheduledThreadPoolExecutor(1,
                        Thread.ofPlatform()
                                .daemon()
                                .name("breaknet-scenario")
                                .factory()
                );
        scheduler.setRemoveOnCancelPolicy(true);
    }

    public synchronized void start(Scenario scenario) {
        Objects.requireNonNull(scenario);

        if (closed) {
            throw new IllegalStateException(
                    "Scenario runner is closed"
            );
        }

        if (state == ScenarioState.RUNNING) {
            throw new IllegalStateException(
                    "A scenario is already running"
            );
        }

        this.scenario = scenario;
        timeline = scenario.steps().stream().map(step ->
                new ScenarioStatus.Step(step.name(), step.duration().toMillis())).toList();
        this.baseline = store.snapshot();
        this.completedCycles = 0;
        this.stepIndex = 0;
        this.state = ScenarioState.RUNNING;

        generation++;

        applyStep();
    }

    private void applyStep() {
        ScenarioStep step = scenario.steps().get(stepIndex);

        store.replace(step.config());

        long duration = step.duration().toNanos();

        deadlineNanos = System.nanoTime() + duration;

        long currentGeneration = generation;

        pending = scheduler.schedule(
                () -> advance(currentGeneration),
                duration,
                TimeUnit.NANOSECONDS
        );
    }

    private synchronized void advance(long expectedGeneration) {
        if (closed
                || generation != expectedGeneration
                || state != ScenarioState.RUNNING) {
            return;
        }

        stepIndex++;

        if (stepIndex >= scenario.steps().size()) {
            completedCycles++;

            if (!scenario.repeat()) {
                finish(ScenarioState.COMPLETED);
                return;
            }

            stepIndex = 0;
        }

        applyStep();
    }

    public synchronized boolean cancel() {
        if (state != ScenarioState.RUNNING) {
            return false;
        }

        finish(ScenarioState.CANCELLED);

        return true;
    }

    private void finish(ScenarioState nextState) {
        generation++;

        if (pending != null) {
            pending.cancel(false);
            pending = null;
        }

        store.replace(baseline);

        stepIndex = -1;
        deadlineNanos = 0;
        state = nextState;
    }

    public synchronized ScenarioStatus status() {
        boolean running = state == ScenarioState.RUNNING;

        String stepName = running
                ? scenario.steps().get(stepIndex).name()
                : null;

        long remaining = running
                ? Math.max(
                        0,
                        TimeUnit.NANOSECONDS.toMillis(
                                deadlineNanos - System.nanoTime()
                        )
                )
                : 0;

        return new ScenarioStatus(
                state,
                scenario == null ? null : scenario.name(),
                stepIndex,
                stepName,
                scenario == null ? 0 : scenario.steps().size(),
                completedCycles,
                remaining,
                scenario != null && scenario.repeat(), timeline
        );
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }

        cancel();

        closed = true;

        scheduler.shutdownNow();
    }
}
