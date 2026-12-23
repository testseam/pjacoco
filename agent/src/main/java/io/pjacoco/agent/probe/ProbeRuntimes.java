package io.pjacoco.agent.probe;

import io.pjacoco.agent.observability.AgentLog;
import java.lang.instrument.Instrumentation;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.Logger;
import org.jacoco.core.runtime.IRuntime;
import org.jacoco.core.runtime.InjectedClassRuntime;
import org.jacoco.core.runtime.LoggerRuntime;
import org.jacoco.core.runtime.ModifiedSystemClassRuntime;
import org.jacoco.core.runtime.RuntimeData;

/**
 * Picks the JaCoCo {@link IRuntime}: the channel through which an instrumented class's
 * {@code $jacocoInit} asks for its probe array when the class is initialized.
 *
 * <p>The channel must work from every class loader and must not depend on anything the application
 * controls, because a request that is not answered fails the class initialization
 * ({@code ClassCastException: Long cannot be cast to [Z}) and so breaks the application, not just the
 * coverage. A field of a bootstrap class has both properties, and it is what JaCoCo's own agent uses:
 * <ul>
 *   <li>Java 9+: a small class defined into {@code java.lang} ({@link InjectedClassRuntime}), which needs
 *       {@code java.lang} opened to the agent;</li>
 *   <li>Java 8, or if that fails: a static field added to a rarely used JDK class while it is loaded
 *       ({@link ModifiedSystemClassRuntime}).</li>
 * </ul>
 * The names differ from the ones JaCoCo's agent uses, so both agents can be attached to one JVM.
 *
 * <p>{@link LoggerRuntime} was used before. It sends the request through {@code java.util.logging}
 * (logger {@code jacoco-runtime}, level INFO), which the application configures: Logback's level
 * propagator with {@code logging.level.root=WARN}, a replaced {@code java.util.logging.manager} (JBoss
 * LogManager, Log4j's bridge) or one that keeps loggers per context class loader (Tomcat JULI) each
 * stopped it. It is now only the last resort, with its level pinned by {@link ChannelLogger}.
 */
final class ProbeRuntimes {

    /** Simple name of the class defined next to {@code java.lang.Object}; JaCoCo's agent uses {@code $JaCoCo}. */
    static final String INJECTED_CLASS = "$Pjacoco";

    /**
     * JDK classes to add the field to. Only a class that is not loaded yet can be changed that way, so
     * they are ones that nothing needs at start-up; the first that works is used. JaCoCo's agent uses
     * {@code java/lang/UnknownError}, which is therefore not in the list.
     */
    private static final String[] SYSTEM_CLASSES = {
            "java/lang/InstantiationError", "java/lang/TypeNotPresentException", "java/util/TooManyListenersException"};

    private ProbeRuntimes() {}

    /** @return a runtime that has been started with {@code data} */
    static IRuntime start(Instrumentation inst, RuntimeData data, AgentLog log) throws Exception {
        Throwable injectedFailure = null;
        if (inst != null) {
            try {
                if (openJavaLang(inst)) return started(new InjectedClassRuntime(Object.class, INJECTED_CLASS), data);
            } catch (Throwable t) {
                injectedFailure = t;
            }
            for (String systemClass : SYSTEM_CLASSES) {
                try {
                    return started(ModifiedSystemClassRuntime.createFor(inst, systemClass, "$pjacocoAccess"), data);
                } catch (Throwable t) {
                    // already loaded, or not modifiable in this JVM: try the next one
                }
            }
        }
        if (log != null) {
            log.warn("runtime-channel", "no JDK class could be used to hand probe arrays to instrumented classes"
                    + (injectedFailure == null ? "" : " (" + injectedFailure + ")") + "; falling back to"
                    + " java.util.logging, where a logging configuration of the application can break"
                    + " instrumented classes");
        }
        return started(loggerRuntime(), data);
    }

    private static IRuntime started(IRuntime runtime, RuntimeData data) throws Exception {
        runtime.startup(data);
        return runtime;
    }

    /**
     * Opens {@code java.lang} to the agent's module ({@code Instrumentation.redefineModule}, reflectively:
     * the agent is compiled for Java 8).
     *
     * @return false on Java 8, which has no modules
     */
    private static boolean openJavaLang(Instrumentation inst) throws Exception {
        Class<?> moduleType;
        try {
            moduleType = Class.forName("java.lang.Module");
        } catch (ClassNotFoundException e) {
            return false;
        }
        java.lang.reflect.Method getModule = Class.class.getMethod("getModule");
        Object javaBase = getModule.invoke(Object.class);
        Set<Object> agentModule = Collections.singleton(getModule.invoke(InjectedClassRuntime.class));
        Instrumentation.class.getMethod("redefineModule", moduleType, Set.class, Map.class, Map.class, Set.class, Map.class)
                .invoke(inst, javaBase, Collections.emptySet(), Collections.emptyMap(),
                        Collections.singletonMap("java.lang", agentModule), Collections.emptySet(), Collections.emptyMap());
        return true;
    }

    /** {@link LoggerRuntime} with {@link ChannelLogger} registered first where the LogManager accepts it. */
    static IRuntime loggerRuntime() {
        try {
            ChannelLogger candidate = new ChannelLogger();
            channel = candidate;   // strong reference: the LogManager only keeps a weak one
            LogManager.getLogManager().addLogger(candidate);
        } catch (Throwable t) {
            // never fail the agent start over this: the plain logger still works with default logging
        }
        return new LoggerRuntime();
    }

    /** Keeps the registered {@link ChannelLogger} reachable from the moment it is handed to the LogManager. */
    private static volatile ChannelLogger channel;

    /**
     * The logger {@link LoggerRuntime} sends its requests through, with its level pinned: it lets every
     * record pass whatever level it or its parents are given. Handlers are left alone, because JaCoCo's
     * handler already re-adds itself when a {@code LogManager.reset()} removes and closes it (keeping it
     * from being removed as well would register it twice).
     */
    static final class ChannelLogger extends Logger {
        static final String NAME = "jacoco-runtime";

        ChannelLogger() {
            super(NAME, null);
            super.setLevel(Level.ALL);
        }

        @Override
        public void setLevel(Level newLevel) {
            // pinned: the channel is not application logging
        }

        @Override
        public boolean isLoggable(Level level) {
            return true;
        }
    }
}
