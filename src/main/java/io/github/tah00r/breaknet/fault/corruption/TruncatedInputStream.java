package io.github.tah00r.breaknet.fault.corruption;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class TruncatedInputStream extends InputStream {

    private final InputStream source;
    private long remaining;

    public TruncatedInputStream(
            InputStream source,
            long limit
    ) {
        this.source = Objects.requireNonNull(source);

        if (limit < 0) {
            throw new IllegalArgumentException(
                    "Limit cannot be negative"
            );
        }

        this.remaining = limit;
    }

    @Override
    public int read() throws IOException {
        if (remaining == 0) {
            return -1;
        }

        int value = source.read();

        if (value != -1) {
            remaining--;
        }

        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length)
            throws IOException {

        Objects.checkFromIndexSize(
                offset,
                length,
                buffer.length
        );

        if (length == 0) {
            return 0;
        }

        if (remaining == 0) {
            return -1;
        }

        int count = source.read(
                buffer,
                offset,
                (int) Math.min(length, remaining)
        );

        if (count > 0) {
            remaining -= count;
        }

        return count;
    }

    @Override
    public void close() throws IOException {
        source.close();
    }
}