# pjacoco

> 🇰🇷 [한국어](README.md) · 🇬🇧 **English** (this page)

<p align="center">
  <a href="https://github.com/testseam/pjacoco/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/testseam/pjacoco/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/testseam/pjacoco/actions/workflows/jacoco-canary.yml"><img alt="JaCoCo version canary" src="https://github.com/testseam/pjacoco/actions/workflows/jacoco-canary.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-yellow.svg"></a>
  <img alt="Java" src="https://img.shields.io/badge/Java-8%2B-orange">
  <img alt="JaCoCo" src="https://img.shields.io/badge/JaCoCo-0.8.11%E2%80%930.8.13-brightgreen">
  <a href="https://central.sonatype.com/artifact/dev.testseam.pjacoco/pjacoco-agent"><img alt="Maven Central" src="https://img.shields.io/maven-central/v/dev.testseam.pjacoco/pjacoco-agent"></a>
  <a href="README.md"><img alt="Docs" src="https://img.shields.io/badge/Docs-KO%20%7C%20EN-green"></a>
</p>

A Java agent that **separates the code coverage each test produces — with zero cross-contamination —
even when tests run in parallel and interleave requests against the same server**. The output is
**vanilla-JaCoCo-compatible `.exec`**, one file per `testId`, so the existing JaCoCo / Sonar /
`jacococli` ecosystem works unchanged.

## Why

JaCoCo was **not designed for per-test separation.** Runtime data accumulates in a single global
`ExecutionDataStore` (keyed by classId); `sessionId` is just a *label* stamped at dump time — there
is no per-session partitioning. Splitting parallel tests by `sessionId` is therefore not a misuse but
**structurally impossible**. The probe (`$jacocoData` boolean[]) is an intentional "unsynchronized
write, minimal overhead" design with no room for a test/request context dimension.

This project solves it **from the outside, without forking JaCoCo** — borrowing and validating the
pattern Datadog's `dd-trace-java` proved: hook the probe-insertion site at instrumentation time and
emit an **additive** call that mirrors each probe into a per-test store. (Deep dive:
[`docs/research/m4-mechanism/`](docs/research/m4-mechanism/).)

## How it works

A **single, self-contained agent** attaches to the target app JVM via `-javaagent`. The `testId`
arrives on each inbound request as an **OpenTelemetry Baggage** header (`baggage: test.id=...`), and an
explicit **control endpoint** defines the flush boundary.

```
Test harness                          Target app JVM  (-javaagent:pjacoco-agent.jar)
   │                                   ┌──────────────────────────────────────────────┐
   │ setup:                            │ premain: embed jacoco-core + ByteBuddy advice  │
   │   POST /__coverage__/test/start ──┼─► TestStoreRegistry: create the T1 store        │
   │       ?testId=T1                  │                                                │
   │ requests (parallel):              │  ServletAdvice: baggage → CoverageContext=T1   │
   │   GET /api/...                    │       (per-request ThreadLocal store)          │
   │   baggage: test.id=T1          ───┼─►  instrumented probes fire                     │
   │                                   │     → CoverageBridge.recordCoverage(...)        │
   │                                   │     → recorded into T1 (global array untouched) │
   │ teardown:                         │                                                │
   │   POST /__coverage__/test/stop ───┼─► flush → coverage/T1.exec  +  T1.json          │
   │       ?testId=T1                  └──────────────────────────────────────────────┘
```

- **Instrumentation**: jacoco-core's `Instrumenter` directly — identical `classId` (CRC64) + probe
  scheme to vanilla.
- **Routing**: right after jacoco's own probe, an additive `CoverageBridge.recordCoverage(Class,
  classId, probeId)` mirrors the hit into the active thread's `testId` store. JaCoCo's global array is
  left intact — if our logic dies, normal behavior survives (additive).
- **Isolation**: the context is a ThreadLocal `TestStore` reference → zero cross-contamination across
  parallel workers.
- **Output**: one `.exec` per testId + a `.json` sidecar + a startup `manifest.json` header.

> **Keystone check**: in a single instrument+run, the per-test probe array equals jacoco's global array
> **byte-for-byte** (`GoldenEquivalenceIT`); concurrent isolation is proven too (`spike/`, e2e).

## Quick start (recommended)

<a id="migrating-from-2x"></a>
### Migrating from 2.x (v3.0.0 coordinate change)

> ⚠️ **v3.0.0 BREAKING — coordinates (groupId) changed:** `io.github.beltian.pjacoco:*` → **`dev.testseam.pjacoco:*`**,
> Gradle plugin id `io.github.beltian.pjacoco` → **`dev.testseam.pjacoco`**. The repository moved to the
> [testseam](https://github.com/testseam) organization and the coordinates follow the testseam umbrella name.
> artifactIds, Java package names (`io.pjacoco.*`), and agent options/system properties (`pjacoco.*`) are
> **unchanged** — only the groupId and the plugin id in your build need updating.
>
> | What | 2.x | 3.x |
> |---|---|---|
> | Maven groupId (agent, four testkits, maven-plugin) | `io.github.beltian.pjacoco` | `dev.testseam.pjacoco` |
> | Gradle plugin id | `io.github.beltian.pjacoco` | `dev.testseam.pjacoco` |
> | Maven `pluginGroups` (if you use the `pjacoco:` prefix) | `io.github.beltian.pjacoco` | `dev.testseam.pjacoco` |
>
> - **Maven dependencies and the Maven plugin:** bumping the old coordinates to a 3.x version still works —
>   a relocation POM forwards to the new coordinates (Maven and Gradle both follow it, with a relocation
>   warning in the build log). Change the groupId to silence the warning.
> - **Gradle plugin id:** the Plugin Portal cannot relocate plugin ids, so the old id stops at **2.1.0**.
>   Switch to `plugins { id("dev.testseam.pjacoco") version "3.0.1" }` to get 3.x.
> - If one build pulls in both old-coordinate 2.x and new-coordinate 3.x, the differing groupIds are not
>   seen as a conflict and the classes load twice. Move everything to the new coordinates.
>
> History: v2.0.0 changed `io.pjacoco:*` → `io.github.beltian.pjacoco:*` (plugin id `io.pjacoco.gradle` →
> `io.github.beltian.pjacoco`). ≤1.4.1 stays on `io.pjacoco`, 2.x on `io.github.beltian.pjacoco`.

> ✅ **Published on Maven Central (v3.0.0+; 2.x under the old coordinates):** the `dev.testseam.pjacoco:*` coordinates (agent,
> the four testkits, and the maven-plugin) resolve straight from Maven Central — **Maven users can
> copy the examples below verbatim.** No extra repository configuration needed.
>
> ✅ **Published on the Gradle Plugin Portal:** `plugins { id("dev.testseam.pjacoco") version "3.0.1" }`
> resolves straight from the Portal — copy the examples below verbatim, no extra setup.
>
> (To install everything from source in one step: `./scripts/install-local.sh`.)
>
> **If building from source is inconvenient**, v1.3.0+ [GitHub Releases](../../releases/latest) attach the
> **agent, the four testkit jars, and the maven-plugin jar** as assets — download them and `mvn
> install:install-file` (or use a Gradle `flatDir`); the Gradle plugin id still resolves via the Plugin
> Portal / mavenLocal — it is **not** among the release assets.
>
> ```bash
> # v1.4.1+ jars embed their POMs, so they install without GAV flags. Order: agent first (the plugin and testkits reference it).
> mvn install:install-file -Dfile=pjacoco-agent-3.0.1.jar \
>   -DgroupId=dev.testseam.pjacoco -DartifactId=pjacoco-agent -Dversion=3.0.1 -Dpackaging=jar   # agent is a shaded jar, so pass the GAV
> mvn install:install-file -Dfile=pjacoco-testkit-3.0.1.jar            # embedded POM
> mvn install:install-file -Dfile=pjacoco-testkit-junit5-3.0.1.jar     # embedded POM (pulls testkit-core transitively)
> mvn install:install-file -Dfile=pjacoco-maven-plugin-3.0.1.jar       # embedded POM
> ```
> ≤1.4.0 release jars carry no testkit POMs, so they install with stub POMs — in that case add
> `pjacoco-testkit` (core) to your dependencies **manually**.
>
> Publishing procedure and validation: [`docs/PUBLISHING.md`](docs/PUBLISHING.md).

Add the build **plugin + testkit**. The plugin resolves the agent and connects it via `-javaagent`; the
testkit owns the per-test boundary (start/stop) and `baggage: test.id=...` propagation. Copy-and-run
examples: [`samples/gradle-sample`](samples/gradle-sample) · [`samples/maven-sample`](samples/maven-sample)
([how to run](samples/README.md)).

**Gradle** (`build.gradle.kts`):

```kotlin
plugins { id("dev.testseam.pjacoco") version "3.0.1" }

pjacoco {
    includes.set(listOf("com.example.*"))
    attachTo.set(listOf("integrationTest"))   // inject the agent + control-url into this test JVM
}
dependencies {
    testImplementation("dev.testseam.pjacoco:pjacoco-testkit-junit5:3.0.1")
    testImplementation("dev.testseam.pjacoco:pjacoco-testkit-restassured:3.0.1")
}
```

```java
@ExtendWith(io.pjacoco.testkit.junit5.PjacocoExtension.class)   // per-test start/stop + test.id
class OwnerBlackBoxIT {
    @BeforeAll static void enable() { io.pjacoco.testkit.restassured.PjacocoRestAssured.enable(); } // baggage
    // ... parallel REST Assured black-box tests ...
}
```

> The example above is for a server that starts inside the test JVM. **If the server is a separate
> process, attach the agent to the server only.** Add the value of `pjacoco.agentJvmArg` to the server's
> launch command, leave the test task out of `attachTo`, and pass it the control address only.
>
> ```kotlin
> tasks.named<JavaExec>("bootRun") { doFirst { jvmArgs(pjacoco.agentJvmArg.get()) } }   // server started by Gradle
> tasks.register("printAgentArg") { doLast { println(pjacoco.agentJvmArg.get()) } }     // value for a launch script
> tasks.named<Test>("integrationTest") { jvmArgs(pjacoco.controlUrlArg.get()) }         // -Dpjacoco.control-url=…
> ```
>
> The output directory in that argument is `build/pjacoco`; change it with
> `pjacoco { destfile.set(layout.buildDirectory.dir("…")) }`.
>
> With the test task in `attachTo` as well, the test JVM also gets an agent on the same port and the same
> output directory. The test JVM can then write a `<testId>.exec` of the same name that replaces the one
> the server wrote.
>
> For JUnit 4 use `@Rule PjacocoRule` from `dev.testseam.pjacoco:pjacoco-testkit-junit4`.

**Maven** (`pom.xml`): `prepare-agent` sets `pjacoco.argLine`, which surefire references.

```xml
<plugin>
  <groupId>dev.testseam.pjacoco</groupId><artifactId>pjacoco-maven-plugin</artifactId><version>3.0.1</version>
  <executions><execution><goals><goal>prepare-agent</goal></goals></execution></executions>
  <configuration><includes><include>com.example.*</include></includes></configuration>
</plugin>
<plugin>
  <groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId>
  <configuration><argLine>${pjacoco.argLine}</argLine></configuration>
</plugin>
```

> Artifact names: agent `dev.testseam.pjacoco:pjacoco-agent`, testkit `dev.testseam.pjacoco:pjacoco-testkit[-junit5|-junit4|-restassured]`,
> Gradle plugin id `dev.testseam.pjacoco`, Maven plugin `dev.testseam.pjacoco:pjacoco-maven-plugin`. Everything
> resolves straight from Maven Central and the Gradle Plugin Portal (no local install needed) —
> publishing procedure and validation: [`docs/PUBLISHING.md`](docs/PUBLISHING.md).

> ⚠️ **Known problem up to v3.0.0: an application can break once the agent is attached.** Classes fail to
> initialize on first use with `ClassCastException: java.lang.Long cannot be cast to [Z` in `$jacocoInit`, because
> the agent handed data over through `java.util.logging`. Seen with the set-ups below; fixed in
> v3.0.1.
>
> - standalone Tomcat (`catalina.sh`): requests to the web application end in HTTP 500
> - a JVM whose `java.util.logging.manager` is JBoss LogManager or the Log4j JUL bridge
> - a Spring Boot application with a root log level above INFO (`logging.level.root=WARN`) in a Gradle test
>   task; adding `logging.level.jacoco-runtime=TRACE` avoids this one

## In-process per-test coverage (no servlet boundary)

Synchronous in-JVM tests — pure unit tests, MockMvc, in-process integration tests — also produce one
`.exec` per testId. The SUT runs **on the test thread**, so no HTTP request or servlet boundary is
needed; each test method's start and end are the flush boundary.

**Prerequisites (this path):** JUnit 5 (Jupiter) or JUnit 4 on the test classpath; JDK 8+ to run;
JDK 17+ to build from source.

**Recommended: plugin + testkit.** Add the `dev.testseam.pjacoco` plugin and the `pjacoco-testkit-junit5`
dependency, and the JUnit 5 extension applies across the whole suite automatically (no annotation).
The Gradle plugin enables JUnit 5 extension autodetection for you, so no `@ExtendWith` is needed — on
Maven you enable it via `junit-platform.properties` (covered under "JUnit 5 auto-registration on Maven"
below). JUnit 4 is handled by the agent, so it needs no `@Rule` either.

```kotlin
plugins { id("dev.testseam.pjacoco") version "3.0.1" }

pjacoco {
    attachTo.set(listOf("test"))          // the test task(s) to inject the agent into
    includes.set(listOf("com.example.*")) // the in-process path needs no control-url
}
dependencies {
    testImplementation("dev.testseam.pjacoco:pjacoco-testkit-junit5:3.0.1")   // JUnit 5 applied automatically
    // JUnit 4 works from the agent alone — no dependency, no @Rule
}
```

**Run it / find the results.** Run the test task the agent is attached to (e.g. `./gradlew test`). The
per-test files land in the output directory (Gradle default `build/pjacoco/`, Maven plugin default `target/pjacoco/`), one
`<FQN>#<method>.exec` (plus a matching `.json` sidecar) per test, alongside a single whole-run
`aggregate.exec`.

**To register the testkit yourself** (e.g. with auto-apply turned off), name the extension/rule:

```java
@ExtendWith(io.pjacoco.testkit.junit5.PjacocoInProcessExtension.class)   // JUnit 5
class CalcTest { /* in-JVM test that calls the SUT directly */ }
```

```java
class CalcTest {   // JUnit 4
    @Rule public final io.pjacoco.testkit.junit4.PjacocoInProcessRule pjacoco =
            new io.pjacoco.testkit.junit4.PjacocoInProcessRule();
}
```

> To turn auto-apply off: JUnit 5 extension auto-registration is `pjacoco { autoDetectExtensions.set(false) }`,
> the JUnit 4 agent handling is `pjacoco { junit4Auto.set(false) }`. (On Maven there is no plugin flag for
> JUnit 5 auto-registration — control it via `junit-platform.properties`
> (`junit.jupiter.extensions.autodetection.enabled=true`) or surefire `systemPropertyVariables`; only the
> JUnit 4 handling is turned off with `<junit4Auto>false</junit4Auto>`.)

### JUnit 5 auto-registration on Maven

The Maven plugin sets only `pjacoco.argLine` and does not touch the JUnit platform config, so enable
auto-apply yourself with either:

- one line in `src/test/resources/junit-platform.properties`:
  `junit.jupiter.extensions.autodetection.enabled=true`
- or the same value passed as a system property in the surefire config:
  `<systemPropertyVariables><junit.jupiter.extensions.autodetection.enabled>true</junit.jupiter.extensions.autodetection.enabled></systemPropertyVariables>`

## Whole-run aggregate file

Alongside the per-test `.exec` files, a single **`aggregate.exec` covering the whole run** is written
by default at JVM shutdown into the same output directory. Its format is vanilla JaCoCo, so `jacococli`
and Sonar read it as-is.

- Rename it: Gradle `pjacoco { aggregateFile.set("all.exec") }` / Maven `<aggregateFile>all.exec</aggregateFile>`
  (agent option `aggregateFile=`). The default name is `aggregate.exec`.
- Disable it: Gradle `pjacoco { aggregate.set(false) }` / Maven `<aggregate>false</aggregate>` (agent option `aggregate=false`).
- One aggregate file is produced per target JVM. If you sharded the run, merge them with standard tooling:
  `java -jar jacococli.jar merge shard1/aggregate.exec shard2/aggregate.exec --destfile all.exec`.
- The aggregate is written from the normal shutdown hook. A hard kill (`kill -9`, etc.) skips it.

## Tracer trace-context consumption (async per-test coverage)

On a service with a tracer attached (the OpenTelemetry javaagent or Brave/Spring Cloud Sleuth), pjacoco hooks the tracer's scope lifecycle and uses **the valid traceId of the current thread as the coverage key**. Coverage from every thread the tracer propagates trace context to (`@Async`, executors, `@TransactionalEventListener`, …), not only the request thread, is attributed to the same key store — this **closes the in-process async attribution gap** that the existing baggage path did not cover.

**Scope (C1 — single service):** covers the request thread plus async hand-offs within the same JVM. Distributed attribution across services (merging the coverage of another JVM reached over Kafka/HTTP under the same testId) is covered in [Distributed merge across services (C3)](#distributed-merge-across-services-c3) below.

**coverage key = raw traceId.** The key is the tracer's traceId string; its mapping to a `testId` display name is registered through [traceId → testId mapping registration (C2)](#traceid--testid-mapping-registration-c2) below. When there is no tracer, or the current thread has no valid trace context, the agent falls back to the existing baggage `test.id` / JUnit automatic path, and behavior is the same as before. **No hard runtime dependency on a tracer** — in an environment without a tracer library the agent still loads normally and runs on the existing path.

### trace-store lifecycle (long-running services)

An always-on service cannot have its JVM shut down, so with `traceKeyAutoCreate=true` an **idle reaper** is enabled automatically. The reaper runs in the background every `traceReaperIntervalMillis` (default 10s): it flushes a traceId store that has had no update for `traceIdleFlushMillis` (default 30s) to `<traceId>.exec` and then evicts it from memory — the coverage becomes collectable without stopping the JVM. For late async writes that arrive right after a flush, the store is kept for `traceLateWriteGraceMillis` (default 10s) and flushed again. If coverage comes in again under the same key after the eviction (long async chains, retries), the new store **continues** the earlier key and OR-merges its probes into the existing `<traceId>.exec` (it does not overwrite; the sidecar `generation` is 1 or higher). The record of earlier generations is kept inside the JVM for the most recent 100,000 keys. A test started again through the control plane's `start` (a retry) is, as before, treated as a new run and overwrites. When the number of stores approaches `maxstores` (agent option, default 1000), idle stores are evicted before in-flight (recently active) stores (the `inFlightGuardMillis` option adjusts the strength of that protection), and an unavoidable in-flight eviction can be observed through the `evictedInFlightTraces` metrics counter.

### How to enable

Add the agent option `traceKeyAutoCreate=true`. When this option is off (the default), the tracer consumption path is not installed and behavior is unchanged.

**Brave / Spring Cloud Sleuth (single service):**

Brave is already on the application classpath, so attaching pjacoco alone is enough; no separate javaagent is needed.

```bash
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,traceKeyAutoCreate=true \
     -jar your-sleuth-app.jar
```

**OpenTelemetry javaagent (single service):**

For OTel, the OTel javaagent must be listed as a `-javaagent` **before pjacoco**. The OTel javaagent has to install its `ContextStorage` weave before pjacoco loads for the scope hook to attach correctly.

```bash
java -javaagent:opentelemetry-javaagent.jar \
     -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,traceKeyAutoCreate=true \
     -jar your-otel-app.jar
```

> Without `traceKeyAutoCreate=true`, both the automatic creation of traceId stores and the installation of the scope weave are disabled. On the OTel path, listing the OTel javaagent after pjacoco may keep the scope weave from working properly, so the order must be kept.
>
> The **file name** of the OTel javaagent jar **can be changed freely** (e.g. mounted in a container as `-javaagent:/opt/otel/otel.jar`). pjacoco identifies the javaagent by the presence of the OTel shaded context-storage class inside the jar, not by the file name.

### Header conventions (Micrometer/Brave B3 support)

When the tracer path above is off (the baggage fallback), the agent looks up three inbound headers in
order, and the first valid value wins:

| Convention | Inbound header | Value format | Typical stack |
|---|---|---|---|
| W3C Baggage | `baggage` | `test.id=<id>[,...]` | OTel javaagent, testkit default |
| Brave/Micrometer field | `test.id` | `<id>` | Boot 3 + `micrometer-tracing-bridge-brave`'s `remote-fields` |
| legacy Sleuth | `baggage-test.id` | `<id>` | Boot 2 / Sleuth-era stacks |

**Emitting field headers from the testkit.** Pass a `HeaderStyle` (`W3C_BAGGAGE` / `FIELD` / `BOTH`) to
`enable()` / `baggageFilter()` to choose the outbound wire format. The existing no-arg `enable()` still
emits `W3C_BAGGAGE` only (no behavior change):

```java
@BeforeAll
static void enable() {
    io.pjacoco.testkit.restassured.PjacocoRestAssured.enable(io.pjacoco.testkit.HeaderStyle.FIELD);
}
```

For the SUT to carry that field header through its own app-level propagation (B3), register it as a
remote field (`application.yml`):

```yaml
management:
  tracing:
    baggage:
      remote-fields: test.id
```

**Priority / conflict rule.** With `traceKeyAutoCreate=true`, when the tracer path is active (the current
thread has a valid trace context), none of the headers above becomes the store key — the key is always the
traceId, and the header fallback applies only when there is no tracer context. With `traceKeyAutoCreate`
off (the default), a request is bound by the headers above even if the application has a tracer. The only
exception is a test that was started under that traceId while the scope of that trace is already open when
the request enters the filter chain (up to v3.0.1 the headers were not read in an application with a tracer:
with the default settings the request was bound to no test, and with `autoRegister=true` it was recorded
into an exec named after the traceId). Within the fallback, even when one request carries
several of the headers, the first valid value is taken in the order `baggage` (W3C) > `test.id` >
`baggage-test.id`.

**Precondition for async attribution.** For work handed off to `@Async` methods or an executor to be
attributed to the same tracer-keyed store, the executor needs a context-propagating `TaskDecorator`
(documented for Boot 3 / Spring 6.1):

```java
executor.setTaskDecorator(new org.springframework.core.task.support.ContextPropagatingTaskDecorator());
```

Without it, trace context does not propagate to the async thread, so that work's coverage is not
attributed to the same store.

### traceId → testId mapping registration (C2)

To map a traceId to a human-readable `FQCN#method` testId, use the control endpoint.

```bash
# map a traceId to a testId (called by the runner/harness right after the test starts)
POST /__coverage__/trace/map?traceId=<32hex>&testId=<FQCN%23method>
```

- Once a mapping is registered, that coverage is written at report time as an `.exec` named `FQCN#method`.
- An **unregistered traceId** uses the raw traceId string as the testId as-is (the raw traceId shows up in the report — an intended fallback).
- Several traceIds can be registered for one testId (N:1 — retries, multiple outbound calls). When the runner runs `TraceCoverageMerger` offline, all traceId `.exec` files of the same testId are OR-merged into a single `<testId>.exec`.
- At JVM shutdown the current mappings are dumped to `<destfile>/trace-map.properties`.
- When the `maxTraceMappings` (default 100000) LRU cap is exceeded, old entries are evicted automatically.

> **Behavior change (C2):** the `PjacocoExtension` (JUnit 5) and `PjacocoRule` (JUnit 4) black-box adapters now produce the testId as `FQCN#method` (fully qualified class name#method name) — this can differ from the earlier SimpleClassName form, so check any script that relies on existing `.exec` file name patterns.

### Distributed merge across services (C3)

To collect one test's coverage across several services, have each service write its per-traceId `.exec` files into its own subdirectory of a **shared volume** (agent options `destfile=/shared/<service>` + `traceKeyAutoCreate=true`); always-on services are flushed by the idle reaper without stopping the JVM (see "trace-store lifecycle" above). After the tests finish, the runner writes the central `trace-map.properties` (`traceId=FQCN#method`) once and **collects and merges with a drain wait** using the following CLI:

```bash
java -cp <pjacoco-agent.jar> io.pjacoco.agent.output.TraceMergeMain \
  --shared /shared --map trace-map.properties --report ./report --drain-wait-ms 15000
```

- `--shared <dir>`: discovers the subdirectories (`/shared/<service>/`) as services, waits `--drain-wait-ms` (default 15000ms) for asynchronous downstream (Tram/CDC/Kafka) flushes, then collects. Explicit input is `--service-dir <name>=<dir>` (repeatable; immediate, without the drain wait).
- Result: `report/<service>/<testId>.exec` — coverage merged **per service and per testId** (separate service directories avoid JaCoCo classId collisions). An unregistered traceId falls back to the raw traceId as its testId.
- In a distributed run, set each service's reaper idle threshold shorter than the drain wait (e.g. `traceIdleFlushMillis=5000`) so that the `.exec` files are ready at collection time.
- **E2E demonstration (both tracer vectors, live on 2026-06-20):**
  - **Brave** — [`agent/e2e/legacy-tram-distributed-coverage.sh`](agent/e2e/legacy-tram-distributed-coverage.sh): legacy-tram, 3 services (order-web→reservation→Kafka/CDC→ledger). The coverage of the downstream ledger (Kafka/CDC async) is attributed to the same testId (classCount 6/6/2).
  - **OpenTelemetry** — [`agent/e2e/tainted-spring-distributed-coverage.sh`](agent/e2e/tainted-spring-distributed-coverage.sh): tainted-spring (diary→Kafka `diary.created`→mindgraph `DiaryCreatedConsumer`, a separate JVM). OTel javaagent 2.11.0 + pjacoco both attached, W3C `traceparent` propagation. The coverage of the downstream mindgraph (Kafka consumer) is attributed to the same testId (842B/1072B).
  - Both scripts also run as the JUnit `{LegacyTram,TaintedSpring}DistributedE2E` tests behind an `assumeTrue` gate (Docker + environment paths), and are skipped when the environment is absent.

## Per-test attribution of message listeners (including batches)

Code run by a message consumer is not attributed through the `baggage` header the way an HTTP request is.
Name a header with the agent option `testKeyHeader`, and the agent reads that header of each message as the
testId and records the listener call into that test. The supported listener kinds are listed in the
`testKeyHeader` row of [Agent options](#agent-options).

```bash
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,testKeyHeader=x-test-id \
     -jar your-app.jar
```

The sender puts the testId into a header of that name. It must be the id the test was started with (with
the testkit: `io.pjacoco.testkit.Pjacoco.currentTestId()`).

```java
ProducerRecord<String, String> record = new ProducerRecord<>("orders", key, value);
record.headers().add("x-test-id", testId.getBytes(StandardCharsets.UTF_8));   // a Kafka header value is UTF-8 bytes
```

For JMS the name is read as a string property (the JMS specification does not allow a hyphen in a property
name, so use one like `xTestId`), for AMQP as a message header
(`messageProperties.setHeader("x-test-id", testId)`). When a build plugin attaches
the agent, pass the option through `agentOptions` (Gradle `pjacoco { agentOptions.put("testKeyHeader", "x-test-id") }`,
Maven `<agentOptions><testKeyHeader>x-test-id</testKeyHeader></agentOptions>`).

A **batch listener** (Kafka `List<ConsumerRecord>`/`ConsumerRecords`, AMQP `onMessageBatch`; from v3.0.1
on) handles several records in one call, so the header values in the batch decide. For AMQP this
is a listener that receives a `List<Message>` (`setBatchListener(true)` + `setConsumerBatchEnabled(true)` on
the container factory).

| Header values in the batch | Attribution |
|---|---|
| all name the same test | that test; what records without the header do goes to it too |
| two or more tests | the whole call goes to every one of them that is running (started and not yet stopped). `sharedBatches` in the sidecar of each goes up by 1. A test that has ended or was never started gets nothing |
| no record has the header | nothing changes |
| none of the named tests is running | no test |
| any value that looks like a path (`/`, `\`, `..`, …) | no test, for the whole call |

- If a sidecar has `sharedBatches`, that test's `.exec` also holds what the other tests' records in the same
  batch did. It goes up for a mixed batch even when only one test took it.
- In the `[pjacoco] summary:` log line at JVM shutdown, `mixedBatches` counts the mixed batches that running
  tests shared, `unsafeTestKeys` the values that looked like a path, and `rejected` the values refused because
  no such test was running. Refused values also get a
  warning line each (up to 20 per kind).
- Work the table says goes to no test can still be counted as `droppedProbes` in the sidecar of a test, when
  that test is the only one running at that moment (the same rule as the background-thread item under
  [Scope](#scope)).
- With `autoRegister=true` a value that was never started, and one that was already stopped, becomes a new
  test and takes its share.
- To split exactly per test, keep each listener call to the records of one test. A topic per test is the
  sure way. Splitting by partition needs a consumer of its own per partition (for example `concurrency` equal
  to the number of partitions): one consumer reading several partitions gets their records mixed in one poll.
- Checked with: Spring Kafka 3.2 `@KafkaListener` batch listeners (`List<ConsumerRecord>`, `ConsumerRecords`)
  and a Spring AMQP batch `@RabbitListener` (`List<Message>`); an embedded broker (EmbeddedKafka) and brokers
  in their own process (Kafka 3.9, RabbitMQ 4); the listener inside the test JVM and in a JVM of its own. All
  five rows of the table were checked. With 19,200 records on 4 consumers, and with 2,560
  JMS (ActiveMQ) messages on 8 listeners, the attribution of 128 tests was exactly as expected.

## Per-test attribution of scheduled executions

> **Version.** Available from v3.0.1 on. An agent up to v3.0.0 ignores `scheduleCapture` with an `unknown option`
> warning.

An execution the scheduler starts by the clock (Spring `@Scheduled`, a Quartz `Job`) has neither a header
nor a parent trace to carry a test id, so by default its code reaches no test's `.exec`.
`scheduleCapture=true` records these executions separately and merges the ones that **overlap a test's
time window** into that test.

```bash
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,scheduleCapture=true \
     -jar your-app.jar
```

`scheduleAttribution` and `scheduleCoalesceGapMillis` only take effect together with `scheduleCapture=true`;
given without it, the agent warns at start-up.

**Marking the test.** With the default (`scheduleAttribution=optin`) only tests that say they exercise
scheduled work take it. An unmarked test behaves exactly as before.

```java
@CoversScheduled                       // io.pjacoco.testkit.junit5.CoversScheduled; on a class it covers every test of the class (@Nested and subclasses too)
@Test
void expiredOrdersAreCancelledByTheNightlyJob() {
    createExpiredOrder();
    await().untilAsserted(() -> assertThat(orderStatus()).isEqualTo(CANCELLED));   // the test waits for the job
}
```

Without the testkit, mark the test with `POST /__coverage__/test/start?testId=…&scheduled=true` (black box)
or `io.pjacoco.agent.api.CoverageControl.claimScheduled(testId)` (in-process, after `activate`). `scheduled`
must be `true` or `false`; any other value is answered with `400` and starts no test.

**JUnit 4.** Put `@io.pjacoco.testkit.junit4.CoversScheduled` of `pjacoco-testkit-junit4` on a method or a class.
The agent's automatic JUnit 4 handling (the default, no rule needed), `PjacocoInProcessRule` and `PjacocoRule`
all honour it.

Do not call `Pjacoco.start(…, true)` on top of the automatic handling or of a rule. It is taken as a restart
of the same testId (`retry overwrite` warning) and the test loses its own coverage.

Without `scheduleCapture=true` on the agent the marks above do nothing. The agent then logs a
`[pjacoco][WARN] … scheduleCapture=true …` warning once, in the JVM it runs in (the server's log when the
server is a separate process). If the sidecar of a marked test has no `scheduledRuns`, look for that warning
first. When the application runs inside the test JVM, Gradle does not show the test JVM's stderr on the
console: look in the test report (`build/reports/tests`, `build/test-results/**/*.xml`). Maven surefire shows
it on the console as well.

**When a build plugin attaches the agent.** Agent options the plugin settings have no entry of their own for
(`scheduleCapture`, `scheduleAttribution`, `testKeyHeader`, …) go into `agentOptions` by name. The rules are
under [Agent options](#agent-options).

```kotlin
pjacoco {
    includes.set(listOf("com.example.*"))
    attachTo.set(listOf("test"))
    agentOptions.put("scheduleCapture", "true")
}
```

```xml
<plugin>   <!-- the plugin declaration of the quick start (version, prepare-agent execution) plus agentOptions -->
  <groupId>dev.testseam.pjacoco</groupId><artifactId>pjacoco-maven-plugin</artifactId>
  <configuration>
    <agentOptions>
      <scheduleCapture>true</scheduleCapture>
    </agentOptions>
  </configuration>
</plugin>
```

**What is written.** A scheduled job repeats the same work, so one exec is written per **coverage shape**,
not per execution (for example an idle tick and a tick that did work). An index records when each shape ran.

```
coverage/_scheduled/
  com.example.OrderJob#cancelExpired-1f3a9c0e-40a159249e5a.exec   # <job name>-<hash of the name>-<hash of the shape>.exec
  quartz-reports.nightly-aeba5d70-41e62d50a990.exec               # a Quartz job: quartz-<group>.<job name>-…
  runs-<pid>-<nonce>-000000.tsv                                   # start<TAB>end<TAB>exec name (times in epoch milliseconds)
  overflow-<pid>-<nonce>.exec                                     # only past 1,024 shapes in a JVM
```

One line of the index is an **interval**, not one execution. Executions of the same shape that follow each
other within `scheduleCoalesceGapMillis` are joined into one interval, and as the interval grows, lines
with the same start and a later end are appended. The first execution of a job can add one more shape,
because class initialization is part of it.

Past 1,024 shapes in a JVM a new shape is not written on its own but merged into the single
`overflow-…exec`. A test that takes a later execution can then get wider coverage than the execution really
had, and `scheduledShapeOverflow` in the `[pjacoco] summary:` log line at JVM shutdown goes up.

**When it is merged.**

- **Control plane / in-process** (the agent sees the test's start and end): the agent merges when the test
  stops. Check `scheduledRuns` (index intervals that overlap the test's window) and `scheduledShapes` (their
  shapes) in the sidecar. `scheduledExecutions` in the shutdown summary line is the number of
  executions; `scheduledRunsMerged` there is the sum of the intervals merged into tests. A test with no
  overlapping execution, no coverage of its own and no `droppedProbes` counted against it gets no `.exec` and
  no sidecar.
- **Tracer mode / several services** (the agent does not see test boundaries): the testkit writes each
  test's window (`-Dpjacoco.test-windows=<dir>`) and the merge CLI merges at report time.

  ```bash
  java -cp pjacoco-agent.jar io.pjacoco.agent.output.TraceMergeMain \
       --shared /shared --map /shared/trace-map.properties --report /report \
       --test-windows /shared/windows          # start<TAB>end<TAB>testId per line
       # --schedule-slack-ms 200               # widen the windows if runner and service clocks differ
  ```

  `pjacoco.test-windows` is a system property of the test JVM. The testkit records only the tests marked as
  taking scheduled work, in `windows-<pid>-<nonce>.tsv` in that directory (times in epoch milliseconds). The
  merge CLI merges every window in the files, so `scheduleAttribution` does not apply to the report-time merge. If part
  of the index or a shape exec cannot be read, everything else is merged and the exit code is `3`.

**Limits to know.**

- Attribution is by **overlap in time**, not by cause: two marked tests whose windows overlap both get the
  execution. If that matters, keep scheduled tests from running together (e.g. `@ResourceLock("scheduler")`).
- One tick that processes the data of several tests cannot be split between them.
- The coverage of an idle tick is attributed too when its interval overlaps.
- An execution that starts after the test ended is not part of it: the test has to wait for the job.
- Work a scheduled execution hands on to an executor, a message or an HTTP call is not followed.
- Covered: Spring `ScheduledMethodRunnable` (`@Scheduled`) and Quartz `Job.execute`. Not covered:
  `TaskScheduler.schedule(Runnable)` called directly, `ScheduledExecutorService`, reactive/coroutine
  `@Scheduled`. `@Scheduled` was verified on real applications with Spring Framework 6.1 (Boot 3.3) and
  7.0 (Boot 4.0): with no tracer, with the OpenTelemetry javaagent (2.11, 2.34) and with Micrometer + Brave.
  Quartz was verified with a real scheduler (2.5, `QuartzJobBean` of Spring 7.1), with no tracer and with the
  OpenTelemetry javaagent, and with Quartz 2.3 (Boot 3.3) for a `QuartzJobBean` and a plain `Job`. What
  Quartz does before it calls `execute` — the job's constructor, property injection by the job factory — is
  not captured. `QuartzJobBean` applies the JobDataMap values through setters inside `execute`, so those
  setters are captured.
- The in-memory index keeps the latest 65,536 intervals, the on-disk index the latest 1,000,000 lines per
  JVM. A test reaching further back is flagged by `scheduledRunsTruncated` in its sidecar or by a warning of
  the merge CLI.

Design and rationale (Korean): [`docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md`](docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md)

## Tests that record nothing (`emptyExec`)

If a test records no probe of instrumented code between `start` and `stop`, the agent by default writes
neither its `.exec` nor its `.json`. A missing file alone does not say whether the test was measured and
recorded nothing, or was not measured. With the agent option `emptyExec=true` such a test is written as
well (not in v3.0.1; from the release after it).

```bash
java -javaagent:pjacoco-agent.jar=destdir=coverage,port=6310,includes=com.example.*,emptyExec=true \
     -jar your-app.jar
```

With a build plugin, pass it through `agentOptions` (Gradle
`pjacoco { agentOptions.put("emptyExec", "true") }`, Maven `<agentOptions><emptyExec>true</emptyExec></agentOptions>`).

- `<testId>.exec` is a JaCoCo file with the one session of that test and no class data. `jacococli` and
  `ExecFileLoader` read it like any other exec.
- `<testId>.json` has `classCount` and `recordedProbes` 0 and no `droppedProbes`. A sidecar with `classCount` 0
  that does have `droppedProbes` is not a test that recorded nothing but a test that lost coverage (the files
  of such a test are written with or without the option).
- A `keySource` of `control,baggage` or `control,header` means a request was bound to the test and recorded
  no probe. That includes a request a servlet filter answered before it reached a servlet (a request is
  bound where it enters the filter chain). Just `control` means no request or message was bound to the test
  at all: the test sent no request; the request carried no testId; or, with `traceKeyAutoCreate=true`, a
  tracer (OTel/Brave) is active, so the request was bound by its trace id and not by the testId (a header
  named by `testKeyHeader` wins over the trace id).
- The answer to a binary stop (`format=binary`) stays 204. With `persist` on (the default) the `.exec` is
  written to disk.
- It also applies to tests on the in-process path (`PjacocoInProcessExtension`, JUnit 4 auto mode).
- If a test that is started again under the same testId (a retry) records nothing this time, the files of
  the earlier attempt are replaced by files that say so. Without the option the files of the earlier
  attempt stay. A binary stop writes no sidecar, so a retry that ends with a binary stop replaces the
  `.exec` only and leaves the `.json` of the earlier attempt.

**Give each JVM its own output directory.** If two JVMs whose agents have `emptyExec=true` write to the same
output directory and both receive `start`/`stop` for the same testId, the files of the JVM that ran none of
that test's code replace the files the other JVM wrote. This applies to several services sharing one
directory, and to a test JVM that carries the agent while the server is a separate process (the in-process
extension ends the test under the same testId).

A test that did send a request records nothing in these cases:

| Case | What happens |
|---|---|
| Code that is not instrumented answers | A framework filter's 401/403 (Spring Security), a 400 from request conversion, a 405, a 404 for an unknown path, an actuator endpoint. Only code outside `includes` ran. |
| The handler throws on its first line | JaCoCo puts no probe before the first line of a method. An exception on the first line leaves no probe of that method recorded. If it is thrown on a later line, the probes passed before it are recorded (JaCoCo puts probes at branches and in front of lines that contain a method call). The standard JaCoCo agent behaves the same. |
| The code runs outside the request thread | Message consumers are bound with `testKeyHeader`, see [Per-test attribution of message listeners](#per-test-attribution-of-message-listeners-including-batches). For work handed to another thread see [Tracer trace-context consumption](#tracer-trace-context-consumption-async-per-test-coverage). |

**The code of servlet filters is recorded for the test of the request** (not in v3.0.1; from the release
after it). A request is bound to its test where it enters the filter chain (`FilterChain.doFilter`), so the
code of the filters in front of the servlet (Spring Security, a JWT filter of the application), a path on
which a filter answers 401/403 by itself, and the filter code that runs after the servlet all reach that
test's exec. Up to v3.0.1 a request was bound in `HttpServlet.service`, and filter code reached no test. A
unit test that calls a filter directly in the test JVM (`filter.doFilter(req, res, new MockFilterChain())`)
keeps the test context of the in-process path. Things to know:

- Code that runs after the controller's answer has been sent (filter code after `chain.doFilter`, an
  interceptor's `afterCompletion`) may still be running when the client has the response. A test that calls
  `stop` as soon as it has the response can miss that part.
- Binding and counting are per dispatch, not per request. If a filter rejects with `sendError` and the
  container dispatches again to an error page (`/error`), counters such as `fallbackActivations` rise twice
  for that request.
- With `traceKeyAutoCreate=true` a request is bound when its trace scope opens. The code of filters that run
  before the filter that opens it (Spring Boot's `ServerHttpObservationFilter`) is not recorded.

**Limitation: reactive (WebFlux, reactor-netty) applications cannot have requests bound to tests.** This
includes Spring Cloud Gateway (`spring-cloud-starter-gateway-server-webflux`). See [Scope](#scope).

## Using the agent directly (low level)

You can also drive the agent jar with `-javaagent` yourself, without the plugin.

> **Attaching without the testkit = a vanilla-JaCoCo drop-in (aggregate only).** The default `mode=strict`
> means that without the testkit's per-test start/stop boundary there are zero per-test `.exec` files and
> only the whole-run aggregate (`aggregate.exec`) accumulates — this is the simplest way to get the same
> total coverage as vanilla, with no build changes. Add the plugin + testkit from [Quick
> start](#quick-start-recommended) when you want per-test. Since no control plane is needed, `control=false`
> (or `port=0`) avoids port conflicts.

First get the jar — from [Releases](../../releases/latest), or build it:

```bash
# Download a specific version (find the version on the Releases page)
wget https://github.com/testseam/pjacoco/releases/download/v3.0.1/pjacoco-agent-3.0.1.jar
# Or grab the latest release with the gh CLI
gh release download --repo testseam/pjacoco --pattern 'pjacoco-agent-*.jar'
# Or build it (JDK 17+ to run Gradle; the artifact targets Java 8)
JAVA_HOME=<jdk17+> ./gradlew :agent:shadowJar    # → agent/build/libs/pjacoco-agent.jar
```

> ⚠️ **v1.3.0 BREAKING — agent jar renamed:** `jacocoagent-parallel*.jar` → **`pjacoco-agent*.jar`** (= the
> Maven artifactId `dev.testseam.pjacoco:pjacoco-agent`). **Depend on the coordinate `dev.testseam.pjacoco:pjacoco-agent`, not the
> filename** — scripts that `find`/download by the old name will break. v1.3.0–v1.4.x releases also attach the
> old name `jacocoagent-parallel-<ver>.jar` as a **deprecated alias asset** during the migration window (removed
> afterwards).

Attach it to the target app, then drive the control endpoint from the test harness:

```bash
# 1) Attach to the target app
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.* \
     -jar your-app.jar

# 2) Open / propagate / close the boundary
curl -XPOST 'http://127.0.0.1:6310/__coverage__/test/start?testId=T1&shardId=s1'
curl -H 'baggage: test.id=T1' 'http://app/api/...'          # propagate testId per request (OTel Baggage)
curl -XPOST 'http://127.0.0.1:6310/__coverage__/test/stop?testId=T1&result=passed'

# (v1.4.0+) binary stop: receive the exec bytes directly in the HTTP response body (no disk file needed)
curl -XPOST -o T1.exec \
  'http://127.0.0.1:6310/__coverage__/test/stop?testId=T1&format=binary&persist=false'
# Response: 200 + exec bytes (204 for an empty store), with X-Pjacoco-TestId/ClassCount/RecordedProbes/
# DroppedProbes/Persisted meta headers. persist defaults to true (the <testId>.exec is still written to
# disk even when received in the response) — disable via the agent option persistOnStop=false or the
# query persist=false.

# 3) Report with standard jacoco tooling
java -jar jacococli.jar report coverage/T1.exec --classfiles app/classes --html out/T1
```

**Control-endpoint contract (tightened in v1.4.1):** every endpoint is **POST-only** (anything else is
405). `stop` for an unknown testId is a **404** on both the text and binary paths (the ≤1.4.0 text path
returned a false `200 "stopped"` — fixed so harnesses detect the failure). An unsupported `format` value
is a **400** and does not consume the in-flight store. The endpoint is **unauthenticated**, so keep the
default loopback binding — binding a non-loopback interface via `address=` logs a warning, and anyone who
can reach it can start/stop/flush collection (be especially careful on shared CI runners).

### Agent options

**Passing options from a build plugin (from v3.0.1 on).** An option of the table below that the
plugin settings have no entry of their own for goes into `agentOptions` by name and value. It is appended as
`,name=value` to the agent of every `attachTo` task and to `pjacoco.agentJvmArg` (for a separate server).

```kotlin
pjacoco { agentOptions.put("traceKeyAutoCreate", "true") }                               // Gradle
```

```xml
<configuration><agentOptions><traceKeyAutoCreate>true</traceKeyAutoCreate></agentOptions></configuration>   <!-- Maven -->
```

- Options the plugin sets itself (`destfile`/`destdir`, `port`, `includes`, `excludes`, `aggregate`,
  `aggregateFile`, `junit4Auto`) cannot go into `agentOptions`; use their own settings. The build fails
  otherwise.
- A name must be letters and digits, starting with a letter. A value must not be empty, contain a comma,
  whitespace, a control character or a quote, or end in `\`. The build fails otherwise.
- `control` and `address` are passed this way too. The control address the plugin gives the test JVM is fixed
  at `127.0.0.1:<port>`: with `control=false` nothing listens there (the in-process path does not use it), and
  with an `address` that is not loopback it cannot be reached at that address.
- When you put the value of `pjacoco.agentJvmArg` on a shell command line yourself, quote it: a shell may
  interpret a `$` or `;` in an option value.
- A name the agent does not know is not stopped by the plugin; the agent ignores it with an `unknown option`
  warning.

| option | meaning | default |
|---|---|---|
| `destdir` / `destfile` | output **directory** (many per-test files). Since the value is a directory, not a single file, `destdir` is the clearer alias (`destdir` wins if both are set; avoids confusion with vanilla jacoco's single-file `destfile`). | `coverage` |
| `includes`/`excludes` | instrumentation scope (jacoco `WildcardMatcher`). The default `*` instruments **application classes only** and auto-skips JDK runtime classes (bootstrap/platform loaders: `java.*`/`sun.*`/`jdk.*`/`com.sun.*`, …) — instrumenting those crashes premain with a native JPLIS assertion (same as jacoco `inclbootstrapclasses=false`). | `*` / `` |
| `inclbootstrapclasses` | also instrument JDK runtime classes (bootstrap/platform loaders) — opt-in. Default `false`; enable only if you specifically need JDK-class coverage and accept the risk. | `false` |
| `control` | whether to start the control endpoint (per-test start/stop · trace/map HTTP). **Pure aggregate/in-process users can set `control=false`** to drop the port-bind cost and conflicts entirely (when no testkit/per-test control is needed). | `true` |
| `port`/`address` | control endpoint binding. **`port=0` binds an ephemeral port** (avoids parallel conflicts); the actual port is exposed via the `pjacoco.control-port` system property. | `6310` / `127.0.0.1` (loopback) |
| `autoRegister` | record a testId that arrives without a prior `start` (default strict: not recorded) | `false` |
| `aggregate` | write the whole-run aggregate `.exec` at shutdown | `true` |
| `aggregateFile` | aggregate file name or absolute path. A **`%p` (JVM PID) placeholder** in the name (`aggregate-%p.exec`) namespaces the dump per JVM, so a multi-module reactor where each module forks its own test JVM into the same directory won't overwrite each other (merge afterwards with `jacococli merge`). | `aggregate.exec` |
| `junit4Auto` | let the agent handle JUnit 4 in-process tests automatically | `true` |
| `traceKeyAutoCreate` | consume the tracer's (OTel/Brave) trace context as the coverage key; auto-create a store keyed by an unregistered traceId + install the Brave/OTel scope weave (async per-test attribution) | `false` |
| `maxTraceMappings` | LRU cap of the `POST /__coverage__/trace/map` mapping store. Prevents OOM in long-running services. | `100000` |
| `traceReaperIntervalMillis` | idle reaper run interval (ms). With `traceKeyAutoCreate=true`, a background thread flushes and evicts idle stores at this interval. | `10000` |
| `traceIdleFlushMillis` | time without updates (ms) after which a traceId store is considered idle. When there is no update for this long, the reaper flushes and evicts it. | `30000` |
| `traceLateWriteGraceMillis` | grace period (ms) for which a store is kept after a flush. If a late write arrives within this time right after the flush, the store is flushed again to prevent loss. | `10000` |
| `inFlightGuardMillis` | on eviction, a store updated within the last `inFlightGuardMillis` is considered in-flight and protected. An unavoidable in-flight eviction is observed through the `evictedInFlightTraces` counter. | value of `traceIdleFlushMillis` (default 30s) |
| `incompleteAttributionThreshold` | mark `incompleteAttribution` in the sidecar **only when** the drop ratio (`droppedProbes/(dropped+recorded)`) **exceeds** this value. Suppresses mis-marking from small background-thread noise mixed into a single active test (e.g. `0.05`). The default `0.0` = mark whenever there is a drop (current behavior). `droppedProbes`/`recordedProbes` are always exposed regardless of the threshold. | `0.0` |
| `excludeGenerated` | exclude Spring CGLIB (`$$SpringCGLIB$$`, `$$EnhancerBySpringCGLIB$$`, `$$FastClassBySpringCGLIB$$`, `$$EnhancerByCGLIB$$`) and Hibernate (`$HibernateProxy$`) generated proxies from instrumentation. **Merged** with your `excludes` (`excludes=a*` → `a*:<generated patterns>`); the original classes are still instrumented. Removes class ids no report can match. `false` restores the old behaviour. | `true` |
| `unattributedExec` | keep probes that reached no test in diagnostic execs instead of only counting them: `_startup` (before any test store existed), `_unattributed` (between tests, 0 active), `_ambiguous` (2+ active), `_single-active` (1 active but no thread context — still counted in that test's `droppedProbes`). Written at shutdown as `_diagnostics/<name>-<pid>-<nonce>.exec`, so they never overwrite a test exec of the same name and several JVMs can share one directory (the random per-JVM nonce keeps containers that all run as pid 1 apart). Together with the per-test execs they add up to the whole-run aggregate. | `false` |
| `testKeyHeader` | use this header's value as the testId (wins over the trace id). Read from HTTP request headers and from message consumers — JMS `MessageListener` (javax/jakarta), Spring JMS `SessionAwareMessageListener`, Spring Kafka record and batch listeners, Spring AMQP `MessageListener`/`ChannelAwareMessageListener` and their batch variants (Kafka header / JMS property / AMQP header). The context is pinned for the listener call (a tracer scope can't replace it) and restored afterwards. Keys follow the normal registry contract (strict: only `start`ed testIds; `autoRegister=true` creates them). When the header is present but refused (unregistered, or containing `/`, `\`, `..`, control characters, or longer than 200 UTF-8 bytes) the request/message does not fall through to the trace id: it is credited to no test. Path-like keys are refused even with `autoRegister` and counted in the `unsafeTestKeys` metric. **Batch listeners** (Kafka `List<ConsumerRecord>`/`ConsumerRecords`, AMQP `onMessageBatch`) are decided from the headers of their records: if they all name one test the call goes to that test; if they name several, it is shared by every registered test in the batch and the sidecar says so in `sharedBatches` (what the records of an already ended test and records without the header do goes to the tests still running). See [Per-test attribution of message listeners](#per-test-attribution-of-message-listeners-including-batches). If any key looks like a path, the whole call is credited to no test. | — (off) |
| `scheduleCapture` | record each scheduled execution (Spring `@Scheduled`, Quartz `Job`) in its own store, keep it under `_scheduled/`, and merge the executions that overlap a test's time window into that test. See [Per-test attribution of scheduled executions](#per-test-attribution-of-scheduled-executions). | `false` |
| `scheduleAttribution` | `optin`: only tests that say so (`@CoversScheduled`, `start?scheduled=true`) take scheduled coverage. `all`: every explicitly stopped test takes it (nothing is missed, but the idle ticks of a frequent job land on every test). | `optin` |
| `scheduleCoalesceGapMillis` | when a job repeats with the same coverage, executions within this gap (ms) of each other are one interval in the index. | `1000` |
| `emptyExec` | also write a test that was stopped without recording a probe: a `<testId>.exec` with its session and no class data, and a `<testId>.json` whose `classCount` and `recordedProbes` are 0. See [Tests that record nothing](#tests-that-record-nothing-emptyexec). | `false` |
| `commitSha` | written to the manifest header (or env `PJACOCO_COMMIT`) | — |

## Output

```
coverage/
  T1.exec        # vanilla JaCoCo format (jacococli/Sonar/TIA as-is)
  T1.json        # sidecar: testId, result, classCount, retryCount, shardId, status, durationMs, incompleteAttribution/droppedProbes/attribution (on loss),
                 #   flushCount, generation, keySource (control/header/otel/brave/baggage…), firstProbeAtMillis, lastProbeAtMillis, …
                 #   when the same testId flushes again (generation>0) the exec is OR-merged with the file on disk and the sidecar's classCount/recordedProbes describe the merged exec
                 #   sharedBatches (batches with two or more header values this test took), scheduledRuns/scheduledShapes/scheduledRunsTruncated (scheduled executions merged in)
                 #   a test that recorded nothing gets neither file by default; with emptyExec=true it gets an exec with
                 #   its session only and a sidecar whose classCount and recordedProbes are 0
                 #   a sidecar with classCount 0 and no droppedProbes always has recordedProbes 0 (including the sidecar
                 #   of an empty store written by the shutdown dump or an idle flush)
  _diagnostics/_startup-<pid>-<nonce>.exec … # only with unattributedExec=true: diagnostic execs for probes no test received
  _scheduled/<job>-<shape>.exec           # only with scheduleCapture=true: coverage of scheduled executions, one file per shape
  _scheduled/runs-<pid>-<nonce>-<seq>.tsv # when each shape ran: start<TAB>end<TAB>exec name
  _scheduled/overflow-<pid>-<nonce>.exec  # only past 1,024 shapes in a JVM: the shapes beyond the limit, merged
  manifest.json  # global header: schemaVersion, jacocoVersion, commitSha, precision (once, at premain)
```

## Example: per-test coverage of a parallel black-box suite — spring-petclinic (Spring Boot 4 / jakarta)

A full walkthrough of attaching this agent to
[spring-petclinic](https://github.com/baekchangjoon/spring-petclinic)'s `@Tag("blackbox")` out-of-process
REST Assured suite (run in parallel) to get **one `.exec` per test case**. Assumes both repos are cloned
as siblings under one parent directory.

```bash
# Run from the directory that contains both clones (siblings).

# 1) Build the coverage agent (JDK 17+ to run Gradle; the jar itself targets Java 8).
( cd pjacoco && JAVA_HOME=<jdk17+> ./gradlew :agent:shadowJar )
#   → pjacoco/agent/build/libs/pjacoco-agent.jar

# 2) Build spring-petclinic from source, then start it with the agent attached.
#    includes = the app's packages; the Spring Boot 4 jakarta.servlet / Tomcat 11 stack is supported.
( cd spring-petclinic && ./gradlew bootJar )
java -javaagent:"$PWD/pjacoco/agent/build/libs/pjacoco-agent.jar=destfile=/tmp/petclinic-coverage,port=6310,includes=org.springframework.samples.petclinic.*" \
     -jar "$PWD/spring-petclinic/build/libs/spring-petclinic-4.0.0-SNAPSHOT.jar"

# 3) In another shell, run the parallel black-box suite with per-test coverage routing on.
#    It activates only because -Dpjacoco.control-url is set (otherwise the suite runs unchanged).
( cd spring-petclinic && ./gradlew blackboxTest \
    -Dpetclinic.base-url=http://localhost:8080 \
    -Dpjacoco.control-url=http://127.0.0.1:6310 )
#   → /tmp/petclinic-coverage/<Class#method>.exec   (one vanilla-JaCoCo .exec per test case)

# 4) Report any single test's coverage with standard jacoco tooling.
#    jacococli = org.jacoco:org.jacoco.cli:0.8.12:nodeps (download from Maven Central).
java -jar jacococli.jar report "/tmp/petclinic-coverage/OwnerApiBlackBoxIT#getOwnerById.exec" \
    --classfiles spring-petclinic/build/classes/java/main \
    --sourcefiles spring-petclinic/src/main/java \
    --html /tmp/cov-OwnerGetById
```

> The app-side `test.id` propagation is done by petclinic's JUnit 5 extension `PerTestCoverageExtension`:
> it calls the control endpoint around each test and stamps every request with a
> `baggage: test.id=<Class#method>` header. Threads spawned by `ConcurrencyBlackBoxIT` inherit the same
> `test.id` via an `InheritableThreadLocal`.

## Testing & verification

CI (`ci.yml`) runs the following on PRs and pushes to main.

| layer | what |
|---|---|
| **unit** (`test`) | per-component in-process tests |
| **in-process integration** (`integrationTest`) | `GoldenEquivalenceIT` (vanilla byte-equivalence), `ProbeRoutingIT` |
| **e2e** (`e2eTest`) | real `-javaagent` + embedded Jetty + HTTP black-box spec acceptance (isolation, sidecar, manifest, strict mode, untagged, retry, concurrency). Batch-listener and scheduled-run attribution: `BatchAndScheduleForkedE2E` |
| **OpenTelemetry e2e** (`otelWeaveE2e`) | a JVM with the real OpenTelemetry javaagent (2.11.0 by default, change with `-PotelAgentVersion=`) and pjacoco attached together: trace attribution and scheduled-run capture. The build downloads the javaagent jar from Maven Central |
| **mutation** (`scripts/mutation-e2e.sh`) | inject 9 mutants into the agent SUT → measure e2e KILLED/SURVIVED |
| **version canary** (`jacoco-canary.yml`) | hook compatibility across jacoco **0.8.11/0.8.12/0.8.13** |
| **coverage** | `jacocoTestReport` measures agent self-coverage + CI summary/artifact |

CI runs the agent suite on a **JDK 11/17/21 matrix** (with `-PcondyRelease` to exercise the Condy
path, and including the OpenTelemetry e2e), plus separate jobs for JDK 8 testkit compatibility,
`samples/gradle-sample` (parallel REST Assured + JUnit 4), `samples/maven-sample`, and a Spring Boot 3 +
Micrometer application (`e2e-mm-boot3`). The testkit/plugin modules each have their own unit/functional tests.

```bash
# Agent full suite (multi-module: tasks are prefixed with :agent:)
JAVA_HOME=<jdk17+> ./gradlew :agent:test :agent:integrationTest :agent:e2eTest \
                              :agent:e2eJakartaTest :agent:e2eCondyTest :agent:otelWeaveE2e \
                              :agent:jacocoTestReport
JAVA_HOME=<jdk17+> ./gradlew test            # every module's unit/functional tests (testkit + plugins)
JAVA_HOME=<jdk17+> ./gradlew -p samples/gradle-sample test   # plugin+testkit end-to-end sample
JAVA_HOME=<jdk17+> scripts/mutation-e2e.sh   # mutation campaign
```

## Layout (Gradle multi-module)

```
agent/                  dev.testseam.pjacoco:pjacoco-agent                   # -javaagent (Bootstrap, ProbeInstrumentation,
                                                                             #   CoverageBridge, ControlEndpoint, inbound SPI …)
testkit-core/           dev.testseam.pjacoco:pjacoco-testkit                 # testkit core (control API, zero deps, Java 8)
testkit-junit5/         dev.testseam.pjacoco:pjacoco-testkit-junit5          # PjacocoExtension
testkit-junit4/         dev.testseam.pjacoco:pjacoco-testkit-junit4          # PjacocoRule
testkit-restassured/    dev.testseam.pjacoco:pjacoco-testkit-restassured     # baggage filter
gradle-plugin/          id "dev.testseam.pjacoco"                            # resolve the agent + wire -javaagent
maven-plugin/           dev.testseam.pjacoco:pjacoco-maven-plugin            # prepare-agent (Maven builds)
legacy-relocation/      io.github.beltian.pjacoco:* (POM only)               # relocation POMs: old io.github.beltian.pjacoco → new coordinates
samples/                gradle-sample · maven-sample         # complete runnable end-to-end examples
spike/                  # M4 instrumentation-mechanism validation PoC (standalone build)
scripts/mutation-e2e.sh # mutation-campaign harness
docs/                   # design specs · publishing guide · research reports
.github/workflows/      # ci.yml (matrix) · release.yml (one-click release) · jacoco-canary.yml
```

## Scope

**In v1**: synchronous servlet stack and synchronous in-JVM tests (pure unit, MockMvc, in-process
integration), line-level vanilla-equivalent `.exec` per testId, Baggage routing, control endpoint,
whole-run aggregate file, failure isolation / memory cap / observability, jacoco option mirroring.

**In-process path limitations**:
- Coverage from work offloaded to async or thread-pool threads is not attributed to that test — **when
  the baggage path (`test.id` header / JUnit automatic handling) is used**. When a tracer (OTel/Brave) is
  active and `traceKeyAutoCreate=true`, async hand-offs within a single service are attributed (see
  [Tracer trace-context consumption](#tracer-trace-context-consumption-async-per-test-coverage)).
- **When an app background thread (scheduler, pool, …) executes instrumented code**, there is no
  context and the probes are dropped. In that case (1) with **two or more** concurrently active tests,
  the drop is not attributed to any test and is only counted in the global `ambiguousDrops` metric
  (prevents parallel mis-attribution); (2) with exactly one, it is attributed to that test's
  `droppedProbes` **count only** — the coverage does not enter its `.exec` — and since this is a
  "sole active test" heuristic, **drops from unrelated background threads (including threads leaked by
  other tests) can be counted against it**. Suppress small-noise mis-attribution in the single-active
  case with `incompleteAttributionThreshold`. **Recommended:** narrowing `includes` to your production
  packages (e.g. `com.foo.*`) reduces the background-thread drops themselves; if the coverage of **work handed
  from a request to an executor** must be attributed to the test, use a tracer + `traceKeyAutoCreate=true`.
  **Executions the scheduler starts by the clock** (`@Scheduled`, Quartz) are not attributed by a tracer:
  no trace continues from a request, so they go to an exec under a new traceId or are dropped. Use
  `scheduleCapture=true` for those
  ([Per-test attribution of scheduled executions](#per-test-attribution-of-scheduled-executions)).
- `@Test(timeout)` / `@Rule Timeout` run on a separate thread (JUnit `FailOnTimeout`). **Behavior change
  (v1.2.0+):** for loss visibility, that run is no longer discarded as an empty store but **flushed as an
  `.exec` flagged `incompleteAttribution`** (+ sidecar) — previously there was no `.exec` at all. Scripts/tests
  that assumed "timeout ⇒ no `.exec`" should be revisited (attribution is still partial; identify it via the
  sidecar's `incompleteAttribution`).
- JUnit 5 parameterized/repeated tests get a **unique testId per invocation** (`FQCN#method[1]`, `[2]`,
  …), each with its own `.exec` (v1.4.1+). Previously (≤1.4.0) they shared one testId: sequential runs
  kept only the last invocation, and **parallel runs could silently lose the `.exec` entirely** because
  concurrent invocations overwrote each other's in-flight store (BUG-2). To combine invocations, use
  `jacococli merge` at report time.
- Mixing the in-process and servlet paths in one test task: split them into separate tasks, or turn one
  off with the `autoDetectExtensions` / `junit4Auto` opt-out.
- If a JUnit 4 test under the agent-side zero-touch path makes a synchronous in-process servlet call on
  the test thread, the servlet activation clears the per-test context on exit and the remainder of that
  test is not attributed — set `junit4Auto=false` for such suites, or keep the servlet (black-box) path
  in a separate task.

**Phase 2 (non-goals)**: reactive (WebFlux) / gRPC, drain mode, time-based TTL eviction, JMX, backend
upload.

> The end goal is a drop-in replacement for the serial JaCoCo collection layer of a Test Impact
> Analysis pipeline.

## Design docs

- Batch-listener and scheduled-run attribution, design spec (Korean): [`docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md`](docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md)
- Batch-listener and scheduled-run attribution, requirements with the test that checks each (Korean): [`docs/superpowers/requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md`](docs/superpowers/requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md)
- Tracer trace-context consumption, design spec (Korean): [`docs/superpowers/specs/2026-06-19-trace-context-per-test-coverage-design.md`](docs/superpowers/specs/2026-06-19-trace-context-per-test-coverage-design.md)
- Tracer trace-context consumption, requirements (Korean): [`docs/superpowers/requirements/2026-06-19-trace-context-per-test-coverage-requirements.md`](docs/superpowers/requirements/2026-06-19-trace-context-per-test-coverage-requirements.md)
- C1 implementation plan (English and Korean): [`docs/superpowers/plans/2026-06-19-trace-context-per-test-coverage-c1.md`](docs/superpowers/plans/2026-06-19-trace-context-per-test-coverage-c1.md)
- Decision record — deactivate/clear semantics (Korean): [`docs/superpowers/decisions/2026-06-19-deactivate-clear-semantics.md`](docs/superpowers/decisions/2026-06-19-deactivate-clear-semantics.md)
- Finding record — OTel Kafka consumer gap → C3 (Korean): [`docs/superpowers/decisions/2026-06-20-otel-weave-kafka-consumer-gap.md`](docs/superpowers/decisions/2026-06-20-otel-weave-kafka-consumer-gap.md)
- Distribution & ergonomics (testkit + plugins): [`docs/superpowers/specs/2026-06-16-pjacoco-ergonomics-design.md`](docs/superpowers/specs/2026-06-16-pjacoco-ergonomics-design.md)
- Agent design spec (v1, Korean): [`docs/superpowers/specs/2026-06-13-parallel-jacoco-design.md`](docs/superpowers/specs/2026-06-13-parallel-jacoco-design.md)
- Publishing guide (release + secrets): [`docs/PUBLISHING.md`](docs/PUBLISHING.md)
- Third-party licenses: [`THIRD-PARTY-LICENSES.md`](THIRD-PARTY-LICENSES.md)
- M4 mechanism research and validation (Korean): [`docs/research/m4-mechanism/`](docs/research/m4-mechanism/)
- E2E mutation report (Korean): [`docs/research/e2e-mutation-report.md`](docs/research/e2e-mutation-report.md)

## References

- [Datadog `dd-trace-java`](https://github.com/DataDog/dd-trace-java) (Apache 2.0) — origin of the hooking pattern we borrowed and validated
- [JaCoCo](https://www.jacoco.org/jacoco/) — the embedded coverage engine

## License

The project's own code is [MIT](LICENSE) © 2026 baekchangjoon.

> **Distributed agent jar notice**: the `-javaagent` jar (`dev.testseam.pjacoco:pjacoco-agent`) **embeds**
> **JaCoCo core (EPL-2.0)** and **Byte Buddy (Apache-2.0)**, relocated under `io.pjacoco.shaded.*`. Each
> component stays under its own license (it is NOT relicensed as MIT) and its original notices
> (`about.html`, `META-INF/NOTICE`, …) are preserved inside the jar. Full details in
> [`THIRD-PARTY-LICENSES.md`](THIRD-PARTY-LICENSES.md). (Datadog `dd-trace-java`: **technique borrowed,
> no code used**.)
