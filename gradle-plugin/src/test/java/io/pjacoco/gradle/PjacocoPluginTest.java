package io.pjacoco.gradle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

class PjacocoPluginTest {

    private Project applied() {
        Project project = ProjectBuilder.builder().build();
        project.getPlugins().apply("dev.testseam.pjacoco");
        return project;
    }

    @Test
    void registersExtensionWithConventions() {
        Project project = applied();
        PjacocoGradleExtension ext = project.getExtensions().getByType(PjacocoGradleExtension.class);
        assertEquals(6310, ext.getPort().get());
        assertEquals(PjacocoPlugin.DEFAULT_AGENT_VERSION, ext.getAgentVersion().get());
        assertTrue(ext.getDestfile().get().getAsFile().getPath().endsWith("pjacoco"),
                "destfile defaults under build/pjacoco");
    }

    @Test
    void createsResolvableAgentConfiguration() {
        Project project = applied();
        assertNotNull(project.getConfigurations().findByName(PjacocoPlugin.CONFIGURATION_NAME));
        assertTrue(project.getConfigurations().getByName(PjacocoPlugin.CONFIGURATION_NAME).isCanBeResolved());
    }

    @Test
    void controlUrlArgIsPopulatedFromPort() {
        Project project = applied();
        PjacocoGradleExtension ext = project.getExtensions().getByType(PjacocoGradleExtension.class);
        ext.getPort().set(6399);
        assertEquals("-Dpjacoco.control-url=http://127.0.0.1:6399", ext.getControlUrlArg().get());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BSA-REQ-050: an agent option given as a provider is resolved when the argument is composed")
    void anAgentOptionGivenAsAProviderIsResolved() {
        Project project = applied();
        PjacocoGradleExtension ext = project.getExtensions().getByType(PjacocoGradleExtension.class);
        ext.getAgentOptions().put("commitSha", project.provider(() -> "abc123"));
        assertEquals("-javaagent:/x/agent.jar=destfile=/out,port=6310,commitSha=abc123",
                PjacocoPlugin.agentJvmArg(ext, "/x/agent.jar", "/out"));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BSA-REQ-052: an agent option whose provider has no value fails instead of dropping every option")
    void anAgentOptionWithoutAValueFailsInsteadOfDroppingTheOthers() {
        Project project = applied();
        PjacocoGradleExtension ext = project.getExtensions().getByType(PjacocoGradleExtension.class);
        ext.getAgentOptions().put("scheduleCapture", "true");
        ext.getAgentOptions().put("commitSha", project.getProviders().gradleProperty("noSuchProperty"));

        org.gradle.api.InvalidUserDataException e = org.junit.jupiter.api.Assertions.assertThrows(
                org.gradle.api.InvalidUserDataException.class,
                () -> PjacocoPlugin.agentJvmArg(ext, "/x/agent.jar", "/out"));

        assertTrue(e.getMessage().contains("agentOptions"), e.getMessage());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BSA-REQ-050: the composed agent argument carries the agent options")
    void theComposedArgumentCarriesAgentOptions() {
        Project project = applied();
        PjacocoGradleExtension ext = project.getExtensions().getByType(PjacocoGradleExtension.class);
        ext.getAgentOptions().put("scheduleCapture", "true");
        assertEquals("-javaagent:/x/agent.jar=destfile=/out,port=6310,scheduleCapture=true",
                PjacocoPlugin.agentJvmArg(ext, "/x/agent.jar", "/out"));
    }
}
