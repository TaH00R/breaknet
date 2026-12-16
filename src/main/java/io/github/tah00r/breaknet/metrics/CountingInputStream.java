package io.github.tah00r.breaknet.metrics;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.function.LongConsumer;

public final class CountingInputStream extends InputStream {

    private final InputStream source;
    private final LongConsumer counter;

    public CountingInputStream(
            InputStream source,
            LongConsumer counter
    ) {
        this.source = Objects.requireNonNull(source);
        this.counter = Objects.requireNonNull(counter);
    }

    @Override
    public int read() throws IOException {
        int value = source.read();

        if (value != -1) {
            counter.accept(1);
        }

        return value;
    }

    @Override
    public int read(
            byte[] buffer,
            int offset,
            int length
    ) throws IOException {

        int count = source.read(buffer, offset, length);

        if (count > 0) {
            counter.accept(count);
        }

        return count;
    }

    @Override
    public void close() throws IOException {
        source.close();
    }
}