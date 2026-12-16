package io.github.tah00r.breaknet.fault;

public enum FaultPreset {

    IDEAL(
            FaultConfig.defaults()
    ),

    MOBILE_3G(
            FaultConfig.defaults()
                    .withEnabled(true)
                    .withLatency(400, 150)
                    .withFailure(0.03, 503)
                    .withBandwidth(64 * 1024, 256 * 1024)
    ),

    UNSTABLE_WIFI(
            FaultConfig.defaults()
                    .withEnabled(true)
                    .withLatency(150, 140)
                    .withFailure(0.10, 503)
                    .withDisconnect(0.05)
    ),

    OVERLOADED_SERVER(
            FaultConfig.defaults()
                    .withEnabled(true)
                    .withLatency(1500, 500)
                    .withFailure(0.40, 503)
    ),

    RATE_LIMITED(
            FaultConfig.defaults()
                    .withEnabled(true)
                    .withFailure(0.50, 429)
    ),

    NIGHTMARE(
            FaultConfig.defaults()
                    .withEnabled(true)
                    .withLatency(3000, 2000)
                    .withFailure(0.60, 503)
                    .withBandwidth(16 * 1024, 64 * 1024)
                    .withCorruption(0.10)
                    .withDisconnect(0.15)
    ),

    BLACKOUT(
            FaultConfig.defaults()
                    .withEnabled(true)
                    .withBlackout(true)
    );

    private final FaultConfig config;

    FaultPreset(FaultConfig config) {
        this.config = config;
    }

    public FaultConfig config() {
        return config;
    }
}