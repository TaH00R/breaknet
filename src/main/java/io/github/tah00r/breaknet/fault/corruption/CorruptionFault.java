package io.github.tah00r.breaknet.fault.corruption;

import io.github.tah00r.breaknet.fault.FaultConfig;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.random.RandomGenerator;

public final class CorruptionFault {

    private static final CorruptionMode[] RANDOM_MODES = {
            CorruptionMode.BIT_FLIP,
            CorruptionMode.TRUNCATE,
            CorruptionMode.INVALID_JSON,
            CorruptionMode.EMPTY
    };

    private CorruptionFault() {
    }

    public static boolean shouldCorrupt(
            FaultConfig config,
            RandomGenerator random
    ) {
        if (!config.enabled()
                || config.corruptionRate() == 0) {
            return false;
        }

        return config.corruptionRate() == 1
                || random.nextDouble() < config.corruptionRate();
    }

    public static CorruptedBody apply(
            InputStream input,
            long contentLength,
            CorruptionMode mode,
            RandomGenerator random
    ) {
        Objects.requireNonNull(input);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(random);

        if (mode == CorruptionMode.RANDOM) {
            mode = RANDOM_MODES[
                    random.nextInt(RANDOM_MODES.length)
            ];
        }

        return switch (mode) {
            case BIT_FLIP -> new CorruptedBody(
                    new BitFlipInputStream(
                            input,
                            random.nextInt(8)
                    ),
                    contentLength,
                    mode
            );

            case TRUNCATE -> truncate(
                    input,
                    contentLength
            );

            case INVALID_JSON -> invalidJson();

            case EMPTY -> new CorruptedBody(
                    InputStream.nullInputStream(),
                    0,
                    mode
            );

            case RANDOM -> throw new IllegalStateException(
                    "Random mode was not resolved"
            );
        };
    }

    private static CorruptedBody truncate(
            InputStream input,
            long contentLength
    ) {
        long limit = contentLength > 0
                ? contentLength / 2
                : 0;

        return new CorruptedBody(
                new TruncatedInputStream(input, limit),
                limit,
                CorruptionMode.TRUNCATE
        );
    }

    private static CorruptedBody invalidJson() {
        byte[] data = "{\"broken\":"
                .getBytes(StandardCharsets.UTF_8);

        return new CorruptedBody(
                new ByteArrayInputStream(data),
                data.length,
                CorruptionMode.INVALID_JSON
        );
    }
}