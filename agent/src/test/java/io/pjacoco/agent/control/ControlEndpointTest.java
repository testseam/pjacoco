package io.pjacoco.agent.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.AgentOptions;
import io.pjacoco.agent.mapping.TestIdMappingRegistry;
import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import io.pjacoco.agent.store.TestStoreRegistry;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ControlEndpointTest {
    private TestStoreRegistry registry;
    private ControlEndpoint endpoint;
    private int port;

    @BeforeEach
    void setUp(@TempDir Path dir) throws Exception {
        final AtomicLong clock = new AtomicLong(1000L);
        registry = new TestStoreRegistry(dir, new ExecWriter(), new Metrics(), new AgentLog(),
                false, 100, new java.util.function.LongSupplier() {
                    public long getAsLong() { return clock.get(); }
                });
        endpoint = new ControlEndpoint(registry, new TestIdMappingRegistry(1000),
                new ExecWriter(), AgentOptions.empty(), "127.0.0.1", 0);   // 0 = ephemeral
        port = endpoint.start();
    }

    @AfterEach
    void tearDown() { endpoint.stop(); }

    private int post(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        OutputStream os = c.getOutputStream();
        os.write(new byte[0]);
        os.close();
        return c.getResponseCode();
    }

    @Test
    void startThenStopRoundTrip() throws Exception {
        assertEquals(200, post("/__coverage__/test/start?testId=T1&shardId=s1&commitSha=sha"));
        assertNotNull(registry.active("T1"));
        assertEquals(200, post("/__coverage__/test/stop?testId=T1&result=passed"));
        assertNull(registry.active("T1"));
    }

    @Test
    void missingTestIdIs400() throws Exception {
        assertEquals(400, post("/__coverage__/test/start"));
    }

    // BSA-REQ-021: start?scheduled=true marks the test as taking scheduled-run coverage
    @Test
    @DisplayName("BSA-REQ-021: start?scheduled=true claims scheduled coverage for the test")
    void startWithScheduledFlagClaimsScheduledCoverage() throws Exception {
        assertEquals(200, post("/__coverage__/test/start?testId=Sched&scheduled=true"));
        assertEquals(200, post("/__coverage__/test/start?testId=Plain"));
        assertEquals(200, post("/__coverage__/test/start?testId=Off&scheduled=false"));
        org.junit.jupiter.api.Assertions.assertTrue(registry.peek("Sched").claimsScheduled());
        org.junit.jupiter.api.Assertions.assertFalse(registry.peek("Plain").claimsScheduled());
        org.junit.jupiter.api.Assertions.assertFalse(registry.peek("Off").claimsScheduled());
    }

    @Test
    @DisplayName("BSA-REQ-023: start?scheduled=true without scheduleCapture still answers 200 and is warned about once")
    void aScheduledStartWithoutCaptureAnswers200AndIsWarnedOnce() throws Exception {
        java.io.PrintStream originalErr = System.err;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        System.setErr(new java.io.PrintStream(captured, true, "UTF-8"));
        try {
            assertEquals(200, post("/__coverage__/test/start?testId=W1&scheduled=true"));
            assertEquals(200, post("/__coverage__/test/start?testId=W2&scheduled=true"));
            assertEquals(200, post("/__coverage__/test/stop?testId=W1&result=passed"));
        } finally {
            System.setErr(originalErr);
        }
        int warnings = 0;
        for (String line : captured.toString("UTF-8").split("\n")) {
            if (line.contains("[WARN]") && line.contains("scheduleCapture")) warnings++;
        }
        assertEquals(1, warnings, captured.toString("UTF-8"));
    }

    @Test
    @DisplayName("BSA-REQ-025: a value of scheduled other than true or false is refused and starts nothing")
    void anUnknownScheduledValueIs400AndStartsNothing() throws Exception {
        for (String value : new String[] {"yes", "1", "ture", ""}) {
            assertEquals(400, post("/__coverage__/test/start?testId=S1&scheduled=" + value), "'" + value + "'");
            assertNull(registry.peek("S1"), "'" + value + "'");
        }
        assertEquals(200, post("/__coverage__/test/start?testId=S1&scheduled=TRUE"));
        assertTrue(registry.peek("S1").claimsScheduled());
        assertEquals(200, post("/__coverage__/test/start?testId=S2"));
    }
}
