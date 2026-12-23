package io.pjacoco.agent.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * BSA-REQ-023: a test that asks for scheduled-run coverage on an agent without {@code scheduleCapture}
 * gets nothing. That used to be silent; the agent now says so once.
 */
class ScheduledClaimWithoutCaptureTest {

    @TempDir Path out;
    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
    private PrintStream originalErr;
    private TestStoreRegistry registry;

    @BeforeEach
    void wire() throws Exception {
        originalErr = System.err;
        System.setErr(new PrintStream(captured, true, "UTF-8"));
        registry = new TestStoreRegistry(out, new ExecWriter(), new Metrics(), new AgentLog(),
                false, 100, System::currentTimeMillis, false);
    }

    @AfterEach
    void restore() {
        System.setErr(originalErr);
    }

    private int warnings() throws Exception {
        int count = 0;
        for (String line : captured.toString("UTF-8").split("\n")) {
            if (line.contains("[WARN]") && line.contains("scheduleCapture")) count++;
        }
        return count;
    }

    @Test
    @DisplayName("BSA-REQ-023: a claim on an agent without scheduleCapture is warned once per JVM")
    void aClaimWithoutCaptureIsWarnedOncePerJvm() throws Exception {
        registry.start("T1", null, null);
        registry.start("T2", null, null);

        assertTrue(registry.claimScheduled("T1"), "the claim itself still succeeds");
        assertTrue(registry.claimScheduled("T2"));

        assertEquals(1, warnings(), captured.toString("UTF-8"));
        assertTrue(captured.toString("UTF-8").contains("scheduleCapture=true"), "says how to fix it");
    }

    @Test
    @DisplayName("BSA-REQ-023: a claim on an agent with scheduleCapture is not warned")
    void aClaimWithCaptureIsNotWarned() throws Exception {
        registry.setScheduleAttribution(new io.pjacoco.agent.schedule.ScheduleAttribution() {
            public void onTestClosing(TestStore store, long nowMillis, boolean explicitStop) { }
        });
        registry.start("T1", null, null);

        assertTrue(registry.claimScheduled("T1"));

        assertEquals(0, warnings(), captured.toString("UTF-8"));
    }

    @Test
    @DisplayName("BSA-REQ-023: a claim that arrives before a configured capture is wired is not warned")
    void aClaimBeforeAConfiguredCaptureIsWiredIsNotWarned() throws Exception {
        // The control endpoint answers before the recorder is wired into the registry (agent start-up).
        registry.scheduleCaptureConfigured();
        registry.start("T1", null, null);

        assertTrue(registry.claimScheduled("T1"));

        assertEquals(0, warnings(), "scheduleCapture=true was given: " + captured.toString("UTF-8"));
    }

    @Test
    @DisplayName("BSA-REQ-023: a claim for a test that is not running is not warned")
    void aClaimForAnUnknownTestIsNotWarned() throws Exception {
        assertFalse(registry.claimScheduled("never-started"));

        assertEquals(0, warnings(), captured.toString("UTF-8"));
    }
}
