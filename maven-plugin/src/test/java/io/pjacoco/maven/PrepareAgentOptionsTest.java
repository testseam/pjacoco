package io.pjacoco.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code <agentOptions>} of the prepare-agent goal: what is appended to the agent argument, and what is refused. */
class PrepareAgentOptionsTest {

    private static String withOptions(Map<String, String> agentOptions) {
        return PrepareAgentMojo.options("/o", 6310, Arrays.asList("com.a.*"), Collections.<String>emptyList(),
                true, null, true, agentOptions);
    }

    private static Map<String, String> option(String name, String value) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        options.put(name, value);
        return options;
    }

    @Test
    @DisplayName("BSA-REQ-051: agent options are appended after the plugin's own, in name order")
    void agentOptionsAreAppendedInNameOrder() {
        Map<String, String> options = new LinkedHashMap<String, String>();
        options.put("testKeyHeader", "x-test-id");
        options.put("scheduleCapture", "true");
        assertEquals("destfile=/o,port=6310,includes=com.a.*,scheduleCapture=true,testKeyHeader=x-test-id",
                withOptions(options));
    }

    @Test
    @DisplayName("BSA-REQ-051: without agent options the string is what it was before")
    void withoutAgentOptionsTheStringIsUnchanged() {
        assertEquals("destfile=/o,port=6310,includes=com.a.*", withOptions(null));
        assertEquals("destfile=/o,port=6310,includes=com.a.*", withOptions(Collections.<String, String>emptyMap()));
    }

    @Test
    @DisplayName("BSA-REQ-052: an option the plugin sets itself is rejected, naming the parameter to use")
    void aNameThePluginOwnsIsRejected() {
        for (String owned : new String[] {"destfile", "destdir", "port", "includes", "excludes",
                "aggregate", "aggregateFile", "junit4Auto"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> withOptions(option(owned, "x")), owned);
            assertTrue(e.getMessage().contains("'" + owned + "'"), e.getMessage());
        }
        String message = assertThrows(IllegalArgumentException.class,
                () -> withOptions(option("destdir", "/elsewhere"))).getMessage();
        assertTrue(message.contains("<destfile>"), "destdir is the agent's alias of destfile: " + message);
    }

    @Test
    @DisplayName("BSA-REQ-052: a name that is not letters and digits is rejected")
    void aMalformedNameIsRejected() {
        for (String name : new String[] {"", "x-y", "9lives", "a=b", "a,b", "a b"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> withOptions(option(name, "true")), "name '" + name + "'");
            assertTrue(e.getMessage().contains("agentOptions"), e.getMessage());
        }
    }

    @Test
    @DisplayName("BSA-REQ-052: a value that would break the agent argument is rejected")
    void aValueThatWouldBreakTheArgumentIsRejected() {
        for (String value : new String[] {"", "a,b", "a b", "a\tb", "a\nb", "a\"b", "a'b"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> withOptions(option("testKeyHeader", value)), "value '" + value + "'");
            assertTrue(e.getMessage().contains("'testKeyHeader'"), e.getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> withOptions(option("testKeyHeader", null)));
    }
}
