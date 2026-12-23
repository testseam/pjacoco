package io.pjacoco.agent.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.observability.AgentLog;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jacoco.core.runtime.IRuntime;
import org.jacoco.core.runtime.LoggerRuntime;
import org.jacoco.core.runtime.RuntimeData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * The last resort of {@link ProbeRuntimes}. The normal choices need a real {@code Instrumentation} in a
 * fresh JVM and are covered by every forked E2E ({@code LoggingConfigForkedE2E} for the reason they exist).
 */
@ResourceLock(Resources.SYSTEM_ERR)
class ProbeRuntimesTest {

    @Test
    @DisplayName("BSA-REQ-043: without a usable JDK class the agent still starts, and says so")
    void withoutAUsableJdkClassTheLoggerRuntimeIsStartedAndReported() throws Exception {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, "UTF-8"));
        RuntimeData data = new RuntimeData();
        IRuntime runtime;
        try {
            runtime = ProbeRuntimes.start(null, data, new AgentLog());
        } finally {
            System.setErr(originalErr);
        }
        try {
            assertTrue(runtime instanceof LoggerRuntime, String.valueOf(runtime));
            assertTrue(captured.toString("UTF-8").contains("[WARN]")
                    && captured.toString("UTF-8").contains("java.util.logging"), captured.toString("UTF-8"));

            // started: the request an instrumented class makes is answered with a probe array
            Object[] request = new Object[] {Long.valueOf(42L), "com/example/A", Integer.valueOf(3)};
            String key = channelKey(runtime);
            Logger.getLogger("jacoco-runtime").log(Level.INFO, key, request);
            assertEquals(3, ((boolean[]) request[0]).length);
        } finally {
            runtime.shutdown();
        }
    }

    /** The runtime's private message key; generated code has it as a constant. */
    private static String channelKey(IRuntime runtime) throws Exception {
        java.lang.reflect.Field key = LoggerRuntime.class.getDeclaredField("key");
        key.setAccessible(true);
        return (String) key.get(runtime);
    }
}
