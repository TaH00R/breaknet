package io.github.tah00r.breaknet.playground;

import java.util.random.RandomGenerator;

final class RetryPolicy {
    static boolean retryable(int status, boolean invalid) {
        return invalid || status == 0 || status == 408 || status == 429
                || status == 500 || status == 502 || status == 503 || status == 504;
    }

    static long delay(int initial, int maximum, int retry, RandomGenerator random) {
        long cap = Math.min(maximum, (long) initial << retry);
        return random.nextLong(cap / 2, cap + 1);
    }
}
