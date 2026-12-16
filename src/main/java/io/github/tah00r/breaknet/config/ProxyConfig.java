package io.github.tah00r.breaknet.config;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

public record ProxyConfig(
        URI target,
        String host,
        int port,
        Duration connectTimeout,
        Duration requestTimeout,
        int maxConcurrentRequests
) {

    public ProxyConfig(
            URI target,
            String host,
            int port,
            Duration connectTimeout,
            Duration requestTimeout
    ) {
        this(
                target,
                host,
                port,
                connectTimeout,
                requestTimeout,
                1024
        );
    }

    public ProxyConfig {
        Objects.requireNonNull(target);
        Objects.requireNonNull(host);
        Objects.requireNonNull(connectTimeout);
        Objects.requireNonNull(requestTimeout);

        String scheme = target.getScheme();

        if (!"http".equalsIgnoreCase(scheme)
                && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException(
                    "Target must use HTTP or HTTPS"
            );
        }

        if (target.getHost() == null) {
            throw new IllegalArgumentException(
                    "Target must contain a valid hostname"
            );
        }

        if (target.getRawUserInfo() != null
                || target.getRawQuery() != null
                || target.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "Target cannot contain credentials, query or fragment"
            );
        }

        if (host.isBlank()) {
            throw new IllegalArgumentException(
                    "Host cannot be empty"
            );
        }

        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException(
                    "Port must be between 0 and 65535"
            );
        }

        if (connectTimeout.isNegative()
                || connectTimeout.isZero()) {
            throw new IllegalArgumentException(
                    "Connect timeout must be positive"
            );
        }

        if (requestTimeout.isNegative()
                || requestTimeout.isZero()) {
            throw new IllegalArgumentException(
                    "Request timeout must be positive"
            );
        }

        if (maxConcurrentRequests < 1) {
            throw new IllegalArgumentException(
                    "Maximum concurrent requests must be positive"
            );
        }
    }
}