package io.pjacoco.agent.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.junit.jupiter.api.Test;

/**
 * The logger behind JaCoCo's {@code LoggerRuntime} must keep delivering whatever the application does to
 * {@code java.util.logging}. {@code LoggingConfigForkedE2E} shows the failure in a real JVM; these tests
 * pin the properties that prevent it. The logger is used directly, not through the LogManager, so
 * the tests do not depend on which logger another test registered under the same name.
 */
class ChannelLoggerTest {

    private static final class Collecting extends Handler {
        final List<LogRecord> records = new ArrayList<LogRecord>();
        @Override public void publish(LogRecord record) { records.add(record); }
        @Override public void flush() { }
        @Override public void close() { }
    }

    private static ProbeInstrumentation.ChannelLogger channelWith(Collecting handler) {
        ProbeInstrumentation.ChannelLogger channel = new ProbeInstrumentation.ChannelLogger();
        channel.setUseParentHandlers(false);
        channel.addHandler(handler);
        return channel;
    }

    @Test
    void aClearedOrRaisedLevelDoesNotStopTheRequest() {
        Collecting handler = new Collecting();
        ProbeInstrumentation.ChannelLogger channel = channelWith(handler);

        channel.setLevel(null);            // what Logback's level propagator does to every JUL logger
        channel.setLevel(Level.OFF);
        Object[] args = new Object[] {Long.valueOf(1L), "com/example/A", Integer.valueOf(3)};
        channel.log(Level.INFO, "key", args);   // the call $jacocoInit makes

        assertEquals(1, handler.records.size(), "the INFO record still reaches the runtime's handler");
        assertTrue(handler.records.get(0).getParameters() == args, "with the very array the class reads back");
    }

    @Test
    void aParentAboveInfoDoesNotStopTheRequest() {
        Collecting handler = new Collecting();
        ProbeInstrumentation.ChannelLogger channel = channelWith(handler);
        java.util.logging.Logger parent = java.util.logging.Logger.getAnonymousLogger();
        parent.setLevel(Level.SEVERE);
        channel.setParent(parent);

        channel.log(Level.INFO, "key", new Object[3]);

        assertEquals(1, handler.records.size());
    }

    @Test
    void handlersAreNotPinned() {
        // JaCoCo's own handler re-adds itself in close(), which is how it survives LogManager.reset().
        // If the logger also refused to remove it, the handler would be registered twice and would
        // answer one request twice (seen as "[Z cannot be cast to Long" in RuntimeData.getProbes).
        Collecting handler = new Collecting();
        ProbeInstrumentation.ChannelLogger channel = channelWith(handler);

        channel.removeHandler(handler);
        channel.log(Level.INFO, "key", new Object[3]);

        assertEquals(0, handler.records.size());
    }
}
