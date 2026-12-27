package io.pjacoco.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Regression test for dogfooding BUG-4 (2026-07-27), encoding how it was discovered:
 * {@code -javaagent:...=destdirr=/x,bogusOpt=1} (typo) started with no warning and wrote to the
 * default {@code coverage/} — "coverage in the wrong place" with zero diagnostic hint. A bare
 * {@code destfile} (no value) was likewise dropped silently.
 */
class AgentOptionsParseWarningsTest {

    @Test
    void typoedKeysProduceWarnings() {
        AgentOptions options = AgentOptions.parse("destdirr=/x,bogusOpt=1");
        assertEquals("coverage", options.outputDir(), "typoed key falls back to the default dir");
        assertEquals(2, options.parseWarnings().size());
        assertTrue(options.parseWarnings().get(0).contains("destdirr"));
        assertTrue(options.parseWarnings().get(1).contains("bogusOpt"));
    }

    @Test
    void valuelessTokenProducesWarning() {
        AgentOptions options = AgentOptions.parse("destfile");
        assertEquals(1, options.parseWarnings().size());
        assertTrue(options.parseWarnings().get(0).contains("malformed option 'destfile'"));
    }

    @Test
    void allKnownKeysParseWithoutWarnings() {
        AgentOptions options = AgentOptions.parse(
                "destdir=/tmp/x,destfile=/tmp/y,autoRegister=true,lenient=true,address=127.0.0.1,"
                + "port=0,maxstores=10,commitSha=abc,incompleteAttributionThreshold=0.1,"
                + "aggregate=false,aggregateFile=agg.exec,junit4Auto=false,traceKeyAutoCreate=true,"
                + "maxTraceMappings=10,traceReaperIntervalMillis=1,traceIdleFlushMillis=1,"
                + "traceLateWriteGraceMillis=1,inFlightGuardMillis=1,includes=*,excludes=x.*,"
                + "inclbootstrapclasses=false,control=false,persistOnStop=false");
        assertEquals(java.util.Collections.emptyList(), options.parseWarnings(),
                "every documented option must be in the known-keys set");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("REQ-MM-015, EE-REQ-007: the set of agent options is pinned; emptyExec is known and off unless true")
    void knownKeysSetIsFrozenForThisCycle() throws Exception {
        // REQ-MM-015(a): Surface-invariant guard — no new agent options this cycle.
        // Pin the cardinality of AgentOptions.KNOWN_KEYS (private static final Set<String>).
        // Any attempt to add a key will fail this assertion and force spec review.
        // 23 -> 26 for the PoC attribution fixes: unattributedExec (#2), excludeGenerated (#3),
        // testKeyHeader (#5) — see docs/superpowers/requirements/2026-12-18-poc-attribution-fixes.md.
        // 26 -> 29 for batch/scheduled attribution: scheduleCapture, scheduleAttribution,
        // scheduleCoalesceGapMillis — see docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md.
        // 29 -> 30 for emptyExec — see docs/superpowers/requirements/2026-12-28-empty-exec-requirements.md.

        // Reflection: read private KNOWN_KEYS field and assert its size is exactly 30
        java.lang.reflect.Field knownKeysField = AgentOptions.class.getDeclaredField("KNOWN_KEYS");
        knownKeysField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Set<String> knownKeys = (java.util.Set<String>) knownKeysField.get(null);
        assertEquals(30, knownKeys.size(),
                "KNOWN_KEYS cardinality must remain 30 this cycle; adding new options requires spec update");
        assertTrue(knownKeys.contains("emptyExec"));
        assertTrue(knownKeys.containsAll(java.util.Arrays.asList(
                "scheduleCapture", "scheduleAttribution", "scheduleCoalesceGapMillis")));
        assertTrue(knownKeys.containsAll(java.util.Arrays.asList(
                "unattributedExec", "excludeGenerated", "testKeyHeader")));

        // EE-REQ-007: emptyExec is a known key; on for "true" in any case, off for anything else
        assertTrue(AgentOptions.parse("emptyExec=true").parseWarnings().isEmpty());
        assertTrue(AgentOptions.parse("emptyExec=true").emptyExec());
        assertTrue(AgentOptions.parse("emptyExec=TRUE").emptyExec());
        assertFalse(AgentOptions.parse("emptyExec=false").emptyExec());
        assertFalse(AgentOptions.parse("emptyExec=1").emptyExec());
        assertTrue(AgentOptions.parse("emptyExec=1").parseWarnings().isEmpty(), "another value is off, without a warning");
        assertTrue(AgentOptions.parse("emptyExec=false").parseWarnings().isEmpty());
        assertFalse(AgentOptions.empty().emptyExec(), "off by default");

        // Behavioral guard: all existing keys parse without warning
        assertTrue(AgentOptions.parse("destdir=/x,control=false").parseWarnings().isEmpty(),
                "existing documented options must parse without warnings");

        // Behavioral guard: any unknown key produces a warning
        assertEquals(1, AgentOptions.parse("someNewOption=1").parseWarnings().size(),
                "unknown options are rejected with a parse warning; new ones require spec review");
    }
}
