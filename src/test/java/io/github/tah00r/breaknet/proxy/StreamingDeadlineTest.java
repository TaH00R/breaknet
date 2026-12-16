package io.github.tah00r.breaknet.proxy;

import com.sun.net.httpserver.HttpServer;
import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.metrics.RequestOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class StreamingDeadlineTest {
    @Test
    @Timeout(8)
    void stalledResponseReleasesAdmissionPermit() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var release = new CountDownLatch(1);
        var sent = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200,100);
                exchange.getResponseBody().write(1);
                exchange.getResponseBody().flush();
                sent.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var config = new ProxyConfig(URI.create("http://127.0.0.1:"+server.getAddress().getPort()),
                "127.0.0.1",0,Duration.ofSeconds(1),Duration.ofMillis(600),1);
        try (var proxy = new ReverseProxy(config); var client = HttpClient.newHttpClient()) {
            proxy.start();
            var response = client.sendAsync(HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:"+proxy.port())).build(), HttpResponse.BodyHandlers.ofByteArray());
            try {
                assertTrue(sent.await(2, TimeUnit.SECONDS));
                long end = System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                while (proxy.metrics().recentEvents(1).isEmpty() && System.nanoTime()<end) Thread.sleep(10);
                assertEquals(0,proxy.metrics().snapshot().activeRequests());
                assertEquals(RequestOutcome.TIMEOUT,proxy.metrics().recentEvents(1).getFirst().outcome());
            } finally {
                response.cancel(true);
                release.countDown();
            }
        } finally {
            server.stop(0);
        }
    }
}
