package sample.logging;

import java.util.Enumeration;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.Logger;

/**
 * Child JVM for {@code LoggingConfigForkedE2E}: an application whose logging set-up changes
 * {@code java.util.logging} after the agent started, then uses classes for the first time.
 *
 * <p>Arguments: {@code levels} resets every JUL logger's level and raises the root level above INFO, which
 * is what Logback's {@code LevelChangePropagator} (as Spring Boot configures it) does for
 * {@code logging.level.root=WARN}. {@code manager} calls {@code LogManager.reset()}, a common step of
 * installing the jul-to-slf4j bridge. {@code contextloader} gives the thread another context class
 * loader, as a servlet container does for a web application.
 */
public class JulResetChild {

    static class BeforeAnyChange { static int value() { return 1; } }
    static class AfterLevelReset { static int value() { return 2; } }
    static class AfterManagerReset { static int value() { return 3; } }
    static class AfterContextLoaderSwitch { static int value() { return 4; } }

    public static void main(String[] args) {
        int sum = BeforeAnyChange.value();
        for (String arg : args) {
            if ("levels".equals(arg)) {
                LogManager manager = LogManager.getLogManager();
                for (Enumeration<String> names = manager.getLoggerNames(); names.hasMoreElements();) {
                    Logger logger = manager.getLogger(names.nextElement());
                    if (logger != null) logger.setLevel(null);
                }
                Logger.getLogger("").setLevel(Level.WARNING);
                sum += AfterLevelReset.value();      // first use: the class is initialized now
            } else if ("manager".equals(arg)) {
                LogManager.getLogManager().reset();
                sum += AfterManagerReset.value();
            } else if ("contextloader".equals(arg)) {
                Thread.currentThread().setContextClassLoader(
                        new java.net.URLClassLoader(new java.net.URL[0], JulResetChild.class.getClassLoader()));
                sum += AfterContextLoaderSwitch.value();
            }
        }
        System.out.println("CHILD_DONE sum=" + sum);
    }
}
