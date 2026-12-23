package io.pjacoco.agent.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.context.CoverageContext;
import io.pjacoco.agent.inbound.messaging.MessagingAdvice;
import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** BSA-REQ-007: a test key the agent refuses leaves a line in the log that says what happened. */
class RefusedKeyWarningTest {

    /** Spring messaging's shape: {@code getHeaders()} returning a Map. */
    public static final class Message {
        private final String key;
        Message(String key) { this.key = key; }
        public Map<String, Object> getHeaders() { return Collections.<String, Object>singletonMap("x-test-id", key); }
    }

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
    private PrintStream originalErr;
    private Metrics metrics;

    @BeforeEach
    void wire(@TempDir Path out) throws Exception {
        originalErr = System.err;
        System.setErr(new PrintStream(captured, true, "UTF-8"));
        metrics = new Metrics();
        MessagingAdvice.registry = new TestStoreRegistry(out, new ExecWriter(), metrics, new AgentLog(),
                false, 100, System::currentTimeMillis, false);
        MessagingAdvice.metrics = metrics;
        MessagingAdvice.testKeyHeader = "x-test-id";
    }

    @AfterEach
    void unwire() {
        System.setErr(originalErr);
        MessagingAdvice.registry = null;
        MessagingAdvice.metrics = null;
        MessagingAdvice.testKeyHeader = null;
        CoverageContext.clear();
    }

    private String log() throws Exception { return captured.toString("UTF-8"); }

    @Test
    @DisplayName("BSA-REQ-007: a key that looks like a path is reported, printable and shortened")
    void aPathLikeKeyIsReported() throws Exception {
        MessagingAdvice.deactivate(MessagingAdvice.activate(new Message("../evil\n[pjacoco] forged line")));
        MessagingAdvice.deactivateBatch(MessagingAdvice.activateBatch(Arrays.asList(new Message("a/b"))));

        assertEquals(2L, metrics.unsafeTestKeys.get());
        String[] lines = log().trim().split("\n");
        assertEquals(2, lines.length, log());
        assertTrue(lines[0].startsWith("[pjacoco][WARN]") && lines[0].contains("../evil"), lines[0]);
        assertTrue(lines[1].contains("a/b"), lines[1]);

        captured.reset();
        StringBuilder longKey = new StringBuilder("/");
        for (int i = 0; i < 500; i++) longKey.append('k');
        MessagingAdvice.deactivate(MessagingAdvice.activate(new Message(longKey.toString())));
        assertTrue(log().contains(longKey.substring(0, 120) + "...'"), log());
        assertTrue(!log().contains(longKey.substring(0, 121)), log());
    }

    @Test
    @DisplayName("BSA-REQ-007: a key without a running test is reported without calling it a request")
    void aKeyWithoutARunningTestIsReported() throws Exception {
        TestStoreRegistry registry = MessagingAdvice.registry;
        registry.start("T", null, null);
        registry.stop("T", "passed");

        MessagingAdvice.deactivate(MessagingAdvice.activate(new Message("T")));

        assertTrue(log().contains("[WARN]") && log().contains("'T'") && log().contains("already stopped"), log());
        assertTrue(!log().contains("request"), log());
    }
}
