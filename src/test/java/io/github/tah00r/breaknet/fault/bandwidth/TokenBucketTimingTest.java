package io.github.tah00r.breaknet.fault.bandwidth;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TokenBucketTimingTest {
    @Test
    void lateWakeupsDoNotAccumulateAcrossFullChunks() throws Exception {
        var clock = new AtomicLong();
        var bucket = new TokenBucket(1000, clock::get, nanos -> clock.addAndGet(nanos + 10_000_000));
        bucket.acquire(1000);
        assertTrue(clock.get() >= 1_000_000_000L);
        assertTrue(clock.get() <= 1_010_000_010L);
    }

    @Test
    void idleTransferBanksOnlyOneChunk() throws Exception {
        var clock = new AtomicLong();
        var bucket = new TokenBucket(1000, clock::get, clock::addAndGet);
        clock.set(10_000_000_000L);
        bucket.acquire(200);
        assertEquals(10_100_000_000L, clock.get());
    }

    @Test
    void veryLateWakeupStillCapsRemainingCredit() throws Exception {
        var clock = new AtomicLong();
        var calls = new AtomicLong();
        var bucket = new TokenBucket(1000, clock::get, nanos -> {
            calls.incrementAndGet();
            clock.addAndGet(5_000_000_000L);
        });
        bucket.acquire(300);
        assertEquals(2,calls.get());
    }
}
