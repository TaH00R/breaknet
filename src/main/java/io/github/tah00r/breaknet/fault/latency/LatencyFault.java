package io.github.tah00r.breaknet.fault.latency;

import io.github.tah00r.breaknet.fault.FaultConfig;

import java.util.random.RandomGenerator;

public final class LatencyFault {

    private LatencyFault() {
    }

    public static long calculateDelay(
            FaultConfig config,
            RandomGenerator random
    ) {
        if (!config.enabled()) {
            return 0;
        }

        long latency = config.latencyMs();
        long jitter = config.jitterMs();

        if (jitter == 0) {
            return latency;
        }

        long variation = random.nextLong(
                -jitter,
                jitter + 1
        );

        return Math.max(0, latency + variation);
    }

    public static long apply(
            FaultConfig config,
            RandomGenerator random
    ) throws InterruptedException {

        long delay = calculateDelay(config, random);

        if (delay > 0) {
            Thread.sleep(delay);
        }

        return delay;
    }
}