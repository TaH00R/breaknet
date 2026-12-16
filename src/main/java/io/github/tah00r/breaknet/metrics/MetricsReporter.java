package io.github.tah00r.breaknet.metrics;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class MetricsReporter implements AutoCloseable {

    private final ScheduledExecutorService scheduler;

    public MetricsReporter(
            MetricsEngine engine,
            long intervalSeconds
    ) {
        Objects.requireNonNull(engine);

        if (intervalSeconds < 0) {
            throw new IllegalArgumentException(
                    "Metrics interval cannot be negative"
            );
        }

        if (intervalSeconds == 0) {
            scheduler = null;
            return;
        }

        scheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform()
                        .daemon()
                        .name("breaknet-metrics")
                        .factory()
        );

        scheduler.scheduleAtFixedRate(
                () -> print(engine.snapshot()),
                intervalSeconds,
                intervalSeconds,
                TimeUnit.SECONDS
        );
    }

    private void print(MetricsSnapshot snapshot) {
        System.out.printf(
                Locale.ROOT,
                "[METRICS] total=%d completed=%d active=%d "
                        + "rps=%.2f faults=%.2f%% "
                        + "p50=%.2fms p95=%.2fms p99=%.2fms "
                        + "up=%.2fKiB/s down=%.2fKiB/s%n",
                snapshot.totalRequests(),
                snapshot.completedRequests(),
                snapshot.activeRequests(),
                snapshot.requestsPerSecond(),
                snapshot.faultRate(),
                snapshot.p50LatencyMs(),
                snapshot.p95LatencyMs(),
                snapshot.p99LatencyMs(),
                snapshot.uploadBytesPerSecond() / 1024.0,
                snapshot.downloadBytesPerSecond() / 1024.0
        );
    }

    @Override
    public void close() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}