package io.pjacoco.agent.store;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.jacoco.core.data.ExecutionData;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * BSA-REQ-005: a store that leaves the registry while a shared batch is still running on its behalf
 * takes what the batch has recorded so far with it, on every way out: not only a stop, but also the
 * reaper's eviction of a store that looked idle (the batch records into its own store, so the test's
 * store sees no writes) and the eviction that enforces the store cap.
 */
class EvictionDuringSharedBatchTest {

    private static final long BATCH_CLASS = 55L;

    @TempDir Path out;
    private final AtomicLong now = new AtomicLong(1000L);

    private TestStoreRegistry registry(int maxStores) {
        return new TestStoreRegistry(out, new ExecWriter(), new Metrics(), new AgentLog(), false, maxStores, now::get);
    }

    /** A batch shared with {@code target} that has recorded one probe so far. */
    private static TestStore batchInProgressFor(TestStore target) {
        TestStore shared = new TestStore("_batch", 1L, null);
        target.attachLiveSource(shared);
        shared.record(BATCH_CLASS, "com/example/BatchWork", 2, 4);
        return shared;
    }

    private boolean batchProbeOnDisk(String testId) throws Exception {
        Path exec = out.resolve(testId + ".exec");
        if (!Files.isRegularFile(exec)) return false;
        ExecFileLoader loader = new ExecFileLoader();
        loader.load(exec.toFile());
        ExecutionData data = loader.getExecutionDataStore().get(BATCH_CLASS);
        return data != null && data.getProbes()[2];
    }

    @Test
    @DisplayName("BSA-REQ-005: a store the reaper evicts during a shared batch is written with the batch so far")
    void reaperEvictionTakesTheBatchSoFar() throws Exception {
        TestStoreRegistry registry = registry(100);
        registry.start("A", null, null);
        TestStore a = registry.peek("A");
        assertNotNull(a);
        TestStore shared = batchInProgressFor(a);

        registry.flushAndEvict("A");                       // the reaper's final flush-on-evict

        assertTrue(batchProbeOnDisk("A"), "the exec the reaper wrote last has the batch coverage");
        assertFalse(a.detachLiveSource(shared), "the batch end must not merge into the evicted store again");
    }

    @Test
    @DisplayName("BSA-REQ-005: a store evicted by the store cap during a shared batch is written with the batch so far")
    void capEvictionTakesTheBatchSoFar() throws Exception {
        TestStoreRegistry registry = registry(1);
        registry.start("A", null, null);
        TestStore a = registry.peek("A");
        TestStore shared = batchInProgressFor(a);

        now.set(2000L);
        registry.start("B", null, null);                   // one store too many: A, the idle one, is evicted

        assertTrue(batchProbeOnDisk("A"), "the partial exec written at eviction has the batch coverage");
        assertFalse(a.detachLiveSource(shared));
    }
}
