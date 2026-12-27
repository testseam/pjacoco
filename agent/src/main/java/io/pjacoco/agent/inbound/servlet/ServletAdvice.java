package io.pjacoco.agent.inbound.servlet;

import io.pjacoco.agent.context.CoverageContext;
import io.pjacoco.agent.inbound.BaggageParser;
import io.pjacoco.agent.observability.AgentLog;
import io.pjacoco.agent.observability.Metrics;
import io.pjacoco.agent.store.TestStore;
import io.pjacoco.agent.store.TestKeys;
import io.pjacoco.agent.store.TestStoreRegistry;
import io.pjacoco.agent.trace.BraveTestIdSource;
import io.pjacoco.agent.trace.CoverageKeyResolver;
import io.pjacoco.agent.trace.OtelTestIdSource;
import io.pjacoco.agent.trace.TestIdSource;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.bytebuddy.asm.Advice;

/**
 * Woven into {@code HttpServlet.service(ServletRequest,ServletResponse)} and coordinated with
 * {@link FilterChainAdvice} (woven into {@code FilterChain.doFilter(ServletRequest,ServletResponse)})
 * via a per-thread re-entrancy {@link RequestFrame}. A request is bound to its test at the outermost
 * of these entries, so the servlet filters in front of the servlet (Spring Security, a JWT filter of
 * the application, a filter that answers 401 by itself) run under the test as well.
 *
 * <p>HTTP headers are read via reflection so the agent carries no javax/jakarta servlet
 * compile/runtime dependency (classloader-safe: a bundled servlet-api would be a different Class
 * than the app's). {@link #activate}/{@link #deactivate} remain direct single-invocation entry
 * points for unit testing; woven advice calls {@link #enterFilterChain}, {@link #enterServlet}, and
 * {@link #exitRequest}.
 *
 * <p>Key resolution order (highest to lowest priority):
 * <ol>
 *   <li>{@code testKeyHeader} — when that option names a header and the request carries it, its value
 *       is the testId (issue #5). The context is pinned so a tracer scope cannot replace it. A value the
 *       registry refuses (strict mode) or that is not a plain file name blocks attribution for the
 *       request instead of falling through to the tracer.</li>
 *   <li>Existing scope-weave context in tracer mode ({@code traceKeyAutoCreate=true} and
 *       {@code CoverageContext.get() != null}, e.g. {@code OtelAttachAdvice} when unshaded
 *       {@code opentelemetry-api} is absent from the app classpath) — preserved as-is.</li>
 *   <li>{@link OtelTestIdSource} / {@link BraveTestIdSource} — in tracer mode uses
 *       {@link TestStoreRegistry#forCoverageKey(String, String)} (auto-create); in non-tracer mode uses
 *       side-effect-free {@link TestStoreRegistry#peek(String)} and falls through to baggage when
 *       no store is registered for the trace ID.</li>
 *   <li>Local/baggage fallback — reads {@code test.id} from one of three headers, in priority
 *       order: W3C {@code baggage}, Brave/Micrometer {@code test.id} field header, legacy Sleuth
 *       {@code baggage-test.id} field header (REQ-MM-004). Baggage-derived keys always follow
 *       {@link TestStoreRegistry#active(String, String)} (REQ-MM-006: never auto-created by
 *       {@code traceKeyAutoCreate}). See {@link #fallbackTestId}.</li>
 * </ol>
 * Each fallback activation increments {@link Metrics#fallbackActivations} (REQ-019), and the winning
 * header type increments one of {@link Metrics#testIdFromW3cBaggage},
 * {@link Metrics#testIdFromFieldHeader}, {@link Metrics#testIdFromLegacyFieldHeader} (REQ-MM-007).
 *
 * <p>Outermost {@link #exitRequest()} clears {@link CoverageContext} so that thread-pool workers never
 * inherit a previous request's store (REQ-001 thread hygiene;
 * {@code docs/superpowers/decisions/2026-06-19-deactivate-clear-semantics.md}), while inner exits
 * decrement depth and keep {@link CoverageContext} intact for outer filter post-processing. The one
 * exit that does not clear is a filter chain that reached no servlet and bound nothing itself: it
 * leaves the thread's context as it found it (see {@link #leaveContextAtExit}).
 */
public final class ServletAdvice {
    /** Bound once by ServletInboundActivator; read by the woven advice. */
    public static volatile TestStoreRegistry registry;

    /**
     * Bound once by ServletInboundActivator; read by the woven advice to count fallback
     * activations (REQ-019).  May be {@code null} in tests that do not need metric assertions.
     */
    public static volatile Metrics metrics;

    /** Bound once by ServletInboundActivator; used for the once-per-JVM missing-test.id WARN. */
    public static volatile AgentLog log;
    private static final AtomicBoolean MISSING_ID_WARNED = new AtomicBoolean(false);
    /** Test-only: reset the once-per-JVM warn guard between integration tests. */
    public static void resetWarnGuardForTest() { MISSING_ID_WARNED.set(false); }

    /**
     * Ordered tracer sources — OTel first, Brave second.  Declared {@code public volatile} so
     * tests can replace the list without subclassing.  In production this list never changes.
     */
    public static volatile List<TestIdSource> traceSources =
            Arrays.<TestIdSource>asList(new OtelTestIdSource(), new BraveTestIdSource());

    /** Bound once by ServletInboundActivator from {@code testKeyHeader}; null = option off. */
    public static volatile String testKeyHeader;

    /** Per-request-thread re-entrancy frame shared by FilterChain and HttpServlet advice. */
    private static final ThreadLocal<RequestFrame> FRAME = new ThreadLocal<RequestFrame>();

    private static final class RequestFrame {
        int depth;
        /** The request is decided: bound to a store, or blocked by a refused explicit test key. */
        boolean activated;
        /** A baggage key was refused by the registry (strict); suppresses the missing-test.id report. */
        boolean rejected;
        /** The baggage headers were evaluated for this request (not repeated at inner entries). */
        boolean baggageChecked;
        boolean hadActiveStoreAtEntry;
        /** What was on the thread when the outermost entry was reached (see {@link #leaveContextAtExit}). */
        TestStore storeAtEntry;
        boolean pinnedAtEntry;
        /** An {@code HttpServlet.service} entry was part of this frame. */
        boolean servletSeen;
        /** This frame put a store (or a block) on the thread itself: explicit header, tracer key, baggage. */
        boolean boundHere;
    }

    private ServletAdvice() {}

    /**
     * Woven entry point for {@code FilterChain#doFilter(ServletRequest,ServletResponse)}.
     * Must remain {@code public static} because ByteBuddy inlines advice into foreign container
     * packages (e.g. Tomcat, Jetty, Undertow, Spring Security).
     */
    public static void enterFilterChain(Object request) {
        enterFrame(request, false);
    }

    /**
     * Woven entry point for {@code HttpServlet#service(ServletRequest,ServletResponse)}.
     * Must remain {@code public static} for ByteBuddy advice inlining into servlet packages.
     */
    public static void enterServlet(Object request) {
        enterFrame(request, true);
    }

    /**
     * Shared woven exit point for both {@code FilterChain#doFilter} and {@code HttpServlet#service}.
     * Must remain {@code public static} for ByteBuddy advice inlining.
     */
    public static void exitRequest() {
        try {
            RequestFrame frame = FRAME.get();
            if (frame == null || frame.depth <= 1) {
                try {
                    if (frame != null
                            && frame.baggageChecked
                            && !frame.activated
                            && !frame.rejected
                            && CoverageContext.get() == null) {
                        TestStoreRegistry reg = registry;
                        if (frame.hadActiveStoreAtEntry || (reg != null && reg.hasActive())) {
                            reportMissingTestId();
                        }
                    }
                } finally {
                    if (leaveContextAtExit(frame)) {
                        FRAME.remove();
                    } else {
                        deactivate();
                    }
                }
            } else {
                frame.depth--;
            }
        } catch (Throwable ignored) { /* never disturb the app */ }
    }

    /**
     * Whether the outermost exit leaves the thread's context alone instead of clearing it. True only for
     * a filter chain that reached no servlet, bound nothing itself, and ends with exactly the context
     * the thread already had when it was entered: a {@code FilterChain} called directly on a test thread
     * (a unit test of a filter with Spring's {@code MockFilterChain} or a hand-made chain, under the
     * in-process path). Such a call is not a request of its own; before filter chains were woven nothing
     * touched the test's context there, and the rest of the test method must still be recorded.
     *
     * <p>Every other outermost exit clears unconditionally, as {@code HttpServlet.service} always did
     * (thread hygiene, {@code docs/superpowers/decisions/2026-06-19-deactivate-clear-semantics.md}): a
     * request that reached a servlet, and a request this frame bound to a store.
     */
    private static boolean leaveContextAtExit(RequestFrame frame) {
        try {
            return frame != null
                    && !frame.servletSeen
                    && !frame.boundHere
                    && frame.storeAtEntry != null
                    && CoverageContext.get() == frame.storeAtEntry
                    && CoverageContext.isPinned() == frame.pinnedAtEntry;
        } catch (Throwable t) {
            return false;   // when in doubt, clear
        }
    }

    private static void enterFrame(Object request, boolean isServlet) {
        try {
            RequestFrame frame = FRAME.get();
            boolean outermost = (frame == null);
            if (outermost) {
                frame = new RequestFrame();
                FRAME.set(frame);
            }
            // Increment depth unconditionally before any early return so enter/exit stay paired.
            frame.depth++;

            TestStoreRegistry reg = registry;
            if (outermost) {
                frame.hadActiveStoreAtEntry = (reg != null && reg.hasActive());
                frame.storeAtEntry = CoverageContext.get();
                frame.pinnedAtEntry = CoverageContext.isPinned();
            }
            if (isServlet) {
                frame.servletSeen = true;
            }
            if (frame.activated) {
                return;
            }
            // Mid-chain scope weave (e.g. BraveScopeEnterAdvice in ServerHttpObservationFilter)
            // already bound a store on this thread: recognize it and short-circuit inner entries.
            if (!outermost && CoverageContext.get() != null) {
                frame.activated = true;
                return;
            }
            // Run resolution only on outermost entry or when reaching HttpServlet.service while
            // still unresolved (avoids per-filter reflection overhead across nested chains).
            if (outermost || isServlet) {
                boolean allowBaggage = isServlet || (reg != null && !reg.isTraceKeyAutoCreate());
                activateInternal(request, allowBaggage, /* reportMissing= */ false, frame);
            }
        } catch (Throwable ignored) { /* never disturb the app */ }
    }

    /** Direct single-invocation activation (preserved for unit/integration tests). */
    public static void activate(Object request) {
        try {
            activateInternal(request, /* allowBaggage= */ true, /* reportMissing= */ true, null);
        } catch (Throwable ignored) { /* never disturb the app */ }
    }

    /** Unconditionally clears {@link CoverageContext} and any thread-local re-entrancy frame. */
    public static void deactivate() {
        try { FRAME.remove(); } catch (Throwable ignored) {}
        try { CoverageContext.clear(); } catch (Throwable ignored) {}
    }

    private static void activateInternal(
            Object request, boolean allowBaggage, boolean reportMissing, RequestFrame frame) {
        TestStoreRegistry reg = registry;
        if (request == null || reg == null) return;

        // 1. Explicit test key header wins over everything else (issue #5), at whichever entry sees the
        //    request first. Like the baggage fallback it follows the plain registry contract (REQ-MM-006):
        //    strict needs a started test, lenient creates. Three states: absent -> go on; present and
        //    accepted -> pinned to that store; present but refused (strict + unregistered, or not a plain
        //    file name) -> blocked for this request, so the tracer path cannot auto-create a trace exec
        //    for a call that named a test. Either way the request is decided for the inner entries.
        String keyHeader = testKeyHeader;
        if (keyHeader != null) {
            String explicit = trimToNull(header(request, keyHeader));
            if (explicit != null) {
                TestStore store = safeKey(explicit) ? reg.active(explicit, "header") : null;
                if (store != null) {
                    CoverageContext.setPinned(store);
                } else {
                    CoverageContext.setBlocked();
                }
                if (frame != null) { frame.activated = true; frame.boundHere = true; }
                return;
            }
        }

        // 2. In tracer mode, preserve an already-bound scope-weave store (e.g. OtelAttachAdvice
        //    when unshaded opentelemetry-api is absent from the app classpath) rather than falling
        //    back to baggage and overwriting it.
        if (reg.isTraceKeyAutoCreate() && CoverageContext.get() != null) {
            if (frame != null) frame.activated = true;
            return;
        }

        // 3. Tracer sources (OTel, Brave).
        String[] resolved = new CoverageKeyResolver(traceSources).resolveWithSource();
        if (resolved != null && resolved[0] != null) {
            // In tracer mode auto-create via forCoverageKey; in non-tracer mode peek without
            // side effects so unregistered traceIds fall through to baggage headers instead of
            // triggering strict rejections or lenient random-traceId stores.
            TestStore store;
            if (reg.isTraceKeyAutoCreate()) {
                store = reg.forCoverageKey(resolved[0], resolved[1]);
            } else {
                store = reg.peek(resolved[0]);
                if (store != null) store.addKeySource(resolved[1]);
            }
            if (store != null) {
                CoverageContext.set(store);
                if (frame != null) { frame.activated = true; frame.boundHere = true; }
                return;
            }
        }

        // 4. Fall back to baggage headers (REQ-007 + REQ-MM-004).
        if (allowBaggage && (frame == null || !frame.baggageChecked)) {
            if (frame != null) frame.baggageChecked = true;
            String local = fallbackTestId(request);
            if (local != null && !safeKey(local)) local = null;   // not a plain file name: ignore it
            if (local != null) {
                Metrics m = metrics;
                if (m != null) m.fallbackActivations.incrementAndGet();  // REQ-019 불변식: 3종 공통
                // REQ-MM-006: auto-create (traceKeyAutoCreate) is tracer-key-only. A baggage-fallback-derived
                // key always follows the plain registry contract (strict/lenient) via active(key).
                TestStore store = reg.active(local, "baggage");
                if (store != null) {
                    CoverageContext.set(store);
                    if (frame != null) { frame.activated = true; frame.boundHere = true; }
                } else {
                    if (frame != null) frame.rejected = true;
                }
                return;
            }
        }

        // 5. Unresolved request: preserve pre-existing in-process context (e.g. MockMvc);
        //    otherwise report missing test.id if requested and a collection window is open.
        if (CoverageContext.get() != null) {
            if (frame != null) frame.activated = true;
            return;
        }
        if (reportMissing && reg.hasActive()) {
            reportMissingTestId();
        }
    }

    /** No tracer/baggage test.id, no active context on this thread, but a collection window is
     *  open: this request's probes will be dropped. Surface it (CLS-REQ-001). */
    private static void reportMissingTestId() {
        Metrics mm = metrics;
        if (mm != null) mm.missingTestIdInbound.incrementAndGet();
        if (MISSING_ID_WARNED.compareAndSet(false, true)) {
            String msg = "inbound HTTP request had no test.id (no tracer scope, no 'baggage: test.id') "
                    + "and no active in-process context; its probes are not attributed to any test. "
                    + "For black-box HTTP tests (SpringBootTest RANDOM_PORT + TestRestTemplate/RestAssured) "
                    + "use the out-of-process baggage model. (logged once; see shutdown summary for totals)";
            AgentLog lg = log;
            if (lg != null) lg.warn("missing-test-id", msg);
            else System.err.println("[pjacoco][WARN] " + msg);
        }
    }

    /** 폴백 헤더 순서(REQ-MM-004): W3C baggage → Brave/Micrometer 필드 → legacy Sleuth. */
    static String fallbackTestId(Object request) {
        Method getHeader = resolveGetHeaderMethod(request);
        if (getHeader == null) {
            return null;
        }
        String w3c = BaggageParser.testId(invokeHeader(getHeader, request, "baggage"));
        if (w3c != null) {
            Metrics m = metrics;
            if (m != null) m.testIdFromW3cBaggage.incrementAndGet();
            return w3c;
        }
        String field = trimToNull(invokeHeader(getHeader, request, "test.id"));
        if (field != null) {
            Metrics m = metrics;
            if (m != null) m.testIdFromFieldHeader.incrementAndGet();
            return field;
        }
        String legacy = trimToNull(invokeHeader(getHeader, request, "baggage-test.id"));
        if (legacy != null) {
            Metrics m = metrics;
            if (m != null) m.testIdFromLegacyFieldHeader.incrementAndGet();
            return legacy;
        }
        return null;
    }

    /** External keys become file names: refuse anything that is not a plain one (counted). */
    static boolean safeKey(String key) {
        if (TestKeys.isSafeExternalKey(key)) return true;
        Metrics m = metrics;
        if (m != null) m.unsafeTestKeys.incrementAndGet();
        TestStoreRegistry reg = registry;
        if (reg != null) reg.warnUnsafeKey(key);
        return false;
    }

    static String trimToNull(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;                    // REQ-MM-005: 빈 값은 매치 아님
    }

    /** One request header, or null (not an HttpServletRequest, no such header). */
    private static String header(Object request, String name) {
        Method getHeader = resolveGetHeaderMethod(request);
        return getHeader == null ? null : invokeHeader(getHeader, request, name);
    }

    /**
     * Per-class cache of the resolved {@code getHeader(String)} method (classloader-GC-safe).
     * Avoids per-request {@code Class.forName}/{@code ClassNotFoundException} overhead across
     * {@code javax} and {@code jakarta} apps while still dispatching through the public servlet
     * interface for non-public/anonymous {@code HttpServletRequestWrapper} subclasses.
     */
    private static final ClassValue<Method> GET_HEADER_CACHE = new ClassValue<Method>() {
        @Override
        protected Method computeValue(Class<?> type) {
            return resolveGetHeaderMethodForClass(type);
        }
    };

    private static Method resolveGetHeaderMethod(Object request) {
        if (request == null) return null;
        try {
            return GET_HEADER_CACHE.get(request.getClass());
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method resolveGetHeaderMethodForClass(Class<?> type) {
        try {
            Method ifaceMethod = findServletInterfaceGetHeader(type);
            if (ifaceMethod != null) {
                return ifaceMethod;
            }
            return type.getMethod("getHeader", String.class);
        } catch (Throwable t) {
            return null;   // not an HttpServletRequest / no getHeader(String)
        }
    }

    private static Method findServletInterfaceGetHeader(Class<?> type) {
        for (Class<?> cur = type; cur != null; cur = cur.getSuperclass()) {
            Method m = searchInterfacesForGetHeader(cur.getInterfaces());
            if (m != null) {
                return m;
            }
        }
        return null;
    }

    private static Method searchInterfacesForGetHeader(Class<?>[] interfaces) {
        for (Class<?> iface : interfaces) {
            String name = iface.getName();
            if ("jakarta.servlet.http.HttpServletRequest".equals(name)
                    || "javax.servlet.http.HttpServletRequest".equals(name)) {
                try {
                    return iface.getMethod("getHeader", String.class);
                } catch (Throwable ignored) {
                    return null;
                }
            }
            Method nested = searchInterfacesForGetHeader(iface.getInterfaces());
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    private static String invokeHeader(Method getHeader, Object request, String name) {
        try {
            Object v = getHeader.invoke(request, name);
            return (v instanceof String) ? (String) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Advice.OnMethodEnter(suppress = Throwable.class)
    static void enter(@Advice.Argument(0) Object request) { enterServlet(request); }

    @Advice.OnMethodExit(onThrowable = Throwable.class, suppress = Throwable.class)
    static void exit() { exitRequest(); }
}
