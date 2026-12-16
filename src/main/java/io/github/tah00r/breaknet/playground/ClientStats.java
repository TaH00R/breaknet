package io.github.tah00r.breaknet.playground;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

final class ClientStats {
    record Fallback(int operation, String response, long time) {}
    record Event(long time, int operation, int attempt, int status, String result) {}
    record Sample(long time, double success, double attempts, int recovered, int failed) {}
    record Snapshot(int operations, int running, int completed, int successes, int failures,
                    int fallbacks, int retries, int requests, double successRate,
                    double p50, double p95, double p99, double averageAttempts,
                    double throughput, int deadlines, int corruptions, int rejections,
                    int recovered, int cancelled, List<Integer> distribution,
                    List<Event> events, List<Sample> history, Fallback lastFallback) {}

    private final List<Double> times = new ArrayList<>();
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private final ArrayDeque<Sample> history = new ArrayDeque<>();
    private Fallback lastFallback;
    private int operations, requests, retries, successes, deadlines, fallbacks,
            rejections, corruptions, recovered, cancelled;
    private long lastSample = -1;

    synchronized void begin() {
        operations++;
    }

    synchronized void attempt(int attempt) {
        requests++;
        if (attempt > 0) retries++;
    }

    synchronized void event(long time, int id, int attempt, int status, String result) {
        if (result.equals("INVALID")) corruptions++;
        if (events.size() == 100) events.removeLast();
        events.addFirst(new Event(time, id, attempt + 1, status, result));
    }

    synchronized void finish(long time, double elapsed, boolean success, Fallback fallback,
                             boolean deadline, boolean rejected, int attempts, boolean aborted) {
        if (aborted) {
            cancelled++;
            return;
        }
        times.add(elapsed);
        if (success) successes++;
        if (success && attempts > 1) recovered++;
        if (fallback != null) {
            fallbacks++;
            lastFallback = fallback;
        }
        if (deadline) deadlines++;
        if (rejected) rejections++;
        long bucket = time / 250;
        if (bucket == lastSample) history.removeLast();
        if (history.size() == 500) history.removeFirst();
        lastSample = bucket;
        history.addLast(new Sample(time, successes * 100.0 / times.size(),
                (double) requests / operations, recovered, times.size() - successes - fallbacks));
    }

    private double percentile(List<Double> sorted, double fraction) {
        return sorted.isEmpty() ? 0 : sorted.get((int) Math.ceil(sorted.size() * fraction) - 1);
    }

    synchronized Snapshot snapshot(long elapsed) {
        var sorted = times.stream().sorted().toList();
        int n = sorted.size();
        int[] bins = new int[6];
        for (double ms : sorted)
            bins[ms < 10 ? 0 : ms < 50 ? 1 : ms < 100 ? 2 : ms < 250 ? 3 : ms < 500 ? 4 : 5]++;
        return new Snapshot(operations, operations - n - cancelled, n, successes,
                n - successes - fallbacks, fallbacks, retries, requests,
                successes * 100.0 / Math.max(1, n), percentile(sorted, .5),
                percentile(sorted, .95), percentile(sorted, .99),
                (double) requests / Math.max(1, operations), n * 1000.0 / Math.max(1, elapsed),
                deadlines, corruptions, rejections, recovered, cancelled,
                java.util.Arrays.stream(bins).boxed().toList(), List.copyOf(events), List.copyOf(history), lastFallback);
    }
}
