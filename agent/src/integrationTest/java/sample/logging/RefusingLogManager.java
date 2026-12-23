package sample.logging;

import java.util.Collections;
import java.util.Enumeration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.LogManager;
import java.util.logging.Logger;

/**
 * A {@code java.util.logging.manager} that never accepts a logger handed to it and creates its own in
 * {@code getLogger}, the way JBoss LogManager and the Log4j JUL bridge do. For {@code LoggingConfigForkedE2E}.
 */
public class RefusingLogManager extends LogManager {

    private final ConcurrentHashMap<String, Logger> own = new ConcurrentHashMap<String, Logger>();

    @Override
    public boolean addLogger(Logger logger) {
        return false;
    }

    @Override
    public Logger getLogger(String name) {
        Logger existing = own.get(name);
        if (existing != null) return existing;
        Logger created = new Logger(name, null) { };
        Logger raced = own.putIfAbsent(name, created);
        return raced != null ? raced : created;
    }

    @Override
    public Enumeration<String> getLoggerNames() {
        return Collections.enumeration(own.keySet());
    }
}
