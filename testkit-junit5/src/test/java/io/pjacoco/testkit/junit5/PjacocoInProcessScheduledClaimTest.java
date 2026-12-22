package io.pjacoco.testkit.junit5;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

import io.pjacoco.agent.api.CoverageControl;
import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.Mockito;

/**
 * The in-process JUnit 5 path of the scheduled-run opt-in: a test marked {@link CoversScheduled} claims
 * scheduled coverage on the agent right after it is activated. The agent here is the recording
 * {@link CoverageControl} double of this module's test tree.
 */
class PjacocoInProcessScheduledClaimTest {

    private static final String PREFIX = PjacocoInProcessScheduledClaimTest.class.getName() + "#";

    @SuppressWarnings("unused")
    void plain() { }

    @CoversScheduled
    @SuppressWarnings("unused")
    void marked() { }

    @CoversScheduled
    static class MarkedSuite {
        @SuppressWarnings("unused")
        void anyMethod() { }
    }

    @BeforeEach
    void agentIsReady() {
        CoverageControl.ready = true;
        CoverageControl.CALLS.clear();
    }

    @AfterEach
    void agentIsGone() {
        CoverageControl.ready = false;
        CoverageControl.CALLS.clear();
    }

    private static ExtensionContext contextFor(Class<?> testClass, String method) throws Exception {
        ExtensionContext ctx = Mockito.mock(ExtensionContext.class);
        Mockito.<Class<?>>when(ctx.getRequiredTestClass()).thenReturn(testClass);
        when(ctx.getRequiredTestMethod()).thenReturn(testClass.getDeclaredMethod(method));
        when(ctx.getExecutionException()).thenReturn(Optional.<Throwable>empty());
        return ctx;
    }

    @Test
    @DisplayName("BSA-REQ-021: a marked in-process test claims scheduled coverage after it is activated")
    void aMarkedTestClaimsAfterActivate() throws Exception {
        PjacocoInProcessExtension extension = new PjacocoInProcessExtension();
        ExtensionContext ctx = contextFor(PjacocoInProcessScheduledClaimTest.class, "marked");

        extension.beforeEach(ctx);
        extension.afterEach(ctx);

        assertEquals(Arrays.asList(
                "activate " + PREFIX + "marked",
                "claimScheduled " + PREFIX + "marked",
                "deactivate " + PREFIX + "marked passed"), CoverageControl.CALLS);
    }

    @Test
    @DisplayName("BSA-REQ-021: a method of a marked class claims too")
    void aMethodOfAMarkedClassClaims() throws Exception {
        PjacocoInProcessExtension extension = new PjacocoInProcessExtension();
        String testId = MarkedSuite.class.getName() + "#anyMethod";

        extension.beforeEach(contextFor(MarkedSuite.class, "anyMethod"));

        assertEquals(Arrays.asList("activate " + testId, "claimScheduled " + testId), CoverageControl.CALLS);
    }

    @Test
    @DisplayName("BSA-REQ-021: an unmarked in-process test never claims")
    void anUnmarkedTestDoesNotClaim() throws Exception {
        PjacocoInProcessExtension extension = new PjacocoInProcessExtension();
        ExtensionContext ctx = contextFor(PjacocoInProcessScheduledClaimTest.class, "plain");

        extension.beforeEach(ctx);
        extension.afterEach(ctx);

        assertEquals(Arrays.asList(
                "activate " + PREFIX + "plain",
                "deactivate " + PREFIX + "plain passed"), CoverageControl.CALLS);
    }
}
