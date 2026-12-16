package io.github.tah00r.breaknet.fault.corruption;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class BitFlipInputStream extends InputStream {

    private final InputStream source;
    private final int mask;

    private boolean corrupted;

    public BitFlipInputStream(InputStream source, int bit) {
        this.source = Objects.requireNonNull(source);

        if (bit < 0 || bit > 7) {
            throw new IllegalArgumentException(
                    "Bit must be between 0 and 7"
            );
        }

        this.mask = 1 << bit;
    }

    @Override
    public int read() throws IOException {
        int value = source.read();

        if (value != -1 && !corrupted) {
            corrupted = true;
            return value ^ mask;
        }

        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length)
            throws IOException {

        int count = source.read(buffer, offset, length);

        if (count > 0 && !corrupted) {
            buffer[offset] = (byte) (buffer[offset] ^ mask);
            corrupted = true;
        }

        return count;
    }

    @Override
    public void close() throws IOException {
        source.close();
    }
}