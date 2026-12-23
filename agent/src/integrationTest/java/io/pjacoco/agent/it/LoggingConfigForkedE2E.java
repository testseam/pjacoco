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
    private static Object[] runChild(Path out, Path tmp, String... args) throws Exception {
        return runChildWith(null, out, tmp, args);
    }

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

    @Test
    void anApplicationThatResetsJulLevelsAndRaisesTheRootLevelStillRuns(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("cov-levels");

        Object[] result = runChild(out, tmp, "levels");

        assertEquals(0, ((Integer) result[0]).intValue(), (String) result[1]);
        assertTrue(((String) result[1]).contains("CHILD_DONE sum=3"), (String) result[1]);
        assertTrue(coveredClasses(out.resolve("aggregate.exec")).contains(P + "AfterLevelReset"),
                "the class initialized after the change is still covered: " + result[1]);
    }

    @Test
    void anApplicationThatResetsTheLogManagerStillRuns(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("cov-manager");

        Object[] result = runChild(out, tmp, "manager");

        assertEquals(0, ((Integer) result[0]).intValue(), (String) result[1]);
        assertTrue(((String) result[1]).contains("CHILD_DONE sum=4"), (String) result[1]);
        assertTrue(coveredClasses(out.resolve("aggregate.exec")).contains(P + "AfterManagerReset"),
                "the class initialized after the reset is still covered: " + result[1]);
    }

    @Test
    void bothChangesTogetherStillRun(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("cov-both");

        Object[] result = runChild(out, tmp, "levels", "manager");

        assertEquals(0, ((Integer) result[0]).intValue(), (String) result[1]);
        assertTrue(((String) result[1]).contains("CHILD_DONE sum=6"), (String) result[1]);
    }

    /**
     * JBoss LogManager and the Log4j JUL bridge never accept a logger from outside ({@code addLogger}
     * always answers false), so the agent cannot put its own logger in place. It must say so with the
     * manager's name, not claim that a logger of that name already existed, and the application must run
     * as it did before the fix.
     */
    @Test
    void aLogManagerThatAcceptsNoLoggerIsNamedInTheWarningAndTheApplicationRuns(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("cov-refusing");

        Object[] result = runChildWith("-Djava.util.logging.manager=sample.logging.RefusingLogManager", out, tmp);

        String log = (String) result[1];
        assertEquals(0, ((Integer) result[0]).intValue(), log);
        assertTrue(log.contains("CHILD_DONE sum=1"), log);
        int warnings = 0;
        for (String line : log.split("\n")) {
            if (line.contains("[pjacoco][WARN]") && line.contains("jacoco-runtime")) {
                warnings++;
                assertTrue(line.contains("sample.logging.RefusingLogManager"), "names the manager: " + line);
            }
        }
        assertEquals(1, warnings, log);
    }

    @Test
    void theDefaultLogManagerGivesNoWarning(@TempDir Path tmp) throws Exception {
        Object[] result = runChild(tmp.resolve("cov-default"), tmp);

        assertEquals(0, ((Integer) result[0]).intValue(), (String) result[1]);
        assertTrue(!((String) result[1]).contains("[WARN]"), (String) result[1]);
    }
}
