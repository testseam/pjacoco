package io.pjacoco.agent.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jacoco.core.data.ExecutionData;
import org.jacoco.core.tools.ExecFileLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The application's logging configuration must not break the application once the agent is attached.
 *
 * <p>How this was found (2026-12-23, dogfooding): a Spring Boot test suite with
 * {@code logging.level.root=WARN} failed to start under the agent with
 * {@code ClassCastException: java.lang.Long cannot be cast to [Z} in {@code $jacocoInit} of the first
 * application class that was initialized after Spring set up logging. JaCoCo's {@code LoggerRuntime}
 * hands the probe array to an instrumented class through a {@code java.util.logging} call on the logger
 * {@code jacoco-runtime} at level INFO. Logback's level propagator clears that logger's level and raises
 * the root level, so the call is filtered and the class never gets its array. The released 3.0.0 agent
 * fails the same way.
 *
 * <p>The child ({@code sample.logging.JulResetChild}) does to {@code java.util.logging} what those
 * frameworks do, with the real shaded agent attached, and then uses a class for the first time.
 */
@Tag("e2e")
class LoggingConfigForkedE2E {

    private static final String P = "sample/logging/JulResetChild$";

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

    /** Runs the child with the agent; returns {exit code, log}. */
    private static Object[] runChildWith(String jvmArg, Path out, Path tmp, String... args) throws Exception {
        String agentJar = System.getProperty("pjacoco.shadedJar");
        assertTrue(agentJar != null && new File(agentJar).isFile(),
                "pjacoco.shadedJar must point at the built agent jar, got: " + agentJar);
        File log = tmp.resolve("child-" + out.getFileName() + ".log").toFile();
        List<String> cmd = new ArrayList<String>();
        cmd.add(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java");
        cmd.add("-javaagent:" + agentJar + "=control=false,destfile=" + out + ",includes=sample.logging.JulResetChild*");
        if (jvmArg != null) cmd.add(jvmArg);
        cmd.add("-cp");
        cmd.add(childClasspath());
        cmd.add("sample.logging.JulResetChild");
        for (String arg : args) cmd.add(arg);
        Process child = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log).start();
        boolean exited;
        try {
            exited = child.waitFor(60, TimeUnit.SECONDS);
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
        String text = new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
        assertTrue(exited, "child did not exit: " + text);
        return new Object[] {Integer.valueOf(child.exitValue()), text};
    }

    private static Set<String> coveredClasses(Path exec) throws Exception {
        ExecFileLoader loader = new ExecFileLoader();
        loader.load(exec.toFile());
        Set<String> names = new HashSet<String>();
        for (ExecutionData d : loader.getExecutionDataStore().getContents()) {
            if (d.hasHits()) names.add(d.getName());
        }
        return names;
    }

    /** The application ends normally, nothing is warned about, and the classes it used last are covered. */
    private static void assertRunsAndIsCovered(String manager, Path tmp, int sum, String covered, String... args)
            throws Exception {
        Path out = tmp.resolve("cov");
        Object[] result = runChildWith(manager == null ? null : "-Djava.util.logging.manager=sample.logging." + manager,
                out, tmp, args);
        String log = (String) result[1];
        assertEquals(0, ((Integer) result[0]).intValue(), log);
        assertTrue(log.contains("CHILD_DONE sum=" + sum), log);
        assertTrue(!log.contains("[WARN]"), log);
        assertTrue(coveredClasses(out.resolve("aggregate.exec")).contains(P + covered), log);
    }

    @Test
    @DisplayName("BSA-REQ-043: JUL levels reset and the root level raised")
    void anApplicationThatResetsJulLevelsAndRaisesTheRootLevelStillRuns(@TempDir Path tmp) throws Exception {
        assertRunsAndIsCovered(null, tmp, 3, "AfterLevelReset", "levels");
    }

    @Test
    @DisplayName("BSA-REQ-043: LogManager.reset()")
    void anApplicationThatResetsTheLogManagerStillRuns(@TempDir Path tmp) throws Exception {
        assertRunsAndIsCovered(null, tmp, 4, "AfterManagerReset", "manager");
    }

    @Test
    @DisplayName("BSA-REQ-043: both together")
    void bothChangesTogetherStillRun(@TempDir Path tmp) throws Exception {
        assertRunsAndIsCovered(null, tmp, 6, "AfterManagerReset", "levels", "manager");
    }

    /** JBoss LogManager and the Log4j JUL bridge: {@code addLogger} always answers false. */
    @Test
    @DisplayName("BSA-REQ-043: a LogManager that accepts no logger")
    void aLogManagerThatAcceptsNoLoggerDoesNotMatter(@TempDir Path tmp) throws Exception {
        assertRunsAndIsCovered("RefusingLogManager", tmp, 3, "AfterLevelReset", "levels");
    }

    /** Tomcat's JULI: a thread with a web application's context loader gets loggers of its own. */
    @Test
    @DisplayName("BSA-REQ-043: loggers per context class loader")
    void aLogManagerWithLoggersPerContextLoaderDoesNotMatter(@TempDir Path tmp) throws Exception {
        assertRunsAndIsCovered("PerContextLoaderLogManager", tmp, 5, "AfterContextLoaderSwitch", "contextloader");
    }

    @Test
    @DisplayName("BSA-REQ-043: the default LogManager, left alone")
    void theDefaultLogManagerGivesNoWarning(@TempDir Path tmp) throws Exception {
        assertRunsAndIsCovered(null, tmp, 1, "BeforeAnyChange");
    }
}
