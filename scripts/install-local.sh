#!/usr/bin/env bash
# Install ALL pjacoco artifacts to the local Maven repo (~/.m2) in one step, so consumers can resolve
# every coordinate (agent, testkit ×4, BOTH plugins) without the public repos.
#
# Why one script: the Gradle modules install via `publishToMavenLocal` while the Maven plugin installs via
# `mvn install`. Doing them separately makes it easy to install only half — e.g. agent/testkit/gradle-plugin
# updated but the maven-plugin left at an old version, so `dev.testseam.pjacoco:pjacoco-maven-plugin:<new>` fails to
# resolve (feedback P4-B). This script keeps them in lockstep.
#
# Usage: ./scripts/install-local.sh            # uses the version from build.gradle.kts
#        ./scripts/install-local.sh 1.4.0      # override the version (all artifacts, both plugins)
#
# PJACOCO_MAVEN_REPO_LOCAL=<dir> installs into that directory instead of ~/.m2 (consumers then build with
# -Dmaven.repo.local=<dir>). Use it to try a build from source without touching the artifacts in ~/.m2.
set -euo pipefail

# A relative directory is meant relative to where the script was called from, not to the repo root.
if [ "${PJACOCO_MAVEN_REPO_LOCAL:-}" != "" ]; then
  case "$PJACOCO_MAVEN_REPO_LOCAL" in
    /*) ;;
    *) PJACOCO_MAVEN_REPO_LOCAL="$PWD/$PJACOCO_MAVEN_REPO_LOCAL" ;;
  esac
fi

cd "$(dirname "$0")/.."

VERSION_ARG=()
if [ "${1:-}" != "" ]; then
  VERSION_ARG=("-PreleaseVersion=$1")
  echo "==> Installing pjacoco $1 to mavenLocal"
else
  echo "==> Installing pjacoco (version from build.gradle.kts) to mavenLocal"
fi

REPO_ARG=()
if [ "${PJACOCO_MAVEN_REPO_LOCAL:-}" != "" ]; then
  REPO_ARG=("-Dmaven.repo.local=$PJACOCO_MAVEN_REPO_LOCAL")
  echo "==> Local repository: $PJACOCO_MAVEN_REPO_LOCAL"
fi

# 1) Gradle modules: agent (shaded) + the four testkit jars + the Gradle plugin.
./gradlew --no-daemon ${VERSION_ARG[@]+"${VERSION_ARG[@]}"} ${REPO_ARG[@]+"${REPO_ARG[@]}"} \
  :agent:publishToMavenLocal \
  :testkit-core:publishToMavenLocal :testkit-junit5:publishToMavenLocal \
  :testkit-junit4:publishToMavenLocal :testkit-restassured:publishToMavenLocal \
  :gradle-plugin:publishToMavenLocal

# 2) Maven plugin (resolves dev.testseam.pjacoco:pjacoco-agent from step 1).
#    With a version override the plugin must carry that version too, and the POM that gets INSTALLED must
#    name that agent version: consumers resolve the agent through the installed POM, so passing
#    -Dpjacoco.agent.version only to this build would leave the installed plugin at the pom.xml version,
#    pointing at the pom.xml agent version (it then attaches whatever agent of that version the consumer
#    finds, e.g. the released one from Maven Central). So build from a copy of the POM with both rewritten.
PLUGIN_POM=maven-plugin/pom.xml
if [ "${1:-}" != "" ]; then
  PLUGIN_POM=maven-plugin/.pom-install-local.xml
  trap 'rm -f maven-plugin/.pom-install-local.xml' EXIT
  awk -v v="$1" '
    !project_done && /<version>[^<]*<\/version>/ {
      sub(/<version>[^<]*<\/version>/, "<version>" v "</version>"); project_done = 1
    }
    /<pjacoco\.agent\.version>/ {
      sub(/<pjacoco\.agent\.version>[^<]*<\/pjacoco\.agent\.version>/,
          "<pjacoco.agent.version>" v "</pjacoco.agent.version>")
    }
    { print }' maven-plugin/pom.xml > "$PLUGIN_POM"
  grep -q "<version>$1</version>" "$PLUGIN_POM" && grep -q "<pjacoco.agent.version>$1</pjacoco.agent.version>" "$PLUGIN_POM" \
    || { echo "!! could not rewrite the version in maven-plugin/pom.xml" >&2; exit 1; }
fi
mvn -B -ntp -f "$PLUGIN_POM" -DskipTests ${REPO_ARG[@]+"${REPO_ARG[@]}"} install

echo "==> Done. Installed dev.testseam.pjacoco artifacts to ${PJACOCO_MAVEN_REPO_LOCAL:-~/.m2}:"
echo "    pjacoco-agent, pjacoco-testkit[-junit5|-junit4|-restassured], dev.testseam.pjacoco (Gradle plugin), pjacoco-maven-plugin"
