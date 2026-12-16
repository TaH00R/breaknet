package io.github.tah00r.breaknet.scenario;

import io.github.tah00r.breaknet.fault.FaultConfig;

import java.time.Duration;
import java.util.Objects;

public record ScenarioStep(
        String name,
        Duration duration,
        FaultConfig config
) {

    public ScenarioStep {
        Objects.requireNonNull(name);
        Objects.requireNonNull(duration);
        Objects.requireNonNull(config);

        if (name.isBlank()) {
            throw new IllegalArgumentException(
                    "Step name cannot be empty"
            );
        }

        if (duration.toMillis() < 1
                || duration.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException(
                    "Step duration must be between 1ms and 24h"
            );
        }
    }
}