package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpServer;
import io.github.tah00r.breaknet.config.ProxyConfig;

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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ReverseProxyTest {

    private HttpServer upstream;
    private ReverseProxy proxy;
    private HttpClient client;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        upstream = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        upstream.createContext("/hello", exchange -> {
            byte[] body = "Hello BreakNet"
                    .getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders()
                    .set("Content-Type", "text/plain");

            exchange.sendResponseHeaders(200, body.length);

            exchange.getResponseBody().write(body);
            exchange.close();
        });

        upstream.createContext("/echo", exchange -> {
            byte[] body = exchange.getRequestBody()
                    .readAllBytes();

            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        upstream.createContext("/query", exchange -> {
            String query = exchange.getRequestURI()
                    .getRawQuery();

            byte[] body = query.getBytes(
                    StandardCharsets.UTF_8
            );

            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        upstream.createContext("/headers", exchange -> {
            String header = exchange.getRequestHeaders()
                    .getFirst("X-BreakNet-Test");

            byte[] body = header == null
                    ? new byte[0]
                    : header.getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders().set(
                    "X-Upstream",
                    "verified"
            );

            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        upstream.createContext("/error", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });

        upstream.createContext("/empty", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });

        upstream.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set(
                    "Location",
                    "/hello"
            );

            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        upstream.createContext("/method", exchange -> {
            byte[] body = exchange.getRequestMethod()
                    .getBytes(StandardCharsets.UTF_8);

            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        upstream.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0);

            exchange.getResponseBody().write(
                    "chunked-response"
                            .getBytes(StandardCharsets.UTF_8)
            );

            exchange.close();
        });

        upstream.start();

        proxy = new ReverseProxy(
                new ProxyConfig(
                        URI.create(
                                "http://127.0.0.1:"
                                        + upstream.getAddress()
                                                .getPort()
                        ),
                        "127.0.0.1",
                        0,
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(5)
                )
        );

        proxy.start();

        baseUrl = "http://127.0.0.1:" + proxy.port();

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

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(
                URI.create(baseUrl + path)
        ).timeout(Duration.ofSeconds(10));
    }

    @Test
    void forwardsGetRequests() throws Exception {
        var response = client.send(
                request("/hello").GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(200, response.statusCode());
        assertEquals("Hello BreakNet", response.body());
    }

    @Test
    void forwardsPostBodies() throws Exception {
        var response = client.send(
                request("/echo")
                        .POST(
                                HttpRequest.BodyPublishers
                                        .ofString("breaknet")
                        )
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(200, response.statusCode());
        assertEquals("breaknet", response.body());
    }

    @Test
    void preservesQueryParameters() throws Exception {
        var response = client.send(
                request("/query?q=hello%20world&page=2")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(
                "q=hello%20world&page=2",
                response.body()
        );
    }

    @Test
    void forwardsHeaders() throws Exception {
        var response = client.send(
                request("/headers")
                        .header("X-BreakNet-Test", "test-value")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals("test-value", response.body());

        assertEquals(
                "verified",
                response.headers()
                        .firstValue("X-Upstream")
                        .orElseThrow()
        );
    }

    @Test
    void preservesErrorStatus() throws Exception {
        var response = client.send(
                request("/error").GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(503, response.statusCode());
    }

    @Test
    void handlesEmptyResponses() throws Exception {
        var response = client.send(
                request("/empty").GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(204, response.statusCode());
        assertTrue(response.body().isEmpty());
    }

    @Test
    void preservesRedirects() throws Exception {
        var response = client.send(
                request("/redirect").GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(302, response.statusCode());

        assertEquals(
                "/hello",
                response.headers()
                        .firstValue("Location")
                        .orElseThrow()
        );
    }

    @Test
    void forwardsDifferentHttpMethods() throws Exception {
        for (String method : List.of(
                "PUT", "PATCH", "DELETE", "OPTIONS"
        )) {
            var response = client.send(
                    request("/method")
                            .method(
                                    method,
                                    HttpRequest.BodyPublishers
                                            .noBody()
                            )
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );

            assertEquals(200, response.statusCode());
            assertEquals(method, response.body());
        }
    }

    @Test
    void streamsChunkedResponses() throws Exception {
        var response = client.send(
                request("/chunked").GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(200, response.statusCode());
        assertEquals("chunked-response", response.body());
    }

    @Test
    void handlesConcurrentRequests() {
        var futures = IntStream.range(0, 100)
                .mapToObj(index ->
                        client.sendAsync(
                                request("/hello").GET().build(),
                                HttpResponse.BodyHandlers.ofString()
                        )
                )
                .toList();

        CompletableFuture.allOf(
                futures.toArray(CompletableFuture[]::new)
        ).join();

        for (var future : futures) {
            var response = future.join();

            assertEquals(200, response.statusCode());
            assertEquals("Hello BreakNet", response.body());
        }
    }

    @Test
    void handlesUnavailableUpstream() throws Exception {
        upstream.stop(0);

        var response = client.send(
                request("/hello").GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(502, response.statusCode());
    }
}