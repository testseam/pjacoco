package io.pjacoco.agent.schedule;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** BSA-REQ-041: naming a scheduled run, and the advice entry points, never throw into the job. */
class ScheduleAdviceNamesTest {

    /** Looks like a ScheduledMethodRunnable whose accessors fail. */
    public static final class BrokenRunnable {
        public Object getMethod() { throw new IllegalStateException("proxy is gone"); }
        public Object getTarget() { throw new IllegalStateException("proxy is gone"); }
    }

    /** Looks like a JobExecutionContext whose job detail cannot be read. */
    public static final class BrokenContext {
        public Object getJobDetail() { throw new IllegalStateException("scheduler shut down"); }
    }

    @AfterEach
    void noRecorder() {
        ScheduleAdvice.recorder = null;
    }

    @Test
    @DisplayName("BSA-REQ-041: a runnable whose method and target cannot be read is named after its class")
    void anUnreadableRunnableIsNamedAfterItsClass() {
        assertEquals(BrokenRunnable.class.getName(), ScheduleAdvice.springJobName(new BrokenRunnable()));
        assertNull(ScheduleAdvice.springJobName(null));
    }

    @Test
    @DisplayName("BSA-REQ-041: a Quartz context that cannot be read names the run after the job class")
    void anUnreadableQuartzContextFallsBackToTheJobClass() {
        Object job = new Object();
        assertEquals(job.getClass().getName(), ScheduleAdvice.quartzJobName(job, new BrokenContext()));
        assertNull(ScheduleAdvice.quartzJobName(null, null));
    }

    @Test
    @DisplayName("BSA-REQ-041: ending a run that was never begun, or with a foreign token, does nothing")
    void exitToleratesAnything() {
        assertDoesNotThrow(() -> ScheduleAdvice.exit(null));
        assertDoesNotThrow(() -> ScheduleAdvice.exit("not a run"));
    }
}
