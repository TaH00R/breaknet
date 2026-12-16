package io.github.tah00r.breaknet.metrics;

import java.util.Map;

public record MetricsSnapshot(
        double uptimeSeconds,
        long totalRequests,
        long completedRequests,
        long activeRequests,
        long faultedRequests,
        long httpErrors,
        long uploadedBytes,
        long downloadedBytes,
        double requestsPerSecond,
        double uploadBytesPerSecond,
        double downloadBytesPerSecond,
        double averageLatencyMs,
        double p50LatencyMs,
        double p95LatencyMs,
        double p99LatencyMs,
        int latencySamples,
        Map<FaultType, Long> faultCounts,
        Map<RequestOutcome, Long> outcomeCounts
) {

    public MetricsSnapshot {
        faultCounts = Map.copyOf(faultCounts);
        outcomeCounts = Map.copyOf(outcomeCounts);
    }

    public double faultRate() {
        if (completedRequests == 0) {
            return 0;
        }

        return faultedRequests * 100.0 / completedRequests;
    }
}
