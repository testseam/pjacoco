// CI only: Google's mirror of Maven Central ahead of repo.maven.apache.org, which answers the shared runner
// addresses with HTTP 429 now and then. pjacoco itself is never taken from the repositories added here: the
// samples must resolve the artifacts just published to mavenLocal, not a release of the same version.
val mirror = "https://maven-central.storage-download.googleapis.com/maven2/"
val pjacoco = "dev\\.testseam\\.pjacoco.*"

// Plugins and their dependencies: the Plugin Portal redirects those to repo.maven.apache.org. Naming a
// repository here switches off the default one, so the portal has to be named as well.
beforeSettings {
    pluginManagement.repositories {
        maven { url = uri(mirror); content { excludeGroupByRegex(pjacoco) } }
        gradlePluginPortal { content { excludeGroupByRegex(pjacoco) } }
    }
}

allprojects {
    repositories {
        maven { url = uri(mirror); content { excludeGroupByRegex(pjacoco) } }
    }
}
