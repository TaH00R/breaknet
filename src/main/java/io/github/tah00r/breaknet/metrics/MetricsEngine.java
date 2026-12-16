
package io.github.tah00r.breaknet.metrics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public final class MetricsEngine {

    private final long started = System.nanoTime();

    private final AtomicLong sequence = new AtomicLong();

    private final LongAdder total = new LongAdder();
    private final LongAdder completed = new LongAdder();
    private final LongAdder active = new LongAdder();
    private long httpErrors;
    private final LongAdder faulted = new LongAdder();
    private final LongAdder uploaded = new LongAdder();
    private final LongAdder downloaded = new LongAdder();

    private final Map<FaultType, LongAdder> faultCounts =
            new EnumMap<>(FaultType.class);

    private final Map<RequestOutcome, LongAdder> outcomeCounts =
            new EnumMap<>(RequestOutcome.class);

    private final RateWindow rateWindow = new RateWindow();

    private final int historyCapacity;
    private final ArrayDeque<RequestEvent> history;

    public MetricsEngine() {
        this(4096);
    }

    public MetricsEngine(int historyCapacity) {
        if (historyCapacity <= 0) {
            throw new IllegalArgumentException(
                    "History capacity must be positive"
            );
        }

        this.historyCapacity = historyCapacity;
        this.history = new ArrayDeque<>(historyCapacity);

        for (FaultType type : FaultType.values()) {
            faultCounts.put(type, new LongAdder());
        }

        for (RequestOutcome outcome : RequestOutcome.values()) {
            outcomeCounts.put(outcome, new LongAdder());
        }
    }

    public synchronized RequestTrace begin(String method, String path) {
        long id = sequence.incrementAndGet();

        total.increment();
        active.increment();

        String safePath = path == null ? "/" : path;

        if (safePath.length() > 512) {
            safePath = safePath.substring(0, 512);
        }

        return new RequestTrace(
                this,
                id,
                method,
                safePath
        );
    }

    void recordUpload(long bytes) {
        uploaded.add(bytes);
        rateWindow.record(0, bytes, 0);
    }

    void recordDownload(long bytes) {
        downloaded.add(bytes);
        rateWindow.record(0, 0, bytes);
    }

    synchronized void complete(RequestEvent event) {
        if (event.status() >= 400) httpErrors++;
        completed.increment();
        active.decrement();

        if (event.faulted()) {
            faulted.increment();
        }

        for (FaultType fault : event.faults()) {
            faultCounts.get(fault).increment();
        }

        outcomeCounts.get(event.outcome()).increment();

        rateWindow.record(1, 0, 0);

        synchronized (history) {
            if (history.size() == historyCapacity) {
                history.removeFirst();
            }

            history.addLast(event);
        }
    }

    public List<RequestEvent> recentEvents(int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException(
                    "Event limit cannot be negative"
            );
        }

        synchronized (history) {
            int size = Math.min(limit, history.size());

            var result = new ArrayList<RequestEvent>(size);
            var iterator = history.descendingIterator();

            while (iterator.hasNext()
                    && result.size() < size) {
                result.add(iterator.next());
            }

            return List.copyOf(result);
        }
    }

    public synchronized MetricsSnapshot snapshot() {
        long[] samples;

        synchronized (history) {
            samples = history.stream()
                    .mapToLong(RequestEvent::durationNanos)
                    .toArray();
        }

        Arrays.sort(samples);

        double average = Arrays.stream(samples)
                .average()
                .orElse(0) / 1_000_000.0;

        var faults = new EnumMap<FaultType, Long>(
                FaultType.class
        );

        faultCounts.forEach(
                (type, count) -> faults.put(type, count.sum())
        );

        var outcomes = new EnumMap<RequestOutcome, Long>(
                RequestOutcome.class
        );

        outcomeCounts.forEach(
                (type, count) -> outcomes.put(type, count.sum())
        );

        var rates = rateWindow.snapshot();

        return new MetricsSnapshot(
                (System.nanoTime() - started) / 1e9,
                total.sum(),
                completed.sum(),
                active.sum(),
                faulted.sum(),
                httpErrors,
                uploaded.sum(),
                downloaded.sum(),
                rates.requestsPerSecond(),
                rates.uploadBytesPerSecond(),
                rates.downloadBytesPerSecond(),
                average,
                percentile(samples, 0.50),
                percentile(samples, 0.95),
                percentile(samples, 0.99),
                samples.length,
                faults,
                outcomes
        );
    }

    private double percentile(
            long[] sorted,
            double quantile
    ) {
        if (sorted.length == 0) {
            return 0;
        }

        int index = Math.max(
                0,
                (int) Math.ceil(
                        quantile * sorted.length
                ) - 1
        );

        return sorted[index] / 1_000_000.0;
    }
}
