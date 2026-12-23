package io.pjacoco.agent.inbound.junit4;

import io.pjacoco.agent.api.CoverageControl;
import java.lang.reflect.Method;
import net.bytebuddy.asm.Advice;

/**
 * Woven into {@code org.junit.runners.ParentRunner.runLeaf(Statement, Description, RunNotifier)} — the
 * single choke point that runs one leaf test (its {@code @Before}/{@code @Test}/{@code @After}/rules)
 * via {@code statement.evaluate()} INLINE on the calling thread. The {@code Description} is read
 * reflectively (no JUnit 4 dependency on the agent, like {@code ServletAdvice} reading the baggage
 * header). {@code activate}/{@code deactivate} are extracted as static methods for unit testing.
 *
 * <p>{@code runLeaf} catches all test exceptions internally, so the result comes from what it tells the
 * {@code RunNotifier} on the same thread ({@link RunNotifierAdvice}): passed, failed or skipped. If the
 * notifier did not report the start (an unusual subclass), the result stays {@code "unknown"}.
 *
 * <p>A test marked {@code @CoversScheduled} of the JUnit 4 testkit (by name; the agent has no dependency
 * on it) also claims the coverage of scheduled runs. {@code @Test(timeout)}/{@code @Rule Timeout} run the body on a NEW thread, so such
 * tests are silently empty under this path (documented limitation).
 *
 * <p>Cross-path limitation: if a test under this zero-touch path makes a SYNCHRONOUS in-process servlet
 * call on the test thread, the servlet advice clears the per-thread coverage context on servlet exit, so
 * the remainder of that test records nothing. Set {@code junit4Auto=false} for such suites, or keep the
 * servlet (black-box) path in a separate task.
 */
public final class RunLeafAdvice {

    private static final String SCHEDULED_MARK = "io.pjacoco.testkit.junit4.CoversScheduled";

    /** The test {@code runLeaf} is running on this thread: {its Description, its result so far or null}. */
    private static final ThreadLocal<Object[]> CURRENT = new ThreadLocal<Object[]>();

    private RunLeafAdvice() {}

    /** @return the enclosing test, for {@link #end} (a test may run JUnit itself on its own thread) */
    public static Object[] begin(Object description) {
        Object[] enclosing = CURRENT.get();
        CURRENT.set(new Object[] {description, null});
        activate(description);
        return enclosing;
    }

    public static void end(Object description, Object[] enclosing) {
        deactivate(description);
        if (enclosing == null) CURRENT.remove();
        else CURRENT.set(enclosing);
    }

    public static void testStarted(Object description) { report(description, "passed"); }

    public static void testFailed(Object failure) { report(descriptionOf(failure), "failed"); }

    /** A failed assumption. */
    public static void testSkipped(Object failure) { report(descriptionOf(failure), "skipped"); }

    /**
     * Takes a notification only if it is about the test {@code runLeaf} is running here. A test that runs
     * JUnit itself also sees the notifications of the inner run, and not all of those come from an inner
     * {@code runLeaf} (an invalid test class, {@code @BeforeClass}, a JUnit 3 test). A failure stands.
     */
    private static void report(Object description, String result) {
        Object[] current = CURRENT.get();
        if (current != null && description != null && description.equals(current[0]) && !"failed".equals(current[1])) {
            current[1] = result;
        }
    }

    private static Object descriptionOf(Object failure) {
        try {
            return failure.getClass().getMethod("getDescription").invoke(failure);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void activate(Object description) {
        try {
            String id = testId(description);
            if (id != null) {
                CoverageControl.activate(id, null);
                if (coversScheduled(description)) CoverageControl.claimScheduled(id);
            }
        } catch (Throwable ignored) {
            // never disturb the test runner
        }
    }

    public static void deactivate(Object description) {
        try {
            String id = testId(description);
            if (id != null) {
                Object[] current = CURRENT.get();
                CoverageControl.deactivate(id, current == null || current[1] == null ? "unknown" : (String) current[1]);
            }
        } catch (Throwable ignored) {
            // never disturb the test runner
        }
    }

    /** Whether the test method, its class or an enclosing class carries {@link #SCHEDULED_MARK}. */
    private static boolean coversScheduled(Object description) {
        try {
            Object onMethod = description.getClass().getMethod("getAnnotations").invoke(description);
            for (Object annotation : (Iterable<?>) onMethod) {
                if (isMark((java.lang.annotation.Annotation) annotation)) return true;
            }
            Object testClass = description.getClass().getMethod("getTestClass").invoke(description);
            for (Class<?> c = (Class<?>) testClass; c != null; c = c.getEnclosingClass()) {
                for (java.lang.annotation.Annotation annotation : c.getAnnotations()) {   // includes inherited ones
                    if (isMark(annotation)) return true;
                }
            }
        } catch (Throwable t) {
            // not a Description, or a class that cannot be introspected: unmarked
        }
        return false;
    }

    private static boolean isMark(java.lang.annotation.Annotation annotation) {
        return SCHEDULED_MARK.equals(annotation.annotationType().getName());
    }

    private static String testId(Object description) {
        if (description == null) {
            return null;
        }
        try {
            Method gc = description.getClass().getMethod("getClassName");
            Method gm = description.getClass().getMethod("getMethodName");
            Object cn = gc.invoke(description);
            Object mn = gm.invoke(description);
            if (cn == null) {
                return null;
            }
            return cn + "#" + mn;
        } catch (Throwable t) {
            return null;   // not a Description / no such accessors
        }
    }

    @Advice.OnMethodEnter(suppress = Throwable.class)
    static Object[] enter(@Advice.Argument(1) Object description) {
        return begin(description);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
    static void exit(@Advice.Argument(1) Object description, @Advice.Enter Object[] enclosing) {
        end(description, enclosing);
    }
}
