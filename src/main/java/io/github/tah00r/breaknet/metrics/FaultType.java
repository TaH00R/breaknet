package io.github.tah00r.breaknet.metrics;

public enum FaultType {
    LATENCY,
    HTTP_ERROR,
    BLACKOUT,
    RESPONSE_DROP,
    UPLOAD_THROTTLE,
    DOWNLOAD_THROTTLE,
    CORRUPTION
}