package io.github.tah00r.breaknet.scenario;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultPreset;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;

public final class ScenarioLoader {

    private static final int MAX_FILE_SIZE = 1024 * 1024;

    private static final Set<String> ROOT_FIELDS = Set.of(
            "name",
            "repeat",
            "steps"
    );

    private static final Set<String> STEP_FIELDS = Set.of(
            "name",
            "duration",
            "preset",
            "enabled",
            "latencyMs",
            "jitterMs",
            "failureRate",
            "failureStatus",
            "disconnectRate",
            "corruptionMode",
            "corruptionRate",
            "uploadBytesPerSecond",
            "downloadBytesPerSecond",
            "blackout"
    );

    private final ObjectMapper mapper = new ObjectMapper(
            new YAMLFactory()
    )
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public Scenario load(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] data = input.readNBytes(MAX_FILE_SIZE + 1);

            if (data.length > MAX_FILE_SIZE) {
                throw new IllegalArgumentException(
                        "Scenario file exceeds 1 MiB"
                );
            }

            return parseTree(mapper.readTree(data));
        }
    }

    public Scenario parse(String yaml) throws IOException {
        if (yaml.length() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException(
                    "Scenario content is too large"
            );
        }

        return parseTree(mapper.readTree(yaml));
    }

    public JsonNode document(String yaml) throws IOException {
        JsonNode tree = mapper.readTree(yaml);
        parseTree(tree);
        return tree;
    }

    private Scenario parseTree(JsonNode root) {
        validateObject(root, ROOT_FIELDS, "scenario");

        String name = text(root, "name", null);
        boolean repeat = bool(root, "repeat", false);

        JsonNode stepsNode = root.get("steps");

        if (stepsNode == null
                || !stepsNode.isArray()
                || stepsNode.isEmpty()
                || stepsNode.size() > 1000) {
            throw new IllegalArgumentException(
                    "Scenario requires 1 to 1000 steps"
            );
        }

        var steps = new ArrayList<ScenarioStep>();

        for (int i = 0; i < stepsNode.size(); i++) {
            try {
                steps.add(parseStep(stepsNode.get(i), i));
            } catch (IllegalArgumentException | ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Invalid step " + (i + 1)
                                + ": " + exception.getMessage(),
                        exception
                );
            }
        }

        return new Scenario(name, repeat, steps);
    }

    private ScenarioStep parseStep(JsonNode node, int index) {
        validateObject(node, STEP_FIELDS, "step");

        String name = text(
                node,
                "name",
                "Step " + (index + 1)
        );

        String duration = text(node, "duration", null);
        String preset = text(node, "preset", "IDEAL");

        FaultConfig base = FaultPreset.valueOf(preset).config();

        long latency = integer(
                node, "latencyMs", base.latencyMs()
        );

        long jitter = integer(
                node, "jitterMs", base.jitterMs()
        );

        double failure = decimal(
                node, "failureRate", base.failureRate()
        );

        int status = Math.toIntExact(integer(
                node, "failureStatus", base.failureStatus()
        ));

        double disconnect = decimal(
                node, "disconnectRate", base.disconnectRate()
        );

        double corruption = decimal(
                node, "corruptionRate", base.corruptionRate()
        );

        long upload = integer(
                node,
                "uploadBytesPerSecond",
                base.uploadBytesPerSecond()
        );

        long download = integer(
                node,
                "downloadBytesPerSecond",
                base.downloadBytesPerSecond()
        );

        boolean blackout = bool(
                node, "blackout", base.blackout()
        );

        boolean enabled = bool(
                node,
                "enabled",
                base.enabled()
                        || latency > 0
                        || jitter > 0
                        || failure > 0
                        || disconnect > 0
                        || corruption > 0
                        || upload > 0
                        || download > 0
                        || blackout
        );

        FaultConfig config = base
                .withLatency(latency, jitter)
                .withFailure(failure, status)
                .withDisconnect(disconnect)
                .withCorruption(corruption)
                .withBandwidth(upload, download)
                .withBlackout(blackout)
                .withEnabled(enabled);
        if (node.has("corruptionMode")) {
            config = config.withMode(io.github.tah00r.breaknet.fault.corruption.CorruptionMode
                    .valueOf(text(node, "corruptionMode", null)));
        }

        return new ScenarioStep(
                name,
                DurationParser.parse(duration),
                config
        );
    }

    private void validateObject(
            JsonNode node,
            Set<String> allowed,
            String context
    ) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException(
                    context + " must be an object"
            );
        }

        var fields = node.fieldNames();

        while (fields.hasNext()) {
            String field = fields.next();

            if (!allowed.contains(field)) {
                throw new IllegalArgumentException(
                        "Unknown " + context + " field: " + field
                );
            }
        }
    }

    private String text(
            JsonNode node,
            String field,
            String fallback
    ) {
        JsonNode value = node.get(field);

        if (value == null) {
            if (fallback == null) {
                throw new IllegalArgumentException(
                        field + " is required"
                );
            }

            return fallback;
        }

        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(
                    field + " must be a nonempty string"
            );
        }

        return value.asText();
    }

    private boolean bool(
            JsonNode node,
            String field,
            boolean fallback
    ) {
        JsonNode value = node.get(field);

        if (value == null) {
            return fallback;
        }

        if (!value.isBoolean()) {
            throw new IllegalArgumentException(
                    field + " must be a boolean"
            );
        }

        return value.booleanValue();
    }

    private long integer(
            JsonNode node,
            String field,
            long fallback
    ) {
        JsonNode value = node.get(field);

        if (value == null) {
            return fallback;
        }

        if (!value.isIntegralNumber()
                || !value.canConvertToLong()) {
            throw new IllegalArgumentException(
                    field + " must be a valid integer"
            );
        }

        return value.longValue();
    }

    private double decimal(
            JsonNode node,
            String field,
            double fallback
    ) {
        JsonNode value = node.get(field);

        if (value == null) {
            return fallback;
        }

        if (!value.isNumber()) {
            throw new IllegalArgumentException(
                    field + " must be numeric"
            );
        }

        double result = value.doubleValue();

        if (!Double.isFinite(result)) {
            throw new IllegalArgumentException(
                    field + " must be finite"
            );
        }

        return result;
    }
}
