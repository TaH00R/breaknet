package io.github.tah00r.breaknet.fault;

import io.github.tah00r.breaknet.fault.corruption.CorruptedBody;
import io.github.tah00r.breaknet.fault.corruption.CorruptionFault;
import io.github.tah00r.breaknet.fault.corruption.CorruptionMode;
import io.github.tah00r.breaknet.fault.failure.FailureFault;
import io.github.tah00r.breaknet.fault.latency.LatencyFault;

import java.io.InputStream;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

public final class FaultEngine {

    private final Long seed;
    private final CorruptionMode corruptionMode;
    private final AtomicLong sequence = new AtomicLong();

    public FaultEngine() {
        this(null, CorruptionMode.RANDOM);
    }

    public FaultEngine(long seed) {
        this(seed, CorruptionMode.RANDOM);
    }

    public FaultEngine(Long seed, CorruptionMode corruptionMode) {
        this.seed = seed;
        this.corruptionMode = Objects.requireNonNull(corruptionMode);
    }

    public RandomGenerator randomForRequest() {
        if (seed == null) {
            return ThreadLocalRandom.current();
        }

        return new SplittableRandom(
                seed + sequence.getAndIncrement()
        );
    }

    public long beforeRequest(
            FaultConfig config,
            RandomGenerator random
    ) throws InterruptedException {

        Objects.requireNonNull(config);
        Objects.requireNonNull(random);

        return LatencyFault.apply(config, random);
    }

    public boolean isBlackout(FaultConfig config) {
        return FailureFault.isBlackout(config);
    }

    public boolean shouldFail(
            FaultConfig config,
            RandomGenerator random
    ) {
        return FailureFault.shouldFail(config, random);
    }

    public boolean shouldDisconnect(
            FaultConfig config,
            RandomGenerator random
    ) {
        return FailureFault.shouldDisconnect(config, random);
    }

    public boolean shouldCorrupt(
            FaultConfig config,
            RandomGenerator random
    ) {
        return CorruptionFault.shouldCorrupt(config, random);
    }

    public CorruptedBody corrupt(
            InputStream input,
            long contentLength,
            RandomGenerator random
    ) {
        return CorruptionFault.apply(
                input,
                contentLength,
                corruptionMode,
                random
        );
    }
}