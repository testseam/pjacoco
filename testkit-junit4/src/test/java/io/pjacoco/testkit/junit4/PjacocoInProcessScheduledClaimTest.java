package io.pjacoco.testkit.junit4;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.pjacoco.agent.api.CoverageControl;
import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.runner.Description;
import org.junit.runners.model.Statement;

/** What {@link PjacocoInProcessRule} asks the agent to do, seen through a stand-in for its control facade. */
class PjacocoInProcessScheduledClaimTest {

    @CoversScheduled static class Marked { }
    static class Unmarked { }

    @BeforeEach
    void ready() {
        CoverageControl.CALLS.clear();
        CoverageControl.ready = true;
    }

    @AfterEach
    void notReady() {
        CoverageControl.ready = false;
        CoverageControl.CALLS.clear();
    }

    private static void run(Class<?> testClass) throws Throwable {
        new PjacocoInProcessRule().apply(new Statement() { public void evaluate() { } },
                Description.createTestDescription(testClass, "m")).evaluate();
    }

    @Test
    @DisplayName("BSA-REQ-026: PjacocoInProcessRule claims scheduled coverage for a marked test, after activating it")
    void aMarkedTestClaims() throws Throwable {
        run(Marked.class);
        String id = Marked.class.getName() + "#m";
        assertEquals(Arrays.asList("activate " + id, "claimScheduled " + id, "deactivate " + id + " passed"),
                CoverageControl.CALLS);
    }

    @Test
    @DisplayName("BSA-REQ-026: PjacocoInProcessRule claims nothing for an unmarked test")
    void anUnmarkedTestDoesNot() throws Throwable {
        run(Unmarked.class);
        String id = Unmarked.class.getName() + "#m";
        assertEquals(Arrays.asList("activate " + id, "deactivate " + id + " passed"), CoverageControl.CALLS);
    }
}
