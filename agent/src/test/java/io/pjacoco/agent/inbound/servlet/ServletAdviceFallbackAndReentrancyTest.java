package io.pjacoco.agent.inbound.servlet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.pjacoco.agent.context.CoverageContext;
import io.pjacoco.agent.inbound.servlet.foreign.ForeignRequestWrappers;
import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.output.ExecWriter;
import io.pjacoco.agent.store.TestStore;
import io.pjacoco.agent.store.TestStoreRegistry;
import io.pjacoco.agent.trace.BraveTestIdSource;
import io.pjacoco.agent.trace.OtelTestIdSource;
import io.pjacoco.agent.trace.TestIdSource;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for unregistered tracer-key baggage fallback, tracer-mode boundary guards,
 * re-entrant FilterChain/HttpServlet frame management, and non-public HttpServletRequestWrapper
 * header reflection.
 */
class ServletAdviceFallbackAndReentrancyTest {

    private static final List<TestIdSource> DEFAULT_TRACE_SOURCES =
            Arrays.<TestIdSource>asList(new OtelTestIdSource(), new BraveTestIdSource());

    @AfterEach
    void reset() {
        ServletAdvice.deactivate();
        ServletAdvice.registry = null;
        ServletAdvice.metrics = null;
        ServletAdvice.log = null;
        ServletAdvice.traceSources = DEFAULT_TRACE_SOURCES;
        ServletAdvice.testKeyHeader = null;
        ServletAdvice.resetWarnGuardForTest();
    }

    private static TestStoreRegistry reg(
            Path dir, Metrics metrics, boolean lenient, boolean traceKeyAutoCreate) {
        final AtomicLong clock = new AtomicLong(1L);
        return new TestStoreRegistry(
                dir, new ExecWriter(), metrics, new AgentLog(),
                lenient, 100, new java.util.function.LongSupplier() {
                    public long getAsLong() { return clock.get(); }
                }, traceKeyAutoCreate);
    }

    private static HttpServletRequest reqWith(String... kv) {
        HttpServletRequest req = mock(HttpServletRequest.class);
        for (int i = 0; i < kv.length; i += 2) {
            when(req.getHeader(kv[i])).thenReturn(kv[i + 1]);
        }
        return req;
    }

    private static TestIdSource constantSource(final String value) {
        return new TestIdSource() {
            public String currentKey() { return value; }
        };
    }

    // 1. traceKeyAutoCreate=false + strict + active tracer + registered baggage (all 3 header styles)
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: strict, an unregistered tracer key falls back to each of the three baggage headers")
    void strictUnregisteredTracerKeyFallsBackToAllThreeBaggageHeaders(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_W3C", null, null);
        r.start("T_FIELD", null, null);
        r.start("T_LEGACY", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-trace-111"));

        ServletAdvice.activate(reqWith("baggage", "test.id=T_W3C"));
        assertSame(r.peek("T_W3C"), CoverageContext.get());
        ServletAdvice.deactivate();

        ServletAdvice.activate(reqWith("test.id", "T_FIELD"));
        assertSame(r.peek("T_FIELD"), CoverageContext.get());
        ServletAdvice.deactivate();

        ServletAdvice.activate(reqWith("baggage-test.id", "T_LEGACY"));
        assertSame(r.peek("T_LEGACY"), CoverageContext.get());
        ServletAdvice.deactivate();

        assertEquals(0L, metrics.rejectedUnregistered.get(), "unregistered tracer key must not record rejection");
        assertEquals(3L, metrics.fallbackActivations.get());
        assertEquals(1L, metrics.testIdFromW3cBaggage.get());
        assertEquals(1L, metrics.testIdFromFieldHeader.get());
        assertEquals(1L, metrics.testIdFromLegacyFieldHeader.get());
    }

    // 2. traceKeyAutoCreate=false + lenient + active tracer + baggage test.id -> creates baggage store, NOT tracer store
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: lenient, an unregistered tracer key falls back to baggage and creates no trace store")
    void lenientUnregisteredTracerKeyFallsBackToBaggageWithoutCreatingTraceStore(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ true, /* traceKeyAutoCreate= */ false);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-trace-222"));

        ServletAdvice.activate(reqWith("test.id", "T_LENIENT"));

        assertNotNull(r.peek("T_LENIENT"), "baggage testId store must be created in lenient mode");
        assertSame(r.peek("T_LENIENT"), CoverageContext.get());
        assertNull(r.peek("brave-trace-222"), "random tracer key must not hijack lenient mode");
        assertEquals(1L, metrics.fallbackActivations.get());
    }

    // 3. traceKeyAutoCreate=false + strict + pre-registered tracer key -> tracer key wins, fallbackActivations=0
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: a test started under the trace id wins when its scope is already open")
    void strictPreRegisteredTracerKeyTakesPrecedenceOverBaggage(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("trace-pre-registered", null, null);
        r.start("T_BAG", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.singletonList(constantSource("trace-pre-registered"));

        ServletAdvice.activate(reqWith("baggage", "test.id=T_BAG"));

        assertSame(r.peek("trace-pre-registered"), CoverageContext.get());
        assertEquals(0L, metrics.fallbackActivations.get());
    }

    // 4. traceKeyAutoCreate=false + strict + unregistered tracer key + NO baggage -> missingTestIdInbound=1, rejected=0
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: strict, an unregistered tracer key and no header counts as a missing test id, not a rejection")
    void strictUnregisteredTracerKeyWithNoBaggageCountsAsMissingTestId(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("ACTIVE_TEST", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-healthcheck-trace"));

        ServletAdvice.activate(reqWith());

        assertNull(CoverageContext.get());
        assertEquals(0L, metrics.rejectedUnregistered.get());
        assertEquals(1L, metrics.missingTestIdInbound.get());
    }

    // 5. traceKeyAutoCreate=false + lenient + unregistered tracer key + NO baggage -> no random traceId store
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: lenient, an unregistered tracer key and no header creates no trace store")
    void lenientUnregisteredTracerKeyWithNoBaggageDoesNotCreateTraceStore(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ true, /* traceKeyAutoCreate= */ false);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-untagged-trace"));

        ServletAdvice.activate(reqWith());

        assertNull(r.peek("brave-untagged-trace"), "traceKeyAutoCreate=false must not auto-create traceId store");
        assertNull(CoverageContext.get());
    }

    // 6. traceKeyAutoCreate=false + strict + unregistered baggage across nested filters -> rejected=1, fallback=1, missing=0
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: a refused baggage key is counted once through nested entries")
    void strictUnregisteredBaggageThroughNestedChainCountsOnce(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_OTHER", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-trace-333"));

        HttpServletRequest req = reqWith("test.id", "GHOST");
        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterServlet(req);
        assertNull(CoverageContext.get());
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();

        assertEquals(1L, metrics.rejectedUnregistered.get());
        assertEquals(1L, metrics.fallbackActivations.get());
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    // 7. C2 scenario: strict + unregistered baggage at outer filter + pre-registered tracer opened mid-chain -> binds at servlet
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: a refused header does not block a registered tracer key that opens inside the chain")
    void strictMidChainPreRegisteredTracerKeyNotBlockedByEarlierUnregisteredBaggage(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("trace-mid-chain", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;

        final AtomicReference<String> currentTrace = new AtomicReference<String>(null);
        ServletAdvice.traceSources = Collections.<TestIdSource>singletonList(new TestIdSource() {
            public String currentKey() { return currentTrace.get(); }
        });

        HttpServletRequest req = reqWith("test.id", "GHOST");
        ServletAdvice.enterFilterChain(req);                // before ObservationFilter: tracer=null, GHOST rejected
        assertNull(CoverageContext.get());
        currentTrace.set("trace-mid-chain");                // ObservationFilter opens Brave scope
        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterServlet(req);                    // must re-check tracer and bind pre-registered store
        assertSame(r.peek("trace-mid-chain"), CoverageContext.get());
        ServletAdvice.exitRequest();
        assertSame(r.peek("trace-mid-chain"), CoverageContext.get(), "still active for outer filter post-processing");
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        assertEquals(1L, metrics.rejectedUnregistered.get(), "baggage evaluated only once");
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    // 8. traceKeyAutoCreate=true + pre-bound CoverageContext (OtelAttachAdvice simulation) + null OtelTestIdSource + baggage
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-005: tracer mode keeps a context the scope weave bound before the chain")
    void tracerModePreservesPreBoundScopeWeaveContextWithoutBaggageOverwrite(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ true);
        r.start("T_BAG", null, null);
        TestStore otelStore = r.forCoverageKey("otel-shaded-trace-999");
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList(); // simulates no unshaded OTel API on app CP

        CoverageContext.set(otelStore);                     // OtelAttachAdvice already bound this thread
        HttpServletRequest req = reqWith("baggage", "test.id=T_BAG");
        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterServlet(req);
        assertSame(otelStore, CoverageContext.get(), "OtelAttachAdvice store must not be overwritten by baggage");
        ServletAdvice.exitRequest();
        assertSame(otelStore, CoverageContext.get());
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        assertEquals(0L, metrics.fallbackActivations.get());
    }

    // 9. traceKeyAutoCreate=true + FilterChain entry before ObservationFilter + baggage header -> no split coverage
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-005: tracer mode defers baggage at the filter chain so the scope opened inside owns the request")
    void tracerModeFilterChainDefersBaggageSoMidChainScopeWeaveOwnsRequestWithoutSplit(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ true, /* traceKeyAutoCreate= */ true);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        final AtomicReference<String> currentTrace = new AtomicReference<String>(null);
        ServletAdvice.traceSources = Collections.<TestIdSource>singletonList(new TestIdSource() {
            public String currentKey() { return currentTrace.get(); }
        });

        HttpServletRequest req = reqWith("baggage", "test.id=T_BAG");
        ServletAdvice.enterFilterChain(req);                // outermost filter entry BEFORE ServerHttpObservationFilter
        assertNull(CoverageContext.get(), "must not bind baggage before ObservationFilter in tracer mode");
        assertNull(r.peek("T_BAG"), "must not create baggage store at FilterChain entry in tracer mode");

        // Simulate ServerHttpObservationFilter opening Brave scope -> BraveScopeEnterAdvice binds trace store
        currentTrace.set("brave-trace-444");
        TestStore traceStore = r.forCoverageKey("brave-trace-444");
        CoverageContext.set(traceStore);

        ServletAdvice.enterFilterChain(req);                // JwtAuthenticationFilter
        assertSame(traceStore, CoverageContext.get());
        ServletAdvice.enterServlet(req);                    // DispatcherServlet
        assertSame(traceStore, CoverageContext.get());
        ServletAdvice.exitRequest();                        // DispatcherServlet exit must NOT clear context
        assertSame(traceStore, CoverageContext.get(), "post-servlet filter must retain trace store");
        ServletAdvice.exitRequest();                        // inner filter exit
        CoverageContext.clear();                            // BraveScopeCloseAdvice restores previous (null)
        ServletAdvice.exitRequest();                        // outermost filter exit

        assertNull(CoverageContext.get());
        assertEquals(0L, metrics.fallbackActivations.get());
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    // 10. traceKeyAutoCreate=true + no tracer + FilterChain -> Servlet -> REQ-MM-006 enforced
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-005: tracer mode without a tracer falls back at the servlet entry and creates no store for baggage (strict)")
    void tracerModeWithoutTracerFallsBackAtServletAndEnforcesReqMm006(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ true);
        r.start("T_REG", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        // Registered baggage binds at servlet
        HttpServletRequest okReq = reqWith("test.id", "T_REG");
        ServletAdvice.enterFilterChain(okReq);
        assertNull(CoverageContext.get());
        ServletAdvice.enterServlet(okReq);
        assertSame(r.peek("T_REG"), CoverageContext.get());
        ServletAdvice.exitRequest();
        assertSame(r.peek("T_REG"), CoverageContext.get());
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());

        // Unregistered baggage must NOT auto-create (REQ-MM-006)
        HttpServletRequest ghostReq = reqWith("test.id", "GHOST");
        ServletAdvice.enterFilterChain(ghostReq);
        ServletAdvice.enterServlet(ghostReq);
        assertNull(CoverageContext.get());
        assertNull(r.peek("GHOST"));
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();

        assertEquals(1L, metrics.rejectedUnregistered.get());
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    // 11. traceKeyAutoCreate=true + no tracer + early 401 filter with baggage -> no false missingTestIdInbound
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-005: tracer mode, a filter that answers early does not report a missing test id")
    void tracerModeEarlyFilterExitWithBaggageDoesNotEmitFalseMissingTestId(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ true);
        r.start("T_REG", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        HttpServletRequest req = reqWith("baggage", "test.id=T_REG");
        ServletAdvice.enterFilterChain(req);
        // Filter returns 401 early without invoking servlet
        ServletAdvice.exitRequest();

        assertEquals(0L, metrics.missingTestIdInbound.get(), "baggage was never evaluated -> no false missing signal");
    }

    // 12. Nested FilterChain x3 -> Servlet -> Servlet exit keeps context for outer filter post-processing
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: nested filter chains keep the context until the outermost exit")
    void nestedFilterChainPreservesContextUntilOutermostExit(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_FILTER", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        HttpServletRequest req = reqWith("baggage", "test.id=T_FILTER");
        ServletAdvice.enterFilterChain(req);                // depth 1
        assertSame(r.peek("T_FILTER"), CoverageContext.get());
        ServletAdvice.enterFilterChain(req);                // depth 2
        ServletAdvice.enterFilterChain(req);                // depth 3
        ServletAdvice.enterServlet(req);                    // depth 4
        assertSame(r.peek("T_FILTER"), CoverageContext.get());

        ServletAdvice.exitRequest();                        // depth 4 -> 3 (servlet exited)
        assertSame(r.peek("T_FILTER"), CoverageContext.get(), "outer filter post-processing must stay bound");
        ServletAdvice.exitRequest();                        // depth 3 -> 2
        assertSame(r.peek("T_FILTER"), CoverageContext.get());
        ServletAdvice.exitRequest();                        // depth 2 -> 1
        assertSame(r.peek("T_FILTER"), CoverageContext.get());
        ServletAdvice.exitRequest();                        // depth 1 -> 0 (outermost exit)
        assertNull(CoverageContext.get(), "outermost exit must clear CoverageContext");
        assertEquals(1L, metrics.fallbackActivations.get(), "baggage activated only once across nested chain");
    }

    // 13. Untagged request across 5 nested filters -> missingTestIdInbound=1; early 401 filter activates & counts missing
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: a request without a test id is counted once through nested filters")
    void untaggedNestedFiltersCountMissingOnceAndEarlyFilter401Activates(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_401", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        // Untagged request across 5 nested filters + servlet -> missingTestIdInbound == 1
        HttpServletRequest untagged = reqWith();
        for (int i = 0; i < 5; i++) ServletAdvice.enterFilterChain(untagged);
        ServletAdvice.enterServlet(untagged);
        for (int i = 0; i < 6; i++) ServletAdvice.exitRequest();
        assertEquals(1L, metrics.missingTestIdInbound.get());

        // Untagged early 401 filter (servlet never invoked) -> missingTestIdInbound increments once more
        ServletAdvice.enterFilterChain(untagged);
        ServletAdvice.exitRequest();
        assertEquals(2L, metrics.missingTestIdInbound.get());

        // Tagged early 401 filter (servlet never invoked) -> activates store during filter
        HttpServletRequest tagged = reqWith("test.id", "T_401");
        ServletAdvice.enterFilterChain(tagged);
        assertSame(r.peek("T_401"), CoverageContext.get());
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        assertEquals(2L, metrics.missingTestIdInbound.get());
    }

    // 14. Unbalanced exitRequest (frame == null) and sequential thread reuse stay clean
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: an unbalanced exit and a reused thread leave no frame or context behind")
    void unbalancedExitAndSequentialThreadReuseStayClean(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_SEQ", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        // Unbalanced exit with stale context clears safely
        CoverageContext.set(r.peek("T_SEQ"));
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());

        // Request 1: tagged
        HttpServletRequest req1 = reqWith("baggage", "test.id=T_SEQ");
        ServletAdvice.enterFilterChain(req1);
        ServletAdvice.enterServlet(req1);
        assertSame(r.peek("T_SEQ"), CoverageContext.get());
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());

        // Request 2 on same thread: untagged -> must NOT inherit T_SEQ
        HttpServletRequest req2 = reqWith();
        ServletAdvice.enterFilterChain(req2);
        assertNull(CoverageContext.get());
        ServletAdvice.enterServlet(req2);
        assertNull(CoverageContext.get());
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        assertEquals(1L, metrics.missingTestIdInbound.get());

        // Request 3: throwing TestIdSource + throwing request.getHeader() must keep depth balanced
        ServletAdvice.traceSources = Collections.<TestIdSource>singletonList(new TestIdSource() {
            public String currentKey() { throw new RuntimeException("boom source"); }
        });
        HttpServletRequest throwingReq = mock(HttpServletRequest.class);
        when(throwingReq.getHeader(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new RuntimeException("boom header"));
        ServletAdvice.enterFilterChain(throwingReq);
        ServletAdvice.enterServlet(throwingReq);
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());

        // Request 4 on same thread after throwing request: FRAME must be clean so T_SEQ activates
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();
        ServletAdvice.enterFilterChain(req1);
        assertSame(r.peek("T_SEQ"), CoverageContext.get());
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
    }

    // 15. MockMvc-style pre-bound CoverageContext through enterFilterChain -> enterServlet -> exitRequest
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: a context already on the thread is used, and cleared once a servlet was reached")
    void mockMvcPreBoundContextEmitsNoMissingSignal(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_MVC", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        TestStore store = r.peek("T_MVC");
        CoverageContext.set(store);
        HttpServletRequest req = reqWith();
        ServletAdvice.enterFilterChain(req);
        assertSame(store, CoverageContext.get());
        ServletAdvice.enterServlet(req);
        assertSame(store, CoverageContext.get());
        ServletAdvice.exitRequest();
        assertSame(store, CoverageContext.get());
        // Outermost exit unconditionally clears CoverageContext (2026-06-19-deactivate-clear-semantics.md).
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    // 16. Foreign-package package-private & anonymous HttpServletRequestWrapper + plain Object safety
    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: headers of package-private and anonymous request wrappers are read through the servlet interface")
    void packagePrivateAndAnonymousRequestWrappersResolveHeadersSafely(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_ANON", null, null);
        r.start("T_PKG", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();

        HttpServletRequest delegate = mock(HttpServletRequest.class);
        Map<String, String> pkgHeaders = new HashMap<String, String>();
        pkgHeaders.put("test.id", "T_PKG");
        HttpServletRequest pkgWrapper = ForeignRequestWrappers.packagePrivate(delegate, pkgHeaders);
        ServletAdvice.activate(pkgWrapper);
        assertSame(r.peek("T_PKG"), CoverageContext.get(),
                "foreign package-private HttpServletRequestWrapper must resolve getHeader via public interface");
        ServletAdvice.deactivate();

        Map<String, String> anonHeaders = new HashMap<String, String>();
        anonHeaders.put("test.id", "T_ANON");
        HttpServletRequest anonymousWrapper = ForeignRequestWrappers.anonymous(delegate, anonHeaders);
        ServletAdvice.activate(anonymousWrapper);
        assertSame(r.peek("T_ANON"), CoverageContext.get(),
                "foreign anonymous HttpServletRequestWrapper must resolve getHeader via public interface");
        ServletAdvice.deactivate();

        // Plain Object (null bootstrap classloader) must not throw
        ServletAdvice.activate(new Object());
        assertNull(CoverageContext.get());
    }

    // ---- explicit test key header (testKeyHeader) and the filter chain: SFW-REQ-003 ----------------

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-003: the test key header binds and pins the request at the outermost filter-chain entry")
    void testKeyHeaderBindsAndPinsAtTheOutermostFilterChainEntry(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ true);
        r.start("T_HEADER", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.testKeyHeader = "X-Test-Id";
        // a tracer is active too: the header wins over it, and over the baggage header
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-trace-777"));
        HttpServletRequest req = reqWith("X-Test-Id", "T_HEADER", "baggage", "test.id=OTHER");

        ServletAdvice.enterFilterChain(req);
        assertSame(r.peek("T_HEADER"), CoverageContext.get(), "bound before any filter runs");
        org.junit.jupiter.api.Assertions.assertTrue(CoverageContext.isPinned(), "a tracer scope cannot replace it");
        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterServlet(req);
        assertSame(r.peek("T_HEADER"), CoverageContext.get());
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        assertSame(r.peek("T_HEADER"), CoverageContext.get(), "kept for the outer filter's code after the chain");
        ServletAdvice.exitRequest();

        assertNull(CoverageContext.get());
        org.junit.jupiter.api.Assertions.assertFalse(CoverageContext.isPinned(), "the pin does not outlive the request");
        assertNull(r.peek("brave-trace-777"), "no trace store for a request that named a test");
        assertEquals("control,header", r.peek("T_HEADER").keySource());
        assertEquals(0L, metrics.fallbackActivations.get());
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-003: a refused test key header blocks the whole request, filters included, and is not reported as missing")
    void refusedTestKeyHeaderBlocksTheWholeRequest(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ true);
        r.start("T_RUNNING", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.testKeyHeader = "X-Test-Id";
        ServletAdvice.traceSources = Collections.singletonList(constantSource("brave-trace-888"));
        // the header names a test that was never started; the baggage header names a running one
        HttpServletRequest req = reqWith("X-Test-Id", "NeverStarted", "baggage", "test.id=T_RUNNING");

        ServletAdvice.enterFilterChain(req);
        assertNull(CoverageContext.get());
        org.junit.jupiter.api.Assertions.assertTrue(CoverageContext.isPinned(), "blocked: no tracer scope may open a store");
        ServletAdvice.enterServlet(req);
        assertNull(CoverageContext.get(), "the servlet entry does not fall back to baggage or the tracer");
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();

        org.junit.jupiter.api.Assertions.assertFalse(CoverageContext.isPinned());
        assertNull(r.peek("brave-trace-888"));
        assertNull(r.peek("NeverStarted"));
        assertEquals(1L, metrics.rejectedUnregistered.get());
        assertEquals(0L, metrics.fallbackActivations.get());
        assertEquals(0L, metrics.missingTestIdInbound.get(), "the caller named a test: not a request without a test id");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-003: without the header on the request, the option changes nothing for the filter chain")
    void absentTestKeyHeaderLeavesBaggageResolutionAtTheFilterChain(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_BAGGAGE", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.testKeyHeader = "X-Test-Id";
        HttpServletRequest req = reqWith("baggage", "test.id=T_BAGGAGE");

        ServletAdvice.enterFilterChain(req);
        assertSame(r.peek("T_BAGGAGE"), CoverageContext.get());
        org.junit.jupiter.api.Assertions.assertFalse(CoverageContext.isPinned());
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        assertEquals("control,baggage", r.peek("T_BAGGAGE").keySource());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: a baggage key that is not a plain file name is ignored at the filter chain and counted once")
    void unsafeBaggageKeyIsIgnoredAtTheFilterChain(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ true, /* traceKeyAutoCreate= */ false);
        r.start("T_OTHER", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        HttpServletRequest req = reqWith("baggage", "test.id=../escape");

        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterServlet(req);
        assertNull(CoverageContext.get(), "lenient mode must not create a store for it either");
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();

        assertEquals(1L, metrics.unsafeTestKeys.get(), "evaluated once, not again at the servlet entry");
        assertEquals(0L, metrics.fallbackActivations.get());
        assertEquals(1L, metrics.missingTestIdInbound.get(), "it counts as a request without a test id");
    }

    // ---- a filter chain that reaches no servlet, on a thread that already has a context: SFW-REQ-002 ----

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: a filter chain that reaches no servlet and binds nothing leaves the thread's context as it found it")
    void filterChainWithoutServletLeavesAPreBoundContext(@TempDir Path dir) {
        // A unit test of a filter, run under the in-process path: filter.doFilter(req, res, new MockFilterChain()).
        // The chain is a FilterChain like any other, so it is the outermost entry; no servlet follows.
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_UNIT", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();
        TestStore store = r.peek("T_UNIT");
        CoverageContext.set(store);

        ServletAdvice.enterFilterChain(reqWith());
        ServletAdvice.exitRequest();
        assertSame(store, CoverageContext.get(), "the rest of the test method is still recorded for the test");

        ServletAdvice.enterFilterChain(reqWith());          // and again: no false missing-test.id either
        ServletAdvice.exitRequest();
        assertSame(store, CoverageContext.get());
        assertEquals(0L, metrics.missingTestIdInbound.get());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: a filter chain that reaches no servlet but bound the request itself clears at its end")
    void filterChainWithoutServletThatBoundTheRequestClears(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_STALE", null, null);
        r.start("T_REQUEST", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();
        CoverageContext.set(r.peek("T_STALE"));              // something an earlier use of the thread left behind

        ServletAdvice.enterFilterChain(reqWith("baggage", "test.id=T_REQUEST"));
        assertSame(r.peek("T_REQUEST"), CoverageContext.get());
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get(), "a request that was bound here leaves nothing on the thread");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: a filter chain that bound the request itself clears even if that is the store the thread already had")
    void filterChainThatBoundTheSameStoreAsBeforeStillClears(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_SAME", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();
        CoverageContext.set(r.peek("T_SAME"));

        ServletAdvice.enterFilterChain(reqWith("baggage", "test.id=T_SAME"));   // binds the very same store
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get(), "what decides is that the request was bound here, not which store it is");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-002: tracer mode, a chain without a servlet leaves the store a scope bound before it to that scope")
    void tracerModeChainWithoutServletLeavesThePreBoundScopeStore(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ true);
        TestStore scopeStore = r.forCoverageKey("otel-trace-before-chain");
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();
        CoverageContext.set(scopeStore);                    // the scope was opened before the filter chain

        ServletAdvice.enterFilterChain(reqWith("baggage", "test.id=IGNORED"));
        ServletAdvice.exitRequest();                        // a filter answered: no servlet
        assertSame(scopeStore, CoverageContext.get(), "the scope's own close restores what was there before it");
        assertEquals(0L, metrics.fallbackActivations.get());
    }

    // ---- what decides when the trace scope opens inside the chain, and what a dispatch is ---------

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: an unregistered trace id that is already active at the filter-chain entry does not block the headers")
    void unregisteredTraceAlreadyActiveAtTheFilterChainEntryFallsBackToBaggage(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_BAG", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        // the scope is open before the chain (OTel javaagent with the OTel API on the application's class path)
        ServletAdvice.traceSources = Collections.singletonList(constantSource("otel-trace-555"));
        HttpServletRequest req = reqWith("baggage", "test.id=T_BAG");

        ServletAdvice.enterFilterChain(req);
        assertSame(r.peek("T_BAG"), CoverageContext.get());
        ServletAdvice.enterServlet(req);
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();

        assertNull(r.peek("otel-trace-555"));
        assertEquals(0L, metrics.rejectedUnregistered.get());
        assertEquals(1L, metrics.fallbackActivations.get());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: a header accepted at the outermost entry owns the whole dispatch, also against a test started under a trace id that opens inside the chain")
    void headerAcceptedAtTheOutermostEntryOwnsTheDispatch(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_BAG", null, null);
        r.start("trace-opened-mid-chain", null, null);       // a test started under the trace id
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        final AtomicReference<String> trace = new AtomicReference<String>();
        ServletAdvice.traceSources = Collections.<TestIdSource>singletonList(new TestIdSource() {
            public String currentKey() { return trace.get(); }
        });
        HttpServletRequest req = reqWith("baggage", "test.id=T_BAG");

        ServletAdvice.enterFilterChain(req);                 // no trace scope yet: the header binds
        trace.set("trace-opened-mid-chain");                 // the observation filter opens the scope
        ServletAdvice.enterFilterChain(req);
        ServletAdvice.enterServlet(req);
        assertSame(r.peek("T_BAG"), CoverageContext.get(), "not re-resolved: the request is not split");
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("SFW-REQ-004: each container dispatch of a request is resolved and counted on its own")
    void eachDispatchIsResolvedAndCountedOnItsOwn(@TempDir Path dir) {
        Metrics metrics = new Metrics();
        TestStoreRegistry r = reg(dir, metrics, /* lenient= */ false, /* traceKeyAutoCreate= */ false);
        r.start("T_BAG", null, null);
        ServletAdvice.registry = r;
        ServletAdvice.metrics = metrics;
        ServletAdvice.traceSources = Collections.<TestIdSource>emptyList();
        HttpServletRequest req = reqWith("baggage", "test.id=T_BAG");

        ServletAdvice.enterFilterChain(req);                 // REQUEST dispatch: a filter answers with sendError
        ServletAdvice.exitRequest();
        assertNull(CoverageContext.get());
        ServletAdvice.enterFilterChain(req);                 // ERROR dispatch of the same request (/error)
        ServletAdvice.enterServlet(req);
        assertSame(r.peek("T_BAG"), CoverageContext.get());
        ServletAdvice.exitRequest();
        ServletAdvice.exitRequest();

        assertNull(CoverageContext.get());
        assertEquals(2L, metrics.fallbackActivations.get(), "once per dispatch, not once per client request");
    }
}
