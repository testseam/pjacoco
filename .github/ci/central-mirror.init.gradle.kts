// CI only: Google's mirror of Maven Central ahead of repo.maven.apache.org, which answers the shared runner
// addresses with HTTP 429 now and then. pjacoco itself is never taken from it: the samples must resolve the
// artifacts just published to mavenLocal, not a release of the same version.
allprojects {
    repositories {
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            content { excludeGroupByRegex("dev\\.testseam\\.pjacoco.*") }
        }
    }
}
