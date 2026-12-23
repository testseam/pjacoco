package io.pjacoco.gradle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PjacocoArgsTest {

    @Test
    void composesJavaagentWithIncludes() {
        String arg = PjacocoArgs.javaagent("/x/agent.jar", 6310, "/out/pjacoco",
                Arrays.asList("com.a.*", "com.b.*"), Collections.<String>emptyList());
        assertEquals("-javaagent:/x/agent.jar=destfile=/out/pjacoco,port=6310,includes=com.a.*:com.b.*", arg);
    }

    @Test
    void omitsIncludesAndExcludesWhenEmpty() {
        String arg = PjacocoArgs.javaagent("/x/agent.jar", 6310, "/out",
                Collections.<String>emptyList(), Collections.<String>emptyList());
        assertEquals("-javaagent:/x/agent.jar=destfile=/out,port=6310", arg);
    }

    @Test
    void includesExcludes() {
        String arg = PjacocoArgs.javaagent("/a.jar", 6311, "/o",
                Arrays.asList("com.a.*"), Arrays.asList("com.a.gen.*"));
        assertEquals("-javaagent:/a.jar=destfile=/o,port=6311,includes=com.a.*,excludes=com.a.gen.*", arg);
    }

    private static String withOptions(Map<String, String> agentOptions) {
        return PjacocoArgs.javaagent("/a.jar", 6310, "/o", Arrays.asList("com.a.*"),
                Collections.<String>emptyList(), true, null, true, agentOptions);
    }

    private static Map<String, String> option(String name, String value) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        options.put(name, value);
        return options;
    }

    @Test
    @DisplayName("BSA-REQ-050: agent options are appended after the plugin's own, in name order")
    void agentOptionsAreAppendedInNameOrder() {
        Map<String, String> options = new LinkedHashMap<String, String>();
        options.put("testKeyHeader", "x-test-id");
        options.put("scheduleCapture", "true");
        assertEquals("-javaagent:/a.jar=destfile=/o,port=6310,includes=com.a.*"
                + ",scheduleCapture=true,testKeyHeader=x-test-id", withOptions(options));
    }

    @Test
    @DisplayName("BSA-REQ-050: without agent options the argument is what it was before")
    void withoutAgentOptionsTheArgumentIsUnchanged() {
        String before = PjacocoArgs.javaagent("/a.jar", 6310, "/o", Arrays.asList("com.a.*"),
                Collections.<String>emptyList(), true, null, true);
        assertEquals(before, withOptions(Collections.<String, String>emptyMap()));
        assertEquals(before, withOptions(null));
    }

    @Test
    @DisplayName("BSA-REQ-052: an option the plugin sets itself is rejected, naming the setting to use")
    void aNameThePluginOwnsIsRejected() {
        for (String owned : new String[] {"destfile", "destdir", "port", "includes", "excludes",
                "aggregate", "aggregateFile", "junit4Auto"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> withOptions(option(owned, "x")), owned);
            assertTrue(e.getMessage().contains("'" + owned + "'"), e.getMessage());
        }
        String message = assertThrows(IllegalArgumentException.class,
                () -> withOptions(option("destdir", "/elsewhere"))).getMessage();
        assertTrue(message.contains("'destfile' setting"), "destdir is the agent's alias of destfile: " + message);
    }

    @Test
    @DisplayName("BSA-REQ-052: a name that is not letters and digits is rejected")
    void aMalformedNameIsRejected() {
        for (String name : new String[] {"", "x-y", "9lives", "a=b", "a,b", "a b"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> withOptions(option(name, "true")), "name '" + name + "'");
            assertTrue(e.getMessage().contains("agentOptions") && e.getMessage().contains("'" + name + "'"),
                    e.getMessage());
        }
    }

    @Test
    @DisplayName("BSA-REQ-052: a value that would break the agent argument is rejected")
    void aValueThatWouldBreakTheArgumentIsRejected() {
        for (String value : new String[] {"", "a,b", "a b", "a\tb", "a\nb", "a\u0001b", "a\u007fb", "a\"b", "a'b",
                "ends-with-backslash\\"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> withOptions(option("testKeyHeader", value)), "value '" + value + "'");
            assertTrue(e.getMessage().contains("'testKeyHeader'"), e.getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> withOptions(option("testKeyHeader", null)));
    }

    @Test
    @DisplayName("BSA-REQ-052: a name this plugin does not know is passed through for the agent to judge")
    void aNameTheAgentMayNotKnowIsPassedThrough() {
        assertEquals("-javaagent:/a.jar=destfile=/o,port=6310,includes=com.a.*,someFutureOption=on",
                withOptions(option("someFutureOption", "on")));
    }

    @Test
    void controlUrlArg() {
        assertEquals("-Dpjacoco.control-url=http://127.0.0.1:6310", PjacocoArgs.controlUrlArg(6310));
    }
}
