package io.pjacoco.agent.store;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.context.CoverageContext;
import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import io.pjacoco.agent.schedule.ScheduledRunRecorder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * BSA-REQ-021: scheduled runs are merged when a test closes, not when a store that is still alive is
 * flushed because it went quiet. Lives in this package because the idle flush is the reaper's entry.
 */
class IdleFlushTakesNoScheduledRunsTest {

    private static final long JOB_CLASS = 77L;
    private static final long TEST_CLASS = 11L;

    @TempDir Path out;
    private final AtomicLong now = new AtomicLong(1000L);

    @AfterEach
    void reset() {
        CoverageContext.clear();
    }

    private boolean hasJobClass(String testId) throws Exception {
        ExecFileLoader loader = new ExecFileLoader();
        loader.load(out.resolve(testId + ".exec").toFile());
        return loader.getExecutionDataStore().get(JOB_CLASS) != null;
    }

    @Test
    @DisplayName("BSA-REQ-021: an idle flush merges nothing even with scheduleAttribution=all; the stop that follows does")
    void idleFlushMergesNothingAndTheStopStillDoes() throws Exception {
        Metrics metrics = new Metrics();
        TestStoreRegistry registry = new TestStoreRegistry(out, new ExecWriter(), metrics, new AgentLog(),
                false, 100, now::get, true);
        ScheduledRunRecorder recorder = new ScheduledRunRecorder(out, new ExecWriter(), metrics, new AgentLog(),
                now::get, 1000L, true, registry);
        registry.setScheduleAttribution(recorder);

        now.set(2000);
        registry.start("Idle", null, null);
        assertTrue(registry.claimScheduled("Idle"));
        registry.peek("Idle").record(TEST_CLASS, "com/example/TestedCode", 0, 2);
        CoverageContext.clear();
        now.set(2100);
        ScheduledRunRecorder.Run run = recorder.begin("com.example.Job#tick");
        assertNotNull(run);
        run.store().record(JOB_CLASS, "com/example/Job", 0, 8);
        now.set(2110);
        recorder.end(run);
        now.set(5000);

        registry.flushStore("Idle");                       // what the reaper does to a store gone quiet

        assertFalse(hasJobClass("Idle"), "only a test that closes takes scheduled runs");
        String sidecar = new String(Files.readAllBytes(out.resolve("Idle.json")), "UTF-8");
        assertFalse(sidecar.contains("scheduledRuns"), sidecar);

        registry.stop("Idle", "passed");
        assertTrue(hasJobClass("Idle"), "the stop merges the run as usual");
    }
}
