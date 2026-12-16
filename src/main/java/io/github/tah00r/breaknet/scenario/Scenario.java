package io.github.tah00r.breaknet.scenario;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record Scenario(
        String name,
        boolean repeat,
        List<ScenarioStep> steps
) {

    public Scenario {
        Objects.requireNonNull(name);
        steps = List.copyOf(steps);

        if (name.isBlank()) {
            throw new IllegalArgumentException(
                    "Scenario name cannot be empty"
            );
        }

        if (steps.isEmpty() || steps.size() > 1000) {
            throw new IllegalArgumentException(
                    "Scenario must contain 1 to 1000 steps"
            );
        }
    }

    public Duration totalDuration() {
        Duration total = Duration.ZERO;

        for (ScenarioStep step : steps) {
            total = total.plus(step.duration());
        }

        return total;
    }
}