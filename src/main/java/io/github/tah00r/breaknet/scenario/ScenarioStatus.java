package io.github.tah00r.breaknet.scenario;

public record ScenarioStatus(
        ScenarioState state,
        String scenarioName,
        int stepIndex,
        String stepName,
        int totalSteps,
        long completedCycles,
        long remainingMs,
        boolean repeat,
        java.util.List<Step> timeline
) {
    public record Step(String name, long durationMs) {}
}
