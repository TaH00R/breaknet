package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpServer;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FailureInjectionTest {

    private HttpServer upstream;
    private ReverseProxy proxy;
    private HttpClient client;
    private FaultConfigStore store;

    private final AtomicInteger upstreamRequests =
            new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        upstream = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        upstream.createContext("/", exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();

                upstreamRequests.incrementAndGet();

                byte[] body = "success".getBytes(
                        StandardCharsets.UTF_8
                );

                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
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
                        Duration.ofSeconds(5)
                ),
                store,
                new FaultEngine(42)
        );

        proxy.start();

        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .version(HttpClient.Version.HTTP_1_1)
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

    private HttpResponse<String> send() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create(
                        "http://127.0.0.1:" + proxy.port() + "/"
                )
        )
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.ofString("test"))
                .build();

        return client.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );
    }

    @Test
    void passthroughReachesUpstream() throws Exception {
        var response = send();

        assertEquals(200, response.statusCode());
        assertEquals(1, upstreamRequests.get());
    }

    @Test
    void injectedFailureDoesNotReachUpstream() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withFailure(1, 503)
        );

        var response = send();

        assertEquals(503, response.statusCode());
        assertEquals(0, upstreamRequests.get());

        assertEquals(
                "http-error",
                response.headers()
                        .firstValue("X-BreakNet-Fault")
                        .orElseThrow()
        );
    }

    @Test
    void supportsCustomFailureStatus() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withFailure(1, 429)
        );

        assertEquals(429, send().statusCode());
        assertEquals(0, upstreamRequests.get());
    }

    @Test
    void blackoutRejectsAllRequests() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withBlackout(true)
        );

        for (int i = 0; i < 5; i++) {
            assertEquals(503, send().statusCode());
        }

        assertEquals(0, upstreamRequests.get());
    }

    @Test
    void disablingFaultsRestoresTraffic() throws Exception {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withFailure(1, 503)
        );

        assertEquals(503, send().statusCode());

        store.disable();

        assertEquals(200, send().statusCode());
        assertEquals(1, upstreamRequests.get());
    }

    @Test
    void droppedResponseStillReachesUpstream() {
        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withDisconnect(1)
        );

        assertThrows(IOException.class, this::send);

        assertTrue(upstreamRequests.get() >= 1);
    }

    @Test
    void requestFailureTakesPriorityOverResponseDrop()
            throws Exception {

        store.replace(
                FaultConfig.defaults()
                        .withEnabled(true)
                        .withFailure(1, 503)
                        .withDisconnect(1)
        );

        assertEquals(503, send().statusCode());
        assertEquals(0, upstreamRequests.get());
    }
}