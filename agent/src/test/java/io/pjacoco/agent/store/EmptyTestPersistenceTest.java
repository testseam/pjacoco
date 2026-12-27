package io.pjacoco.agent.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What the registry writes for a test that is stopped without having recorded a probe ({@code emptyExec}). */
class EmptyTestPersistenceTest {

    private static TestStoreRegistry registry(Path dir, boolean emptyExec) {
        return registry(dir, emptyExec, false);
    }

    /** @param lenient create a store for a key that was not started (a store that continues an evicted one) */
    private static TestStoreRegistry registry(Path dir, boolean emptyExec, boolean lenient) {
        final AtomicLong clock = new AtomicLong(1000L);
        TestStoreRegistry registry = new TestStoreRegistry(dir, new ExecWriter(), new Metrics(), new AgentLog(),
                lenient, 100, new java.util.function.LongSupplier() {
                    public long getAsLong() { return clock.incrementAndGet(); }
                });
        registry.writeEmptyTests(emptyExec);
        return registry;
    }

    private static ExecFileLoader load(Path exec) throws Exception {
        ExecFileLoader loader = new ExecFileLoader();
        loader.load(exec.toFile());
        return loader;
    }

    private static String text(Path file) throws Exception {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("EE-REQ-002: by default a stop of an empty test writes nothing")
    void defaultWritesNothingForAnEmptyTest(@TempDir Path dir) {
        TestStoreRegistry r = registry(dir, false);
        r.start("T", null, null);
        r.stop("T", "passed");
        assertFalse(Files.exists(dir.resolve("T.exec")));
        assertFalse(Files.exists(dir.resolve("T.json")));
    }

    @Test
    @DisplayName("EE-REQ-001, EE-REQ-003: with emptyExec a stop of an empty test writes a header-only exec and a sidecar")
    void emptyExecWritesExecAndSidecar(@TempDir Path dir) throws Exception {
        TestStoreRegistry r = registry(dir, true);
        r.start("T", "shard-1", null);
        r.stop("T", "failed");

        ExecFileLoader loader = load(dir.resolve("T.exec"));
        assertTrue(loader.getExecutionDataStore().getContents().isEmpty());
        assertEquals(1, loader.getSessionInfoStore().getInfos().size());
        assertEquals("T", loader.getSessionInfoStore().getInfos().get(0).getId());
        String json = text(dir.resolve("T.json"));
        assertTrue(json.contains("\"classCount\":0"), json);
        assertTrue(json.contains("\"recordedProbes\":0"), json);
        assertTrue(json.contains("\"result\":\"failed\""), json);
        assertTrue(json.contains("\"status\":\"complete\""), json);
        assertTrue(json.contains("\"keySource\":\"control\""), json);
    }

    @Test
    @DisplayName("EE-REQ-001: with emptyExec a test that did record is written exactly as without it")
    void emptyExecLeavesNonEmptyTestsAlone(@TempDir Path dir) throws Exception {
        TestStoreRegistry r = registry(dir, true);
        r.start("T", null, null);
        r.active("T").record(7L, "app/A", 0, 2);
        r.stop("T", "passed");

        assertEquals(1, load(dir.resolve("T.exec")).getExecutionDataStore().getContents().size());
        String json = text(dir.resolve("T.json"));
        assertTrue(json.contains("\"classCount\":1"), json);
        assertFalse(json.contains("recordedProbes"), json);      // unchanged: only with drops or when empty
    }

    @Test
    @DisplayName("EE-REQ-001: a test that did record gets the same bytes with emptyExec on and off")
    void aRecordingTestIsByteIdenticalWithAndWithoutTheOption(@TempDir Path dir) throws Exception {
        for (String name : new String[] {"on", "off"}) {
            TestStoreRegistry r = registry(dir.resolve(name), "on".equals(name));
            r.start("T", "shard-1", "sha");
            r.active("T").record(7L, "app/A", 1, 3);
            r.stop("T", "passed");
        }
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                Files.readAllBytes(dir.resolve("off").resolve("T.exec")),
                Files.readAllBytes(dir.resolve("on").resolve("T.exec")));
        assertEquals(withoutProbeTimes(text(dir.resolve("off").resolve("T.json"))),
                withoutProbeTimes(text(dir.resolve("on").resolve("T.json"))));
    }

    /** The two fields that hold the wall-clock time of a probe, the only ones the injected clock does not set. */
    private static String withoutProbeTimes(String json) {
        return json.replaceAll(",\"(first|last)ProbeAtMillis\":[0-9]+", "");
    }

    @Test
    @DisplayName("EE-REQ-003: a test with no class but counted drops is written the same with emptyExec on and off, and says so")
    void aTestWithOnlyDropsIsNotAnEmptyTest(@TempDir Path dir) throws Exception {
        for (String name : new String[] {"on", "off"}) {
            TestStoreRegistry r = registry(dir.resolve(name), "on".equals(name));
            r.start("T", null, null);
            r.active("T").recordDrop();
            r.stop("T", "passed");
        }
        String off = text(dir.resolve("off").resolve("T.json"));
        assertEquals(off, text(dir.resolve("on").resolve("T.json")));
        assertTrue(off.contains("\"classCount\":0"), off);
        assertTrue(off.contains("\"droppedProbes\":1"), off);
        assertTrue(off.contains("\"recordedProbes\":0"), off);
        assertTrue(off.contains("\"incompleteAttribution\":true"), off);
        assertTrue(load(dir.resolve("off").resolve("T.exec")).getExecutionDataStore().getContents().isEmpty());
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                Files.readAllBytes(dir.resolve("off").resolve("T.exec")),
                Files.readAllBytes(dir.resolve("on").resolve("T.exec")));
    }

    @Test
    @DisplayName("EE-REQ-002: the sidecar of an empty store written on another path says recordedProbes 0, with or without emptyExec")
    void anEmptyStoreDumpedAtShutdownSaysRecordedProbesZero(@TempDir Path dir) throws Exception {
        TestStoreRegistry r = registry(dir, false);
        r.start("T", null, null);
        r.dumpRemainingAsPartial();
        String json = text(dir.resolve("T.json"));
        assertTrue(json.contains("\"status\":\"partial\""), json);
        assertTrue(json.contains("\"classCount\":0"), json);
        assertTrue(json.contains("\"recordedProbes\":0"), json);
    }

    @Test
    @DisplayName("EE-REQ-006: an empty stop of a store that continues an evicted one keeps the coverage on disk")
    void anEmptyStopOfAContinuedStoreKeepsWhatIsOnDisk(@TempDir Path dir) throws Exception {
        TestStoreRegistry on = registry(dir.resolve("on"), true, true);
        on.active("T").record(7L, "app/A", 0, 2);
        on.flushAndEvict("T");                       // as the reaper or the cap does: T.exec is on disk
        on.active("T");                              // recreated for the same key: continues it
        on.stop("T", "passed");
        assertEquals(1, load(dir.resolve("on").resolve("T.exec")).getExecutionDataStore().getContents().size(),
                "merged into the file, not replaced by an empty one");
        String json = text(dir.resolve("on").resolve("T.json"));
        assertTrue(json.contains("\"classCount\":1"), json);
        assertTrue(json.contains("\"generation\":1"), json);
        assertTrue(json.contains("\"status\":\"complete\""), json);
        assertFalse(json.contains("recordedProbes"), json);

        TestStoreRegistry off = registry(dir.resolve("off"), false, true);
        off.active("T").record(7L, "app/A", 0, 2);
        off.flushAndEvict("T");
        off.active("T");
        off.stop("T", "passed");
        assertTrue(text(dir.resolve("off").resolve("T.json")).contains("\"status\":\"idle\""),
                "without the option the stop writes nothing: the files of the eviction stay");
        assertEquals(1, load(dir.resolve("off").resolve("T.exec")).getExecutionDataStore().getContents().size());
    }

    @Test
    @DisplayName("EE-REQ-004, EE-REQ-002: the in-process stop writes an empty test with emptyExec, and nothing without")
    void emptyExecCoversTheInProcessStop(@TempDir Path dir) throws Exception {
        TestStoreRegistry on = registry(dir.resolve("on"), true);
        on.start("T", null, null);
        on.stopUnlessEmpty("T", "passed");
        assertTrue(load(dir.resolve("on").resolve("T.exec")).getExecutionDataStore().getContents().isEmpty());
        assertTrue(Files.isRegularFile(dir.resolve("on").resolve("T.json")));

        TestStoreRegistry off = registry(dir.resolve("off"), false);
        off.start("T", null, null);
        off.stopUnlessEmpty("T", "passed");
        assertFalse(Files.exists(dir.resolve("off").resolve("T.exec")));
        assertFalse(Files.exists(dir.resolve("off").resolve("T.json")));
    }

    @Test
    @DisplayName("EE-REQ-006: without emptyExec an empty retry leaves the files of the earlier attempt")
    void withoutEmptyExecAnEmptyRetryLeavesTheEarlierAttempt(@TempDir Path dir) throws Exception {
        TestStoreRegistry r = registry(dir, false);
        r.start("T", null, null);
        r.active("T").record(7L, "app/A", 0, 2);
        r.stop("T", "failed");

        r.start("T", null, null);
        r.stop("T", "passed");
        assertEquals(1, load(dir.resolve("T.exec")).getExecutionDataStore().getContents().size());
        assertTrue(text(dir.resolve("T.json")).contains("\"result\":\"failed\""));
    }

    @Test
    @DisplayName("EE-REQ-006: with emptyExec an empty retry replaces the exec of the earlier attempt")
    void anEmptyRetryReplacesTheEarlierAttempt(@TempDir Path dir) throws Exception {
        TestStoreRegistry r = registry(dir, true);
        r.start("T", null, null);
        r.active("T").record(7L, "app/A", 0, 2);
        r.stop("T", "failed");
        assertEquals(1, load(dir.resolve("T.exec")).getExecutionDataStore().getContents().size());

        r.start("T", null, null);          // the retry: a fresh attempt that records nothing
        r.stop("T", "passed");
        assertTrue(load(dir.resolve("T.exec")).getExecutionDataStore().getContents().isEmpty(),
                "the file describes the latest attempt, as for a retry that did record");
        assertTrue(text(dir.resolve("T.json")).contains("\"result\":\"passed\""));
    }
}
