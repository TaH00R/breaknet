
package io.github.tah00r.breaknet.cli;

import io.github.tah00r.breaknet.config.ProxyConfig;
import io.github.tah00r.breaknet.fault.FaultConfig;
import io.github.tah00r.breaknet.fault.FaultConfigStore;
import io.github.tah00r.breaknet.fault.FaultEngine;
import io.github.tah00r.breaknet.fault.FaultPreset;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;
import io.github.tah00r.breaknet.proxy.ReverseProxy;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

@Command(
        name = "proxy",
        description = "Start a BreakNet reverse proxy",
        mixinStandardHelpOptions = true
)
public final class ProxyCommand implements Callable<Integer> {

    @Option(
            names = {"-t", "--target"},
            required = true,
            description = "Upstream HTTP server URL"
    )
    private URI target;

    @Option(
            names = {"-p", "--port"},
            defaultValue = "9090",
            description = "Local listening port"
    )
    private int port;

    @Option(
            names = "--host",
            defaultValue = "127.0.0.1",
            description = "Local listening address"
    )
    private String host;

    @Option(
            names = "--connect-timeout",
            defaultValue = "5",
            description = "Connection timeout in seconds"
    )
    private long connectTimeout;

    @Option(
            names = "--request-timeout",
            defaultValue = "30",
            description = "Upstream request timeout in seconds"
    )
    private long requestTimeout;

    @Option(
            names = "--max-concurrent",
            defaultValue = "1024",
            description = "Maximum active proxied requests"
    )
    private int maxConcurrentRequests;

    @Option(
            names = "--latency",
            description = "Artificial latency in milliseconds"
    )
    private Long latency;

    @Option(
            names = "--jitter",
            description = "Latency variation in milliseconds"
    )
    private Long jitter;

    @Option(
            names = "--seed",
            description = "Random seed for fault experiments"
    )
    private Long seed;

    @Option(
            names = "--preset",
            description = "Network preset: ${COMPLETION-CANDIDATES}"
    )
    private FaultPreset preset;

    @Option(
            names = "--failure-rate",
            description = "HTTP failure probability between 0 and 1"
    )
    private Double failureRate;

    @Option(
            names = "--failure-status",
            description = "Injected HTTP error status"
    )
    private Integer failureStatus;

    @Option(
            names = "--disconnect-rate",
            description = "Response drop probability between 0 and 1"
    )
    private Double disconnectRate;

    @Option(
            names = "--blackout",
            description = "Reject all requests with HTTP 503"
    )
    private boolean blackout;

    @Option(
            names = "--upload-limit",
            description = "Upload limit in KiB/s; 0 means unlimited"
    )
    private Long uploadLimit;

    @Option(
            names = "--download-limit",
            description = "Download limit in KiB/s; 0 means unlimited"
    )
    private Long downloadLimit;

    @Option(
            names = "--corruption-rate",
            description = "Response corruption probability between 0 and 1"
    )
    private Double corruptionRate;

    @Option(
            names = "--corruption-mode",
            defaultValue = "RANDOM",
            description = "Corruption mode: ${COMPLETION-CANDIDATES}"
    )
    private CorruptionMode corruptionMode;

    @Override
    public Integer call() throws Exception {

        ProxyConfig config = new ProxyConfig(
                target,
                host,
                port,
                Duration.ofSeconds(connectTimeout),
                Duration.ofSeconds(requestTimeout),
                maxConcurrentRequests
        );

        FaultConfig faults = buildFaultConfig();

        FaultConfigStore faultStore =
                new FaultConfigStore(faults);

        FaultEngine faultEngine =
                new FaultEngine(seed, corruptionMode);

        CountDownLatch shutdown = new CountDownLatch(1);

        try (ReverseProxy proxy = new ReverseProxy(
                config,
                faultStore,
                faultEngine
        )) {

            Thread hook = new Thread(() -> {
                try {
                    proxy.close();
                } finally {
                    shutdown.countDown();
                }
            }, "breaknet-shutdown");

            Runtime.getRuntime().addShutdownHook(hook);

            try {
                proxy.start();

                printStartup(config, faults, proxy.port());

                shutdown.await();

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
                    latency == null
                            ? faults.latencyMs()
                            : latency,
                    jitter == null
                            ? faults.jitterMs()
                            : jitter
            ).withEnabled(true);
        }

        if (failureRate != null || failureStatus != null) {
            faults = faults.withFailure(
                    failureRate == null
                            ? faults.failureRate()
                            : failureRate,
                    failureStatus == null
                            ? faults.failureStatus()
                            : failureStatus
            ).withEnabled(true);
        }

        if (disconnectRate != null) {
            faults = faults.withDisconnect(
                    disconnectRate
            ).withEnabled(true);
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
            faults = faults.withCorruption(
                    corruptionRate
            ).withEnabled(true);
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
        if (bytesPerSecond == 0) {
            return "Unlimited";
        }

        return String.format(
                "%.2f KiB/s",
                bytesPerSecond / 1024.0
        );
    }

    private void printStartup(
            ProxyConfig config,
            FaultConfig faults,
            int actualPort
    ) {
        System.out.println();
        System.out.println("BREAKNET v0.1.0");
        System.out.println("Bad networks. Better software.");
        System.out.println();

        System.out.println("========== PROXY ==========");

        System.out.printf(
                "Listening   : http://%s:%d%n",
                config.host(),
                actualPort
        );

        System.out.printf("Upstream    : %s%n", config.target());
        System.out.printf("Concurrency : %d%n", config.maxConcurrentRequests());
        System.out.printf("Connect TTL : %d s%n", config.connectTimeout().toSeconds());
        System.out.printf("Request TTL : %d s%n", config.requestTimeout().toSeconds());

        System.out.println();
        System.out.println("========== FAULTS ==========");

        System.out.printf(
                "Mode        : %s%n",
                faults.hasActiveFaults()
                        ? "FAULT INJECTION"
                        : "PASSTHROUGH"
        );

        System.out.printf(
                "Preset      : %s%n",
                preset == null ? "CUSTOM" : preset.name()
        );

        System.out.printf("Latency     : %d ms%n", faults.latencyMs());
        System.out.printf("Jitter      : +/- %d ms%n", faults.jitterMs());
        System.out.printf("Failure     : %.1f%%%n", faults.failureRate() * 100);
        System.out.printf("HTTP status : %d%n", faults.failureStatus());
        System.out.printf("Disconnect  : %.1f%%%n", faults.disconnectRate() * 100);
        System.out.printf("Blackout    : %s%n", faults.blackout() ? "ON" : "OFF");

        System.out.printf(
                "Upload      : %s%n",
                formatBandwidth(faults.uploadBytesPerSecond())
        );

        System.out.printf(
                "Download    : %s%n",
                formatBandwidth(faults.downloadBytesPerSecond())
        );

        System.out.printf(
                "Corruption  : %.1f%%%n",
                faults.corruptionRate() * 100
        );

        System.out.printf(
                "Corrupt mode: %s%n",
                corruptionMode
        );

        System.out.printf(
                "Seed        : %s%n",
                seed == null ? "Random" : seed.toString()
        );

        System.out.println();
        System.out.println("Press Ctrl+C to stop.");
        System.out.println();
    }
}
