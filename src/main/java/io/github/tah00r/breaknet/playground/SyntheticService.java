package io.github.tah00r.breaknet.playground;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;

final class SyntheticService implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore slots = new Semaphore(128);
    private final ExperimentConfig config;
    private final byte[] payload;

    SyntheticService(ExperimentConfig config) throws IOException {
        this.config = config;
        payload = new byte[config.payloadBytes()];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i % 251);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 64);
        server.setExecutor(workers);
        server.createContext("/", this::serve);
        server.start();
    }

    URI uri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    boolean valid(byte[] body) {
        return Arrays.equals(payload, body);
    }

    private void serve(HttpExchange exchange) throws IOException {
        boolean admitted = slots.tryAcquire();
        try (exchange) {
            if (!admitted || !"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(admitted ? 405 : 503, -1);
                return;
            }
            String path = exchange.getRequestURI().getPath();
            int status = 200;
            byte[] body = payload;
            if (path.equals("/json")) {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            } else if (path.equals("/failure")) {
                status = 503;
            } else if (path.equals("/delay") || path.startsWith("/validate/")) {
                Thread.sleep(config.serviceDelayMs());
                if (path.startsWith("/validate/")) {
                    String[] parts = path.split("/");
                    if (parts.length != 5) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    long seed = config.seed() ^ (parts[3] + "/" + parts[4]).hashCode();
                    if (new java.util.SplittableRandom(seed).nextInt(100) < config.serviceFailurePercent())
                        status = 503;
                }
            } else if (!path.equals("/payload")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            if (admitted) slots.release();
        }
    }

    public void close() {
        server.stop(0);
        workers.shutdownNow();
    }
}
