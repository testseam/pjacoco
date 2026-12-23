package io.pjacoco.agent.output;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.jacoco.core.data.ExecutionData;
import org.jacoco.core.data.ExecutionDataWriter;
import org.jacoco.core.data.SessionInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TraceMergeMainTest {

    /** Write a minimal .exec into dir/key.exec */
    private static void writeExec(Path dir, String key, long classId, String cls) throws Exception {
        Files.createDirectories(dir);
        boolean[] p = {true, false};
        try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(dir.resolve(key + ".exec")))) {
            ExecutionDataWriter w = new ExecutionDataWriter(os);
            w.visitSessionInfo(new SessionInfo(key, 0L, 0L));
            w.visitClassExecution(new ExecutionData(classId, cls, p));
        }
    }

    /** Write a trace-map.properties file mapping traceId -> testId */
    private static Path writeMapFile(Path dir, String traceId, String testId) throws Exception {
        Files.createDirectories(dir);
        Properties p = new Properties();
        p.setProperty(traceId, testId);
        Path f = dir.resolve("trace-map.properties");
        try (OutputStream os = Files.newOutputStream(f)) {
            p.store(os, null);
        }
        return f;
    }

    @Test
    void runSharedMode(@TempDir Path tmp) throws Exception {
        // Arrange: shared/svc/<traceId>.exec  +  trace-map.properties
        Path shared = tmp.resolve("shared");
        Path svcDir = shared.resolve("svc");
        writeExec(svcDir, "traceXYZ", 1L, "com/x/T");
        Path mapFile = writeMapFile(tmp, "traceXYZ", "com.x.T#m");
        Path report = tmp.resolve("report");

        int code = TraceMergeMain.run(new String[]{
            "--shared", shared.toString(),
            "--map", mapFile.toString(),
            "--report", report.toString(),
            "--drain-wait-ms", "0"   // 0 for determinism (no real sleep)
        });

        assertEquals(0, code);
        assertTrue(Files.exists(report.resolve("svc/com.x.T#m.exec")),
            "shared mode must produce report/svc/<testId>.exec");
    }

    @Test
    void runServiceDirMode(@TempDir Path tmp) throws Exception {
        // Arrange: explicit service dir with .exec files
        Path svcDir = tmp.resolve("reservation");
        writeExec(svcDir, "traceABC", 2L, "com/x/Svc");
        Path mapFile = writeMapFile(tmp, "traceABC", "com.x.T#m");
        Path report = tmp.resolve("report");

        int code = TraceMergeMain.run(new String[]{
            "--service-dir", "reservation=" + svcDir.toString(),
            "--map", mapFile.toString(),
            "--report", report.toString()
        });

        assertEquals(0, code);
        assertTrue(Files.exists(report.resolve("reservation/com.x.T#m.exec")),
            "service-dir mode must produce report/<serviceName>/<testId>.exec");
    }

    @Test
    void runRejectsNoInputMode(@TempDir Path tmp) {
        // Neither --shared nor --service-dir → must return 2 (usage error)
        assertEquals(2, TraceMergeMain.run(new String[]{ "--map", "x", "--report", "y" }));
    }

    // ---- BSA-REQ-030: --test-windows / --schedule-slack-ms -------------------------------------

    private static void writeScheduled(Path svcDir, String stem, long start, long end) throws Exception {
        writeExec(svcDir.resolve("_scheduled"), stem, 77L, "com/x/Job");
        Files.write(svcDir.resolve("_scheduled").resolve("runs-1-a-000000.tsv"),
                java.util.Collections.singletonList(start + "\t" + end + "\t" + stem),
                java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean hasClass(Path exec, long classId) throws Exception {
        org.jacoco.core.tools.ExecFileLoader loader = new org.jacoco.core.tools.ExecFileLoader();
        loader.load(exec.toFile());
        return loader.getExecutionDataStore().get(classId) != null;
    }

    @Test
    @DisplayName("BSA-REQ-030: --test-windows merges the scheduled runs of a window into the test exec")
    void testWindowsMergeScheduledRunsIntoTheTestExec(@TempDir Path tmp) throws Exception {
        Path shared = tmp.resolve("shared");
        Path svcDir = shared.resolve("svc");
        writeExec(svcDir, "traceXYZ", 1L, "com/x/T");
        writeScheduled(svcDir, "com.x.Job#tick-0a1b2c3d-000000000001", 2100L, 2110L);
        Path onlyScheduled = shared.resolve("worker");          // a service with no trace exec at all
        writeScheduled(onlyScheduled, "com.x.Job#tick-0a1b2c3d-000000000001", 2100L, 2110L);
        Path mapFile = writeMapFile(tmp, "traceXYZ", "com.x.T#m");
        Path windows = tmp.resolve("windows.tsv");
        Files.write(windows, java.util.Collections.singletonList("2000\t3000\tcom.x.T#m"),
                java.nio.charset.StandardCharsets.UTF_8);
        Path report = tmp.resolve("report");

        int code = TraceMergeMain.run(new String[]{
            "--shared", shared.toString(), "--map", mapFile.toString(), "--report", report.toString(),
            "--drain-wait-ms", "0", "--test-windows", windows.toString()});

        assertEquals(0, code);
        Path merged = report.resolve("svc/com.x.T#m.exec");
        assertTrue(hasClass(merged, 1L), "the trace merge result is kept");
        assertTrue(hasClass(merged, 77L), "the scheduled run in the window was added");
        assertTrue(hasClass(report.resolve("worker/com.x.T#m.exec"), 77L),
                "a service with only scheduled runs gets its report directory");
        assertTrue(!Files.exists(report.resolve("svc/_scheduled")), "shape execs are not copied as tests");
    }

    @Test
    @DisplayName("BSA-REQ-030: without --test-windows the output is what it was")
    void withoutTestWindowsScheduledRunsAreLeftAlone(@TempDir Path tmp) throws Exception {
        Path svcDir = tmp.resolve("svc");
        writeExec(svcDir, "traceXYZ", 1L, "com/x/T");
        writeScheduled(svcDir, "job-shape", 2100L, 2110L);
        Path mapFile = writeMapFile(tmp, "traceXYZ", "com.x.T#m");
        Path report = tmp.resolve("report");

        int code = TraceMergeMain.run(new String[]{
            "--service-dir", "svc=" + svcDir, "--map", mapFile.toString(), "--report", report.toString()});

        assertEquals(0, code);
        assertTrue(!hasClass(report.resolve("svc/com.x.T#m.exec"), 77L));
    }

    @Test
    @DisplayName("BSA-REQ-030: --schedule-slack-ms widens the window")
    void scheduleSlackWidensTheWindowInServiceDirMode(@TempDir Path tmp) throws Exception {
        Path svcDir = tmp.resolve("svc");
        writeExec(svcDir, "traceXYZ", 1L, "com/x/T");
        writeScheduled(svcDir, "job-shape", 3040L, 3050L);
        Path mapFile = writeMapFile(tmp, "traceXYZ", "com.x.T#m");
        Path windows = tmp.resolve("windows.tsv");
        Files.write(windows, java.util.Collections.singletonList("2000\t3000\tcom.x.T#m"),
                java.nio.charset.StandardCharsets.UTF_8);
        Path report = tmp.resolve("report");

        int code = TraceMergeMain.run(new String[]{
            "--service-dir", "svc=" + svcDir, "--map", mapFile.toString(), "--report", report.toString(),
            "--test-windows", windows.toString(), "--schedule-slack-ms", "50"});

        assertEquals(0, code);
        assertTrue(hasClass(report.resolve("svc/com.x.T#m.exec"), 77L));
    }

    @Test
    @DisplayName("BSA-REQ-030: bad schedule arguments are rejected")
    void badScheduleArgumentsAreRejected(@TempDir Path tmp) throws Exception {
        Path svcDir = tmp.resolve("svc");
        Files.createDirectories(svcDir);
        Path mapFile = writeMapFile(tmp, "t", "com.x.T#m");
        String[] base = {"--service-dir", "svc=" + svcDir, "--map", mapFile.toString(),
            "--report", tmp.resolve("report").toString()};

        assertEquals(2, TraceMergeMain.run(concat(base, "--schedule-slack-ms", "abc")));
        assertEquals(2, TraceMergeMain.run(concat(base, "--schedule-slack-ms", "-1")));
        assertEquals(2, TraceMergeMain.run(concat(base, "--test-windows")));
        assertEquals(1, TraceMergeMain.run(concat(base, "--test-windows", tmp.resolve("missing.tsv").toString())),
                "a windows path that does not exist is an execution error");
    }

    private static String[] concat(String[] base, String... more) {
        String[] out = java.util.Arrays.copyOf(base, base.length + more.length);
        System.arraycopy(more, 0, out, base.length, more.length);
        return out;
    }

    @Test
    @DisplayName("BSA-REQ-030: scheduled coverage that could not be read ends in exit code 3, with the rest written")
    void unreadableScheduledCoverageIsExitCode3(@TempDir Path tmp) throws Exception {
        Path bad = tmp.resolve("bad");
        writeExec(bad.resolve("_scheduled"), "job-a", 7L, "com/x/Job");
        Files.write(bad.resolve("_scheduled/runs-1-a-000000.tsv"), new byte[] {(byte) 0xff, '\n'});
        Path good = tmp.resolve("good");
        writeExec(good.resolve("_scheduled"), "job-a", 7L, "com/x/Job");
        Files.write(good.resolve("_scheduled/runs-1-a-000000.tsv"), "1000\t1100\tjob-a\n".getBytes("UTF-8"));
        Path windows = tmp.resolve("windows.tsv");
        Files.write(windows, "900\t1200\tcom.x.T#m\n".getBytes("UTF-8"));
        Path map = writeMapFile(tmp, "t", "com.x.T#m");
        Path report = tmp.resolve("report");

        int code = TraceMergeMain.run(new String[] {
            "--service-dir", "bad=" + bad, "--service-dir", "good=" + good,
            "--map", map.toString(), "--report", report.toString(), "--test-windows", windows.toString()});

        assertEquals(3, code);
        assertTrue(Files.exists(report.resolve("good/com.x.T#m.exec")), "the readable service is still merged");
        assertEquals(0, TraceMergeMain.run(new String[] {
            "--service-dir", "good=" + good, "--map", map.toString(), "--report", report.toString(),
            "--test-windows", windows.toString()}), "nothing unreadable");
    }

    @Test
    @DisplayName("BSA-REQ-033: a merged trace exec carries the time span of its inputs")
    void theMergedSessionSpansItsInputs(@TempDir Path tmp) throws Exception {
        Path svc = tmp.resolve("svc");
        Files.createDirectories(svc);
        long[][] spans = {{2000L, 3000L}, {1000L, 1500L}};
        Properties map = new Properties();
        for (int i = 0; i < spans.length; i++) {
            try (OutputStream os = Files.newOutputStream(svc.resolve("trace" + i + ".exec"))) {
                ExecutionDataWriter w = new ExecutionDataWriter(os);
                w.visitSessionInfo(new SessionInfo("trace" + i, spans[i][0], spans[i][1]));
                w.visitClassExecution(new ExecutionData(1L, "com/x/A", new boolean[] {true}));
            }
            map.setProperty("trace" + i, "com.x.T#m");
        }
        Path mapFile = tmp.resolve("map.properties");
        try (OutputStream os = Files.newOutputStream(mapFile)) { map.store(os, null); }
        Path report = tmp.resolve("report");

        assertEquals(0, TraceMergeMain.run(new String[] {"--service-dir", "svc=" + svc,
            "--map", mapFile.toString(), "--report", report.toString()}));

        org.jacoco.core.tools.ExecFileLoader loader = new org.jacoco.core.tools.ExecFileLoader();
        loader.load(report.resolve("svc/com.x.T#m.exec").toFile());
        SessionInfo session = loader.getSessionInfoStore().getInfos().get(0);
        assertEquals("com.x.T#m", session.getId());
        assertEquals(1000L, session.getStartTimeStamp());
        assertEquals(3000L, session.getDumpTimeStamp());
    }

    @Test
    @DisplayName("BSA-REQ-030: a test exec that cannot be written ends in exit code 1 and does not stop the others")
    void anUnwritableTestExecIsExitCode1(@TempDir Path tmp) throws Exception {
        Path svc = tmp.resolve("svc");
        writeExec(svc.resolve("_scheduled"), "job-a", 7L, "com/x/Job");
        Files.write(svc.resolve("_scheduled/runs-1-a-000000.tsv"), "1000\t1100\tjob-a\n".getBytes("UTF-8"));
        Path windows = tmp.resolve("windows.tsv");
        Files.write(windows, "900\t1200\tA\n900\t1200\tB\n".getBytes("UTF-8"));
        Path report = tmp.resolve("report");
        Files.createDirectories(report.resolve("svc/A.exec/in-the-way"));

        int code = TraceMergeMain.run(new String[] {"--service-dir", "svc=" + svc,
            "--map", writeMapFile(tmp, "t", "x").toString(), "--report", report.toString(), "--test-windows", windows.toString()});

        assertEquals(1, code);
        assertTrue(Files.isRegularFile(report.resolve("svc/B.exec")), "the other test is still written");
    }
}
