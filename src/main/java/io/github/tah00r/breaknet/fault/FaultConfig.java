package io.github.tah00r.breaknet.fault;

public record FaultConfig(
        boolean enabled,
        long latencyMs,
        long jitterMs,
        double failureRate,
        int failureStatus,
        long uploadBytesPerSecond,
        long downloadBytesPerSecond,
        double corruptionRate,
        double disconnectRate,
        boolean blackout
) {

    public FaultConfig {
        if (latencyMs < 0 || latencyMs > 60_000) {
            throw new IllegalArgumentException(
                    "Latency must be between 0 and 60000 ms"
            );
        }

        if (jitterMs < 0 || jitterMs > 60_000) {
            throw new IllegalArgumentException(
                    "Jitter must be between 0 and 60000 ms"
            );
        }

        validateProbability(failureRate, "Failure rate");
        validateProbability(corruptionRate, "Corruption rate");
        validateProbability(disconnectRate, "Disconnect rate");

        if (failureStatus < 400 || failureStatus > 599) {
            throw new IllegalArgumentException(
                    "Failure status must be between 400 and 599"
            );
        }

        if (uploadBytesPerSecond < 0
                || downloadBytesPerSecond < 0) {
            throw new IllegalArgumentException(
                    "Bandwidth limits cannot be negative"
            );
        }
    }

    private static void validateProbability(
            double value,
            String name
    ) {
        if (!Double.isFinite(value)
                || value < 0
                || value > 1) {
            throw new IllegalArgumentException(
                    name + " must be between 0 and 1"
            );
        }
    }

    public static FaultConfig defaults() {
        return new FaultConfig(
                false,
                0,
                0,
                0,
                503,
                0,
                0,
                0,
                0,
                false
        );
    }

    public boolean hasActiveFaults() {
        return enabled && (
                latencyMs > 0
                || jitterMs > 0
                || failureRate > 0
                || uploadBytesPerSecond > 0
                || downloadBytesPerSecond > 0
                || corruptionRate > 0
                || disconnectRate > 0
                || blackout
        );
    }

    public FaultConfig withEnabled(boolean value) {
        return new FaultConfig(
                value,
                latencyMs,
                jitterMs,
                failureRate,
                failureStatus,
                uploadBytesPerSecond,
                downloadBytesPerSecond,
                corruptionRate,
                disconnectRate,
                blackout
        );
    }

    public FaultConfig withLatency(
            long latency,
            long jitter
    ) {
        return new FaultConfig(
                enabled,
                latency,
                jitter,
                failureRate,
                failureStatus,
                uploadBytesPerSecond,
                downloadBytesPerSecond,
                corruptionRate,
                disconnectRate,
                blackout
        );
    }

    public FaultConfig withFailure(
            double rate,
            int status
    ) {
        return new FaultConfig(
                enabled,
                latencyMs,
                jitterMs,
                rate,
                status,
                uploadBytesPerSecond,
                downloadBytesPerSecond,
                corruptionRate,
                disconnectRate,
                blackout
        );
    }

    public FaultConfig withBandwidth(
            long upload,
            long download
    ) {
        return new FaultConfig(
                enabled,
                latencyMs,
                jitterMs,
                failureRate,
                failureStatus,
                upload,
                download,
                corruptionRate,
                disconnectRate,
                blackout
        );
    }

    public FaultConfig withCorruption(double rate) {
        return new FaultConfig(
                enabled,
                latencyMs,
                jitterMs,
                failureRate,
                failureStatus,
                uploadBytesPerSecond,
                downloadBytesPerSecond,
                rate,
                disconnectRate,
                blackout
        );
    }

    public FaultConfig withDisconnect(double rate) {
        return new FaultConfig(
                enabled,
                latencyMs,
                jitterMs,
                failureRate,
                failureStatus,
                uploadBytesPerSecond,
                downloadBytesPerSecond,
                corruptionRate,
                rate,
                blackout
        );
    }

    public FaultConfig withBlackout(boolean value) {
        return new FaultConfig(
                enabled,
                latencyMs,
                jitterMs,
                failureRate,
                failureStatus,
                uploadBytesPerSecond,
                downloadBytesPerSecond,
                corruptionRate,
                disconnectRate,
                value
        );
    }
}