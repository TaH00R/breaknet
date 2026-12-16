package io.github.tah00r.breaknet.playground;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;
import io.github.tah00r.breaknet.metrics.MetricsEngine;
import io.github.tah00r.breaknet.proxy.ReverseProxy;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.*;
import static java.util.concurrent.TimeUnit.*;

final class Experiment {
    record Result(String state, ExperimentConfig config, long elapsedMs,
                  ClientStats.Snapshot naive, ClientStats.Snapshot resilient,
                  CircuitBreaker.Snapshot breaker) {}

    private final ExperimentConfig config;
    private final ClientStats naive = new ClientStats();
    private final ClientStats resilient = new ClientStats();
    private final CircuitBreaker breaker;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Thread coordinator = Thread.ofVirtual().unstarted(this::run);
    private final String prefix = "/validate/" + java.util.UUID.randomUUID() + "/";
    private volatile String state = "RUNNING";
    private volatile long start = System.nanoTime();
    private volatile long elapsed;
    private volatile boolean cancelled;

    Experiment(ExperimentConfig config) {
        this.config = config;
        breaker = new CircuitBreaker(config.threshold(), config.cooldownMs(), this::now);
        coordinator.start();
    }

    private long now() {
        return NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    boolean running() {
        return coordinator.isAlive();
    }

    void stop() {
        cancelled = true;
        coordinator.interrupt();
        try {
            coordinator.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    Result result() {
        String current = state;
        long time = current.equals("RUNNING") ? now() : elapsed;
        return new Result(current, config, time, naive.snapshot(time), resilient.snapshot(time), breaker.snapshot());
    }

    private FaultConfig resolve(String path) {
        if (!path.startsWith(prefix)) throw new IllegalArgumentException();
        String[] parts = path.substring(prefix.length()).split("/");
        if (parts.length != 2) throw new IllegalArgumentException();
        return config.faults(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    private ReverseProxy proxy(SyntheticService service) throws IOException {
        var settings = new ProxyConfig(service.uri(), "127.0.0.1", 0,
                Duration.ofSeconds(2), Duration.ofSeconds(10), 128);
        var proxy = new ReverseProxy(settings, new FaultConfigStore(),
                new FaultEngine(config.seed(), CorruptionMode.INVALID_JSON),
                new MetricsEngine(100), this::resolve);
        proxy.start();
        return proxy;
    }

    private void run() {
        String terminal = "COMPLETED";
        try (var service = new SyntheticService(config);
             var proxyA = proxy(service);
             var proxyB = proxy(service);
             var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).version(HttpClient.Version.HTTP_1_1).build()) {
            var slots = new Semaphore(config.concurrency());
            start = System.nanoTime();
            try {
                for (int id = 0; id < config.count() && !cancelled; id++) {
                    long due = start + SECONDS.toNanos(config.seconds()) * id / config.count();
                    NANOSECONDS.sleep(due - System.nanoTime());
                    slots.acquire();
                    if (now() >= config.seconds() * 1000L || cancelled) break;
                    int operation = id;
                    var pair = new java.util.concurrent.atomic.AtomicInteger(2);
                    for (boolean resilientClient : new boolean[]{false, true}) {
                        int port = resilientClient ? proxyB.port() : proxyA.port();
                        workers.submit(() -> {
                            try {
                                execute(client, service, port, operation, resilientClient);
                            } finally {
                                if (pair.decrementAndGet() == 0) slots.release();
                            }
                        });
                    }
                }
                workers.shutdown();
                if (!workers.awaitTermination(config.deadlineMs() + 1000L, MILLISECONDS))
                    terminal = "FAILED";
            } finally {
                workers.shutdownNow();
                client.shutdownNow();
                workers.close();
            }
        } catch (InterruptedException | RejectedExecutionException stopped) {
            terminal = "CANCELLED";
        } catch (Exception failure) {
            terminal = "FAILED";
        } finally {
            workers.shutdownNow();
            elapsed = now();
            state = cancelled ? "CANCELLED" : terminal;
        }
    }

    private void execute(HttpClient client, SyntheticService service, int port, int id, boolean resilientClient) {
        ClientStats stats = resilientClient ? resilient : naive;
        stats.begin();
        long began = System.nanoTime();
        long deadline = began + MILLISECONDS.toNanos(config.deadlineMs());
        long ticket = resilientClient ? breaker.acquire() : 0;
        boolean success = false;

        int attempts = 0;
        try {
            if (ticket < 0) return;
            int retries = resilientClient ? config.retries() : 0;
            for (int i = 0; i <= retries && !cancelled; i++) {
                if (i > 0) {
                    long wait = RetryPolicy.delay(config.backoffMs(), config.maxBackoffMs(), i - 1,
                            config.random(id, i + 100));
                    NANOSECONDS.sleep(Math.min(deadline - System.nanoTime(), MILLISECONDS.toNanos(wait)));
                }
                var uri = URI.create("http://127.0.0.1:" + port + prefix + id + "/" + i);
                var request = HttpRequest.newBuilder(uri).GET().build();
                long attemptStart = System.nanoTime();
                long remaining = deadline - attemptStart;
                if (remaining <= 0 || cancelled) break;
                long attemptDeadline = attemptStart + Math.min(remaining, MILLISECONDS.toNanos(config.timeoutMs()));
                int status = 0;
                boolean invalid = false;
                String result = "IO";
                attempts++;
                stats.attempt(i);
                var future = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
                try {
                    var response = future.get(attemptDeadline - System.nanoTime(), NANOSECONDS);
                    status = response.statusCode();
                    invalid = status == 200 && !service.valid(response.body());
                    success = status == 200 && !invalid;
                    result = invalid ? "INVALID" : "HTTP";
                } catch (InterruptedException interrupted) {
                    result = "CANCELLED";
                    throw interrupted;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof HttpTimeoutException) result = "TIMEOUT";
                } catch (TimeoutException e) {
                    result = "TIMEOUT";
                } finally {
                    future.cancel(true);
                    stats.event(now(), id, i, status, result);
                }
                if (success || !RetryPolicy.retryable(status, invalid)) break;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            long end = System.nanoTime();
            boolean expired = deadline - end <= 0;
            success &= !expired;
            boolean aborted = cancelled || Thread.currentThread().isInterrupted();
            if (resilientClient && ticket >= 0 && !aborted) breaker.complete(ticket, success);
            var fallback = !success && resilientClient && config.fallback() && !aborted
                    ? new ClientStats.Fallback(id, "offline", now()) : null;
            stats.finish(now(), (end - began) / 1e6, success,
                    fallback, expired, ticket < 0, attempts, aborted);
        }
    }
}
