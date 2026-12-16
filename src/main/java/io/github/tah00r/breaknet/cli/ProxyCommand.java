
package io.github.tah00r.breaknet.cli;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;
import io.github.tah00r.breaknet.fault.FaultPreset;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;
import io.github.tah00r.breaknet.metrics.MetricsReporter;
import io.github.tah00r.breaknet.proxy.ReverseProxy;
import io.github.tah00r.breaknet.scenario.Scenario;
import io.github.tah00r.breaknet.scenario.ScenarioLoader;
import io.github.tah00r.breaknet.scenario.ScenarioRunner;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

@Command(
        name = "proxy",
        description = "Start a BreakNet reverse proxy",
        mixinStandardHelpOptions = true
)
public final class ProxyCommand implements Callable<Integer> {

    @Option(names = {"-t", "--target"}, required = true,
            description = "Upstream HTTP server URL")
    private URI target;

    @Option(names = {"-p", "--port"}, defaultValue = "9090",
            description = "Local listening port")
    private int port;

    @Option(names = "--host", defaultValue = "127.0.0.1",
            description = "Local listening address")
    private String host;

    @Option(names = "--connect-timeout", defaultValue = "5",
            description = "Connection timeout in seconds")
    private long connectTimeout;

    @Option(names = "--request-timeout", defaultValue = "30",
            description = "Upstream request timeout in seconds")
    private long requestTimeout;

    @Option(names = "--max-concurrent", defaultValue = "1024",
            description = "Maximum active proxied requests")
    private int maxConcurrentRequests;

    @Option(names = "--latency",
            description = "Artificial latency in milliseconds")
    private Long latency;

    @Option(names = "--jitter",
            description = "Latency variation in milliseconds")
    private Long jitter;

    @Option(names = "--seed",
            description = "Random seed for fault experiments")
    private Long seed;

    @Option(names = "--preset",
            description = "Network preset: ${COMPLETION-CANDIDATES}")
    private FaultPreset preset;

    @Option(names = "--failure-rate",
            description = "HTTP failure probability between 0 and 1")
    private Double failureRate;

    @Option(names = "--failure-status",
            description = "Injected HTTP error status")
    private Integer failureStatus;

    @Option(names = "--disconnect-rate",
            description = "Response drop probability between 0 and 1")
    private Double disconnectRate;

    @Option(names = "--blackout",
            description = "Reject all requests with HTTP 503")
    private boolean blackout;

    @Option(names = "--upload-limit",
            description = "Upload limit in KiB/s; 0 means unlimited")
    private Long uploadLimit;

    @Option(names = "--download-limit",
            description = "Download limit in KiB/s; 0 means unlimited")
    private Long downloadLimit;

    @Option(names = "--corruption-rate",
            description = "Response corruption probability between 0 and 1")
    private Double corruptionRate;

    @Option(names = "--corruption-mode", defaultValue = "RANDOM",
            description = "Corruption mode: ${COMPLETION-CANDIDATES}")
    private CorruptionMode corruptionMode;

    @Option(names = "--metrics-interval", defaultValue = "0",
            description = "Console metrics interval in seconds; 0 disables reporting")
    private long metricsInterval;

    @Option(names = "--scenario",
            description = "Path to a YAML scenario file")
    private Path scenarioPath;

    @Override
    public Integer call() throws Exception {
        if (metricsInterval < 0) {
            throw new IllegalArgumentException(
                    "Metrics interval cannot be negative"
            );
        }

        ProxyConfig config = new ProxyConfig(
                target,
                host,
                port,
                Duration.ofSeconds(connectTimeout),
                Duration.ofSeconds(requestTimeout),
                maxConcurrentRequests
        );

        FaultConfig faults = buildFaultConfig();

        Scenario scenario = scenarioPath == null
                ? null
                : new ScenarioLoader().load(scenarioPath);

        FaultConfigStore faultStore =
                new FaultConfigStore(faults);

        FaultEngine faultEngine =
                new FaultEngine(seed, corruptionMode);

        CountDownLatch shutdown = new CountDownLatch(1);

        try (
                ReverseProxy proxy = new ReverseProxy(
                        config, faultStore, faultEngine
                );

                ScenarioRunner runner =
                        new ScenarioRunner(faultStore)
        ) {
            Thread hook = new Thread(() -> {
                try {
                    runner.close();
                    proxy.close();
                } finally {
                    shutdown.countDown();
                }
            }, "breaknet-shutdown");

            Runtime.getRuntime().addShutdownHook(hook);

            try {
                if (scenario != null) {
                    runner.start(scenario);
                }

                proxy.start();

                printStartup(
                        config,
                        faultStore.snapshot(),
                        proxy.port(),
                        scenario
                );

                try (MetricsReporter reporter =
                             new MetricsReporter(
                                     proxy.metrics(),
                                     metricsInterval
                             )) {
                    shutdown.await();
                }

                return 0;

            } finally {
                try {
                    Runtime.getRuntime()
                            .removeShutdownHook(hook);
                } catch (IllegalStateException ignored) {
                }
            }
        }
    }

    private FaultConfig buildFaultConfig() {
        FaultConfig faults = preset == null
                ? FaultConfig.defaults()
                : preset.config();

        if (latency != null || jitter != null) {
            faults = faults.withLatency(
                    latency == null ? faults.latencyMs() : latency,
                    jitter == null ? faults.jitterMs() : jitter
            ).withEnabled(true);
        }

        if (failureRate != null || failureStatus != null) {
            faults = faults.withFailure(
                    failureRate == null
                            ? faults.failureRate() : failureRate,
                    failureStatus == null
                            ? faults.failureStatus() : failureStatus
            ).withEnabled(true);
        }

        if (disconnectRate != null) {
            faults = faults.withDisconnect(disconnectRate)
                    .withEnabled(true);
        }

        if (blackout) {
            faults = faults.withBlackout(true)
                    .withEnabled(true);
        }

        if (uploadLimit != null || downloadLimit != null) {
            faults = faults.withBandwidth(
                    uploadLimit == null
                            ? faults.uploadBytesPerSecond()
                            : toBytesPerSecond(uploadLimit),
                    downloadLimit == null
                            ? faults.downloadBytesPerSecond()
                            : toBytesPerSecond(downloadLimit)
            ).withEnabled(true);
        }

        if (corruptionRate != null) {
            faults = faults.withCorruption(corruptionRate)
                    .withEnabled(true);
        }

        return faults;
    }

    private long toBytesPerSecond(long kibibytes) {
        if (kibibytes < 0) {
            throw new IllegalArgumentException(
                    "Bandwidth limit cannot be negative"
            );
        }

        try {
            return Math.multiplyExact(kibibytes, 1024L);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "Bandwidth limit is too large",
                    exception
            );
        }
    }

    private String formatBandwidth(long bytesPerSecond) {
        return bytesPerSecond == 0
                ? "Unlimited"
                : String.format(
                        "%.2f KiB/s",
                        bytesPerSecond / 1024.0
                );
    }

    private void printStartup(
            ProxyConfig config,
            FaultConfig faults,
            int actualPort,
            Scenario scenario
    ) {
        System.out.println();
        System.out.println("BREAKNET v0.1.0");
        System.out.println("Bad networks. Better software.");
        System.out.println();

        System.out.println("========== PROXY ==========");

        System.out.printf("Listening   : http://%s:%d%n",
                config.host(), actualPort);
        System.out.printf("Upstream    : %s%n", config.target());
        System.out.printf("Concurrency : %d%n",
                config.maxConcurrentRequests());
        System.out.printf("Connect TTL : %d s%n",
                config.connectTimeout().toSeconds());
        System.out.printf("Request TTL : %d s%n",
                config.requestTimeout().toSeconds());

        System.out.println();
        System.out.println("========== FAULTS ==========");

        System.out.printf("Mode        : %s%n",
                scenario != null
                        ? "SCENARIO"
                        : faults.hasActiveFaults()
                                ? "FAULT INJECTION"
                                : "PASSTHROUGH");

        System.out.printf("Preset      : %s%n",
                scenario != null
                        ? "SCENARIO CONTROLLED"
                        : preset == null ? "CUSTOM" : preset.name());

        System.out.printf("Latency     : %d ms%n", faults.latencyMs());
        System.out.printf("Jitter      : +/- %d ms%n", faults.jitterMs());
        System.out.printf("Failure     : %.1f%%%n", faults.failureRate() * 100);
        System.out.printf("HTTP status : %d%n", faults.failureStatus());
        System.out.printf("Disconnect  : %.1f%%%n", faults.disconnectRate() * 100);
        System.out.printf("Blackout    : %s%n",
                faults.blackout() ? "ON" : "OFF");

        System.out.printf("Upload      : %s%n",
                formatBandwidth(faults.uploadBytesPerSecond()));
        System.out.printf("Download    : %s%n",
                formatBandwidth(faults.downloadBytesPerSecond()));
        System.out.printf("Corruption  : %.1f%%%n",
                faults.corruptionRate() * 100);
        System.out.printf("Corrupt mode: %s%n", corruptionMode);
        System.out.printf("Seed        : %s%n",
                seed == null ? "Random" : seed.toString());

        if (scenario != null) {
            System.out.println();
            System.out.println("========== SCENARIO ==========");

            System.out.printf("Name        : %s%n", scenario.name());
            System.out.printf("Steps       : %d%n", scenario.steps().size());
            System.out.printf("Duration    : %d ms%n",
                    scenario.totalDuration().toMillis());
            System.out.printf("Repeat      : %s%n",
                    scenario.repeat() ? "ON" : "OFF");

            for (int i = 0; i < scenario.steps().size(); i++) {
                var step = scenario.steps().get(i);

                System.out.printf(
                        "  %02d. %-24s %d ms%n",
                        i + 1,
                        step.name(),
                        step.duration().toMillis()
                );
            }
        }

        System.out.println();
        System.out.println("========== METRICS ==========");

        System.out.println("Collection  : ON");
        System.out.println("History     : 4096 events");
        System.out.println("Rate window : 10 s");

        System.out.printf("Reporting   : %s%n",
                metricsInterval == 0
                        ? "OFF"
                        : "Every " + metricsInterval + " s");

        System.out.println();
        System.out.println("Press Ctrl+C to stop.");
        System.out.println();
    }
}
