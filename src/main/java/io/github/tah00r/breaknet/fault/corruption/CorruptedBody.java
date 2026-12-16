package io.github.tah00r.breaknet.fault.corruption;

import java.io.InputStream;
import java.util.Objects;

public record CorruptedBody(
        InputStream stream,
        long contentLength,
        CorruptionMode mode
) {

    public CorruptedBody {
        Objects.requireNonNull(stream);
        Objects.requireNonNull(mode);

        if (contentLength < -1) {
            throw new IllegalArgumentException(
                    "Invalid content length"
            );
        }
    }
}