package io.github.tah00r.breaknet.fault.bandwidth;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.Objects;

public final class ThrottledInputStream
        extends FilterInputStream {

    private final TokenBucket bucket;

    public ThrottledInputStream(
            InputStream input,
            long bytesPerSecond
    ) {
        super(Objects.requireNonNull(input));

        this.bucket = new TokenBucket(bytesPerSecond);
    }

    @Override
    public int read() throws IOException {
        int value = in.read();

        if (value != -1) {
            throttle(1);
        }

        return value;
    }

    @Override
    public int read(
            byte[] buffer,
            int offset,
            int length
    ) throws IOException {

        Objects.checkFromIndexSize(
                offset,
                length,
                buffer.length
        );

        if (length == 0) {
            return 0;
        }

        int count = in.read(
                buffer,
                offset,
                Math.min(length, bucket.chunkSize())
        );

        if (count > 0) {
            throttle(count);
        }

        return count;
    }

    @Override
    public int read(byte[] buffer) throws IOException {
        return read(buffer, 0, buffer.length);
    }

    @Override
    public long transferTo(OutputStream output)
            throws IOException {

        Objects.requireNonNull(output);

        byte[] buffer = new byte[bucket.chunkSize()];

        long transferred = 0;
        int count;

        while ((count = read(buffer)) != -1) {
            output.write(buffer, 0, count);
            transferred += count;
        }

        return transferred;
    }

    @Override
    public long skip(long bytes) throws IOException {
        if (bytes <= 0) {
            return 0;
        }

        byte[] buffer = new byte[bucket.chunkSize()];

        long remaining = bytes;

        while (remaining > 0) {
            int count = read(
                    buffer,
                    0,
                    (int) Math.min(remaining, buffer.length)
            );

            if (count == -1) {
                break;
            }

            remaining -= count;
        }

        return bytes - remaining;
    }

    private void throttle(int bytes) throws IOException {
        try {
            bucket.acquire(bytes);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

            var failure = new InterruptedIOException(
                    "Bandwidth throttling interrupted"
            );

            failure.initCause(exception);

            throw failure;
        }
    }
}