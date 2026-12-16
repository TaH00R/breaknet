package io.github.tah00r.breaknet.playground;

import java.util.Map;

public final class Playground implements AutoCloseable {
    private Experiment experiment;
    private boolean closed;

    public synchronized Object start(ExperimentConfig config) {
        if (config == null) throw new IllegalArgumentException("Configuration required");
        ensureIdle();
        experiment = new Experiment(config);
        return status();
    }

    private void ensureIdle() {
        if (closed || experiment != null && experiment.running())
            throw new IllegalStateException("Playground busy or closed");
    }

    public synchronized Object status() {
        return experiment == null ? Map.of("state", "IDLE") : experiment.result();
    }

    public synchronized Object reset() {
        ensureIdle();
        experiment = null;
        return status();
    }

    public synchronized Object stop() {
        if (experiment != null && experiment.running()) experiment.stop();
        return status();
    }

    public synchronized void close() {
        closed = true;
        stop();
    }
}
