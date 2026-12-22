package io.pjacoco.agent.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import net.bytebuddy.agent.builder.AgentBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * BSA-REQ-041: a class that matched but could not be woven is reported and the application goes on.
 * The listener is what turns such a failure from silent (no scheduled run is ever captured, nothing
 * says why) into one warning per class.
 */
class ScheduleWeaveFailuresTest {

    private final PrintStream originalErr = System.err;
    private ByteArrayOutputStream captured;

    @BeforeEach
    void captureStderr() throws Exception {
        captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, "UTF-8"));
    }

    @AfterEach
    void restoreStderr() {
        System.setErr(originalErr);
    }

    private List<String> warnings() throws Exception {
        List<String> lines = new ArrayList<String>();
        for (String line : captured.toString("UTF-8").split("\\r?\\n")) {
            if (line.contains("schedule weave failed for ")) lines.add(line);
        }
        return lines;
    }

    private static AgentBuilder.Listener listenerOf(ScheduleInboundActivator activator) {
        return activator.new WeaveFailures();
    }

    @Test
    @DisplayName("BSA-REQ-041: a weave failure is warned once per class, naming the class and the cause")
    void aFailedClassIsReportedOnce() throws Exception {
        AgentBuilder.Listener listener = listenerOf(new ScheduleInboundActivator(null));

        listener.onError("com.example.NightlyJob", null, null, false, new IllegalStateException("no class file"));
        listener.onError("com.example.NightlyJob", null, null, true, new IllegalStateException("again"));

        List<String> lines = warnings();
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("com.example.NightlyJob"), lines.get(0));
        assertTrue(lines.get(0).contains("its runs are not captured"), lines.get(0));
        assertTrue(lines.get(0).contains("no class file"), lines.get(0));
    }

    @Test
    @DisplayName("BSA-REQ-041: at most MAX_REPORTED classes are reported, and reporting never throws")
    void reportingIsCappedAndNeverThrows() throws Exception {
        AgentBuilder.Listener listener = listenerOf(new ScheduleInboundActivator(null));

        listener.onError(null, null, null, false, null);   // nothing a failing transformation hands over may throw
        for (int i = 0; i < ScheduleInboundActivator.MAX_REPORTED + 15; i++) {
            listener.onError("com.example.Job" + i, null, null, false, new RuntimeException("x"));
        }

        assertEquals(ScheduleInboundActivator.MAX_REPORTED, warnings().size());
    }

    @Test
    @DisplayName("BSA-REQ-041: with the agent log the warning goes through it (same text)")
    void theAgentLogIsUsedWhenPresent() throws Exception {
        AgentBuilder.Listener listener =
                listenerOf(new ScheduleInboundActivator(new io.pjacoco.agent.observability.AgentLog()));

        listener.onError("com.example.HourlyJob", null, null, false, new RuntimeException("boom"));

        List<String> lines = warnings();
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).startsWith("[pjacoco][WARN] schedule weave failed for com.example.HourlyJob"),
                lines.get(0));
    }
}
