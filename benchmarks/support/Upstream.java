import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.GZIPOutputStream;

public class Upstream {
    static final byte[] DATA = new byte[32 << 20];
    static final byte[] JSON = "{\"status\":\"ok\",\"version\":1}".getBytes();
    static final LongAdder calls = new LongAdder();
    static byte[] compressed;
    static volatile CountDownLatch streaming;

    static {
        for (int i = 0; i < DATA.length; i++) DATA[i] = (byte) (i % 251);
    }

    static String sha(byte[] bytes, int size) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(bytes, 0, size);
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static void handle(HttpExchange x) throws IOException {
        try (x) {
            String[] parts = x.getRequestURI().getPath().split("/");
            String route = parts.length > 1 ? parts[1] : "";
            int size = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            if (size < 0 || size > DATA.length) throw new IllegalArgumentException();
            if (!route.equals("count")) calls.increment();
            byte[] body;
            switch (route) {
                case "count" -> body = Long.toString(calls.sum()).getBytes();
                case "peer" -> body = Integer.toString(x.getRemoteAddress().getPort()).getBytes();
                case "gate" -> {
                    var gate = new CountDownLatch(1);
                    streaming = gate;
                    x.sendResponseHeaders(200, 1048576);
                    x.getResponseBody().write(DATA,0,65536);
                    x.getResponseBody().flush();
                    if (!gate.await(5,TimeUnit.SECONDS)) return;
                    x.getResponseBody().write(DATA,65536,1048576-65536);
                    return;
                }
                case "release" -> {
                    if (streaming != null) streaming.countDown();
                    x.sendResponseHeaders(204,-1);
                    return;
                }
                case "empty" -> {
                    x.sendResponseHeaders(204,-1);
                    return;
                }
                case "gzip" -> {
                    x.getResponseHeaders().set("Content-Encoding","gzip");
                    body = compressed;
                }
                case "delay", "json" -> {
                    if (route.equals("delay")) Thread.sleep(Math.min(5000,size));
                    x.getResponseHeaders().set("Content-Type","application/json");
                    body = JSON;
                }
                case "echo", "digest" -> {
                    byte[] received = x.getRequestBody().readNBytes(DATA.length + 1);
                    if (received.length > DATA.length) throw new IllegalArgumentException();
                    body = route.equals("echo") ? received : sha(received,received.length).getBytes();
                }
                case "bytes", "stream" -> body = DATA;
                default -> throw new IllegalArgumentException();
            }
            int length = body == DATA ? size : body.length;
            x.sendResponseHeaders(200, route.equals("stream") ? 0 : length);
            for (int i = 0; i < length; i += 65536)
                x.getResponseBody().write(body, i, Math.min(65536, length-i));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IllegalArgumentException ignored) {
        }
    }

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(JSON);
        }
        compressed = bytes.toByteArray();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])),1024);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/",Upstream::handle);
        server.start();
        System.out.println(server.getAddress().getPort());
    }
}
