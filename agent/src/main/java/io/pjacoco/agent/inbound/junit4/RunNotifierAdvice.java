package io.pjacoco.agent.inbound.junit4;

import net.bytebuddy.asm.Advice;

/**
 * Woven into {@code org.junit.runner.notification.RunNotifier}: {@code ParentRunner.runLeaf} reports a
 * test's start, failure and failed assumption there, on the thread that runs it. The calls set the result
 * that {@link RunLeafAdvice} writes when the test ends.
 */
final class RunNotifierAdvice {

    private RunNotifierAdvice() {}

    static final class Started {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        static void enter(@Advice.Argument(0) Object description) { RunLeafAdvice.testStarted(description); }
    }

    static final class Failed {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        static void enter(@Advice.Argument(0) Object failure) { RunLeafAdvice.testFailed(failure); }
    }

    static final class AssumptionFailed {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        static void enter(@Advice.Argument(0) Object failure) { RunLeafAdvice.testSkipped(failure); }
    }
}
