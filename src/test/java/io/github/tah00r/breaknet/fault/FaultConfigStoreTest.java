package io.github.tah00r.breaknet.fault;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class FaultConfigStoreTest {

    @Test
    void initializesWithDefaults() {
        var store = new FaultConfigStore();

        assertEquals(
                FaultConfig.defaults(),
                store.snapshot()
        );
    }

    @Test
    void replacesConfiguration() {
        var store = new FaultConfigStore();
        var config = FaultPreset.NIGHTMARE.config();

        store.replace(config);

        assertEquals(config, store.snapshot());
    }

    @Test
    void updatesConfiguration() {
        var store = new FaultConfigStore();

        store.update(config ->
                config.withLatency(500, 100)
        );

        assertEquals(500, store.snapshot().latencyMs());
        assertEquals(100, store.snapshot().jitterMs());
    }

    @Test
    void snapshotsRemainUnchanged() {
        var store = new FaultConfigStore();
        var snapshot = store.snapshot();

        store.replace(FaultPreset.NIGHTMARE.config());

        assertEquals(0, snapshot.latencyMs());
        assertEquals(3000, store.snapshot().latencyMs());
    }

    @Test
    void enablesAndDisablesFaults() {
        var store = new FaultConfigStore(
                FaultPreset.NIGHTMARE.config()
        );

        store.disable();

        assertFalse(store.snapshot().hasActiveFaults());

        store.enable();

        assertTrue(store.snapshot().hasActiveFaults());
    }

    @Test
    void resetsConfiguration() {
        var store = new FaultConfigStore(
                FaultPreset.BLACKOUT.config()
        );

        store.reset();

        assertEquals(
                FaultConfig.defaults(),
                store.snapshot()
        );
    }

    @Test
    void concurrentUpdatesDoNotLoseChanges()
            throws Exception {

        var store = new FaultConfigStore();
        var start = new CountDownLatch(1);

        int workers = 100;
        int updatesPerWorker = 100;

        try (var executor =
                     Executors.newVirtualThreadPerTaskExecutor()) {

            var futures = new ArrayList<Future<?>>();

            for (int i = 0; i < workers; i++) {
                futures.add(executor.submit(() -> {
                    start.await();

                    for (int j = 0; j < updatesPerWorker; j++) {
                        store.update(config ->
                                config.withLatency(
                                        config.latencyMs() + 1,
                                        config.jitterMs()
                                )
                        );
                    }

                    return null;
                }));
            }

            start.countDown();

            for (var future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }

        assertEquals(
                workers * updatesPerWorker,
                store.snapshot().latencyMs()
        );
    }

    @Test
    void rejectsNullConfiguration() {
        var store = new FaultConfigStore();

        assertThrows(
                NullPointerException.class,
                () -> store.replace(null)
        );
    }
}