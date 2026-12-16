package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpServer;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class BandwidthInjectionTest {

    private HttpServer upstream;
    private ReverseProxy proxy;
    private HttpClient client;
    private FaultConfigStore store;

    private byte[] payload;

    private final AtomicReference<byte[]> received =
            new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        payload = new byte[16384];
        new Random(42).nextBytes(payload);

        upstream = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        upstream.createContext("/download", exchange -> {
            try {
                exchange.sendResponseHeaders(
                        200,
                        payload.length
                );

                exchange.getResponseBody().write(payload);
            } finally {
                exchange.close();
            }
        });

        upstream.createContext("/upload", exchange -> {
            try {
                received.set(
                        exchange.getRequestBody().readAllBytes()
                );

                exchange.sendResponseHeaders(200, -1);
            } finally {
                exchange.close();
            }
        });

        upstream.start();

        store = new FaultConfigStore();

        proxy = new ReverseProxy(
                new ProxyConfig(
                        URI.create(
                                "http://127.0.0.1:"
                                        + upstream.getAddress().getPort()
                        ),
                        "127.0.0.1",
                        0,
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(10)
                ),
                store
        );

        proxy.start();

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

    private URI uri(String path) {
        return URI.create(
                "http://127.0.0.1:" + proxy.port() + path
        );
    }

    @Test
    void throttlesDownloadWithoutChangingData()
            throws Exception {

        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withBandwidth(0, 16384)
        );

        var request = HttpRequest.newBuilder(uri("/download"))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        long start = System.nanoTime();

        var response = client.send(
                request,
                HttpResponse.BodyHandlers.ofByteArray()
        );

        double elapsed =
                (System.nanoTime() - start) / 1e9;

        assertEquals(200, response.statusCode());
        assertArrayEquals(payload, response.body());
        assertTrue(elapsed >= 0.90);
    }

    @Test
    void throttlesUploadWithoutChangingData()
            throws Exception {

        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withBandwidth(16384, 0)
        );

        var request = HttpRequest.newBuilder(uri("/upload"))
                .timeout(Duration.ofSeconds(10))
                .POST(
                        HttpRequest.BodyPublishers
                                .ofByteArray(payload)
                )
                .build();

        long start = System.nanoTime();

        var response = client.send(
                request,
                HttpResponse.BodyHandlers.discarding()
        );

        double elapsed =
                (System.nanoTime() - start) / 1e9;

        assertEquals(200, response.statusCode());
        assertArrayEquals(payload, received.get());
        assertTrue(elapsed >= 0.90);
    }

    @Test
    void preservesDownloadContentLength()
            throws Exception {

        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withBandwidth(0, 1024 * 1024)
        );

        var response = client.send(
                HttpRequest.newBuilder(uri("/download"))
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray()
        );

        assertEquals(
                payload.length,
                response.headers()
                        .firstValueAsLong("Content-Length")
                        .orElseThrow()
        );

        assertArrayEquals(payload, response.body());
    }
}