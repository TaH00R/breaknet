package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpServer;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CorruptionInjectionTest {

    private HttpServer upstream;
    private ReverseProxy proxy;
    private HttpClient client;

    private final byte[] payload =
            "{\"status\":\"success\",\"id\":42}"
                    .getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() throws Exception {
        upstream = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        upstream.createContext("/", exchange -> {
            try {
                var headers = exchange.getResponseHeaders();

                headers.set("Content-Type", "application/json");
                headers.set("ETag", "\"original\"");

                if (exchange.getRequestMethod()
                        .equalsIgnoreCase("HEAD")) {

                    headers.set(
                            "Content-Length",
                            Integer.toString(payload.length)
                    );

                    exchange.sendResponseHeaders(200, -1);
                    return;
                }

                boolean chunked = exchange.getRequestURI()
                        .getPath().equals("/chunked");

                exchange.sendResponseHeaders(
                        200,
                        chunked ? 0 : payload.length
                );

                exchange.getResponseBody().write(payload);

            } finally {
                exchange.close();
            }
        });

        upstream.start();

        client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.shutdownNow();
        }

        if (proxy != null) {
            proxy.close();
        }

        if (upstream != null) {
            upstream.stop(0);
        }
    }

    private void startProxy(
            CorruptionMode mode,
            double rate
    ) throws Exception {

        var faults = FaultConfig.defaults()
                .withEnabled(true)
                .withCorruption(rate);

        proxy = new ReverseProxy(
                new ProxyConfig(
                        URI.create(
                                "http://127.0.0.1:"
                                        + upstream.getAddress().getPort()
                        ),
                        "127.0.0.1",
                        0,
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(5)
                ),
                new FaultConfigStore(faults),
                new FaultEngine(42L, mode)
        );

        proxy.start();
    }

    private HttpResponse<byte[]> send(
            String method,
            String path
    ) throws Exception {

        var request = HttpRequest.newBuilder(
                URI.create(
                        "http://127.0.0.1:"
                                + proxy.port()
                                + path
                )
        )
                .timeout(Duration.ofSeconds(5))
                .method(
                        method,
                        HttpRequest.BodyPublishers.noBody()
                )
                .build();

        return client.send(
                request,
                HttpResponse.BodyHandlers.ofByteArray()
        );
    }

    private long contentLength(HttpResponse<?> response) {
        return response.headers()
                .firstValueAsLong("Content-Length")
                .orElseThrow();
    }

    @Test
    void bitFlipPreservesLengthButChangesData()
            throws Exception {

        startProxy(CorruptionMode.BIT_FLIP, 1);

        var response = send("GET", "/");

        assertEquals(200, response.statusCode());
        assertEquals(payload.length, response.body().length);
        assertEquals(payload.length, contentLength(response));

        assertFalse(
                Arrays.equals(payload, response.body())
        );

        assertTrue(
                response.headers().firstValue("ETag").isEmpty()
        );

        assertEquals(
                "corruption",
                response.headers()
                        .firstValue("X-BreakNet-Fault")
                        .orElseThrow()
        );
    }

    @Test
    void truncationAdjustsContentLength()
            throws Exception {

        startProxy(CorruptionMode.TRUNCATE, 1);

        var response = send("GET", "/");

        assertEquals(200, response.statusCode());
        assertEquals(payload.length / 2, contentLength(response));

        assertArrayEquals(
                Arrays.copyOf(payload, payload.length / 2),
                response.body()
        );
    }

    @Test
    void invalidJsonReplacesOriginalResponse()
            throws Exception {

        startProxy(CorruptionMode.INVALID_JSON, 1);

        var response = send("GET", "/");

        assertEquals(
                "{\"broken\":",
                new String(
                        response.body(),
                        StandardCharsets.UTF_8
                )
        );

        assertEquals(
                response.body().length,
                contentLength(response)
        );
    }

    @Test
    void emptyModeReturnsValidEmptyResponse()
            throws Exception {

        startProxy(CorruptionMode.EMPTY, 1);

        var response = send("GET", "/");

        assertEquals(200, response.statusCode());
        assertEquals(0, response.body().length);
        assertEquals(0, contentLength(response));
    }

    @Test
    void zeroProbabilityPreservesOriginalResponse()
            throws Exception {

        startProxy(CorruptionMode.BIT_FLIP, 0);

        var response = send("GET", "/");

        assertArrayEquals(payload, response.body());

        assertEquals(
                "\"original\"",
                response.headers()
                        .firstValue("ETag")
                        .orElseThrow()
        );

        assertTrue(
                response.headers()
                        .firstValue("X-BreakNet-Fault")
                        .isEmpty()
        );
    }

    @Test
    void headRequestsAreNotCorrupted()
            throws Exception {

        startProxy(CorruptionMode.INVALID_JSON, 1);

        var response = send("HEAD", "/");

        assertEquals(0, response.body().length);
        assertEquals(payload.length, contentLength(response));

        assertTrue(
                response.headers()
                        .firstValue("X-BreakNet-Fault")
                        .isEmpty()
        );
    }

    @Test
    void truncatesUnknownLengthResponse()
            throws Exception {

        startProxy(CorruptionMode.TRUNCATE, 1);

        var response = send("GET", "/chunked");

        assertEquals(200, response.statusCode());
        assertEquals(0, response.body().length);
        assertEquals(0, contentLength(response));
    }
}