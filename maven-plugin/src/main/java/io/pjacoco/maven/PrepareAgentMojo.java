package io.pjacoco.maven;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/**
 * Resolves the pjacoco agent and prepares the {@code -javaagent} JVM argument for per-test coverage,
 * mirroring {@code jacoco:prepare-agent}. Sets a project property (default {@code pjacoco.argLine})
 * that you reference from surefire/failsafe {@code argLine} (forked test JVM) or from a server-launch
 * plugin's {@code jvmArguments} (separate process). The property also carries
 * {@code -Dpjacoco.control-url} so the pjacoco testkit activates in the test JVM.
 */
@Mojo(name = "prepare-agent", defaultPhase = LifecyclePhase.INITIALIZE, threadSafe = true)
public class PrepareAgentMojo extends AbstractMojo {

    static final String AGENT_ARTIFACT = "dev.testseam.pjacoco:pjacoco-agent";

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    MavenProject project;

    /** The plugin's own dependencies, keyed {@code groupId:artifactId} — used to locate the agent jar. */
    @Parameter(defaultValue = "${plugin.artifactMap}", readonly = true, required = true)
    Map<String, Artifact> pluginArtifactMap;

    /** Control-endpoint port (also where the agent binds). */
    @Parameter(property = "pjacoco.port", defaultValue = "6310")
    int port;

    /** Output <em>directory</em> for per-test {@code .exec} files (default under {@code target/}). */
    @Parameter(property = "pjacoco.destfile", defaultValue = "${project.build.directory}/pjacoco")
    String destfile;

    /** Name of the project property to set with the composed argument. */
    @Parameter(property = "pjacoco.propertyName", defaultValue = "pjacoco.argLine")
    String propertyName;

    /** jacoco-style include patterns (WildcardMatcher). Empty → agent default {@code *}. */
    @Parameter
    List<String> includes;

    /** jacoco-style exclude patterns. */
    @Parameter
    List<String> excludes;

    /** Write the whole-run aggregate {@code .exec} at shutdown. Default true. */
    @Parameter(property = "pjacoco.aggregate", defaultValue = "true")
    boolean aggregate;

    /** Aggregate file name (or absolute path). Unset → agent default {@code aggregate.exec}. */
    @Parameter(property = "pjacoco.aggregateFile")
    String aggregateFile;

    /** Weave JUnit 4's {@code runLeaf} for zero-touch per-test activation. Default true. */
    @Parameter(property = "pjacoco.junit4Auto", defaultValue = "true")
    boolean junit4Auto;

    /** Skip wiring the agent. */
    @Parameter(property = "pjacoco.skip", defaultValue = "false")
    boolean skip;

    /**
     * Further agent options by name, for the options this goal has no parameter of its own for (for example
     * {@code <agentOptions><scheduleCapture>true</scheduleCapture></agentOptions>}). Each entry is appended
     * to the agent argument as {@code ,name=value}. The names are those of the agent's option table; one
     * this agent version does not know is ignored by the agent with a warning.
     *
     * <p>Not accepted (the build fails): the options this goal sets itself ({@code destfile},
     * {@code destdir}, {@code port}, {@code includes}, {@code excludes}, {@code aggregate},
     * {@code aggregateFile}, {@code junit4Auto}), a name that is not letters and digits, and a value that
     * is empty, contains a comma, whitespace, a control character or a quote, or ends in a backslash.
     */
    @Parameter
    Map<String, String> agentOptions;

    @Override
    public void execute() throws MojoExecutionException {
        if (skip) {
            getLog().info("[pjacoco] skipped (pjacoco.skip=true)");
            return;
        }
        Artifact agent = pluginArtifactMap.get(AGENT_ARTIFACT);
        if (agent == null || agent.getFile() == null) {
            throw new MojoExecutionException("Could not locate " + AGENT_ARTIFACT
                    + " in the plugin's dependencies. Ensure it is published (e.g. mavenLocal).");
        }

        // Quote the -javaagent arg (like jacoco:prepare-agent) so a space in the jar path or destfile
        // does not make surefire split it into multiple JVM args.
        String options;
        try {
            options = options(destfile, port, includes, excludes, aggregate, aggregateFile, junit4Auto, agentOptions);
        } catch (IllegalArgumentException e) {
            throw new MojoExecutionException(e.getMessage(), e);
        }
        String agentArg = "\"-javaagent:" + agent.getFile().getAbsolutePath() + "=" + options + "\"";
        String controlUrlArg = "-Dpjacoco.control-url=http://127.0.0.1:" + port;
        String composed = agentArg + " " + controlUrlArg;

        String existing = project.getProperties().getProperty(propertyName);
        String value = (existing == null || existing.trim().isEmpty()) ? composed : composed + " " + existing;
        project.getProperties().setProperty(propertyName, value);
        getLog().info("[pjacoco] " + propertyName + " set (port=" + port + ", destfile=" + destfile + ")");
    }

    /**
     * The agent's option string (what follows {@code -javaagent:<jar>=}).
     *
     * @throws IllegalArgumentException for an {@code agentOptions} entry that cannot be accepted
     */
    static String options(String destfile, int port, List<String> includes, List<String> excludes,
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
        return opts.toString();
    }

    /** Agent options this goal composes from its own parameters; {@code destdir} is the agent's alias of
     *  {@code destfile}. Passing one through {@code agentOptions} would contradict the value the goal
     *  also uses elsewhere (the control URL). */
    private static final Set<String> OWNED = new HashSet<String>(Arrays.asList(
            "destfile", "destdir", "port", "includes", "excludes", "aggregate", "aggregateFile", "junit4Auto"));

    // The same rules as the Gradle plugin's PjacocoArgs (the two plugins are separate builds and share no code).
    private static void appendAgentOptions(StringBuilder opts, Map<String, String> agentOptions) {
        if (agentOptions == null || agentOptions.isEmpty()) {
            return;
        }
        // Name order: the same configuration always gives the same argument.
        for (Map.Entry<String, String> option : new TreeMap<String, String>(agentOptions).entrySet()) {
            String name = option.getKey();
            String value = option.getValue();
            if (OWNED.contains(name)) {
                throw new IllegalArgumentException("agentOptions: '" + name + "' is set by the plugin; use the"
                        + " <" + ("destdir".equals(name) ? "destfile" : name) + "> parameter instead");
            }
            if (!isOptionName(name)) {
                throw new IllegalArgumentException("agentOptions: '" + name + "' is not an agent option name"
                        + " (letters and digits, starting with a letter)");
            }
            if (!isOptionValue(value)) {
                throw new IllegalArgumentException("agentOptions: the value of '" + name + "' must not be empty,"
                        + " contain a comma, whitespace, a control character or a quote, or end in a backslash");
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

    /** The agent splits its argument at commas, and surefire splits the argLine at spaces. The argument
     *  is put in double quotes, so a backslash at the very end would escape the closing quote. */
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
