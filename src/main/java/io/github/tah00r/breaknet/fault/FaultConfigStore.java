package io.github.tah00r.breaknet.fault;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

public final class FaultConfigStore {

    private final AtomicReference<FaultConfig> current;

    public FaultConfigStore() {
        this(FaultConfig.defaults());
    }

    public FaultConfigStore(FaultConfig initial) {
        this.current = new AtomicReference<>(
                Objects.requireNonNull(initial)
        );
    }

    public FaultConfig snapshot() {
        return current.get();
    }

    public FaultConfig replace(FaultConfig config) {
        return current.getAndSet(
                Objects.requireNonNull(config)
        );
    }

    public FaultConfig update(
            UnaryOperator<FaultConfig> operation
    ) {
        Objects.requireNonNull(operation);

        return current.updateAndGet(config ->
                Objects.requireNonNull(
                        operation.apply(config)
                )
        );
    }

    public FaultConfig enable() {
        return update(config ->
                config.withEnabled(true)
        );
    }

    public FaultConfig disable() {
        return update(config ->
                config.withEnabled(false)
        );
    }

    public FaultConfig reset() {
        FaultConfig defaults = FaultConfig.defaults();
        current.set(defaults);
        return defaults;
    }
}