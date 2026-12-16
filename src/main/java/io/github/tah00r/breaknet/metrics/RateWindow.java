package io.github.tah00r.breaknet.metrics;

import java.util.Arrays;

final class RateWindow {

    private static final int WINDOW_SECONDS = 10;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final long started = System.nanoTime();

    private final long[] epochs = new long[WINDOW_SECONDS];
    private final long[] requests = new long[WINDOW_SECONDS];
    private final long[] uploads = new long[WINDOW_SECONDS];
    private final long[] downloads = new long[WINDOW_SECONDS];

    RateWindow() {
        Arrays.fill(epochs, -1);
    }

    synchronized void record(
            long completed,
            long uploaded,
            long downloaded
    ) {
        long second = elapsedNanos() / NANOS_PER_SECOND;

        int index = (int) (second % WINDOW_SECONDS);

        if (epochs[index] != second) {
            epochs[index] = second;
            requests[index] = 0;
            uploads[index] = 0;
            downloads[index] = 0;
        }

        requests[index] += completed;
        uploads[index] += uploaded;
        downloads[index] += downloaded;
    }

    synchronized Rates snapshot() {
        long elapsed = elapsedNanos();
        long second = elapsed / NANOS_PER_SECOND;

        long completed = 0;
        long uploaded = 0;
        long downloaded = 0;

        for (int i = 0; i < WINDOW_SECONDS; i++) {
            long age = second - epochs[i];

            if (epochs[i] >= 0
                    && age >= 0
                    && age < WINDOW_SECONDS) {
                completed += requests[i];
                uploaded += uploads[i];
                downloaded += downloads[i];
            }
        }

        double seconds = Math.max(
                1.0,
                Math.min(
                        WINDOW_SECONDS,
                        elapsed / (double) NANOS_PER_SECOND
                )
        );

        return new Rates(
                completed / seconds,
                uploaded / seconds,
                downloaded / seconds
        );
    }

    private long elapsedNanos() {
        return System.nanoTime() - started;
    }

    record Rates(
            double requestsPerSecond,
            double uploadBytesPerSecond,
            double downloadBytesPerSecond
    ) {
    }
}