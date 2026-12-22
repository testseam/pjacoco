package io.pjacoco.agent.api;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Test double with the name and the static methods of the agent's control facade, which
 * {@code InProcessBridge} looks up by name. It records the calls so a test can check what the JUnit 5
 * in-process extension asks the agent to do. Not ready by default, so every other test in this module
 * still sees "no agent".
 */
public final class CoverageControl {

    public static final List<String> CALLS = new CopyOnWriteArrayList<String>();
    public static volatile boolean ready;

    private CoverageControl() {}

    public static boolean isReady() {
        return ready;
    }

    public static void activate(String testId, String shardId) {
        CALLS.add("activate " + testId);
    }

    public static void deactivate(String testId, String result) {
        CALLS.add("deactivate " + testId + " " + result);
    }

    public static void claimScheduled(String testId) {
        CALLS.add("claimScheduled " + testId);
    }
}
