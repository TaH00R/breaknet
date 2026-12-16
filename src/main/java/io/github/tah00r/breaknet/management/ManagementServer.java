
package io.github.tah00r.breaknet.management;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultPreset;
import io.github.tah00r.breaknet.metrics.MetricsEngine;
import io.github.tah00r.breaknet.scenario.ScenarioLoader;
import io.github.tah00r.breaknet.scenario.ScenarioRunner;
import io.github.tah00r.breaknet.scenario.ScenarioState;

import io.github.tah00r.breaknet.playground.ExperimentConfig;
import io.github.tah00r.breaknet.playground.Playground;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ManagementServer implements AutoCloseable {

    private static final int MAX_BODY = 1024 * 1024;

    private final HttpServer server;
    private final ExecutorService executor;

    private final FaultConfigStore store;
    private final MetricsEngine metrics;
    private final ScenarioRunner runner;

    private final Playground playground = new Playground();
    private final Map<String, String> info;
    private long revision;
    private final ScenarioLoader loader = new ScenarioLoader();

    private final ObjectMapper mapper = new ObjectMapper()
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final Semaphore streams = new Semaphore(16);
    private final Semaphore requests = new Semaphore(64);

    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    public ManagementServer(
            int port,
            FaultConfigStore store,
            MetricsEngine metrics,
            ScenarioRunner runner
    ) throws IOException {

        this(port, store, metrics, runner, "-", "-", "RANDOM");
    }

    public ManagementServer(int port, FaultConfigStore store, MetricsEngine metrics,
                            ScenarioRunner runner, String proxy, String target, String mode) throws IOException {
        info = Map.of("proxy", proxy, "target", target, "mode", mode,
                "session", java.util.UUID.randomUUID().toString(),
                "version", io.github.tah00r.breaknet.Version.VALUE);
        this.store = Objects.requireNonNull(store);
        this.metrics = Objects.requireNonNull(metrics);
        this.runner = Objects.requireNonNull(runner);

        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", port),
                64
        );

        executor = Executors.newVirtualThreadPerTaskExecutor();

        server.setExecutor(executor);
        server.createContext("/", this::handle);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void start() {
        if (closed.get()) {
            throw new IllegalStateException(
                    "Management server is closed"
            );
        }

        if (started.compareAndSet(false, true)) {
            server.start();
        }
    }

    private boolean allowedOrigin(HttpExchange exchange) {
        String authority = exchange.getRequestHeaders()
                .getFirst("Host");

        String expected = "127.0.0.1:" + port();
        String localhost = "localhost:" + port();

        if (!expected.equalsIgnoreCase(authority)
                && !localhost.equalsIgnoreCase(authority)) {
            return false;
        }

        String origin = exchange.getRequestHeaders()
                .getFirst("Origin");

        return origin == null
                || origin.equals("http://" + expected)
                || origin.equals("http://" + localhost);
    }

    private void handle(HttpExchange exchange) {
        boolean admitted = requests.tryAcquire();

        try {
            if (!admitted) {
                error(exchange, 503, "Management server busy");
                return;
            }

            if (!allowedOrigin(exchange)) {
                error(exchange, 403, "Origin not allowed");
                return;
            }

            var headers = exchange.getResponseHeaders();

            headers.set("Cache-Control", "no-store");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("X-Frame-Options", "DENY");
            headers.set(
                    "Content-Security-Policy",
                    "default-src 'self'; "
                            + "script-src 'self'; "
                            + "style-src 'self'; "
                            + "connect-src 'self'; "
                            + "frame-ancestors 'none'"
            );

            route(exchange);

        } catch (IllegalStateException exception) {
            safeError(exchange, 409, exception.getMessage());

        } catch (IllegalArgumentException exception) {
            safeError(exchange, 400, exception.getMessage());

        } catch (com.fasterxml.jackson.core.JacksonException exception) {
            safeError(exchange, 400, "Invalid request document");

        } catch (IOException exception) {
            safeError(exchange, 500, "Management I/O error");

        } catch (RuntimeException exception) {
            safeError(exchange, 500, "Internal management error");

        } finally {
            exchange.close();

            if (admitted) {
                requests.release();
            }
        }
    }

    private void route(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();

        switch (path) {
            case "/" -> {
                if (requireMethod(exchange, "GET")) {
                    resource(exchange, "/dashboard/index.html",
                            "text/html; charset=utf-8");
                }
            }

            case "/logo.svg", "/favicon.ico" -> {
                if (requireMethod(exchange, "GET"))
                    resource(exchange, "/dashboard/logo.svg", "image/svg+xml");
            }

            case "/style.css" -> {
                if (requireMethod(exchange, "GET")) {
                    resource(exchange, "/dashboard/style.css",
                            "text/css; charset=utf-8");
                }
            }

            case "/app.js" -> {
                if (requireMethod(exchange, "GET")) {
                    resource(exchange, "/dashboard/app.js",
                            "text/javascript; charset=utf-8");
                }
            }

            case "/api/health" -> {
                if (requireMethod(exchange, "GET")) {
                    json(exchange, 200, Map.of("status", "ok"));
                }
            }

            case "/api/info" -> {
                if (requireMethod(exchange, "GET")) json(exchange, 200, info);
            }
            case "/api/playground/config" -> {
                if (requireMethod(exchange, "GET")) json(exchange, 200, Map.of(
                        "defaults", ExperimentConfig.defaults(), "profiles", ExperimentConfig.Profile.values()));
            }
            case "/api/playground/status", "/api/playground/results" -> {
                if (requireMethod(exchange, "GET")) json(exchange, 200, playground.status());
            }
            case "/api/playground/start", "/api/playground/stop", "/api/playground/reset" -> {
                if (requireMethod(exchange, "POST") && requireContentType(exchange, "application/json")) {
                    byte[] body = readBody(exchange);
                    Object result = switch (path) {
                        case "/api/playground/start" -> playground.start(mapper.readValue(body, ExperimentConfig.class));
                        case "/api/playground/stop" -> playground.stop();
                        default -> playground.reset();
                    };
                    json(exchange, 200, result);
                }
            }
            case "/api/scenario/validate" -> {
                if (requireMethod(exchange, "POST") && requireContentType(exchange, "application/yaml"))
                    json(exchange, 200, loader.document(new String(readBody(exchange), StandardCharsets.UTF_8)));
            }
            case "/api/config" -> config(exchange, method);

            case "/api/metrics" -> {
                if (requireMethod(exchange, "GET")) {
                    json(exchange, 200, metrics.snapshot());
                }
            }

            case "/api/events" -> {
                if (requireMethod(exchange, "GET")) {
                    json(exchange, 200, metrics.recentEvents(200));
                }
            }

            case "/api/presets" -> {
                if (requireMethod(exchange, "GET")) {
                    var presets = new LinkedHashMap<String, FaultConfig>();

                    for (FaultPreset preset : FaultPreset.values()) {
                        presets.put(preset.name(), preset.config());
                    }

                    json(exchange, 200, presets);
                }
            }

            case "/api/scenario" -> {
                if (requireMethod(exchange, "GET")) {
                    json(exchange, 200, runner.status());
                }
            }

            case "/api/scenario/start" -> {
                if (requireMethod(exchange, "POST")
                        && requireContentType(exchange, "application/yaml")) {

                    var scenario = loader.parse(
                            new String(readBody(exchange),
                                    StandardCharsets.UTF_8)
                    );

                    runner.start(scenario);
                    json(exchange, 200, runner.status());
                }
            }

            case "/api/scenario/stop" -> {
                if (requireMethod(exchange, "POST")
                        && requireContentType(exchange, "application/json")) {

                    readBody(exchange);
                    runner.cancel();
                    json(exchange, 200, runner.status());
                }
            }

            case "/api/stream" -> {
                if (requireMethod(exchange, "GET")) {
                    stream(exchange);
                }
            }

            default -> {
                if (path.startsWith("/api/presets/")) {
                    if (requireMethod(exchange, "POST")
                            && requireContentType(exchange, "application/json")) {

                        readBody(exchange);
                        String name = path.substring(
                                "/api/presets/".length()
                        );

                        FaultConfig config = FaultPreset
                                .valueOf(name).config();

                        exchange.getResponseHeaders().set("X-Revision", Long.toString(replaceManualConfig(config)));

                        json(exchange, 200, config);
                    }
                } else {
                    error(exchange, 404, "Not found");
                }
            }
        }
    }

    private void config(
            HttpExchange exchange,
            String method
    ) throws IOException {

        if (method.equals("GET")) {
            json(exchange, 200, store.snapshot());
            return;
        }

        if (!requireMethod(exchange, "PUT")
                || !requireContentType(exchange, "application/json")) {
            return;
        }

        var node = mapper.readTree(readBody(exchange));
        if (node instanceof com.fasterxml.jackson.databind.node.ObjectNode object && !object.has("corruptionMode"))
            object.putNull("corruptionMode");
        FaultConfig config = mapper.treeToValue(node, FaultConfig.class);

        if (config == null) {
            throw new IllegalArgumentException(
                    "Configuration is required"
            );
        }

        exchange.getResponseHeaders().set("X-Revision", Long.toString(replaceManualConfig(config)));

        json(exchange, 200, config);
    }

    private long replaceManualConfig(FaultConfig config) {
        synchronized (runner) {
            if (runner.status().state() == ScenarioState.RUNNING) {
                throw new IllegalStateException(
                        "Stop the active scenario before changing configuration"
                );
            }

            store.replace(config);
            return ++revision;
        }
    }

    private void stream(HttpExchange exchange) throws IOException {
        if (!streams.tryAcquire()) {
            error(exchange, 503, "Too many telemetry streams");
            return;
        }

        try {
            exchange.getResponseHeaders().set(
                    "Content-Type",
                    "text/event-stream; charset=utf-8"
            );

            exchange.sendResponseHeaders(200, 0);

            try (var output = exchange.getResponseBody()) {
                while (!closed.get()) {
                    Map<String, Object> snapshot;
                    synchronized (runner) {
                        snapshot = Map.of(
                            "revision", revision,
                            "info", info,
                            "time", System.currentTimeMillis(),
                            "metrics", metrics.snapshot(),
                            "events", metrics.recentEvents(100),
                            "config", store.snapshot(),
                            "scenario", runner.status()
                        );
                    }
                    String data = "event: telemetry\n"
                            + "data: "
                            + mapper.writeValueAsString(snapshot)
                            + "\n\n";

                    output.write(
                            data.getBytes(StandardCharsets.UTF_8)
                    );

                    output.flush();

                    Thread.sleep(1000);
                }

            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
            }

        } finally {
            streams.release();
        }
    }

    private boolean requireMethod(
            HttpExchange exchange,
            String expected
    ) throws IOException {

        if (expected.equals(exchange.getRequestMethod())) {
            return true;
        }

        exchange.getResponseHeaders().set("Allow", expected);
        error(exchange, 405, "Method not allowed");

        return false;
    }

    private boolean requireContentType(
            HttpExchange exchange,
            String expected
    ) throws IOException {

        String type = exchange.getRequestHeaders()
                .getFirst("Content-Type");

        if (type != null
                && type.split(";", 2)[0].trim()
                        .equalsIgnoreCase(expected)) {
            return true;
        }

        error(exchange, 415, "Unsupported content type");

        return false;
    }

    private byte[] readBody(HttpExchange exchange)
            throws IOException {

        byte[] data = exchange.getRequestBody()
                .readNBytes(MAX_BODY + 1);

        if (data.length > MAX_BODY) {
            throw new IllegalArgumentException(
                    "Request body exceeds 1 MiB"
            );
        }

        return data;
    }

    private void resource(
            HttpExchange exchange,
            String path,
            String type
    ) throws IOException {

        try (var input = getClass().getResourceAsStream(path)) {
            if (input == null) {
                error(exchange, 404, "Resource not found");
                return;
            }

            send(exchange, 200, type, input.readAllBytes());
        }
    }

    private void json(
            HttpExchange exchange,
            int status,
            Object value
    ) throws IOException {

        send(exchange, status,
                "application/json; charset=utf-8",
                mapper.writeValueAsBytes(value));
    }

    private void error(
            HttpExchange exchange,
            int status,
            String message
    ) throws IOException {

        json(exchange, status, Map.of(
                "error", message == null ? "Request failed" : message
        ));
    }

    private void safeError(
            HttpExchange exchange,
            int status,
            String message
    ) {
        if (exchange.getResponseCode() == -1) {
            try {
                error(exchange, status, message);
            } catch (IOException ignored) {
            }
        }
    }

    private void send(
            HttpExchange exchange,
            int status,
            String type,
            byte[] data
    ) throws IOException {

        exchange.getResponseHeaders().set("Content-Type", type);

        exchange.sendResponseHeaders(status, data.length);

        try (var output = exchange.getResponseBody()) {
            output.write(data);
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            playground.close();
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
