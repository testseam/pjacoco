package io.pjacoco.agent.store;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * BSA-REQ-005: the end of a shared batch and the closing of one of its tests may run at the same
 * time (the listener thread ends the batch; a stop, the reaper or the store cap closes the store and
 * writes it). Whichever comes first, what the batch recorded must be in what is written: the batch
 * end must not be caught between "no longer attached" and "merged".
 */
class SharedBatchEndVersusCloseTest {

    private static final long CLASS_ID = 55L;

    /** A snapshot whose content can only be read once {@code release} is counted down. */
    private static final class SlowSnapshot extends LinkedHashMap<Long, ClassProbes> {
        private static final long serialVersionUID = 1L;
        final transient CountDownLatch reading = new CountDownLatch(1);
        final transient CountDownLatch release = new CountDownLatch(1);

        @Override
        public Set<Map.Entry<Long, ClassProbes>> entrySet() {
            reading.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return super.entrySet();
        }
    }

    @Test
    @DisplayName("BSA-REQ-005: a store that closes while a batch end is merging into it waits and writes the batch")
    void closingWaitsForABatchEndInProgress() throws Exception {
        final TestStore target = new TestStore("A", 1L, null);
        final TestStore shared = new TestStore("_batch", 1L, null);
        target.attachLiveSource(shared);
        final SlowSnapshot snapshot = new SlowSnapshot();
        snapshot.put(Long.valueOf(CLASS_ID), new ClassProbes("com/example/BatchWork", new boolean[] {false, true}));

        Thread batchEnd = new Thread(new Runnable() {
            public void run() {
                target.completeLiveSource(shared, snapshot);
            }
        });
        batchEnd.start();
        assertTrue(snapshot.reading.await(20, TimeUnit.SECONDS), "the batch end is in the middle of its merge");

        final AtomicReference<Map<Long, ClassProbes>> written = new AtomicReference<Map<Long, ClassProbes>>();
        final CountDownLatch closed = new CountDownLatch(1);
        Thread closing = new Thread(new Runnable() {
            public void run() {
                target.absorbLiveSources();              // what every way out of the registry does first
                written.set(target.snapshot());          // ... and then the store is written
                closed.countDown();
            }
        });
        closing.start();

        assertFalse(closed.await(300, TimeUnit.MILLISECONDS), "closing must wait for the merge in progress");
        snapshot.release.countDown();
        batchEnd.join(20000);
        closing.join(20000);

        Map<Long, ClassProbes> result = written.get();
        assertNotNull(result);
        assertTrue(result.containsKey(Long.valueOf(CLASS_ID)) && result.get(Long.valueOf(CLASS_ID)).probes()[1],
                "what was written has the batch coverage");
        assertTrue(target.sharedBatches() == 1, "counted once");
    }

    @Test
    @DisplayName("BSA-REQ-005: a batch end after the store closed merges nothing more and is not counted again")
    void aBatchEndAfterTheCloseIsANoOp() {
        TestStore target = new TestStore("A", 1L, null);
        TestStore shared = new TestStore("_batch", 1L, null);
        target.attachLiveSource(shared);
        shared.record(CLASS_ID, "com/example/BatchWork", 1, 2);
        target.absorbLiveSources();

        Map<Long, ClassProbes> late = new LinkedHashMap<Long, ClassProbes>();
        late.put(Long.valueOf(77L), new ClassProbes("com/example/Late", new boolean[] {true}));

        assertFalse(target.completeLiveSource(shared, late));
        assertFalse(target.snapshot().containsKey(Long.valueOf(77L)));
        assertTrue(target.sharedBatches() == 1);
    }
}
