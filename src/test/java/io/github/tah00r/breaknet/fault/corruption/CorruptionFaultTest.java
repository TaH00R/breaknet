package io.github.tah00r.breaknet.fault.corruption;

import io.github.tah00r.breaknet.fault.FaultConfig;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CorruptionFaultTest {

    private final byte[] data =
            "Hello BreakNet".getBytes(StandardCharsets.UTF_8);

    private CorruptedBody corrupt(CorruptionMode mode) {
        return CorruptionFault.apply(
                new ByteArrayInputStream(data),
                data.length,
                mode,
                new Random(42)
        );
    }

    @Test
    void disabledFaultNeverCorrupts() {
        var config = FaultConfig.defaults()
                .withCorruption(1);

        assertFalse(
                CorruptionFault.shouldCorrupt(
                        config,
                        new Random(42)
                )
        );
    }

    @Test
    void fullProbabilityAlwaysCorrupts() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withCorruption(1);

        assertTrue(
                CorruptionFault.shouldCorrupt(
                        config,
                        new Random(42)
                )
        );
    }

    @Test
    void probabilityDistributionIsAccurate() {
        var config = FaultConfig.defaults()
                .withEnabled(true)
                .withCorruption(0.3);

        var random = new Random(42);

        int corrupted = 0;
        int samples = 100_000;

        for (int i = 0; i < samples; i++) {
            if (CorruptionFault.shouldCorrupt(config, random)) {
                corrupted++;
            }
        }

        assertEquals(
                0.3,
                corrupted / (double) samples,
                0.01
        );
    }

    @Test
    void bitFlipChangesExactlyOneBit() throws Exception {
        var result = corrupt(CorruptionMode.BIT_FLIP);

        byte[] modified = result.stream().readAllBytes();

        assertEquals(data.length, modified.length);
        assertEquals(data.length, result.contentLength());

        int changedBits = 0;

        for (int i = 0; i < data.length; i++) {
            changedBits += Integer.bitCount(
                    (data[i] ^ modified[i]) & 0xff
            );
        }

        assertEquals(1, changedBits);
    }

    @Test
    void truncationReturnsHalfTheResponse() throws Exception {
        var result = corrupt(CorruptionMode.TRUNCATE);

        assertEquals(
                data.length / 2,
                result.contentLength()
        );

        assertEquals(
                data.length / 2,
                result.stream().readAllBytes().length
        );
    }

    @Test
    void invalidJsonReturnsMalformedContent() throws Exception {
        var result = corrupt(CorruptionMode.INVALID_JSON);

        assertEquals(
                "{\"broken\":",
                new String(
                        result.stream().readAllBytes(),
                        StandardCharsets.UTF_8
                )
        );
    }

    @Test
    void emptyModeRemovesResponseBody() throws Exception {
        var result = corrupt(CorruptionMode.EMPTY);

        assertEquals(0, result.contentLength());
        assertEquals(-1, result.stream().read());
    }

    @Test
    void randomModeIsReproducible() throws Exception {
        var first = corrupt(CorruptionMode.RANDOM);
        var second = corrupt(CorruptionMode.RANDOM);

        assertEquals(first.mode(), second.mode());

        assertNotEquals(
                CorruptionMode.RANDOM,
                first.mode()
        );

        assertArrayEquals(
                first.stream().readAllBytes(),
                second.stream().readAllBytes()
        );
    }
}