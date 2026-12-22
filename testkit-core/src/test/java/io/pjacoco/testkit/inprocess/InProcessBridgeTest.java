package io.pjacoco.testkit.inprocess;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InProcessBridgeTest {

    @Test
    void notAvailableWhenAgentClassAbsent() {
        // CoverageControl is not on the testkit's test classpath.
        assertFalse(InProcessBridge.available(), "no agent on classpath -> not available");
    }

    @Test
    void activateAndDeactivateAreNoOpAndNeverThrowWhenAbsent() {
        assertDoesNotThrow(() -> {
            InProcessBridge.activate("com.x.T#m", null);
            InProcessBridge.deactivate("com.x.T#m", "passed");
        });
    }

    // ---- BSA-REQ-042: claimScheduled is optional, the three contract methods are not ----

    /** The control class of an agent from before the scheduled-run cycle. */
    public static final class OlderControl {
        public static boolean isReady() { return true; }
        public static void activate(String testId, String shardId) { }
        public static void deactivate(String testId, String result) { }
    }

    public static final class CurrentControl {
        static final java.util.concurrent.atomic.AtomicReference<String> CLAIMED =
                new java.util.concurrent.atomic.AtomicReference<String>();
        public static boolean isReady() { return true; }
        public static void activate(String testId, String shardId) { }
        public static void deactivate(String testId, String result) { }
        public static void claimScheduled(String testId) { CLAIMED.set(testId); }
    }

    public static final class BrokenControl {
        public static boolean isReady() { return true; }
    }

    @Test
    @DisplayName("BSA-REQ-042: an agent without claimScheduled keeps isReady/activate/deactivate")
    void anOlderAgentWithoutClaimScheduledKeepsItsContractMethods() throws Exception {
        java.lang.reflect.Method[] handles = InProcessBridge.bind(OlderControl.class);
        org.junit.jupiter.api.Assertions.assertNotNull(handles[0], "isReady");
        org.junit.jupiter.api.Assertions.assertNotNull(handles[1], "activate");
        org.junit.jupiter.api.Assertions.assertNotNull(handles[2], "deactivate");
        org.junit.jupiter.api.Assertions.assertNull(handles[3], "claimScheduled is absent, not fatal");
    }

    @Test
    @DisplayName("BSA-REQ-042: a current agent also exposes claimScheduled")
    void aCurrentAgentExposesClaimScheduled() throws Exception {
        java.lang.reflect.Method[] handles = InProcessBridge.bind(CurrentControl.class);
        handles[3].invoke(null, "com.x.T#m");
        org.junit.jupiter.api.Assertions.assertEquals("com.x.T#m", CurrentControl.CLAIMED.get());
    }

    @Test
    @DisplayName("BSA-REQ-042: a missing contract method still disables the bridge")
    void aMissingContractMethodStillDisablesTheBridge() {
        org.junit.jupiter.api.Assertions.assertThrows(NoSuchMethodException.class,
                () -> InProcessBridge.bind(BrokenControl.class));
    }

    @Test
    @DisplayName("BSA-REQ-042: claimScheduled is a no-op and never throws without an agent")
    void claimScheduledIsANoOpAndNeverThrowsWhenAbsent() {
        assertDoesNotThrow(() -> InProcessBridge.claimScheduled("com.x.T#m"));
    }
}
