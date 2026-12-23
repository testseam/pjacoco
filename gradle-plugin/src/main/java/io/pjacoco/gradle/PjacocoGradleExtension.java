package io.pjacoco.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

/**
 * DSL for the {@code dev.testseam.pjacoco} plugin:
 *
 * <pre>{@code
 * pjacoco {
 *     agentVersion.set("1.3.0")                    // default: the plugin's own version (DEFAULT_AGENT_VERSION)
 *     port.set(6310)
 *     includes.set(listOf("com.example.*"))
 *     excludes.set(emptyList())
 *     destfile.set(layout.buildDirectory.dir("pjacoco"))
 *     attachTo.set(listOf("integrationTest"))      // task names to auto-inject the agent into
 *     agentOptions.put("scheduleCapture", "true")  // any other agent option, by name
 * }
 * }</pre>
 *
 * The plugin also populates the read-only providers {@link #getAgentJvmArg()} and
 * {@link #getControlUrlArg()} for wiring the agent onto a separately-launched server.
 */
public abstract class PjacocoGradleExtension {

    /** Version of {@code dev.testseam.pjacoco:pjacoco-agent} to resolve. */
    public abstract Property<String> getAgentVersion();

    /** Control-endpoint port (also where the agent binds). Default 6310. */
    public abstract Property<Integer> getPort();

    /** jacoco-style include patterns (WildcardMatcher). Empty → agent default {@code *}. */
    public abstract ListProperty<String> getIncludes();

    /** jacoco-style exclude patterns. */
    public abstract ListProperty<String> getExcludes();

    /** Output <em>directory</em> for per-test {@code .exec} files. Default {@code build/pjacoco}. */
    public abstract DirectoryProperty getDestfile();

    /** Names of {@code Test}/{@code JavaExec} tasks to auto-inject the agent (and control-url) into. */
    public abstract ListProperty<String> getAttachTo();

    /** Inject {@code junit.jupiter.extensions.autodetection.enabled=true} so the in-process JUnit 5
     *  extension auto-applies suite-wide (no {@code @ExtendWith}). Default true; set false to opt out. */
    public abstract Property<Boolean> getAutoDetectExtensions();

    /** Write the whole-run aggregate {@code .exec} at shutdown. Default true. */
    public abstract Property<Boolean> getAggregate();

    /** Aggregate file name (or absolute path). Unset → agent default {@code aggregate.exec}. */
    public abstract Property<String> getAggregateFile();

    /** Weave JUnit 4's {@code runLeaf} for zero-touch per-test activation. Default true. */
    public abstract Property<Boolean> getJunit4Auto();

    /**
     * Further agent options by name, for the options this block has no setting of its own for (for example
     * {@code scheduleCapture}, {@code testKeyHeader}, {@code traceKeyAutoCreate}). Each entry is appended to
     * the agent argument as {@code ,name=value}, so it reaches both the {@link #getAttachTo() attached}
     * tasks and {@link #getAgentJvmArg()}. The names are those of the agent's option table; one this agent
     * version does not know is ignored by the agent with a warning.
     *
     * <p>Not accepted (the build fails): the options this block sets itself ({@code destfile},
     * {@code destdir}, {@code port}, {@code includes}, {@code excludes}, {@code aggregate},
     * {@code aggregateFile}, {@code junit4Auto}), a name that is not letters and digits, and a value that
     * is empty, contains a comma, whitespace, a control character or a quote, or ends in a backslash.
     */
    public abstract MapProperty<String, String> getAgentOptions();

    /** Read-only (plugin-populated): the composed {@code -javaagent:...} argument. */
    public abstract Property<String> getAgentJvmArg();

    /** Read-only (plugin-populated): the {@code -Dpjacoco.control-url=...} argument the testkit needs. */
    public abstract Property<String> getControlUrlArg();
}
