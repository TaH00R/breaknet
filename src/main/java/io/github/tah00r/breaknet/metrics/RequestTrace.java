package io.github.tah00r.breaknet.metrics;

import java.util.EnumSet;
import java.util.Objects;

public final class RequestTrace {

    private final MetricsEngine engine;

    private final long id;
    private final long timestamp;
    private final long started;

    private final String method;
    private final String path;

    private final EnumSet<FaultType> faults =
            EnumSet.noneOf(FaultType.class);

    private long injectedDelayMs;
    private long uploadedBytes;
    private long downloadedBytes;

    private boolean finished;

    RequestTrace(
            MetricsEngine engine,
            long id,
            String method,
            String path
    ) {
        this.engine = engine;
        this.id = id;
        this.method = Objects.requireNonNull(method);
        this.path = Objects.requireNonNull(path);

        this.timestamp = System.currentTimeMillis();
        this.started = System.nanoTime();
    }

    public synchronized void mark(FaultType fault) {
        if (!finished) {
            faults.add(fault);
        }
    }

    public synchronized void recordDelay(long milliseconds) {
        if (!finished && milliseconds > 0) {
            injectedDelayMs += milliseconds;
            faults.add(FaultType.LATENCY);
        }
    }

    public synchronized void recordUpload(long bytes) {
        if (!finished && bytes > 0) {
            uploadedBytes += bytes;
            engine.recordUpload(bytes);
        }
    }

    public synchronized void recordDownload(long bytes) {
        if (!finished && bytes > 0) {
            downloadedBytes += bytes;
            engine.recordDownload(bytes);
        }
    }

    public synchronized void finish(
            int status,
            RequestOutcome outcome
    ) {
        Objects.requireNonNull(outcome);

        if (finished) {
            return;
        }

        finished = true;

        engine.complete(
                new RequestEvent(
                        id,
                        timestamp,
                        method,
                        path,
                        status,
                        outcome,
                        faults,
                        System.nanoTime() - started,
                        injectedDelayMs,
                        uploadedBytes,
                        downloadedBytes
                )
        );
    }
}