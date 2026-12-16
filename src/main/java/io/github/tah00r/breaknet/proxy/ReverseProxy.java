
package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;
import io.github.tah00r.breaknet.fault.bandwidth.BandwidthFault;
import io.github.tah00r.breaknet.fault.corruption.CorruptedBody;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;
import io.github.tah00r.breaknet.metrics.CountingInputStream;
import io.github.tah00r.breaknet.metrics.FaultType;
import io.github.tah00r.breaknet.metrics.MetricsEngine;
import io.github.tah00r.breaknet.metrics.RequestOutcome;
import io.github.tah00r.breaknet.metrics.RequestTrace;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

public final class ReverseProxy implements AutoCloseable {

    private final java.util.function.Function<String, FaultConfig> experiment;
    private final ProxyConfig config;
    private final FaultConfigStore faultStore;
    private final FaultEngine faultEngine;
    private final MetricsEngine metrics;

    private final HttpServer server;
    private final HttpClient client;
    private final ExecutorService executor;
    private final Semaphore requestPermits;
    private final java.util.concurrent.ScheduledThreadPoolExecutor deadlines =
            new java.util.concurrent.ScheduledThreadPoolExecutor(1,
                    Thread.ofPlatform().daemon().name("breaknet-deadlines").factory());

    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    public ReverseProxy(ProxyConfig config) throws IOException {
        this(config, new FaultConfigStore(), new FaultEngine());
    }

    public ReverseProxy(
            ProxyConfig config,
            FaultConfigStore faultStore
    ) throws IOException {
        this(config, faultStore, new FaultEngine());
    }

    public ReverseProxy(
            ProxyConfig config,
            FaultConfigStore faultStore,
            FaultEngine faultEngine
    ) throws IOException {
        this(config, faultStore, faultEngine, new MetricsEngine());
    }

    public ReverseProxy(
            ProxyConfig config,
            FaultConfigStore faultStore,
            FaultEngine faultEngine,
            MetricsEngine metrics
    ) throws IOException {

        this(config, faultStore, faultEngine, metrics, null);
    }

    public ReverseProxy(ProxyConfig config, FaultConfigStore faultStore,
                        FaultEngine faultEngine, MetricsEngine metrics,
                        java.util.function.Function<String, FaultConfig> experiment) throws IOException {
        this.experiment = experiment;
        deadlines.setRemoveOnCancelPolicy(true);
        this.config = Objects.requireNonNull(config);
        this.faultStore = Objects.requireNonNull(faultStore);
        this.faultEngine = Objects.requireNonNull(faultEngine);
        this.metrics = Objects.requireNonNull(metrics);

        this.requestPermits = new Semaphore(
                config.maxConcurrentRequests()
        );

        this.server = HttpServer.create(
                new InetSocketAddress(config.host(), config.port()),
                128
        );

        this.executor =
                Executors.newVirtualThreadPerTaskExecutor();

        var clientBuilder = HttpClient.newBuilder();
        if (experiment != null) clientBuilder.proxy(HttpClient.Builder.NO_PROXY);
        this.client = clientBuilder
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();

        server.setExecutor(executor);
        server.createContext("/", this::handle);
    }

    public void start() {
        if (closed.get()) {
            throw new IllegalStateException("Proxy is closed");
        }

        if (started.compareAndSet(false, true)) {
            server.start();
        }
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public FaultConfigStore faultStore() {
        return faultStore;
    }

    public MetricsEngine metrics() {
        return metrics;
    }

    private void handle(HttpExchange exchange) {
        RequestTrace trace = metrics.begin(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getRawPath()
        );

        boolean admitted = false;

        RequestOutcome outcome = RequestOutcome.PROXY_ERROR;

        try {
            admitted = requestPermits.tryAcquire();

            if (!admitted) {
                outcome = RequestOutcome.REJECTED;

                sendError(
                        exchange,
                        503,
                        "BreakNet concurrency limit reached"
                );

                return;
            }

            if (exchange.getRequestMethod()
                    .equalsIgnoreCase("CONNECT")) {

                outcome = RequestOutcome.INVALID_REQUEST;

                sendError(
                        exchange,
                        501,
                        "CONNECT tunnelling is not supported"
                );

                return;
            }

            FaultConfig faults = experiment == null ? faultStore.snapshot()
                    : experiment.apply(exchange.getRequestURI().getRawPath());

            if (faultEngine.isBlackout(faults)) {
                trace.mark(FaultType.BLACKOUT);

                outcome = RequestOutcome.BLACKOUT;

                sendInjectedError(
                        exchange,
                        503,
                        "blackout",
                        "BreakNet simulated network blackout"
                );

                return;
            }

            RandomGenerator random = faults.hasActiveFaults()
                    ? faultEngine.randomForRequest()
                    : null;

            boolean disconnect = false;

            if (random != null) {
                long delay = faultEngine.beforeRequest(
                        faults,
                        random
                );

                trace.recordDelay(delay);

                if (faultEngine.shouldFail(faults, random)) {
                    trace.mark(FaultType.HTTP_ERROR);

                    outcome = RequestOutcome.INJECTED_ERROR;

                    sendInjectedError(
                            exchange,
                            faults.failureStatus(),
                            "http-error",
                            "BreakNet injected HTTP failure"
                    );

                    return;
                }

                disconnect = faultEngine.shouldDisconnect(
                        faults,
                        random
                );
            }

            outcome = forward(
                    exchange,
                    faults,
                    random,
                    disconnect,
                    trace
            );

        } catch (HttpTimeoutException exception) {

            outcome = RequestOutcome.TIMEOUT;

            sendError(exchange, 504, "Upstream timeout");

        } catch (InterruptedException exception) {

            outcome = RequestOutcome.INTERRUPTED;

            Thread.currentThread().interrupt();

            sendError(exchange, 503, "Request interrupted");

        } catch (IOException exception) {

            outcome = exchange.getResponseCode() == -1
                    ? RequestOutcome.UPSTREAM_ERROR
                    : RequestOutcome.PROXY_ERROR;

            sendError(
                    exchange,
                    502,
                    "Upstream communication failed"
            );

        } catch (IllegalArgumentException exception) {

            outcome = RequestOutcome.INVALID_REQUEST;

            sendError(exchange, 400, "Invalid request");

        } finally {
            try {
                exchange.close();
            } finally {
                try {
                    trace.finish(
                            exchange.getResponseCode(),
                            outcome
                    );
                } finally {
                    if (admitted) {
                        requestPermits.release();
                    }
                }
            }
        }
    }

    private RequestOutcome forward(
            HttpExchange exchange,
            FaultConfig faults,
            RandomGenerator random,
            boolean disconnect,
            RequestTrace trace
    ) throws IOException, InterruptedException {

        URI destination = resolveTarget(
                exchange.getRequestURI()
        );

        HttpRequest.Builder builder =
                HttpRequest.newBuilder(destination)
                        .timeout(config.requestTimeout());

        Set<String> excluded = HeaderFilter.excludedHeaders(
                exchange.getRequestHeaders()
        );

        exchange.getRequestHeaders().forEach((name, values) -> {
            if (HeaderFilter.shouldForward(name, excluded)) {
                values.forEach(value ->
                        builder.header(name, value)
                );
            }
        });

        builder.method(
                exchange.getRequestMethod(),
                requestBody(exchange, faults, trace)
        );

        long startedAt = System.nanoTime();
        HttpResponse<InputStream> response = client.send(
                builder.build(),
                HttpResponse.BodyHandlers.ofInputStream()
        );

        try (InputStream body = response.body()) {
            if (disconnect) {
                trace.mark(FaultType.RESPONSE_DROP);
                exchange.close();

                return RequestOutcome.DROPPED;
            }

            Thread handler = Thread.currentThread();
            long remaining = config.requestTimeout().toNanos() - (System.nanoTime() - startedAt);
            var expired = new AtomicBoolean();
            var timer = deadlines.schedule(() -> {
                expired.set(true);
                handler.interrupt();
            }, Math.max(0, remaining), java.util.concurrent.TimeUnit.NANOSECONDS);
            try {
                forwardResponse(exchange, response, body, faults, random, trace);
                return expired.get() ? RequestOutcome.TIMEOUT : RequestOutcome.FORWARDED;
            } catch (IOException failure) {
                if (expired.get()) return RequestOutcome.TIMEOUT;
                if (handler.isInterrupted() || failure instanceof java.io.InterruptedIOException)
                    return RequestOutcome.INTERRUPTED;
                throw failure;
            } finally {
                timer.cancel(false);
            }
        }
    }

    private InputStream uploadStream(
            HttpExchange exchange,
            FaultConfig faults,
            RequestTrace trace
    ) {
        InputStream input = BandwidthFault.wrapUpload(
                faults,
                exchange.getRequestBody()
        );

        boolean throttled = faults.enabled()
                && faults.uploadBytesPerSecond() > 0;

        return new CountingInputStream(input, bytes -> {
            if (throttled) {
                trace.mark(FaultType.UPLOAD_THROTTLE);
            }

            trace.recordUpload(bytes);
        });
    }

    private HttpRequest.BodyPublisher requestBody(
            HttpExchange exchange,
            FaultConfig faults,
            RequestTrace trace
    ) {
        String length = exchange.getRequestHeaders()
                .getFirst("Content-Length");

        String encoding = exchange.getRequestHeaders()
                .getFirst("Transfer-Encoding");

        if (encoding != null) {
            return HttpRequest.BodyPublishers.ofInputStream(
                    () -> uploadStream(exchange, faults, trace)
            );
        }

        if (length == null || Long.parseLong(length) == 0) {
            return HttpRequest.BodyPublishers.noBody();
        }

        long contentLength = Long.parseLong(length);

        if (contentLength < 0) {
            throw new IllegalArgumentException(
                    "Invalid content length"
            );
        }

        return HttpRequest.BodyPublishers.fromPublisher(
                HttpRequest.BodyPublishers.ofInputStream(
                        () -> uploadStream(exchange, faults, trace)
                ),
                contentLength
        );
    }

    private URI resolveTarget(URI requestUri) {
        URI target = config.target();

        String basePath = target.getRawPath();

        if (basePath == null || basePath.equals("/")) {
            basePath = "";
        }

        if (basePath.endsWith("/")) {
            basePath = basePath.substring(
                    0,
                    basePath.length() - 1
            );
        }

        String path = requestUri.getRawPath();

        if (path == null || !path.startsWith("/")) {
            throw new IllegalArgumentException(
                    "Invalid request path"
            );
        }

        String query = requestUri.getRawQuery();

        return URI.create(
                target.getScheme()
                        + "://"
                        + target.getRawAuthority()
                        + basePath
                        + path
                        + (query == null ? "" : "?" + query)
        );
    }

    private void forwardResponse(
            HttpExchange exchange,
            HttpResponse<InputStream> response,
            InputStream body,
            FaultConfig faults,
            RandomGenerator random,
            RequestTrace trace
    ) throws IOException {

        Set<String> excluded = HeaderFilter.excludedHeaders(
                response.headers().map()
        );

        response.headers().map().forEach((name, values) -> {
            if (HeaderFilter.shouldForward(name, excluded)) {
                values.forEach(value ->
                        exchange.getResponseHeaders()
                                .add(name, value)
                );
            }
        });

        int status = response.statusCode();

        boolean head = exchange.getRequestMethod()
                .equalsIgnoreCase("HEAD");

        boolean noBody = head
                || status < 200
                || status == 204
                || status == 304
                || status == 205;

        long length = response.headers()
                .firstValueAsLong("Content-Length")
                .orElse(-1);

        if (noBody) {
            if (length >= 0
                    && status >= 200
                    && status != 204
                    && status != 205
                    && (head || status == 304)) {

                exchange.getResponseHeaders().set(
                        "Content-Length",
                        Long.toString(length)
                );
            }

            exchange.sendResponseHeaders(status, -1);
            return;
        }

        InputStream outgoing = body;

        if (length != 0
                && status != 206
                && random != null
                && faultEngine.shouldCorrupt(faults, random)) {

            CorruptedBody corrupted = faults.corruptionMode() == null
                    ? faultEngine.corrupt(body, length, random)
                    : io.github.tah00r.breaknet.fault.corruption.CorruptionFault.apply(
                            body, length, faults.corruptionMode(), random);

            outgoing = corrupted.stream();
            length = corrupted.contentLength();

            trace.mark(FaultType.CORRUPTION);

            adjustCorruptedHeaders(
                    exchange,
                    corrupted.mode()
            );
        }

        outgoing = BandwidthFault.wrapDownload(
                faults,
                outgoing
        );

        if (length == 0) {
            exchange.getResponseHeaders().set(
                    "Content-Length",
                    "0"
            );

            exchange.sendResponseHeaders(status, -1);
            return;
        }

        exchange.sendResponseHeaders(
                status,
                length > 0 ? length : 0
        );

        boolean throttled = faults.enabled()
                && faults.downloadBytesPerSecond() > 0;

        try (OutputStream output = exchange.getResponseBody()) {

            byte[] buffer = new byte[8192];

            int count;

            while ((count = outgoing.read(buffer)) != -1) {
                output.write(buffer, 0, count);

                if (throttled) {
                    trace.mark(FaultType.DOWNLOAD_THROTTLE);
                }

                trace.recordDownload(count);
            }
        }
    }

    private void adjustCorruptedHeaders(
            HttpExchange exchange,
            CorruptionMode mode
    ) {
        var headers = exchange.getResponseHeaders();

        headers.remove("Content-Length");
        headers.remove("ETag");
        headers.remove("Content-MD5");
        headers.remove("Digest");
        headers.remove("Content-Digest");
        headers.remove("Repr-Digest");
        headers.remove("Last-Modified");
        headers.remove("Accept-Ranges");

        headers.set("Cache-Control", "no-store");
        headers.set("X-BreakNet-Fault", "corruption");

        headers.set(
                "X-BreakNet-Corruption",
                mode.name().toLowerCase(Locale.ROOT)
        );

        if (mode == CorruptionMode.INVALID_JSON
                || mode == CorruptionMode.EMPTY) {
            headers.remove("Content-Encoding");
        }

        if (mode == CorruptionMode.INVALID_JSON) {
            headers.set(
                    "Content-Type",
                    "application/json; charset=utf-8"
            );
        }
    }

    private void sendInjectedError(
            HttpExchange exchange,
            int status,
            String fault,
            String message
    ) {
        sendError(exchange, status, message, fault);
    }

    private void sendError(
            HttpExchange exchange,
            int status,
            String message
    ) {
        sendError(exchange, status, message, null);
    }

    private void sendError(
            HttpExchange exchange,
            int status,
            String message,
            String fault
    ) {
        if (exchange.getResponseCode() != -1) {
            return;
        }

        try {
            exchange.getResponseHeaders().clear();

            byte[] body = message.getBytes(
                    StandardCharsets.UTF_8
            );

            exchange.getResponseHeaders().set(
                    "Content-Type",
                    "text/plain; charset=utf-8"
            );

            exchange.getResponseHeaders().set(
                    "Cache-Control",
                    "no-store"
            );

            if (fault != null) {
                exchange.getResponseHeaders().set(
                        "X-BreakNet-Fault",
                        fault
                );
            }

            if (exchange.getRequestMethod()
                    .equalsIgnoreCase("HEAD")) {

                exchange.getResponseHeaders().set(
                        "Content-Length",
                        Integer.toString(body.length)
                );

                exchange.sendResponseHeaders(status, -1);
                return;
            }

            exchange.sendResponseHeaders(status, body.length);

            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }

        } catch (IOException ignored) {
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            server.stop(experiment == null ? 1 : 0);
            deadlines.shutdownNow();
            executor.shutdownNow();
            client.shutdownNow();
        }
    }
}
