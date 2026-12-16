package io.github.tah00r.breaknet.playground;

import io.github.tah00r.breaknet.fault.FaultConfig;
import java.util.SplittableRandom;

public record ExperimentConfig(
        Profile profile, int seconds, int count, int concurrency, int payloadBytes,
        long seed, int retries, int backoffMs, int maxBackoffMs, int timeoutMs,
        int deadlineMs, int threshold, int cooldownMs, boolean fallback,
        int serviceDelayMs, int serviceFailurePercent
) {
    public enum Profile {
        UNSTABLE_WIFI, SERVER_MELTDOWN, COMPLETE_BLACKOUT, NETWORK_RECOVERY,
        RETRY_STORM, CORRUPTED_RESPONSES, SLOW_MOBILE_NETWORK, RATE_LIMITED_API
    }

    public ExperimentConfig {
        if (profile == null) throw new IllegalArgumentException("Profile required");
        check(seconds, 1, 120, "Duration");
        check(count, 1, Math.min(3000, seconds * 100), "Operations");
        check(concurrency, 1, 16, "Concurrency");
        check(payloadBytes, 1, 65536, "Bytes");
        check(retries, 0, 5, "Retries");
        check(backoffMs, 0, 2000, "Backoff");
        check(maxBackoffMs, backoffMs, 5000, "Maximum backoff");
        check(timeoutMs, 1, 5000, "Timeout");
        check(deadlineMs, 1, 10000, "Deadline");
        check(threshold, 1, 3000, "Threshold");
        check(cooldownMs, 1, 30000, "Cooldown");
        check(serviceDelayMs, 0, 2000, "Service delay");
        check(serviceFailurePercent, 0, 100, "Service failure percentage");
    }

    private static void check(int value, int min, int max, String field) {
        if (value < min || value > max)
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
    }

    public static ExperimentConfig defaults() {
        return new ExperimentConfig(Profile.UNSTABLE_WIFI, 10, 100, 4, 2048, 42,
                2, 50, 500, 400, 1500, 5, 1200, true, 0, 0);
    }

    SplittableRandom random(int operation, int attempt) {
        return new SplittableRandom(seed + 31L * operation + attempt);
    }

    FaultConfig faults(int operation, int attempt) {
        var random = random(operation, attempt);
        double draw = random.nextDouble();
        double progress = operation / (double) count;
        var base = FaultConfig.defaults().withEnabled(true);
        return switch (profile) {
            case UNSTABLE_WIFI -> base.withLatency(random.nextInt(15, 180), 0)
                    .withFailure(draw < .3 ? 1 : 0, 503);
            case SERVER_MELTDOWN -> base.withFailure(draw < progress ? 1 : 0, 503);
            case COMPLETE_BLACKOUT -> base.withBlackout(true);
            case NETWORK_RECOVERY -> base.withBlackout(progress < .5);
            case RETRY_STORM -> base.withFailure(draw < .85 ? 1 : 0, 502);
            case CORRUPTED_RESPONSES -> base.withCorruption(draw < .5 ? 1 : 0);
            case SLOW_MOBILE_NETWORK -> base.withLatency(random.nextInt(150, 550), 0)
                    .withBandwidth(0, 8192);
            case RATE_LIMITED_API -> base.withFailure(draw < .55 ? 1 : 0, 429);
        };
    }
}
