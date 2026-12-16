package io.github.tah00r.breaknet.metrics;

public enum RequestOutcome {
    FORWARDED,
    INJECTED_ERROR,
    BLACKOUT,
    DROPPED,
    REJECTED,
    TIMEOUT,
    INTERRUPTED,
    UPSTREAM_ERROR,
    INVALID_REQUEST,
    PROXY_ERROR
}