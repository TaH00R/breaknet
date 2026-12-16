package io.github.tah00r.breaknet.management;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultPreset;
import io.github.tah00r.breaknet.metrics.MetricsEngine;
import io.github.tah00r.breaknet.metrics.RequestOutcome;
import io.github.tah00r.breaknet.scenario.ScenarioRunner;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class ManagementServerTest {

    private FaultConfigStore store;
    private MetricsEngine metrics;
    private ScenarioRunner runner;
    private ManagementServer server;
    private HttpClient client;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        store = new FaultConfigStore();
        metrics = new MetricsEngine();
        runner = new ScenarioRunner(store);

        server = new ManagementServer(
                0, store, metrics, runner
        );

        server.start();

        client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
        if (client != null) client.shutdownNow();
        if (runner != null) runner.close();
    }

    private URI uri(String path) {
        return URI.create(
                "http://127.0.0.1:" + server.port() + path
        );
    }

    private HttpResponse<String> send(
            String path,
            String method,
            String body,
            String type
    ) throws Exception {

        var builder = HttpRequest.newBuilder(uri(path))
                .timeout(Duration.ofSeconds(5));

        if (type != null) {
            builder.header("Content-Type", type);
        }

        builder.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)
        );

        return client.send(
                builder.build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private HttpResponse<String> get(String path)
            throws Exception {
        return send(path, "GET", null, null);
    }

    @Test
    void healthEndpointWorks() throws Exception {
        var response = get("/api/health");

        assertEquals(200, response.statusCode());
        assertEquals("ok",
                mapper.readTree(response.body())
                        .get("status").asText());
    }

    @Test
    void servesEmbeddedDashboard() throws Exception {
        var response = get("/");

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("BREAKNET"));
        assertTrue(response.body().contains("/app.js"));
    }

    @Test
    void servesStaticAssets() throws Exception {
        assertEquals(200, get("/style.css").statusCode());
        assertEquals(200, get("/app.js").statusCode());
    }

    @Test
    void returnsCurrentConfiguration() throws Exception {
        var response = get("/api/config");

        assertEquals(200, response.statusCode());

        assertEquals(
                store.snapshot(),
                mapper.readValue(response.body(), FaultConfig.class)
        );
    }

    @Test
    void replacesConfiguration() throws Exception {
        var config = FaultConfig.defaults()
                .withLatency(500, 100)
                .withEnabled(true);

        var response = send(
                "/api/config",
                "PUT",
                mapper.writeValueAsString(config),
                "application/json"
        );

        assertEquals(200, response.statusCode());
        assertEquals(config, store.snapshot());
    }

    @Test
    void rejectsIncompleteConfiguration() throws Exception {
        var response = send(
                "/api/config", "PUT",
                "{\"latencyMs\":500}", "application/json"
        );

        assertEquals(400, response.statusCode());
        assertEquals(FaultConfig.defaults(), store.snapshot());
    }

    @Test
    void rejectsInvalidConfiguration() throws Exception {
        String document = mapper.writeValueAsString(
                FaultConfig.defaults()
        ).replace("\"failureRate\":0.0", "\"failureRate\":2.0");

        var response = send(
                "/api/config", "PUT", document, "application/json"
        );

        assertEquals(400, response.statusCode());
        assertEquals(FaultConfig.defaults(), store.snapshot());
    }

    @Test
    void appliesPreset() throws Exception {
        var response = send(
                "/api/presets/MOBILE_3G",
                "POST", "{}", "application/json"
        );

        assertEquals(200, response.statusCode());

        assertEquals(
                FaultPreset.MOBILE_3G.config(),
                store.snapshot()
        );
    }

    @Test
    void exposesAvailablePresets() throws Exception {
        var response = get("/api/presets");

        assertEquals(200, response.statusCode());
        assertTrue(mapper.readTree(response.body()).has("IDEAL"));
        assertTrue(mapper.readTree(response.body()).has("NIGHTMARE"));
    }

    @Test
    void exposesMetrics() throws Exception {
        metrics.begin("GET", "/test")
                .finish(200, RequestOutcome.FORWARDED);

        var response = get("/api/metrics");

        assertEquals(200, response.statusCode());

        assertEquals(1,
                mapper.readTree(response.body())
                        .get("completedRequests").asInt());
    }

    @Test
    void exposesRecentEvents() throws Exception {
        metrics.begin("GET", "/test")
                .finish(200, RequestOutcome.FORWARDED);

        var response = get("/api/events");

        assertEquals(200, response.statusCode());

        assertEquals("/test",
                mapper.readTree(response.body())
                        .get(0).get("path").asText());
    }

    @Test
    void startsAndStopsScenario() throws Exception {
        var started = send(
                "/api/scenario/start",
                "POST",
                """
                name: test
                repeat: true
                steps:
                  - duration: 10s
                    preset: BLACKOUT
                """,
                "application/yaml"
        );

        assertEquals(200, started.statusCode());
        assertTrue(store.snapshot().blackout());

        var stopped = send(
                "/api/scenario/stop",
                "POST", "{}", "application/json"
        );

        assertEquals(200, stopped.statusCode());
        assertEquals(FaultConfig.defaults(), store.snapshot());
    }

    @Test
    void rejectsManualChangesDuringScenario() throws Exception {
        send(
                "/api/scenario/start",
                "POST",
                """
                name: test
                steps:
                  - duration: 10s
                    preset: BLACKOUT
                """,
                "application/yaml"
        );

        var response = send(
                "/api/presets/IDEAL",
                "POST", "{}", "application/json"
        );

        assertEquals(409, response.statusCode());
        assertTrue(store.snapshot().blackout());
    }

    @Test
    void managementRemainsAvailableDuringBlackout()
            throws Exception {

        store.replace(FaultPreset.BLACKOUT.config());

        assertEquals(200, get("/api/health").statusCode());
        assertEquals(200, get("/api/metrics").statusCode());
    }

    @Test
    void rejectsCrossOriginRequests() throws Exception {
        var request = HttpRequest.newBuilder(uri("/api/config"))
                .header("Origin", "https://example.com")
                .GET()
                .build();

        var response = client.send(
                request, HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(403, response.statusCode());
    }

    @Test
    void rejectsIncorrectContentType() throws Exception {
        var response = send(
                "/api/config", "PUT", "{}", "text/plain"
        );

        assertEquals(415, response.statusCode());
    }

    @Test
    void rejectsUnsupportedMethods() throws Exception {
        var response = send(
                "/api/health", "POST", "{}", "application/json"
        );

        assertEquals(405, response.statusCode());
    }

    @Test
    void returns404ForUnknownPath() throws Exception {
        assertEquals(404, get("/unknown").statusCode());
    }

    @Test
    void streamsTelemetry() throws Exception {
        var request = HttpRequest.newBuilder(uri("/api/stream"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        var response = client.send(
                request,
                HttpResponse.BodyHandlers.ofInputStream()
        );

        assertEquals(200, response.statusCode());

        assertTrue(response.headers()
                .firstValue("Content-Type")
                .orElseThrow()
                .startsWith("text/event-stream"));

        try (var reader = new BufferedReader(
                new InputStreamReader(
                        response.body(), StandardCharsets.UTF_8
                )
        )) {
            assertEquals("event: telemetry", reader.readLine());

            String line = reader.readLine();

            assertTrue(line.startsWith("data: "));

            var data = mapper.readTree(line.substring(6));

            assertTrue(data.has("metrics"));
            assertTrue(data.has("events"));
            assertTrue(data.has("config"));
            assertTrue(data.has("scenario"));
        }
    }

    @Test
    void logoIsPackagedAsSvg() throws Exception {
        var response = get("/logo.svg");
        assertEquals("image/svg+xml", response.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(response.body().contains("BreakNet"));
    }

    @Test
    void configurationAcceptsRuntimeModeAndLegacyDocuments() throws Exception {
        var legacy = mapper.valueToTree(FaultConfig.defaults());
        ((com.fasterxml.jackson.databind.node.ObjectNode) legacy).remove("corruptionMode");
        assertEquals(200, send("/api/config", "PUT", legacy.toString(), "application/json").statusCode());
        var config = FaultConfig.defaults().withEnabled(true).withCorruption(1)
                .withMode(io.github.tah00r.breaknet.fault.corruption.CorruptionMode.EMPTY);
        var response = send("/api/config", "PUT", mapper.writeValueAsString(config), "application/json");
        assertEquals(200, response.statusCode());
        assertEquals("2", response.headers().firstValue("X-Revision").orElseThrow());
        assertEquals(config, store.snapshot());
    }

    @Test
    void validationPreservesOverridesAndTimeline() throws Exception {
        String yaml = """
                name: Recovery
                repeat: true
                steps:
                  - name: Wait
                    duration: 2m
                    preset: MOBILE_3G
                    latencyMs: 123
                    corruptionMode: TRUNCATE
                """;
        var validated = send("/api/scenario/validate", "POST", yaml, "application/yaml");
        assertEquals(200, validated.statusCode());
        assertEquals(123, mapper.readTree(validated.body()).at("/steps/0/latencyMs").asInt());
        assertEquals(FaultConfig.defaults(), store.snapshot());
        assertEquals(400, send("/api/scenario/validate", "POST", yaml + "unknown: 1", "application/yaml").statusCode());
        var response = send("/api/scenario/start", "POST", yaml, "application/yaml");
        assertEquals(120000, mapper.readTree(response.body()).at("/timeline/0/durationMs").asLong());
        assertEquals("TRUNCATE", store.snapshot().corruptionMode().name());
        runner.cancel();
        assertEquals(FaultConfig.defaults(), store.snapshot());
    }

    @Test
    void concurrentStartsAreExclusiveAndIsolated() throws Exception {
        var config = mapper.readTree(get("/api/playground/config").body()).get("defaults");
        var previous = FaultPreset.MOBILE_3G.config();
        store.replace(previous);
        runner.start(new io.github.tah00r.breaknet.scenario.ScenarioLoader().parse(
                "name: Locked\nsteps:\n  - duration: 1m\n    preset: BLACKOUT"));
        try (var tasks = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var responses = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (int i = 0; i < 4; i++) responses.add(tasks.submit(() -> {
                start.await();
                return send("/api/playground/start","POST",config.toString(),"application/json").statusCode();
            }));
            start.countDown();
            int accepted = 0;
            for (var response : responses) {
                int status = response.get();
                if (status == 200) accepted++;
                else assertEquals(409,status);
            }
            assertEquals(1,accepted);
        }
        assertEquals(409,send("/api/playground/reset","POST","{}","application/json").statusCode());
        var stopped = send("/api/playground/stop","POST","{}","application/json");
        assertEquals("CANCELLED", mapper.readTree(stopped.body()).get("state").asText());
        assertEquals(200,get("/api/playground/results").statusCode());
        assertEquals(0,metrics.snapshot().totalRequests());
        assertEquals(FaultPreset.BLACKOUT.config(),store.snapshot());
        assertTrue(runner.cancel());
        assertEquals(previous,store.snapshot());
        assertEquals(200,send("/api/playground/reset","POST","{}","application/json").statusCode());
        assertEquals("IDLE",mapper.readTree(get("/api/playground/status").body()).get("state").asText());
    }

    @Test
    void playgroundRequiresStrictConfiguration() throws Exception {
        String path = "/api/playground/start";
        var config = (com.fasterxml.jackson.databind.node.ObjectNode)
                mapper.readTree(get("/api/playground/config").body()).get("defaults");
        assertEquals(405,get(path).statusCode());
        assertEquals(415,send(path,"POST",config.toString(),"text/plain").statusCode());
        config.put("target","http://example.invalid/");
        assertEquals(400,send(path,"POST",config.toString(),"application/json").statusCode());
        config.remove("target");
        config.put("retries",100);
        assertEquals(400,send(path,"POST",config.toString(),"application/json").statusCode());
    }
}
