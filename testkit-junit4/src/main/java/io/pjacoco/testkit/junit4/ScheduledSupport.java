package io.pjacoco.testkit.junit4;

import org.junit.runner.Description;

/** Whether a test is marked {@link CoversScheduled}: on the method, its class, or an enclosing class. */
final class ScheduledSupport {

    private ScheduledSupport() {}

    static boolean coversScheduled(Description description) {
        try {
            if (description.getAnnotation(CoversScheduled.class) != null) {
                return true;
            }
            for (Class<?> c = description.getTestClass(); c != null; c = c.getEnclosingClass()) {
                if (c.isAnnotationPresent(CoversScheduled.class)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;   // routing must never break a test
        }
    }
}
