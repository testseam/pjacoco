package io.pjacoco.gradle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code pjacoco { agentOptions.put(name, value) }}: a real consumer build whose test JVM gets the real
 * agent. The option used is {@code commitSha}, because the agent writes it to {@code manifest.json} at
 * startup, so the file shows what the agent received.
 */
class PjacocoAgentOptionsFunctionalTest {

    static final int PORT = 6347;

    @Test
    @DisplayName("BSA-REQ-050: an agent option reaches the agent of an attached task")
    void agentOptionsReachTheAgentOfAnAttachedTask(@TempDir Path consumer) throws IOException {
        writeConsumer(consumer, "agentOptions.put(\"commitSha\", providers.gradleProperty(\"sha\").get())");

        BuildResult result = run(consumer, "-Psha=abc123").build();

        assertEquals(TaskOutcome.SUCCESS, result.task(":test").getOutcome(), result.getOutput());
        assertTrue(manifest(consumer).contains("\"commitSha\":\"abc123\""), manifest(consumer));
    }

    @Test
    @DisplayName("BSA-REQ-050: pjacoco.agentJvmArg, the argument for a separately launched server, carries the option")
    void agentJvmArgPropertyCarriesAgentOptions(@TempDir Path consumer) throws IOException {
        writeConsumer(consumer, "agentOptions.put(\"commitSha\", providers.gradleProperty(\"sha\").get())");

        BuildResult result = GradleRunner.create().withProjectDir(consumer.toFile()).withPluginClasspath()
                .withArguments("printAgentArg", "-Psha=abc123", "-q").build();

        String printed = null;
        for (String line : result.getOutput().split("\n")) {
            if (line.startsWith("AGENT_ARG=")) printed = line.trim();
        }
        assertTrue(printed != null && printed.startsWith("AGENT_ARG=-javaagent:"), result.getOutput());
        assertTrue(printed.endsWith(",commitSha=abc123"), printed);
    }

    @Test
    @DisplayName("BSA-REQ-050: changing an agent option runs the attached task again")
    void changingAnAgentOptionReRunsTheTask(@TempDir Path consumer) throws IOException {
        writeConsumer(consumer, "agentOptions.put(\"commitSha\", providers.gradleProperty(\"sha\").get())");
        assertEquals(TaskOutcome.SUCCESS, run(consumer, "-Psha=first").build().task(":test").getOutcome());

        BuildResult second = run(consumer, "-Psha=second").build();

        assertEquals(TaskOutcome.SUCCESS, second.task(":test").getOutcome(),
                "a changed agent option must not leave the task up to date: " + second.getOutput());
        assertTrue(manifest(consumer).contains("\"commitSha\":\"second\""), manifest(consumer));
    }

    @Test
    @DisplayName("BSA-REQ-052: an option the plugin sets itself fails the build and names the setting to use")
    void anOptionThePluginOwnsFailsTheBuild(@TempDir Path consumer) throws IOException {
        writeConsumer(consumer, "agentOptions.put(\"port\", \"7000\")");

        BuildResult result = run(consumer).buildAndFail();

        assertTrue(result.getOutput().contains("'port'"), result.getOutput());
        assertTrue(result.getOutput().contains("'port' setting"), result.getOutput());
    }

    private static GradleRunner run(Path consumer, String... extra) {
        java.util.List<String> args = new java.util.ArrayList<String>();
        args.add("test");
        args.add("--stacktrace");
        args.addAll(java.util.Arrays.asList(extra));
        return GradleRunner.create().withProjectDir(consumer.toFile()).withPluginClasspath().withArguments(args);
    }

    private static String manifest(Path consumer) throws IOException {
        return new String(Files.readAllBytes(consumer.resolve("build/pjacoco/manifest.json")), StandardCharsets.UTF_8);
    }

    private static void writeConsumer(Path consumer, String agentOptionsLine) throws IOException {
        String version = ItSupport.itVersion();
        Path repo = Files.createDirectories(consumer.resolve("flatrepo"));
        Files.copy(Path.of(System.getProperty("pjacoco.it.agentJar")), repo.resolve("pjacoco-agent-" + version + ".jar"));
        Files.copy(Path.of(System.getProperty("pjacoco.it.testkitJar")), repo.resolve("pjacoco-testkit-core-" + version + ".jar"));
        Files.copy(Path.of(System.getProperty("pjacoco.it.testkitJunit5Jar")), repo.resolve("pjacoco-testkit-junit5-" + version + ".jar"));

        write(consumer.resolve("settings.gradle.kts"), "rootProject.name = \"consumer\"\n");
        write(consumer.resolve("build.gradle.kts"),
                "plugins {\n"
              + "    java\n"
              + "    id(\"dev.testseam.pjacoco\")\n"
              + "}\n"
              + "repositories {\n"
              + "    " + ItSupport.CENTRAL_WITHOUT_PJACOCO + "\n"
              + "    flatDir { dirs(\"" + repo.toUri().getPath() + "\") }\n"
              + "}\n"
              + "dependencies {\n"
              + "    testImplementation(\"dev.testseam.pjacoco:pjacoco-testkit-junit5:" + version + "\")\n"
              + "    testImplementation(\"dev.testseam.pjacoco:pjacoco-testkit-core:" + version + "\")\n"
              + "    testImplementation(\"org.junit.jupiter:junit-jupiter:5.10.3\")\n"
              + "    testRuntimeOnly(\"org.junit.platform:junit-platform-launcher\")\n"
              + "}\n"
              + "pjacoco {\n"
              + "    agentVersion.set(\"" + version + "\")\n"
              + "    port.set(" + PORT + ")\n"
              + "    includes.set(listOf(\"com.consumer.Sut\"))\n"
              + "    attachTo.set(listOf(\"test\"))\n"
              + "    " + agentOptionsLine + "\n"
              + "}\n"
              + "tasks.test { useJUnitPlatform() }\n"
              + "tasks.register(\"printAgentArg\") {\n"
              + "    doLast { println(\"AGENT_ARG=\" + pjacoco.agentJvmArg.get()) }\n"
              + "}\n");
        write(consumer.resolve("src/main/java/com/consumer/Sut.java"),
                "package com.consumer;\npublic class Sut { public int f(int n) { if (n < 0) return -1; return 1; } }\n");
        write(consumer.resolve("src/test/java/com/consumer/SutTest.java"),
                "package com.consumer;\n"
              + "import org.junit.jupiter.api.*;\n"
              + "import static org.junit.jupiter.api.Assertions.*;\n"
              + "class SutTest {\n"
              + "    @Test void covers() { assertEquals(1, new Sut().f(5)); }\n"
              + "}\n");
    }

    private static void write(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, content.getBytes(StandardCharsets.UTF_8));
    }
}
