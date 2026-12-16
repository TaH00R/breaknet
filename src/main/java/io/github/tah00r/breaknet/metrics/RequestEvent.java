package io.github.tah00r.breaknet.metrics;

import java.util.Set;

public record RequestEvent(
        long id,
        long timestamp,
        String method,
        String path,
        int status,
        RequestOutcome outcome,
        Set<FaultType> faults,
        long durationNanos,
        long injectedDelayMs,
        long uploadedBytes,
        long downloadedBytes
) {

    public RequestEvent {
        faults = Set.copyOf(faults);
    }

    public double durationMs() {
        return durationNanos / 1_000_000.0;
    }

    public boolean faulted() {
        return !faults.isEmpty();
    }
}