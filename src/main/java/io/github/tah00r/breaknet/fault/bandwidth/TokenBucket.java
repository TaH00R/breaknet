package io.github.tah00r.breaknet.fault.bandwidth;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class TokenBucket {

    private final long bytesPerSecond;
    private final long capacity;

    @FunctionalInterface
    interface Sleeper {
        void sleep(long nanos) throws InterruptedException;
    }

    private final LongSupplier clock;
    private final Sleeper sleeper;
    private double tokens;
    private long lastRefill;

    public TokenBucket(long bytesPerSecond) {
        this(bytesPerSecond, System::nanoTime, TimeUnit.NANOSECONDS::sleep);
    }

    TokenBucket(long bytesPerSecond, LongSupplier clock, Sleeper sleeper) {
        this.clock = clock;
        this.sleeper = sleeper;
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
        this.lastRefill = clock.getAsLong();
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

        boolean waiting = false;
        while (true) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }

            refill(waiting ? bytes : 0);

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

            sleeper.sleep(waitNanos);
            waiting = true;
        }
    }

    private void refill(int pendingBytes) {
        long now = clock.getAsLong();

        double elapsed =
                (now - lastRefill) / 1_000_000_000.0;

        tokens = Math.min(
                capacity + pendingBytes,
                tokens + elapsed * bytesPerSecond
        );

        lastRefill = now;
    }
}
