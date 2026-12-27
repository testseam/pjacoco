package io.pjacoco.agent.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jacoco.core.data.ExecutionData;
import org.jacoco.core.data.SessionInfo;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that record no probe, with the REAL shaded agent in a child JVM
 * ({@code sample.emptyexec.EmptyExecChild}): a servlet application driven through the control endpoint
 * and the {@code baggage: test.id} header, as a black-box suite drives it.
 *
 * <p>Why a test can end with nothing recorded although its request was served (found 2026-12-27 on five
 * backend services): the request was answered by code that is not instrumented (a framework filter's
 * 401/403, a 400 from request conversion, a 405, an actuator endpoint), or the handler threw on its
 * first line, before any JaCoCo probe of the method. By default such a test leaves no file, which a
 * consumer cannot tell from a test that was never measured. {@code emptyExec=true} writes a valid exec
 * with no execution data, and a sidecar, for it.
 */
@Tag("e2e")
class EmptyExecForkedE2E {

    private static final String HANDLERS = "sample/emptyexec/app/Handlers";
    private static final String APP_FILTER = "sample/emptyexec/app/AppAuthFilter";

    /** The tests of the child that record no probe when they are stopped through the control endpoint. */
    private static final String[] EMPTY_TESTS = {
            "EmptyIT#firstLineThrows", "EmptyIT#rejectedByLibraryFilter", "EmptyIT#noRequest",
    };

    /** Library jars and the fixtures; the agent's own classes come only from the -javaagent jar. */
    private static String childClasspath() {
        StringBuilder cp = new StringBuilder();
        for (String e : System.getProperty("java.class.path").split(File.pathSeparator)) {
            String n = e.replace('\\', '/');
            boolean agentOwn = n.contains("/agent/build/classes/java/main") || n.contains("/agent/build/classes/java/test")
                    || n.contains("/agent/build/resources/") || n.endsWith("pjacoco-agent.jar");
            if (agentOwn) continue;
            if (cp.length() > 0) cp.append(File.pathSeparator);
            cp.append(e);
        }
        return cp.toString();
    }

    /** Runs the child with {@code extraOptions} appended to the agent options; returns its log. */
    private static String runChild(Path out, Path tmp, String extraOptions) throws Exception {
        return runChild(out, tmp, extraOptions, null);
    }

    /** @param childArgument {@code "solo"} to run the child without the bystander test, or null */
    private static String runChild(Path out, Path tmp, String extraOptions, String childArgument) throws Exception {
        String agentJar = System.getProperty("pjacoco.shadedJar");
        assertTrue(agentJar != null && new File(agentJar).isFile(),
                "pjacoco.shadedJar must point at the built agent jar, got: " + agentJar);
        File log = tmp.resolve("child-" + out.getFileName() + ".log").toFile();
        List<String> cmd = new ArrayList<String>();
        cmd.add(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java");
        cmd.add("-javaagent:" + agentJar + "=port=0,destdir=" + out
                + ",includes=sample.emptyexec.app.*,unattributedExec=true" + extraOptions);
        cmd.add("-cp");
        cmd.add(childClasspath());
        cmd.add("sample.emptyexec.EmptyExecChild");
        if (childArgument != null) cmd.add(childArgument);
        Process child = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log).start();
        boolean exited;
        try {
            exited = child.waitFor(90, TimeUnit.SECONDS);
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
        String text = new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
        assertTrue(exited && child.exitValue() == 0 && text.contains("CHILD_DONE"), text);
        // The child really went down the paths the tests are named after.
        assertTrue(text.contains("STATUS EmptyIT#firstLineThrows 500"), text);
        assertTrue(text.contains("STATUS EmptyIT#laterLineThrows 500"), text);
        assertTrue(text.contains("STATUS EmptyIT#rejectedByLibraryFilter 401"), text);
        assertTrue(text.contains("STATUS EmptyIT#rejectedByAppFilter 401"), text);
        assertTrue(text.contains("STATUS EmptyIT#ok 200"), text);
        assertTrue(text.contains("STATUS EmptyIT#binaryStop 204"), text);
        return text;
    }

    private static ExecFileLoader load(Path exec) throws Exception {
        ExecFileLoader loader = new ExecFileLoader();
        loader.load(exec.toFile());
        return loader;
    }

    private static Set<String> classes(Path exec) throws Exception {
        Set<String> names = new HashSet<String>();
        for (ExecutionData d : load(exec).getExecutionDataStore().getContents()) {
            if (d.hasHits()) names.add(d.getName());
        }
        return names;
    }

    private static String sidecar(Path out, String testId) throws Exception {
        return new String(Files.readAllBytes(out.resolve(testId + ".json")), StandardCharsets.UTF_8);
    }

    /** A valid exec that says "this test ran and recorded nothing": its one session, no class. */
    private static void assertHeaderOnlyExec(Path out, String testId, String log) throws Exception {
        Path exec = out.resolve(testId + ".exec");
        assertTrue(Files.isRegularFile(exec), testId + ".exec is written\n" + log);
        ExecFileLoader loader = load(exec);
        assertTrue(loader.getExecutionDataStore().getContents().isEmpty(), testId + ".exec holds no class");
        List<SessionInfo> sessions = loader.getSessionInfoStore().getInfos();
        assertEquals(1, sessions.size(), testId + ".exec has one session");
        assertEquals(testId, sessions.get(0).getId());
    }

    @Test
    @DisplayName("EE-REQ-002: without emptyExec a test that recorded nothing leaves no file")
    void byDefaultAnEmptyTestLeavesNoFile(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("default");
        String log = runChild(out, tmp, "");

        for (String testId : EMPTY_TESTS) {
            assertFalse(Files.exists(out.resolve(testId + ".exec")), testId + ".exec\n" + log);
            assertFalse(Files.exists(out.resolve(testId + ".json")), testId + ".json\n" + log);
        }
        for (String testId : new String[] {"EmptyIT#binaryStop", "EmptyIT#inProcess", "EmptyIT#bystander"}) {
            assertFalse(Files.exists(out.resolve(testId + ".exec")), testId + ".exec\n" + log);
            assertFalse(Files.exists(out.resolve(testId + ".json")), testId + ".json\n" + log);
        }
        // An exception does not lose what was recorded before it; only the first-line case records nothing.
        assertTrue(classes(out.resolve("EmptyIT#laterLineThrows.exec")).contains(HANDLERS), log);
        assertTrue(classes(out.resolve("EmptyIT#ok.exec")).contains(HANDLERS), log);
    }

    @Test
    @DisplayName("EE-REQ-001, EE-REQ-003: emptyExec=true writes a header-only exec and a sidecar for an empty test")
    void emptyExecWritesAHeaderOnlyExecAndASidecar(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("on");
        String log = runChild(out, tmp, ",emptyExec=true");

        for (String testId : EMPTY_TESTS) {
            assertHeaderOnlyExec(out, testId, log);
            String json = sidecar(out, testId);
            assertTrue(json.contains("\"classCount\":0"), json);
            assertTrue(json.contains("\"recordedProbes\":0"), json);
            assertTrue(json.contains("\"status\":\"complete\""), json);
            assertTrue(json.contains("\"result\":\"passed\""), json);
            assertFalse(json.contains("droppedProbes"), json);
        }
        assertHeaderOnlyExec(out, "EmptyIT#bystander", log);

        // EE-REQ-003: the sidecar says whether a request was bound to the test at all.
        assertTrue(sidecar(out, "EmptyIT#firstLineThrows").contains("\"keySource\":\"control,baggage\""),
                sidecar(out, "EmptyIT#firstLineThrows"));
        assertTrue(sidecar(out, "EmptyIT#noRequest").contains("\"keySource\":\"control\""),
                sidecar(out, "EmptyIT#noRequest"));
        // ... which is also what a request shows that a filter answered before it reached a servlet
        assertTrue(sidecar(out, "EmptyIT#rejectedByLibraryFilter").contains("\"keySource\":\"control\""),
                sidecar(out, "EmptyIT#rejectedByLibraryFilter"));

        // Tests that did record are written as before.
        assertTrue(classes(out.resolve("EmptyIT#laterLineThrows.exec")).contains(HANDLERS), log);
        assertTrue(classes(out.resolve("EmptyIT#ok.exec")).contains(HANDLERS), log);
        assertFalse(sidecar(out, "EmptyIT#ok").contains("\"recordedProbes\""), sidecar(out, "EmptyIT#ok"));
    }

    @Test
    @DisplayName("EE-REQ-004: emptyExec=true also covers a binary stop with persist and the in-process API")
    void emptyExecCoversBinaryStopAndTheInProcessApi(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("paths");
        String log = runChild(out, tmp, ",emptyExec=true");

        // binary stop: the answer stays 204 (asserted in runChild), the exec is persisted, no sidecar as before
        assertHeaderOnlyExec(out, "EmptyIT#binaryStop", log);
        assertFalse(Files.exists(out.resolve("EmptyIT#binaryStop.json")), log);
        // CoverageControl.activate/deactivate
        assertHeaderOnlyExec(out, "EmptyIT#inProcess", log);
        assertTrue(sidecar(out, "EmptyIT#inProcess").contains("\"classCount\":0"), log);
    }

    /**
     * Known limitation, pinned so that it is noticed when it changes: a request is bound to its test
     * where it enters {@code HttpServlet.service}, so a servlet filter of the application runs before
     * that point and its coverage reaches no test. With {@code emptyExec=true} such a test gets a
     * header-only exec although application code ran for it; the code shows up in the diagnostics only.
     * When filter chains are woven as well, this test must assert the opposite.
     */
    @Test
    @DisplayName("EE-REQ-005: an application filter that answers by itself is not in the test's exec (known limitation)")
    void anApplicationFilterIsOutsideTheTestsExec(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("filter");
        String log = runChild(out, tmp, ",emptyExec=true");

        assertHeaderOnlyExec(out, "EmptyIT#rejectedByAppFilter", log);
        assertTrue(sidecar(out, "EmptyIT#rejectedByAppFilter").contains("\"keySource\":\"control\""), log);
        assertTrue(classes(diagnostic(out, "_ambiguous")).contains(APP_FILTER),
                "the filter did run, and its probes went to the diagnostics\n" + log);
    }

    /**
     * The same limitation in a serial suite: with no other test running, the filter's probes are counted
     * as {@code droppedProbes} of the test, so its files are written with or without {@code emptyExec},
     * and they say that coverage was lost.
     */
    @Test
    @DisplayName("EE-REQ-005: with only this test running, the application filter shows as droppedProbes of the test")
    void withNoOtherTestRunningTheFilterCountsAsDrops(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("solo");
        String log = runChild(out, tmp, "", "solo");

        assertHeaderOnlyExec(out, "EmptyIT#rejectedByAppFilter", log);
        String json = sidecar(out, "EmptyIT#rejectedByAppFilter");
        assertTrue(json.contains("\"classCount\":0"), json);
        assertTrue(json.contains("\"recordedProbes\":0"), json);
        assertTrue(json.matches(".*\"droppedProbes\":[1-9][0-9]*.*"), json);
        assertTrue(json.contains("\"incompleteAttribution\":true"), json);
        assertTrue(classes(diagnostic(out, "_single-active")).contains(APP_FILTER), log);
        // a test whose request reached no application code still leaves no file
        assertFalse(Files.exists(out.resolve("EmptyIT#rejectedByLibraryFilter.exec")), log);
        assertFalse(Files.exists(out.resolve("EmptyIT#rejectedByLibraryFilter.json")), log);
    }

    /** The one {@code _diagnostics/<name>-<pid>-<nonce>.exec} the child wrote for {@code name}. */
    private static Path diagnostic(Path out, String name) throws Exception {
        Path dir = out.resolve("_diagnostics");
        List<Path> found = new ArrayList<Path>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, name + "-*.exec")) {
            for (Path f : files) found.add(f);
        }
        assertEquals(1, found.size(), name + " diagnostics in " + dir + ": " + found);
        return found.get(0);
    }
}
