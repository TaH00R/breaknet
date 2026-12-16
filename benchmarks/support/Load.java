import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.IntStream;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

public class Load {
    record Plan(int port, String path, int clients, double seconds, int count, int rate, boolean post) {}
    static final int LIMIT = 1_000_000;
    static final ObjectMapper mapper = new ObjectMapper();

    static Map<String,Object> measure(HttpClient client, Plan p) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + p.port + p.path))
                .timeout(Duration.ofSeconds(15));
        if (p.post) request.POST(HttpRequest.BodyPublishers.noBody());
        var req = request.build();
        int limit = p.count > 0 ? p.count : LIMIT;
        long[] latencies = new long[limit];
        int[] codes = new int[limit];
        AtomicInteger issued = new AtomicInteger();
        LongAdder bytes = new LongAdder();
        long start = System.nanoTime();
        long end = start + (long)(p.seconds * 1e9);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int worker = 0; worker < p.clients; worker++) pool.execute(() -> {
                while (true) {
                    int index = issued.getAndIncrement();
                    if (index >= limit) return;
                    long due = p.rate == 0 ? System.nanoTime() : start + index * 1_000_000_000L / p.rate;
                    if (p.count == 0 && due >= end) return;
                    try {
                        if (p.rate > 0) NANOSECONDS.sleep(due - System.nanoTime());
                        var response = client.send(req,HttpResponse.BodyHandlers.ofByteArray());
                        bytes.add(response.body().length);
                        codes[index] = response.statusCode();
                    } catch (Exception e) {
                        codes[index] = -1;
                    }
                    latencies[index] = System.nanoTime() - due;
                }
            });
        }
        double seconds = (System.nanoTime()-start)/1e9;
        var statuses = new TreeMap<Integer,Integer>();
        int n = 0, success = 0;
        for (int i = 0; i < Math.min(limit,issued.get()); i++) {
            if (codes[i] == 0) continue;
            if (codes[i] >= 200 && codes[i] < 300) success++;
            statuses.merge(codes[i],1,Integer::sum);
            latencies[n++] = latencies[i];
        }
        if (n == 0 || n == LIMIT && p.count == 0) throw new IllegalStateException("Empty or capped load sample");
        Arrays.sort(latencies,0,n);
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("n",n);
        out.put("ok",success);
        out.put("errors",n-success);
        out.put("status",statuses);
        out.put("seconds",seconds);
        out.put("rps",n/seconds);
        out.put("goodput",success/seconds);
        out.put("bytesPerSecond",bytes.sum()/seconds);
        out.put("mean",Arrays.stream(latencies,0,n).average().orElseThrow()/1e6);
        for (int q : new int[]{500,900,950,990,999,1000}) {
            if (q == 999 && n < 1000) continue;
            String key = q == 1000 ? "max" : q == 999 ? "p999" : "p" + q/10;
            out.put(key,latencies[(int)Math.ceil(n*q/1000.0)-1]/1e6);
        }
        if (p.count > 0 && p.clients == 1 && n <= 1000)
            out.put("order",IntStream.range(0,n).mapToObj(i -> codes[i]).toList());
        return out;
    }

    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in));
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(4)).build()) {
            for (String line; (line = input.readLine()) != null;)
                System.out.println(mapper.writeValueAsString(measure(client,mapper.readValue(line,Plan.class))));
        }
    }
}
