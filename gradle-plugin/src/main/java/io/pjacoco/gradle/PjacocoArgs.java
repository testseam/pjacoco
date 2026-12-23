package io.pjacoco.gradle;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure helpers that compose the agent JVM arguments — kept free of Gradle types so they are trivially
 * unit-testable. The agent's {@code destfile} option is re-interpreted as an output <em>directory</em>
 * (unlike standard jacoco's single-file {@code destfile}).
 */
final class PjacocoArgs {

    private PjacocoArgs() {}

    /** Backward-compatible 5-arg form: aggregate on, default aggregate file, junit4Auto on. */
    static String javaagent(String agentJarPath, int port, String destfile,
                            List<String> includes, List<String> excludes) {
        return javaagent(agentJarPath, port, destfile, includes, excludes, true, null, true);
    }

    static String javaagent(String agentJarPath, int port, String destfile,
                            List<String> includes, List<String> excludes,
                            boolean aggregate, String aggregateFile, boolean junit4Auto) {
        return javaagent(agentJarPath, port, destfile, includes, excludes, aggregate, aggregateFile,
                junit4Auto, null);
    }

    /**
     * @param agentOptions further agent options ({@code pjacoco { agentOptions }}), appended in name order
     *                     after the plugin's own; null or empty adds nothing
     * @throws IllegalArgumentException for an option the plugin sets itself, a malformed name, or a value
     *                                  that cannot be put into the agent argument
     */
    static String javaagent(String agentJarPath, int port, String destfile,
                            List<String> includes, List<String> excludes,
                            boolean aggregate, String aggregateFile, boolean junit4Auto,
                            Map<String, String> agentOptions) {
        StringBuilder opts = new StringBuilder();
        opts.append("destfile=").append(destfile);
        opts.append(",port=").append(port);
        if (includes != null && !includes.isEmpty()) {
            opts.append(",includes=").append(join(includes));
        }
        if (excludes != null && !excludes.isEmpty()) {
            opts.append(",excludes=").append(join(excludes));
        }
        // Aggregate defaults ON in the agent; only append overrides to keep the arg short.
        if (!aggregate) {
            opts.append(",aggregate=false");
        }
        if (aggregateFile != null && !aggregateFile.isEmpty()) {
            opts.append(",aggregateFile=").append(aggregateFile);
        }
        if (!junit4Auto) {
            opts.append(",junit4Auto=false");
        }
        appendAgentOptions(opts, agentOptions);
        return "-javaagent:" + agentJarPath + "=" + opts;
    }

    /** Agent options the plugin composes from its own settings; {@code destdir} is the agent's alias of
     *  {@code destfile}. Passing one of these through {@code agentOptions} would contradict the value the
     *  plugin also uses elsewhere (the control URL, the task's declared output directory). */
    private static final Set<String> OWNED = new HashSet<String>(Arrays.asList(
            "destfile", "destdir", "port", "includes", "excludes", "aggregate", "aggregateFile", "junit4Auto"));

    private static void appendAgentOptions(StringBuilder opts, Map<String, String> agentOptions) {
        if (agentOptions == null || agentOptions.isEmpty()) {
            return;
        }
        // Name order: the same settings always give the same argument (it is a task input).
        for (Map.Entry<String, String> option : new TreeMap<String, String>(agentOptions).entrySet()) {
            String name = option.getKey();
            String value = option.getValue();
            if (OWNED.contains(name)) {
                throw new IllegalArgumentException("pjacoco.agentOptions: '" + name + "' is set by the plugin;"
                        + " use the '" + ("destdir".equals(name) ? "destfile" : name) + "' setting of the"
                        + " pjacoco { } block instead");
            }
            if (!isOptionName(name)) {
                throw new IllegalArgumentException("pjacoco.agentOptions: '" + name + "' is not an agent option"
                        + " name (letters and digits, starting with a letter)");
            }
            if (!isOptionValue(value)) {
                throw new IllegalArgumentException("pjacoco.agentOptions: the value of '" + name + "' must not"
                        + " be empty, contain a comma, whitespace, a control character or a quote, or end in"
                        + " a backslash");
            }
            opts.append(',').append(name).append('=').append(value);
        }
    }

    private static boolean isOptionName(String name) {
        if (name == null || name.isEmpty() || !isLetter(name.charAt(0))) {
            return false;
        }
        for (int i = 1; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!isLetter(c) && !(c >= '0' && c <= '9')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    /** The agent splits its argument at commas. A space, a quote or a trailing backslash does not survive
     *  Maven's argLine (the argument is put in double quotes there), and both plugins keep the same rules.
     *  Shell characters such as {@code $} are not refused: neither Gradle nor surefire goes through a shell. */
    private static boolean isOptionValue(String value) {
        if (value == null || value.isEmpty() || value.charAt(value.length() - 1) == '\\') {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ',' || c == '"' || c == '\'' || Character.isWhitespace(c) || Character.isISOControl(c)) {
                return false;
            }
        }
        return true;
    }

    /** @return the {@code -Dpjacoco.control-url=...} system-property arg the testkit activates on. */
    static String controlUrlArg(int port) {
        return "-Dpjacoco.control-url=http://127.0.0.1:" + port;
    }

    /** jacoco-style include/exclude lists are colon-separated WildcardMatcher patterns. */
    private static String join(List<String> patterns) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < patterns.size(); i++) {
            if (i > 0) {
                sb.append(':');
            }
            sb.append(patterns.get(i));
        }
        return sb.toString();
    }
}
