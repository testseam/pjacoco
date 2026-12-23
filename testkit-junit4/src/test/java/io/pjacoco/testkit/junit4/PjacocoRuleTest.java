package io.pjacoco.testkit.junit4;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.pjacoco.testkit.Pjacoco;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.runner.Description;
import org.junit.runners.model.Statement;

/** Drives {@link PjacocoRule} via its JUnit 4 TestWatcher API; assertions run on the JUnit 5 platform. */
class PjacocoRuleTest {

    static class SampleSuite { }

    HttpServer server;
    final List<String> queries = new CopyOnWriteArrayList<String>();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/__coverage__/test/", new HttpHandler() {
            public void handle(HttpExchange ex) throws java.io.IOException {
                queries.add(ex.getRequestURI().getPath() + "?" + ex.getRequestURI().getRawQuery());
                ex.sendResponseHeaders(200, -1);
                ex.close();
            }
        });
        server.start();
        System.setProperty(Pjacoco.CONTROL_URL_PROPERTY, "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(Pjacoco.CONTROL_URL_PROPERTY);
        Pjacoco.clearCurrentTestId();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void passingTest_startsThenStopsPassed_andClears() throws Throwable {
        PjacocoRule rule = new PjacocoRule();
        Description desc = Description.createTestDescription(SampleSuite.class, "doesThing");
        final String[] idDuring = new String[1];
        Statement base = new Statement() {
            public void evaluate() { idDuring[0] = Pjacoco.currentTestId(); }
        };
        rule.apply(base, desc).evaluate();

        assertEquals("io.pjacoco.testkit.junit4.PjacocoRuleTest$SampleSuite#doesThing", idDuring[0], "id active during the test");
        assertNull(Pjacoco.currentTestId(), "id cleared after the test");
        assertEquals(2, queries.size());
        assertEquals("/__coverage__/test/start?testId=io.pjacoco.testkit.junit4.PjacocoRuleTest%24SampleSuite%23doesThing", queries.get(0));
        assertEquals("/__coverage__/test/stop?testId=io.pjacoco.testkit.junit4.PjacocoRuleTest%24SampleSuite%23doesThing&result=passed", queries.get(1));
    }

    @Test
    void failingTest_stopsFailed() {
        PjacocoRule rule = new PjacocoRule();
        Description desc = Description.createTestDescription(SampleSuite.class, "boom");
        Statement base = new Statement() {
            public void evaluate() { throw new AssertionError("boom"); }
        };
        assertThrows(AssertionError.class, () -> rule.apply(base, desc).evaluate());
        assertEquals("/__coverage__/test/stop?testId=io.pjacoco.testkit.junit4.PjacocoRuleTest%24SampleSuite%23boom&result=failed", queries.get(1));
        assertNull(Pjacoco.currentTestId());
    }

    @CoversScheduled static class MarkedSuite { static class Nested { } }
    static class MarkedSubclass extends MarkedSuite { }

    private static Statement doingNothing() {
        return new Statement() { public void evaluate() { } };
    }

    @Test
    @DisplayName("BSA-REQ-026: PjacocoRule starts a marked test with scheduled=true, an unmarked one without")
    void aMarkedTestIsStartedWithScheduled() throws Throwable {
        java.lang.annotation.Annotation mark = MarkedSuite.class.getAnnotation(CoversScheduled.class);
        PjacocoRule rule = new PjacocoRule();
        rule.apply(doingNothing(), Description.createTestDescription(SampleSuite.class, "onMethod", mark)).evaluate();
        rule.apply(doingNothing(), Description.createTestDescription(MarkedSuite.class, "onClass")).evaluate();
        rule.apply(doingNothing(), Description.createTestDescription(MarkedSubclass.class, "inherited")).evaluate();
        rule.apply(doingNothing(), Description.createTestDescription(MarkedSuite.Nested.class, "enclosing")).evaluate();
        rule.apply(doingNothing(), Description.createTestDescription(SampleSuite.class, "unmarked")).evaluate();

        for (int test = 0; test < 5; test++) {
            String start = queries.get(2 * test);
            assertEquals(test < 4, start.endsWith("&scheduled=true"), start);
        }
    }

    @Test
    void aSkippedTestIsStoppedToo() {
        PjacocoRule rule = new PjacocoRule();
        Statement assumptionFails = new Statement() {
            public void evaluate() { org.junit.Assume.assumeTrue(false); }
        };
        assertThrows(org.junit.AssumptionViolatedException.class, () -> rule.apply(assumptionFails,
                Description.createTestDescription(SampleSuite.class, "notHere")).evaluate());
        assertEquals(2, queries.size(), queries.toString());
        assertEquals("/__coverage__/test/stop?testId=io.pjacoco.testkit.junit4.PjacocoRuleTest%24SampleSuite%23notHere&result=skipped", queries.get(1));
        assertNull(Pjacoco.currentTestId());
    }
}
