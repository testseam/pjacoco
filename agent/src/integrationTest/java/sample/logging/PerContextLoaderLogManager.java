package sample.logging;

import java.util.Collections;
import java.util.Enumeration;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.LogManager;
import java.util.logging.Logger;

/**
 * A {@code java.util.logging.manager} that keeps a separate set of loggers per thread context class
 * loader, the way Tomcat's {@code ClassLoaderLogManager} (JULI) does: what the agent registers in
 * {@code premain} is not what a web application's thread gets. For {@code LoggingConfigForkedE2E}.
 */
public class PerContextLoaderLogManager extends LogManager {

    private final Map<ClassLoader, ConcurrentHashMap<String, Logger>> byLoader =
            new WeakHashMap<ClassLoader, ConcurrentHashMap<String, Logger>>();

    private synchronized ConcurrentHashMap<String, Logger> loggers() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        ConcurrentHashMap<String, Logger> mine = byLoader.get(loader);
        if (mine == null) {
            mine = new ConcurrentHashMap<String, Logger>();
            byLoader.put(loader, mine);
        }
        return mine;
    }

    @Override
    public boolean addLogger(Logger logger) {
        return loggers().putIfAbsent(logger.getName(), logger) == null;
    }

    @Override
    public Logger getLogger(String name) {
        return loggers().get(name);
    }

    @Override
    public Enumeration<String> getLoggerNames() {
        return Collections.enumeration(loggers().keySet());
    }
}
