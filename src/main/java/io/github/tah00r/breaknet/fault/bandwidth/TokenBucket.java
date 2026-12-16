package io.github.tah00r.breaknet.fault.bandwidth;

import java.util.concurrent.TimeUnit;

public final class TokenBucket {

    private final long bytesPerSecond;
    private final long capacity;

    private double tokens;
    private long lastRefill;

    public TokenBucket(long bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            throw new IllegalArgumentException(
                    "Bandwidth must be positive"
            );
        }

        this.bytesPerSecond = bytesPerSecond;

        this.capacity = Math.max(
                1,
                Math.min(8192, bytesPerSecond / 10)
        );

        this.tokens = 0;
        this.lastRefill = System.nanoTime();
    }

    public int chunkSize() {
        return (int) capacity;
    }

    public void acquire(int bytes)
            throws InterruptedException {

        if (bytes < 0) {
            throw new IllegalArgumentException(
                    "Byte count cannot be negative"
            );
        }

        int remaining = bytes;

        while (remaining > 0) {
            int requested = Math.min(
                    remaining,
                    chunkSize()
            );

            acquireChunk(requested);

            remaining -= requested;
        }
    }

    private void acquireChunk(int bytes)
            throws InterruptedException {

        while (true) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }

            refill();

            if (tokens >= bytes) {
                tokens -= bytes;
                return;
            }

            double deficit = bytes - tokens;

            long waitNanos = Math.max(
                    1,
                    (long) Math.ceil(
                            deficit / bytesPerSecond
                                    * 1_000_000_000.0
                    )
            );

            TimeUnit.NANOSECONDS.sleep(waitNanos);
        }
    }

    private void refill() {
        long now = System.nanoTime();

        double elapsed =
                (now - lastRefill) / 1_000_000_000.0;

        tokens = Math.min(
                capacity,
                tokens + elapsed * bytesPerSecond
        );

        lastRefill = now;
    }
}