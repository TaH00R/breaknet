package io.github.tah00r.breaknet.fault.failure;

import io.github.tah00r.breaknet.fault.FaultConfig;

import java.util.random.RandomGenerator;

public final class FailureFault {

    private FailureFault() {
    }

    public static boolean shouldFail(
            FaultConfig config,
            RandomGenerator random
    ) {
        return config.enabled()
                && occurs(config.failureRate(), random);
    }

    public static boolean shouldDisconnect(
            FaultConfig config,
            RandomGenerator random
    ) {
        return config.enabled()
                && occurs(config.disconnectRate(), random);
    }

    public static boolean isBlackout(FaultConfig config) {
        return config.enabled() && config.blackout();
    }

    private static boolean occurs(
            double probability,
            RandomGenerator random
    ) {
        if (probability <= 0) {
            return false;
        }

        if (probability >= 1) {
            return true;
        }

        return random.nextDouble() < probability;
    }
}