package io.pjacoco.agent.inbound.junit4;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.pjacoco.agent.api.CoverageControl;
import io.pjacoco.agent.context.CoverageContext;
import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import io.pjacoco.agent.store.TestStoreRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunLeafAdviceTest {

    /** A stand-in for org.junit.runner.Description (read reflectively by the advice). */
    public static final class FakeDescription {
        private final String className, methodName;
        FakeDescription(String c, String m) { this.className = c; this.methodName = m; }
        public String getClassName() { return className; }
        public String getMethodName() { return methodName; }
    }

    @AfterEach
    void cleanup() {
        CoverageControl.bindRegistry(null);
        CoverageContext.clear();
    }

    @Test
    void activateBracketsTestByFqnTestId(@TempDir Path dir) {
        TestStoreRegistry reg = new TestStoreRegistry(dir, new ExecWriter(), new Metrics(), new AgentLog(), false, 1000, () -> 1L);
        CoverageControl.bindRegistry(reg);

        RunLeafAdvice.activate(new FakeDescription("com.x.MyTest", "doesThing"));
        assertSame(reg.peek("com.x.MyTest#doesThing"), CoverageContext.get(),
                "advice must activate the FQN#method testId on this thread");
    }

    @Test
    void deactivateFlushes(@TempDir Path dir) {
        TestStoreRegistry reg = new TestStoreRegistry(dir, new ExecWriter(), new Metrics(), new AgentLog(), false, 1000, () -> 1L);
        CoverageControl.bindRegistry(reg);
        FakeDescription d = new FakeDescription("com.x.MyTest", "doesThing");
        RunLeafAdvice.activate(d);
        CoverageContext.get().record(1L, "com/x/A", 0, 1);   // non-empty
        RunLeafAdvice.deactivate(d);
        assertNull(CoverageContext.get(), "deactivate clears the context");
        assertTrue(Files.exists(dir.resolve("com.x.MyTest#doesThing.exec")), "must flush the per-test .exec");
        assertTrue(Files.exists(dir.resolve("com.x.MyTest#doesThing.json")), "must flush the sidecar");
    }

    @Test
    void nullDescriptionIsANoOp() {
        RunLeafAdvice.activate(null);   // must not throw
        RunLeafAdvice.deactivate(null);
        assertNull(CoverageContext.get());
    }

    // ---- the test's result, as the RunNotifier reports it ----------------------------------------

    /** A stand-in for org.junit.runner.notification.Failure. */
    public static final class FakeFailure {
        private final Object description;
        FakeFailure(Object description) { this.description = description; }
        public Object getDescription() { return description; }
    }

    private static String resultOf(Path dir, FakeDescription test, Runnable whileRunning) throws Exception {
        TestStoreRegistry reg = new TestStoreRegistry(dir, new ExecWriter(), new Metrics(), new AgentLog(), false, 1000, () -> 1L);
        CoverageControl.bindRegistry(reg);
        Object[] enclosing = RunLeafAdvice.begin(test);
        CoverageContext.get().record(1L, "com/x/A", 0, 1);
        whileRunning.run();
        RunLeafAdvice.end(test, enclosing);
        String json = new String(Files.readAllBytes(dir.resolve(test.getClassName() + "#" + test.getMethodName() + ".json")), "UTF-8");
        return json.replaceAll(".*\"result\":\"(\\w+)\".*", "$1");
    }

    @Test
    @DisplayName("BSA-REQ-027: a failure of a test run inside the test is not the test's own result")
    void anInnerFailureIsNotTheOuterResult(@TempDir Path dir) throws Exception {
        FakeDescription outer = new FakeDescription("com.x.Outer", "runsJUnitItself");
        FakeDescription inner = new FakeDescription("com.x.Inner", "initializationError");
        assertEquals("passed", resultOf(dir, outer, () -> {
            RunLeafAdvice.testStarted(outer);
            RunLeafAdvice.testStarted(inner);              // reported without going through runLeaf
            RunLeafAdvice.testFailed(new FakeFailure(inner));
        }));
        assertEquals("failed", resultOf(dir, outer, () -> {
            RunLeafAdvice.testStarted(outer);
            RunLeafAdvice.testFailed(new FakeFailure(outer));
            RunLeafAdvice.testSkipped(new FakeFailure(outer));
        }), "a failure stands");
        assertEquals("unknown", resultOf(dir, outer, () -> { }), "the notifier reported nothing");
    }

    // ---- @CoversScheduled, found by name ----------------------------------------------------------

    @io.pjacoco.testkit.junit4.CoversScheduled public static class Marked { public static class Nested { } }
    public static class MarkedSubclass extends Marked { }
    public static class Unmarked { }

    /** A Description that also answers what the lookup of the mark asks for. */
    public static final class FullDescription {
        private final Class<?> testClass;
        private final java.util.Collection<java.lang.annotation.Annotation> onMethod;
        FullDescription(Class<?> testClass, java.lang.annotation.Annotation... onMethod) {
            this.testClass = testClass;
            this.onMethod = java.util.Arrays.asList(onMethod);
        }
        public String getClassName() { return testClass.getName(); }
        public String getMethodName() { return "m"; }
        public Class<?> getTestClass() { return testClass; }
        public java.util.Collection<java.lang.annotation.Annotation> getAnnotations() { return onMethod; }
    }

    @Test
    @DisplayName("BSA-REQ-026: the zero-touch path finds the mark on the method, the class, a superclass and an enclosing class")
    void theMarkIsFoundInAllFourPlaces(@TempDir Path dir) {
        TestStoreRegistry reg = new TestStoreRegistry(dir, new ExecWriter(), new Metrics(), new AgentLog(), false, 1000, () -> 1L);
        CoverageControl.bindRegistry(reg);
        java.lang.annotation.Annotation mark = Marked.class.getAnnotations()[0];
        FullDescription[] marked = {new FullDescription(Unmarked.class, mark), new FullDescription(Marked.class),
                new FullDescription(MarkedSubclass.class), new FullDescription(Marked.Nested.class)};
        for (FullDescription d : marked) {
            RunLeafAdvice.activate(d);
            assertTrue(reg.peek(d.getClassName() + "#m").claimsScheduled(), d.getClassName());
            RunLeafAdvice.deactivate(d);
        }
        RunLeafAdvice.activate(new FullDescription(Unmarked.class));
        assertFalse(reg.peek(Unmarked.class.getName() + "#m").claimsScheduled(), "unmarked");
    }
}
