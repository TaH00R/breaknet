package io.github.tah00r.breaknet.fault.bandwidth;

import io.github.tah00r.breaknet.fault.FaultConfig;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InterruptedIOException;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BandwidthFaultTest {

    @Test
    void rejectsInvalidBandwidth() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new TokenBucket(0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new TokenBucket(-1)
        );
    }

    @Test
    void unlimitedBandwidthReturnsOriginalStream() {
        var input = new ByteArrayInputStream(new byte[100]);

        var config = FaultConfig.defaults()
                .withEnabled(true);

        assertSame(
                input,
                BandwidthFault.wrapDownload(config, input)
        );
    }

    @Test
    void disabledFaultReturnsOriginalStream() {
        var input = new ByteArrayInputStream(new byte[100]);

        var config = FaultConfig.defaults()
                .withBandwidth(1024, 1024);

        assertSame(
                input,
                BandwidthFault.wrapUpload(config, input)
        );

        assertSame(
                input,
                BandwidthFault.wrapDownload(config, input)
        );
    }

    @Test
    void enabledFaultWrapsStream() {
        var input = new ByteArrayInputStream(new byte[100]);

        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withBandwidth(1024, 1024);

        assertInstanceOf(
                ThrottledInputStream.class,
                BandwidthFault.wrapUpload(config, input)
        );

        assertInstanceOf(
                ThrottledInputStream.class,
                BandwidthFault.wrapDownload(config, input)
        );
    }

    @Test
    void tokenBucketEnforcesRate() throws Exception {
        var bucket = new TokenBucket(16 * 1024);

        long start = System.nanoTime();

        bucket.acquire(16 * 1024);

        double elapsed =
                (System.nanoTime() - start) / 1e9;

        assertTrue(elapsed >= 0.90);
    }

    @Test
    void preservesTransferredBytes() throws Exception {
        byte[] data = new byte[8192];
        new Random(42).nextBytes(data);

        try (var input = new ThrottledInputStream(
                new ByteArrayInputStream(data),
                1024 * 1024
        )) {
            var output = new ByteArrayOutputStream();

            assertEquals(data.length, input.transferTo(output));
            assertArrayEquals(data, output.toByteArray());
        }
    }

    @Test
    void throttlesStreamTransfers() throws Exception {
        byte[] data = new byte[8192];

        try (var input = new ThrottledInputStream(
                new ByteArrayInputStream(data),
                8192
        )) {
            var output = new ByteArrayOutputStream();

            long start = System.nanoTime();

            input.transferTo(output);

            double elapsed =
                    (System.nanoTime() - start) / 1e9;

            assertTrue(elapsed >= 0.90);
            assertArrayEquals(data, output.toByteArray());
        }
    }

    @Test
    void handlesEmptyStreams() throws Exception {
        try (var input = new ThrottledInputStream(
                new ByteArrayInputStream(new byte[0]),
                1024
        )) {
            assertEquals(-1, input.read());
            assertEquals(-1, input.read(new byte[100]));
            assertEquals(0, input.read(new byte[0]));
        }
    }

    @Test
    void supportsInterruption() throws Exception {
        try (var input = new ThrottledInputStream(
                new ByteArrayInputStream(new byte[100]),
                1
        )) {
            Thread.currentThread().interrupt();

            try {
                assertThrows(
                        InterruptedIOException.class,
                        () -> input.read()
                );

                assertTrue(
                        Thread.currentThread().isInterrupted()
                );
            } finally {
                Thread.interrupted();
            }
        }
    }
}