# pjacoco

> 🇰🇷 **한국어** (현재 문서) · [English](README.en.md)

<p align="center">
  <a href="https://github.com/testseam/pjacoco/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/testseam/pjacoco/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/testseam/pjacoco/actions/workflows/jacoco-canary.yml"><img alt="JaCoCo version canary" src="https://github.com/testseam/pjacoco/actions/workflows/jacoco-canary.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-yellow.svg"></a>
  <img alt="Java" src="https://img.shields.io/badge/Java-8%2B-orange">
  <img alt="JaCoCo" src="https://img.shields.io/badge/JaCoCo-0.8.11%E2%80%930.8.13-brightgreen">
  <a href="https://central.sonatype.com/artifact/dev.testseam.pjacoco/pjacoco-agent"><img alt="Maven Central" src="https://img.shields.io/maven-central/v/dev.testseam.pjacoco/pjacoco-agent"></a>
  <a href="README.en.md"><img alt="Docs" src="https://img.shields.io/badge/Docs-KO%20%7C%20EN-green"></a>
</p>

**병렬로 실행되는 테스트가 같은 서버에 요청을 뒤섞어 보내도, 각 테스트가 유발한 코드 커버리지를
교차 오염 없이 분리**하는 Java 에이전트입니다. 산출물은 **바닐라 JaCoCo와 바이트 호환되는 `.exec`**
이며, `testId`별로 하나씩 나옵니다 — 기존 JaCoCo·Sonar·`jacococli` 생태계를 그대로 재사용할 수 있습니다.

## 왜 필요한가

JaCoCo는 **per-test 분리를 위해 설계되지 않았습니다.** 런타임 데이터는 단일 전역
`ExecutionDataStore`(classId 키)에 쌓이고, `sessionId`는 dump 시 찍히는 *라벨*일 뿐
세션별 파티셔닝 코드가 없습니다. 그래서 `sessionId`로 병렬 테스트를 나누려는 시도는 사용 오류가
아니라 **설계상 불가능**합니다. 프로브(`$jacocoData` boolean[])는 "동기화 없는 단순 쓰기 + 최소
오버헤드"라는 의도적 설계라, 컨텍스트(테스트/요청) 인지가 끼어들 자리가 없습니다.

이 프로젝트는 **JaCoCo를 고치지 않고 바깥에서** 푼다 — Datadog `dd-trace-java`가 증명한 패턴을
차용·검증해, 계측 시점에 프로브 삽입 지점을 후킹하고 **추가(additive)** 호출로 per-test 스토어에
복제 기록합니다. (자세한 분석: [`docs/research/m4-mechanism/`](docs/research/m4-mechanism/))

## 동작 원리

테스트 대상 앱 JVM에 `-javaagent`로 부착되는 **단일 자체완결 에이전트**입니다. testId는 인입 요청의
**OpenTelemetry Baggage**(`baggage: test.id=...`)로 들어오고, 명시적 **제어 엔드포인트**가 flush 경계를
정의합니다.

```
테스트 하니스                         대상 앱 JVM  (-javaagent:pjacoco-agent.jar)
   │                                   ┌──────────────────────────────────────────────┐
   │ setup:                            │ premain: jacoco-core 임베드 + ByteBuddy advice │
   │   POST /__coverage__/test/start ──┼─► TestStoreRegistry: T1 스토어 생성             │
   │       ?testId=T1                  │                                                │
   │                                   │                                                │
   │ 요청들 (병렬):                     │  ServletAdvice: baggage → CoverageContext=T1   │
   │   GET /api/...                    │       (요청별 ThreadLocal 스토어 선택)          │
   │   baggage: test.id=T1          ───┼─►  계측 클래스의 프로브 발화                     │
   │                                   │     → CoverageBridge.recordCoverage(...)        │
   │                                   │     → T1 스토어에 기록 (바닐라 전역 배열은 무손상) │
   │ teardown:                         │                                                │
   │   POST /__coverage__/test/stop ───┼─► flush → coverage/T1.exec  +  T1.json          │
   │       ?testId=T1                  └──────────────────────────────────────────────┘
```

- **계측**: jacoco-core의 `Instrumenter`로 직접 계측 → 바닐라와 동일한 `classId`(CRC64)·프로브 스킴.
- **라우팅**: jacoco가 심은 프로브 직후에 `CoverageBridge.recordCoverage(Class, classId, probeId)`를
  **함께 심어**, 현재 스레드에 활성화된 testId 스토어에 복제 기록. JaCoCo 전역 배열은 그대로 → 우리
  로직이 죽어도 일반 동작은 보존(additive).
- **격리**: 컨텍스트는 ThreadLocal `TestStore` 참조 → 병렬 워커 스레드 간 교차 오염 0.
- **출력**: testId당 `.exec` + 사이드카 `.json`(메타) + premain 시점 `manifest.json` 헤더(전역 메타).

> **핵심 검증**: 한 번의 계측·실행에서 per-test 프로브 배열이 jacoco 전역 배열과 **byte 단위로 동일**
> 함을 확인했습니다(`GoldenEquivalenceIT`). 2스레드 동시 실행 격리도 입증(`spike/`, e2e).

## 빠른 시작 (권장)

<a id="migrating-from-2x"></a>
### 2.x에서 옮겨오기 (v3.0.0 좌표 변경)

> ⚠️ **v3.0.0 BREAKING — 좌표(groupId) 변경:** `io.github.beltian.pjacoco:*` → **`dev.testseam.pjacoco:*`**,
> Gradle 플러그인 id `io.github.beltian.pjacoco` → **`dev.testseam.pjacoco`**. 저장소가
> [testseam](https://github.com/testseam) 조직으로 옮겨지면서 우산 이름 testseam으로 좌표를 맞췄습니다.
> artifactId, Java 패키지명(`io.pjacoco.*`), 에이전트 옵션·시스템 프로퍼티(`pjacoco.*`)는 **변경 없음** —
> 빌드 스크립트의 groupId와 플러그인 id만 바꾸면 됩니다.
>
> | 무엇 | 2.x | 3.x |
> |---|---|---|
> | Maven groupId (agent·testkit 4종·maven-plugin) | `io.github.beltian.pjacoco` | `dev.testseam.pjacoco` |
> | Gradle 플러그인 id | `io.github.beltian.pjacoco` | `dev.testseam.pjacoco` |
> | Maven `pluginGroups`(접두사 `pjacoco:` 사용 시) | `io.github.beltian.pjacoco` | `dev.testseam.pjacoco` |
>
> - **Maven 의존성·Maven 플러그인:** 옛 좌표에 3.x 버전으로 올리면 relocation POM이 새 좌표로 넘겨 줍니다
>   (Maven·Gradle 모두 따라감, 빌드 로그에 relocation 경고). 경고를 없애려면 groupId를 바꾸세요.
> - **Gradle 플러그인 id:** Plugin Portal에는 id 이전 기능이 없어 옛 id는 **2.1.0이 마지막**입니다.
>   `plugins { id("dev.testseam.pjacoco") version "3.0.1" }`로 바꿔야 3.x를 받습니다.
> - 같은 빌드에 옛 좌표 2.x와 새 좌표 3.x가 함께 들어오면 groupId가 달라 충돌로 잡히지 않고 클래스가
>   두 번 실립니다. 모두 새 좌표로 맞추세요.
>
> 이력: v2.0.0에서 `io.pjacoco:*` → `io.github.beltian.pjacoco:*`(플러그인 id `io.pjacoco.gradle` →
> `io.github.beltian.pjacoco`)로 한 번 바뀌었습니다. ≤1.4.1은 `io.pjacoco`, 2.x는 `io.github.beltian.pjacoco`
> 좌표로 남아 있습니다.

> ✅ **Maven Central 공개 완료 (v3.0.0+, 2.x는 옛 좌표):** `dev.testseam.pjacoco:*` 좌표(agent·testkit 4종·
> maven-plugin)는 Maven Central에서 바로 resolve됩니다 — **Maven 사용자는 아래 예시를 그대로 복사해
> 쓰면 됩니다.** 별도 저장소 설정 불필요.
>
> ✅ **Gradle Plugin Portal 공개 완료:** `plugins { id("dev.testseam.pjacoco") version "3.0.1" }`
> 가 Portal에서 바로 resolve됩니다 — 별도 설정 없이 아래 예시를 그대로 사용하세요.
>
> (소스 전체를 로컬 설치하려면 `./scripts/install-local.sh` — agent·testkit·플러그인 2종을 한 번에 설치)
>
> **소스 빌드가 어렵다면**, v1.3.0+ [GitHub Release](../../releases/latest)에 **agent·testkit(4종)·maven-plugin
> jar이 자산으로 첨부**됩니다 — 받아서 `mvn install:install-file`로 로컬 설치하거나 Gradle `flatDir`로 직접
> 쓸 수 있습니다(Gradle 플러그인 id 는 여전히 Plugin Portal/mavenLocal 경유 — 릴리스 자산에는 없음).
>
> ```bash
> # v1.4.1+ jar에는 POM이 내장돼 있어 GAV 지정 없이 설치됩니다. 순서: agent 먼저(플러그인·킷이 참조).
> mvn install:install-file -Dfile=pjacoco-agent-3.0.1.jar \
>   -DgroupId=dev.testseam.pjacoco -DartifactId=pjacoco-agent -Dversion=3.0.1 -Dpackaging=jar   # agent는 shaded jar라 GAV 지정
> mvn install:install-file -Dfile=pjacoco-testkit-3.0.1.jar            # POM 내장
> mvn install:install-file -Dfile=pjacoco-testkit-junit5-3.0.1.jar     # POM 내장 (testkit-core를 transitive로 끌어옴)
> mvn install:install-file -Dfile=pjacoco-maven-plugin-3.0.1.jar       # POM 내장
> ```
> ≤1.4.0 릴리스 jar에는 testkit POM이 없어 stub POM으로 설치되며, 그 경우 `pjacoco-testkit`(core)를
> 의존성에 **직접** 추가해야 합니다.
>
> 배포 절차·검증은 [`docs/PUBLISHING.md`](docs/PUBLISHING.md) 참고.

빌드 **플러그인 + 테스트킷**을 추가하는 방법입니다. 플러그인이 에이전트를 자동으로 받아 `-javaagent`로
연결하고, 테스트킷이 테스트별 경계(start/stop)와 `baggage: test.id=...` 전파를 담당합니다. 바로 복사해
돌려볼 수 있는 예제: [`samples/gradle-sample`](samples/gradle-sample) · [`samples/maven-sample`](samples/maven-sample)
([실행 방법](samples/README.md)).

**Gradle** (`build.gradle.kts`):

```kotlin
plugins { id("dev.testseam.pjacoco") version "3.0.1" }

pjacoco {
    includes.set(listOf("com.example.*"))
    attachTo.set(listOf("integrationTest"))   // 이 테스트 태스크 JVM에 에이전트 + control-url 자동 주입
}
dependencies {
    testImplementation("dev.testseam.pjacoco:pjacoco-testkit-junit5:3.0.1")
    testImplementation("dev.testseam.pjacoco:pjacoco-testkit-restassured:3.0.1")
}
```

```java
@ExtendWith(io.pjacoco.testkit.junit5.PjacocoExtension.class)   // 테스트별 start/stop + test.id
class OwnerBlackBoxIT {
    @BeforeAll static void enable() { io.pjacoco.testkit.restassured.PjacocoRestAssured.enable(); } // baggage 자동
    // ... REST Assured 병렬 블랙박스 테스트 ...
}
```

> 위 예시는 서버가 테스트 JVM 안에서 뜨는 경우입니다. **서버가 별도 프로세스라면 에이전트는 서버에만
> 연결합니다.** 서버 기동 명령에 `pjacoco.agentJvmArg` 값을 추가하고, 테스트 태스크는 `attachTo`에 넣지 않고
> 제어 주소만 전달합니다.
>
> ```kotlin
> tasks.named<JavaExec>("bootRun") { doFirst { jvmArgs(pjacoco.agentJvmArg.get()) } }   // 서버를 Gradle로 띄울 때
> tasks.register("printAgentArg") { doLast { println(pjacoco.agentJvmArg.get()) } }     // 스크립트로 띄울 때 쓸 값 출력
> tasks.named<Test>("integrationTest") { jvmArgs(pjacoco.controlUrlArg.get()) }         // -Dpjacoco.control-url=…
> ```
>
> 이 인자의 출력 디렉터리는 `build/pjacoco`입니다. 바꾸려면 `pjacoco { destfile.set(layout.buildDirectory.dir("…")) }`.
>
> 테스트 태스크까지 `attachTo`에 넣으면 테스트 JVM에도 에이전트가 연결되어 서버와 같은 포트·같은 출력
> 디렉터리를 씁니다. 이때 테스트 JVM이 같은 이름의 `<testId>.exec`를 써서 서버가 쓴 파일을 대체할 수 있습니다.
>
> JUnit 4는 `dev.testseam.pjacoco:pjacoco-testkit-junit4`의 `@Rule PjacocoRule`을 쓰세요.

**Maven** (`pom.xml`): `prepare-agent`가 `pjacoco.argLine`을 세팅하고 surefire가 이를 참조합니다.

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

> 아티팩트 이름: 에이전트 `dev.testseam.pjacoco:pjacoco-agent`, 테스트킷 `dev.testseam.pjacoco:pjacoco-testkit[-junit5|-junit4|-restassured]`,
> Gradle 플러그인 id `dev.testseam.pjacoco`, Maven 플러그인 `dev.testseam.pjacoco:pjacoco-maven-plugin`. 전부
> Maven Central과 Gradle Plugin Portal에서 바로 받아집니다(로컬 설치 불필요) — 배포 절차·검증은
> [`docs/PUBLISHING.md`](docs/PUBLISHING.md) 참고.

> ⚠️ **v3.0.0 이하의 알려진 문제: 에이전트가 붙은 앱이 깨질 수 있습니다.** 클래스가 처음 쓰일 때 `$jacocoInit`에서
> `ClassCastException: java.lang.Long cannot be cast to [Z`로 초기화에 실패합니다. 에이전트가 `java.util.logging`을
> 거쳐 데이터를 넘기기 때문이고, 다음 구성에서 확인했습니다. v3.0.1에서 고쳤습니다.
>
> - 독립 실행 Tomcat(`catalina.sh`): 웹앱 요청이 HTTP 500이 됩니다.
> - `java.util.logging.manager`를 JBoss LogManager나 Log4j의 JUL 브리지로 바꾼 JVM
> - 루트 로그 레벨을 INFO보다 높인 Spring Boot 앱(`logging.level.root=WARN`), Gradle 테스트 태스크. 이 경우는
>   `logging.level.jacoco-runtime=TRACE`를 더하면 피할 수 있습니다.

## 인-프로세스 per-test 커버리지 (서블릿 경계 없이)

대상 코드가 **테스트 스레드에서 그대로 실행되는** 동기 인-JVM 테스트 — 순수 단위 테스트, MockMvc,
인-프로세스 통합 테스트 — 도 testId별 `.exec` 를 받을 수 있습니다. HTTP 요청이나 서블릿 경계가 없어도
되며, 각 테스트 메서드의 시작·종료가 곧 flush 경계입니다.

**전제 조건(이 경로):** 테스트 클래스패스에 JUnit 5(Jupiter) 또는 JUnit 4; 실행에 JDK 8+; 소스에서
직접 빌드하려면 JDK 17+.

**권장: 플러그인 + 테스트킷.** `dev.testseam.pjacoco` 플러그인과 `pjacoco-testkit-junit5` 의존성을 추가하면,
JUnit 5 익스텐션이 스위트 전체에 자동 적용됩니다(애너테이션 불필요). Gradle 플러그인이 JUnit 5
익스텐션 자동 등록(autodetection)을 켜 주므로 `@ExtendWith` 가 필요 없습니다 — Maven에서는
`junit-platform.properties` 로 켜며, 아래 "Maven에서 JUnit 5 자동 등록" 에서 다룹니다. JUnit 4는
에이전트가 처리하므로 `@Rule` 도 필요 없습니다.

> 라이브러리·maven-plugin은 Maven Central에서, Gradle 플러그인은 Plugin Portal에서 받아집니다 —
> 로컬 설치 불필요.

```kotlin
plugins { id("dev.testseam.pjacoco") version "3.0.1" }

pjacoco {
    attachTo.set(listOf("test"))          // 에이전트를 주입할 테스트 태스크 이름
    includes.set(listOf("com.example.*")) // 인-프로세스 경로는 control-url 불필요
}
dependencies {
    testImplementation("dev.testseam.pjacoco:pjacoco-testkit-junit5:3.0.1")   // JUnit 5 자동 적용
    // JUnit 4는 에이전트만으로 동작 — 의존성·@Rule 불필요
}
```

**실행 / 결과 위치.** 에이전트를 붙인 테스트 태스크를 그대로 실행합니다(예: `./gradlew test`). 테스트별
파일은 출력 디렉터리(Gradle 기본값 `build/pjacoco/`, Maven 플러그인 기본값 `target/pjacoco/`)에 테스트당 하나씩 `<FQN>#<method>.exec`(+ 짝이 되는
`.json` 사이드카)로 떨어지고, 전체 실행을 합친 `aggregate.exec` 하나가 함께 쓰입니다.

**테스트킷을 직접 등록**하려면(자동 적용을 끈 경우 등) 익스텐션/룰을 명시합니다.

```java
@ExtendWith(io.pjacoco.testkit.junit5.PjacocoInProcessExtension.class)   // JUnit 5
class CalcTest { /* SUT를 직접 호출하는 인-JVM 테스트 */ }
```

```java
class CalcTest {   // JUnit 4
    @Rule public final io.pjacoco.testkit.junit4.PjacocoInProcessRule pjacoco =
            new io.pjacoco.testkit.junit4.PjacocoInProcessRule();
}
```

> 자동 적용을 끄려면: JUnit 5 익스텐션 자동 등록은 `pjacoco { autoDetectExtensions.set(false) }`,
> JUnit 4 에이전트 자동 처리는 `pjacoco { junit4Auto.set(false) }`. (Maven에는 JUnit 5 자동 등록을
> 켜고 끄는 플러그인 플래그가 없습니다 — `junit-platform.properties` 의
> `junit.jupiter.extensions.autodetection.enabled=true` 또는 surefire `systemPropertyVariables` 로
> 제어합니다. JUnit 4 자동 처리만 `<junit4Auto>false</junit4Auto>` 로 끕니다.)

### Maven에서 JUnit 5 자동 등록

Maven 플러그인은 `pjacoco.argLine` 만 설정하고 JUnit 플랫폼 설정은 건드리지 않으므로, 자동 적용을
원하면 둘 중 하나로 직접 켭니다.

- `src/test/resources/junit-platform.properties` 에 한 줄 추가:
  `junit.jupiter.extensions.autodetection.enabled=true`
- 또는 surefire 설정에서 같은 값을 시스템 프로퍼티로 전달:
  `<systemPropertyVariables><junit.jupiter.extensions.autodetection.enabled>true</junit.jupiter.extensions.autodetection.enabled></systemPropertyVariables>`

## 전체 실행 집계 파일 (aggregate)

per-test `.exec` 들과 함께, JVM 종료 시 **전체 실행을 합친 `aggregate.exec` 하나**가 기본으로 같은
출력 디렉터리에 쓰입니다. 포맷은 바닐라 JaCoCo 와 동일하므로 `jacococli`·Sonar 가 그대로 읽습니다.

- 파일 이름 변경: Gradle `pjacoco { aggregateFile.set("all.exec") }` / Maven `<aggregateFile>all.exec</aggregateFile>`
  (에이전트 옵션 `aggregateFile=`). 기본 이름은 `aggregate.exec`.
- 끄기: Gradle `pjacoco { aggregate.set(false) }` / Maven `<aggregate>false</aggregate>` (에이전트 옵션 `aggregate=false`).
- 대상 JVM 하나당 집계 파일 하나가 나옵니다. 여러 샤드로 나눠 실행했다면 표준 도구로 합치세요:
  `java -jar jacococli.jar merge shard1/aggregate.exec shard2/aggregate.exec --destfile all.exec`.
- 집계 파일은 정상 종료 훅에서 기록됩니다. JVM을 강제 종료(`kill -9` 등)하면 건너뜁니다.

## 트레이서 trace context 소비 (비동기 per-test 커버리지)

트레이서(OpenTelemetry javaagent 또는 Brave/Spring Cloud Sleuth)가 부착된 서비스에서는, pjacoco가 트레이서의 scope 수명주기에 훅을 걸어 **현재 스레드의 valid traceId를 coverage key**로 사용합니다. 요청 스레드뿐 아니라 트레이서가 trace context를 전달하는 모든 스레드(`@Async`, executor, `@TransactionalEventListener` 등)의 커버리지가 동일 key store에 귀속됩니다 — 이것이 현행 baggage 경로에서 커버하지 못하던 **인-프로세스 async 귀속 갭의 해소**입니다.

**범위 (C1 — 단일 서비스):** 한 JVM 안에서 요청 스레드 + 동일 JVM 내 async 핸드오프까지 커버합니다. 서비스 간 분산 귀속(Kafka/HTTP를 건너는 다른 JVM의 커버리지를 동일 testId로 병합)은 아래 [서비스 간 분산 병합 (C3)](#서비스-간-분산-병합-c3)에서 다룹니다.

**coverage key = raw traceId.** key는 트레이서의 traceId 문자열이며, `testId` 표시명과의 매핑은 아래 [traceId → testId 매핑 등록 (C2)](#traceid--testid-매핑-등록-c2)으로 등록합니다. 트레이서가 없거나 현재 스레드에 valid trace context가 없으면 기존 baggage `test.id` / JUnit 자동 처리 경로로 폴백하며 동작은 현행과 동일합니다. **트레이서 런타임 하드 의존 없음** — 트레이서 라이브러리가 없는 환경에서도 에이전트는 정상 로드되고 기존 경로로 운용됩니다.

### trace-store 생명주기 (장기 실행 서비스)

상시 가동 서비스에서는 JVM을 종료할 수 없으므로, `traceKeyAutoCreate=true` 시 **idle reaper**가 자동 활성화됩니다. reaper는 백그라운드에서 `traceReaperIntervalMillis`(기본 10s) 주기로 동작하며, `traceIdleFlushMillis`(기본 30s) 동안 업데이트가 없는 traceId store를 `<traceId>.exec`로 flush한 뒤 메모리에서 evict합니다 — JVM 종료 없이 수집 가능 상태가 됩니다. flush 직후 도착하는 늦은 비동기 쓰기는 `traceLateWriteGraceMillis`(기본 10s) 동안 store가 유지되어 재flush됩니다. evict된 뒤 같은 키로 커버리지가 다시 들어오면(긴 비동기 체인, 재시도) 새 store는 이전 키를 **이어받아** 기존 `<traceId>.exec`에 probe를 OR 병합합니다(덮어쓰지 않음; 사이드카 `generation`이 1 이상). 이전 generation 기록은 JVM 안에서 최근 100,000개 키까지 유지됩니다. 제어 평면 `start`로 다시 시작한 테스트(재시도)는 지금처럼 새 실행으로 보고 덮어씁니다. store 수가 `maxstores`(에이전트 옵션, 기본 1000)에 근접하면 idle store가 in-flight(최근 활동) store보다 먼저 evict되며(`inFlightGuardMillis` 옵션으로 보호 강도 조정), 불가피한 in-flight eviction은 `evictedInFlightTraces` metrics 카운터로 관측할 수 있습니다.

### 활성화 방법

에이전트 옵션 `traceKeyAutoCreate=true`를 추가합니다. 이 옵션이 꺼져 있으면(기본) 트레이서 소비 경로가 설치되지 않아 기존 동작 그대로입니다.

**Brave / Spring Cloud Sleuth (단일 서비스):**

Brave는 앱 클래스패스에 이미 있으므로 별도 javaagent 없이 pjacoco만 붙이면 됩니다.

```bash
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,traceKeyAutoCreate=true \
     -jar your-sleuth-app.jar
```

**OpenTelemetry javaagent (단일 서비스):**

OTel은 OTel javaagent를 **pjacoco보다 먼저** `-javaagent`로 나열해야 합니다. OTel javaagent가 `ContextStorage` weave를 pjacoco 로드 전에 설치해야 scope 훅이 올바르게 걸리기 때문입니다.

```bash
java -javaagent:opentelemetry-javaagent.jar \
     -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,traceKeyAutoCreate=true \
     -jar your-otel-app.jar
```

> `traceKeyAutoCreate=true`가 없으면 traceId store 자동 생성과 scope weave 설치가 모두 비활성입니다. OTel 경로에서 OTel javaagent를 pjacoco 뒤에 나열하면 scope weave가 정상 작동하지 않을 수 있으므로 순서를 반드시 지키세요.
>
> OTel javaagent jar의 **파일명은 자유롭게 바꿔도 됩니다** (예: 컨테이너에서 `-javaagent:/opt/otel/otel.jar`로 마운트). pjacoco는 파일명이 아니라 jar 내부의 OTel shaded context-storage 클래스 존재로 javaagent를 식별합니다.

### 헤더 규약 (Micrometer/Brave B3 지원)

위 트레이서 경로가 꺼져 있을 때(baggage 폴백), 에이전트는 인바운드 헤더 3종을 순서대로 조회하며 첫
번째 유효 값이 승리합니다:

| 규약 | 인바운드 헤더 | 값 형식 | 주로 쓰는 스택 |
|---|---|---|---|
| W3C Baggage | `baggage` | `test.id=<id>[,...]` | OTel javaagent, 테스트킷 기본값 |
| Brave/Micrometer 필드 헤더 | `test.id` | `<id>` | Boot 3 + `micrometer-tracing-bridge-brave`의 `remote-fields` |
| legacy Sleuth | `baggage-test.id` | `<id>` | Boot 2/Sleuth 잔존 스택 |

**테스트킷에서 필드 헤더 emit.** `HeaderStyle`(`W3C_BAGGAGE`/`FIELD`/`BOTH`)을 `enable()`/`baggageFilter()`에
넘기면 원하는 형식으로 아웃바운드 헤더를 emit합니다. 기존 no-arg `enable()`은 그대로 `W3C_BAGGAGE`만
emit합니다(무회귀).

```java
@BeforeAll
static void enable() {
    io.pjacoco.testkit.restassured.PjacocoRestAssured.enable(io.pjacoco.testkit.HeaderStyle.FIELD);
}
```

SUT가 이 필드 헤더를 자체 앱 전파(B3)로 이어받으려면 remote field로 등록합니다(`application.yml`):

```yaml
management:
  tracing:
    baggage:
      remote-fields: test.id
```

**우선순위/충돌 규칙.** `traceKeyAutoCreate=true`이고 트레이서 경로가 활성이면(현재 스레드에 valid trace
context가 있으면) 위 헤더 어느 것도 store 키가 되지 않습니다 — 키는 항상 traceId이며, 헤더 폴백은 트레이서
컨텍스트가 없을 때만 적용됩니다. `traceKeyAutoCreate`가 꺼져 있으면(기본), 앱에 트레이서가 있어도 요청은 위 헤더로 연결됩니다. 예외는 그
traceId로 시작된 테스트가 있고 요청이 필터 체인에 들어가는 시점에 그 trace의 scope가 이미 열려 있는 경우뿐입니다
(v3.0.1까지는 트레이서가 있는 앱에서 헤더가 읽히지 않아, 기본 설정에서는 요청이 어느 테스트에도 연결되지 않았고
`autoRegister=true`에서는 traceId 이름의 exec에 기록됐습니다).
폴백 안에서는 한 요청에 여러 헤더가 와도 `baggage`(W3C) > `test.id` > `baggage-test.id`
순으로 첫 번째 유효 값이 채택됩니다.

**async 귀속 전제 조건.** `@Async`/executor로 넘긴 작업이 같은(트레이서-키) store로 귀속되려면, Boot 3 /
Spring 6.1 문서화 방식대로 실행기에 컨텍스트 전파 decorator를 설정해야 합니다:

```java
executor.setTaskDecorator(new org.springframework.core.task.support.ContextPropagatingTaskDecorator());
```

decorator가 없으면 trace context가 async 스레드로 전파되지 않아, 그 작업의 커버리지가 같은 store로
귀속되지 않습니다.

### traceId → testId 매핑 등록 (C2)

traceId를 사람이 읽는 `FQCN#method` testId에 대응시키려면 제어 엔드포인트를 사용합니다.

```bash
# traceId를 testId에 매핑 (테스트 시작 직후 러너/하네스에서 호출)
POST /__coverage__/trace/map?traceId=<32hex>&testId=<FQCN%23method>
```

- 매핑이 등록되면 리포트 시 해당 커버리지가 `FQCN#method` 이름의 `.exec`로 산출됩니다.
- **미등록 traceId**는 raw traceId 문자열을 그대로 testId로 사용합니다(리포트에 raw traceId 노출 — 의도된 폴백).
- 한 testId에 여러 traceId를 등록할 수 있습니다(N:1 — 재시도·다수 outbound 호출). 러너가 `TraceCoverageMerger`를 오프라인으로 실행하면 같은 testId의 모든 traceId `.exec`를 `<testId>.exec` 하나로 OR-merge합니다.
- JVM 종료 시 현재 매핑이 `<destfile>/trace-map.properties`로 덤프됩니다.
- `maxTraceMappings`(기본 100000) LRU 상한을 초과하면 오래된 항목이 자동 축출됩니다.

> **행위 변화 (C2):** `PjacocoExtension`(JUnit 5) 및 `PjacocoRule`(JUnit 4) 블랙박스 어댑터가 이제 testId를 `FQCN#method`(완전정규화 클래스명#메서드명)로 산출합니다 — 이전 SimpleClassName 형식과 달라질 수 있으므로 기존 `.exec` 파일명 패턴을 사용하는 스크립트는 확인하세요.

### 서비스 간 분산 병합 (C3)

여러 서비스에 걸친 한 테스트의 커버리지를 모으려면, 각 서비스가 **공유 볼륨**의 자기 하위 디렉터리에 per-traceId `.exec`를 쓰게 하고(에이전트 옵션 `destfile=/shared/<service>` + `traceKeyAutoCreate=true`), 상시 가동 서비스는 idle reaper가 JVM 종료 없이 flush합니다(위 "trace-store 생명주기"). 테스트 종료 후 러너가 중앙 `trace-map.properties`(`traceId=FQCN#method`)를 한 번 작성하고, 다음 CLI로 **drain-wait 수집·병합**합니다:

```bash
java -cp <pjacoco-agent.jar> io.pjacoco.agent.output.TraceMergeMain \
  --shared /shared --map trace-map.properties --report ./report --drain-wait-ms 15000
```

- `--shared <dir>`: 하위 디렉터리(`/shared/<service>/`)를 서비스로 발견해 `--drain-wait-ms`(기본 15000ms)만큼 비동기 다운스트림(Tram/CDC/Kafka) flush를 기다린 뒤 수집합니다. 명시 입력은 `--service-dir <name>=<dir>`(반복; drain-wait 없이 즉시).
- 결과: `report/<service>/<testId>.exec` — **서비스별·testId별** 병합 커버리지(서비스 디렉터리 분리로 JaCoCo classId 충돌 회피). 미등록 traceId는 raw traceId를 testId로 폴백합니다.
- 분산 실행 시 각 서비스의 reaper idle 임계를 drain-wait보다 짧게(예: `traceIdleFlushMillis=5000`) 두어 수집 시점에 `.exec`가 준비되도록 하세요.
- **실증 E2E (양 트레이서 벡터, 2026-06-20 live):**
  - **Brave** — [`agent/e2e/legacy-tram-distributed-coverage.sh`](agent/e2e/legacy-tram-distributed-coverage.sh): legacy-tram 3-서비스(order-web→reservation→Kafka/CDC→ledger). downstream ledger(Kafka/CDC async) 커버리지가 동일 testId로 귀속(classCount 6/6/2).
  - **OpenTelemetry** — [`agent/e2e/tainted-spring-distributed-coverage.sh`](agent/e2e/tainted-spring-distributed-coverage.sh): tainted-spring(diary→Kafka `diary.created`→mindgraph `DiaryCreatedConsumer`, 별도 JVM). OTel javaagent 2.11.0 + pjacoco 이중 주입, W3C `traceparent` 전파. downstream mindgraph(Kafka consumer) 커버리지가 동일 testId로 귀속(842B/1072B).
  - 두 스크립트는 `assumeTrue`(Docker + 환경 경로) 게이트의 JUnit `{LegacyTram,TaintedSpring}DistributedE2E`로도 실행되며, 환경 부재 시 skip됩니다.

## 메시지 리스너의 테스트별 귀속 (배치 포함)

메시지 컨슈머가 실행한 코드는 HTTP 요청처럼 `baggage` 헤더로 귀속되지 않습니다. 에이전트 옵션
`testKeyHeader`로 헤더 이름을 정하면, 에이전트가 메시지의 그 헤더 값을 testId로 읽어 리스너 호출 동안
그 테스트에 기록합니다. 지원하는 리스너 종류는 [에이전트 옵션](#에이전트-옵션)의 `testKeyHeader` 행에 있습니다.

```bash
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,testKeyHeader=x-test-id \
     -jar your-app.jar
```

메시지를 보내는 쪽이 같은 이름의 헤더에 testId를 넣습니다. testId는 `start`한 값과 같아야 합니다(테스트킷을
쓰면 `io.pjacoco.testkit.Pjacoco.currentTestId()`).

```java
ProducerRecord<String, String> record = new ProducerRecord<>("orders", key, value);
record.headers().add("x-test-id", testId.getBytes(StandardCharsets.UTF_8));   // Kafka 헤더 값은 UTF-8 바이트
```

JMS는 문자열 프로퍼티(JMS 규격이 프로퍼티 이름에 하이픈을 허용하지 않으므로 `xTestId` 같은 이름을 쓰세요), AMQP는 메시지 헤더(`messageProperties.setHeader("x-test-id", testId)`)에서 같은 이름으로
읽습니다. 빌드 플러그인으로 에이전트를 연결했다면
`agentOptions`로 줍니다(Gradle `pjacoco { agentOptions.put("testKeyHeader", "x-test-id") }`, Maven
`<agentOptions><testKeyHeader>x-test-id</testKeyHeader></agentOptions>`).

**배치 리스너** (Kafka `List<ConsumerRecord>`/`ConsumerRecords`, AMQP `onMessageBatch`; v3.0.1부터)는
한 번의 호출이 여러 레코드를 처리하므로, 배치 안의 헤더 값으로 귀속을 정합니다. AMQP에서는 리스너가
`List<Message>`를 받는 구성이 대상입니다(컨테이너 팩토리의 `setBatchListener(true)` + `setConsumerBatchEnabled(true)`).

| 배치 안의 헤더 값 | 귀속 |
|---|---|
| 모두 같은 테스트 | 그 테스트. 헤더가 없는 레코드의 처리분도 그 테스트에 붙는다 |
| 둘 이상의 테스트가 섞임 | 그중 진행 중인(`start`됐고 아직 `stop`되지 않은) 테스트 모두에 호출 전체를 함께 귀속한다. 받은 테스트마다 사이드카의 `sharedBatches`가 1 오른다. 이미 끝났거나 `start`되지 않은 테스트는 받지 않는다 |
| 어느 레코드에도 헤더가 없음 | 아무것도 바꾸지 않는다 |
| 진행 중인 테스트가 하나도 없음 | 어느 테스트에도 귀속하지 않는다 |
| 경로처럼 생긴 값(`/`·`\`·`..` 등)이 하나라도 있음 | 호출 전체를 어느 테스트에도 귀속하지 않는다 |

- 사이드카에 `sharedBatches`가 있으면 그 테스트의 `.exec`에는 같은 배치에 있던 다른 테스트의 레코드 처리분이
  함께 들어 있습니다. 값이 섞인 배치였다면 받은 테스트가 하나뿐이어도 오릅니다.
- JVM 종료 시 로그의 `[pjacoco] summary:` 줄에서 `mixedBatches`는 진행 중인 테스트가 함께 받은 섞인 배치의 수,
  `unsafeTestKeys`는 경로처럼 생긴 값의 수, `rejected`는 진행 중이 아니어서 거부된 값의 수입니다. 거부된 값은
  경고 줄로도 나옵니다(종류마다 20줄까지).
- 표에서 귀속하지 않는다고 한 처리분은, 그 순간 진행 중인 테스트가 하나뿐이면 그 테스트 사이드카의
  `droppedProbes`로 집계될 수 있습니다([범위](#범위)의 배경 스레드 항목과 같은 규칙).
- `autoRegister=true`에서는 `start`되지 않은 값과 이미 `stop`된 값도 새 테스트로 만들어져 함께 받습니다.
- 테스트별로 정확히 나누려면 리스너 호출 한 번에 한 테스트의 레코드만 들어가게 하세요. 테스트마다 다른 토픽을
  쓰는 것이 확실합니다. 파티션으로 나누려면 파티션마다 컨슈머가 따로 있어야 합니다(예: `concurrency`를 파티션
  수로). 컨슈머 하나가 여러 파티션을 읽으면 한 번의 poll에 여러 파티션의 레코드가 섞여 옵니다.
- 확인한 구성: Spring Kafka 3.2의 `@KafkaListener` 배치 리스너(`List<ConsumerRecord>`, `ConsumerRecords`)와
  Spring AMQP의 배치 `@RabbitListener`(`List<Message>`). 브로커는 내장 브로커(EmbeddedKafka)와 별도 프로세스
  (Kafka 3.9, RabbitMQ 4), 리스너는 테스트 JVM 안과 별도 JVM 양쪽입니다. 위 표의 다섯 행을 모두 확인했습니다. 레코드 19,200건을 컨슈머
  4개가 처리하는 부하와 JMS(ActiveMQ) 메시지 2,560건을 리스너 8개가 처리하는 부하에서도 테스트 128개의 귀속이
  기대와 같았습니다.

## 스케줄 실행의 테스트별 귀속

> **버전.** v3.0.1부터 쓸 수 있습니다. v3.0.0 이하의 에이전트는 `scheduleCapture`를 `unknown option` 경고와 함께 무시합니다.

스케줄러가 시계로 시작한 실행(Spring `@Scheduled`, Quartz `Job`)에는 테스트 식별 값을 실어 올 헤더도
부모 trace도 없습니다. 그래서 기본 동작에서는 그 코드가 어느 테스트의 `.exec`에도 들어가지 않습니다.
`scheduleCapture=true`는 이 실행을 따로 기록해 두었다가, **테스트의 시간 구간과 겹치는 실행**의
커버리지를 그 테스트에 합칩니다.

```bash
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.*,scheduleCapture=true \
     -jar your-app.jar
```

`scheduleAttribution`과 `scheduleCoalesceGapMillis`는 `scheduleCapture=true`와 함께 줄 때만 효과가 있습니다. 빼고 주면
에이전트가 시작할 때 경고합니다.

**테스트 쪽 표시.** 기본값(`scheduleAttribution=optin`)에서는 스케줄 작업을 검증한다고 표시한 테스트만
받습니다. 표시하지 않은 테스트는 지금과 똑같습니다.

```java
@CoversScheduled                       // io.pjacoco.testkit.junit5.CoversScheduled. 클래스에 붙이면 그 클래스의 모든 테스트(@Nested, 하위 클래스 포함)
@Test
void 만료된_주문은_야간_잡이_취소한다() {
    createExpiredOrder();
    await().untilAsserted(() -> assertThat(orderStatus()).isEqualTo(CANCELLED));   // 잡이 돌 때까지 테스트가 기다린다
}
```

테스트킷 없이 쓰는 경우에는 `POST /__coverage__/test/start?testId=…&scheduled=true`(블랙박스) 또는
`io.pjacoco.agent.api.CoverageControl.claimScheduled(testId)`(인-프로세스, `activate` 뒤)로 표시합니다.
`scheduled` 값은 `true`나 `false`여야 하며, 다른 값이면 `400`이고 테스트가 시작되지 않습니다.

**JUnit 4.** `pjacoco-testkit-junit4`의 `@io.pjacoco.testkit.junit4.CoversScheduled`를 메서드나 클래스에 붙입니다. 에이전트의
JUnit 4 자동 처리(기본값, 룰 불필요), `PjacocoInProcessRule`, `PjacocoRule` 모두 이 표시를 봅니다.

`Pjacoco.start(…, true)`를 자동 처리나 룰에 덧붙여 부르지 마세요. 같은 testId를 다시 시작한 것으로 처리되어
(`retry overwrite` 경고) 테스트 자신의 커버리지가 빠집니다.

에이전트에 `scheduleCapture=true`가 없으면 위 표시는 아무 일도 하지 않습니다. 이때 에이전트가 도는 JVM의
로그에 `[pjacoco][WARN] … scheduleCapture=true …` 경고가 한 번 나옵니다(별도 서버 구성이면 서버 로그). 표시한
테스트의 사이드카에 `scheduledRuns`가 없다면 이 경고부터 확인하세요. 앱이 테스트 JVM 안에서 뜨는 구성에서
Gradle은 테스트 JVM의 stderr를 콘솔에 보여 주지 않으므로 테스트 리포트(`build/reports/tests`,
`build/test-results/**/*.xml`)에서 찾습니다. Maven surefire는 콘솔에도 보여 줍니다.

**빌드 플러그인으로 에이전트를 연결하는 경우.** 플러그인 설정에 항목이 따로 없는 에이전트 옵션
(`scheduleCapture`·`scheduleAttribution`·`testKeyHeader` 등)은 `agentOptions`에 이름으로 넣습니다. 자세한 규칙은
[에이전트 옵션](#에이전트-옵션)에 있습니다.

```kotlin
pjacoco {
    includes.set(listOf("com.example.*"))
    attachTo.set(listOf("test"))
    agentOptions.put("scheduleCapture", "true")
}
```

```xml
<plugin>   <!-- 빠른 시작의 플러그인 선언(버전, prepare-agent 실행)에 agentOptions를 더한다 -->
  <groupId>dev.testseam.pjacoco</groupId><artifactId>pjacoco-maven-plugin</artifactId>
  <configuration>
    <agentOptions>
      <scheduleCapture>true</scheduleCapture>
    </agentOptions>
  </configuration>
</plugin>
```

**남는 파일.** 스케줄 실행은 같은 일을 반복하므로 실행마다가 아니라 **커버리지 모양마다** exec 하나를
씁니다(예: "할 일 없음" 틱과 "일한" 틱). 언제 어느 모양이 실행됐는지는 색인에 남습니다.

```
coverage/_scheduled/
  com.example.OrderJob#cancelExpired-1f3a9c0e-40a159249e5a.exec   # <잡 이름>-<이름 해시>-<모양 해시>.exec
  quartz-reports.nightly-aeba5d70-41e62d50a990.exec               # Quartz 잡은 quartz-<그룹>.<잡 이름>-…
  runs-<pid>-<nonce>-000000.tsv                                   # 시작<TAB>끝<TAB>exec 이름 (시각은 epoch 밀리초)
  overflow-<pid>-<nonce>.exec                                     # 모양이 JVM당 1,024개를 넘었을 때만
```

색인의 한 줄은 실행 한 번이 아니라 **구간** 하나입니다. 같은 모양의 실행이 `scheduleCoalesceGapMillis` 이내로
이어지면 한 구간으로 잇고, 구간이 길어지면 시작이 같고 끝이 늘어난 줄이 덧붙습니다. 잡의 첫 실행은 클래스
초기화가 섞여 모양이 하나 더 생길 수 있습니다.

모양이 JVM당 1,024개를 넘으면 새 모양은 따로 쓰지 않고 `overflow-…exec` 하나에 합칩니다. 그 뒤의 실행을
받는 테스트는 실제보다 넓은 커버리지를 받을 수 있고, JVM 종료 시 로그의 `[pjacoco] summary:` 줄에서
`scheduledShapeOverflow`가 올라갑니다.

**합쳐지는 시점.**

- **제어 평면 / 인-프로세스** (에이전트가 테스트의 시작·끝을 아는 경우): 테스트가 stop될 때 에이전트가
  바로 합칩니다. 사이드카의 `scheduledRuns`(테스트 구간과 겹친 색인 구간 수)·`scheduledShapes`(그 모양 수)로
  확인합니다. 종료 로그 요약 줄의 `scheduledExecutions`는 실행 횟수이고, `scheduledRunsMerged`는
  테스트들에 합친 구간 수의 합입니다. 겹친 실행이 없고 테스트 자신의 커버리지와 그 테스트에 집계된
  `droppedProbes`도 없으면 `.exec`와 사이드카는 만들어지지 않습니다.
- **trace 모드 / 여러 서비스** (에이전트가 테스트 경계를 모르는 경우): 테스트킷이 테스트의 시간 구간을
  남기고(`-Dpjacoco.test-windows=<디렉터리>`), 병합 CLI가 리포트 시점에 합칩니다.

  ```bash
  java -cp pjacoco-agent.jar io.pjacoco.agent.output.TraceMergeMain \
       --shared /shared --map /shared/trace-map.properties --report /report \
       --test-windows /shared/windows          # 줄마다 시작<TAB>끝<TAB>testId
       # --schedule-slack-ms 200               # 러너와 서비스의 시계가 다르면 구간을 넓힌다
  ```

  `pjacoco.test-windows`는 테스트 JVM의 시스템 프로퍼티입니다. 테스트킷은 스케줄을 받겠다고 표시한 테스트만
  그 디렉터리의 `windows-<pid>-<nonce>.tsv`에 기록합니다(시각은 epoch 밀리초). 병합 CLI는 파일에 있는 구간을
  모두 합치므로, 리포트 시점 병합에는 `scheduleAttribution`이 적용되지 않습니다. 색인이나 모양 exec
  일부를 읽지 못하면 나머지를 모두 합친 뒤 종료 코드 `3`으로 끝납니다.

**알아 둘 한계.**

- 귀속 기준은 **시간 구간의 겹침**입니다. 원인을 따지지 않으므로, 구간이 겹치는 표시된 테스트가 둘이면
  둘 다 받습니다. 정밀도가 필요하면 스케줄 테스트끼리 동시에 돌지 않게 하세요(예: `@ResourceLock("scheduler")`).
- 틱 한 번이 여러 테스트의 데이터를 함께 처리하면 그 실행은 테스트별로 나눌 수 없습니다.
- 할 일이 없는 틱의 커버리지도 구간이 겹치면 붙습니다.
- 테스트가 끝난 뒤에 시작된 실행은 그 테스트에 붙지 않습니다. 테스트가 스스로 기다려야 합니다.
- 스케줄 실행이 다시 executor·메시지·HTTP로 넘긴 작업은 따라가지 않습니다.
- 대상은 Spring `ScheduledMethodRunnable`(`@Scheduled`)과 Quartz `Job.execute`입니다.
  `TaskScheduler.schedule(Runnable)` 직접 호출, `ScheduledExecutorService`, 리액티브·코루틴 `@Scheduled`는
  대상이 아닙니다. `@Scheduled`는 실제 앱에서 Spring Framework 6.1(Boot 3.3)과 7.0(Boot 4.0)으로, 추적기
  없이 / OpenTelemetry javaagent(2.11, 2.34) / Micrometer + Brave와 함께 확인했습니다. Quartz는 실제 스케줄러(2.5,
  Spring 7.1의 `QuartzJobBean`)로 추적기 없이 / OpenTelemetry javaagent와 함께, 그리고 Quartz 2.3(Boot 3.3)의
  `QuartzJobBean`과 `Job` 구현으로 확인했습니다. Quartz가 `execute`를 부르기 전에 하는 일(잡 객체의 생성자, 잡
  팩토리의 속성 주입)은 잡히지 않습니다. `QuartzJobBean`은 `execute` 안에서 JobDataMap 값을 setter로 넣으므로
  그 setter는 잡힙니다.
- 메모리 색인은 최근 65,536구간, 디스크 색인은 JVM당 최근 1,000,000줄을 유지합니다. 그보다 오래된 범위에
  걸친 테스트는 사이드카의 `scheduledRunsTruncated`나 병합 CLI의 경고로 드러납니다.

설계와 근거: [`docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md`](docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md)

## 기록이 없는 테스트 (`emptyExec`)

테스트가 `start`와 `stop` 사이에 계측된 코드의 probe를 하나도 기록하지 않으면, 에이전트는 기본으로 그
테스트의 `.exec`와 `.json`을 쓰지 않습니다. 파일이 없다는 사실만으로는 "측정했는데 기록된 코드가 없다"와
"측정하지 못했다"를 구분할 수 없습니다. 에이전트 옵션 `emptyExec=true`를 주면 이런 테스트에도 파일을
씁니다(v3.0.1에는 없고 그다음 릴리스부터).

```bash
java -javaagent:pjacoco-agent.jar=destdir=coverage,port=6310,includes=com.example.*,emptyExec=true \
     -jar your-app.jar
```

빌드 플러그인으로 에이전트를 연결했다면 `agentOptions`로 줍니다(Gradle
`pjacoco { agentOptions.put("emptyExec", "true") }`, Maven `<agentOptions><emptyExec>true</emptyExec></agentOptions>`).

- `<testId>.exec`는 그 테스트의 세션 정보 하나만 있고 클래스 데이터가 없는 JaCoCo 파일입니다. `jacococli`와
  `ExecFileLoader`가 다른 exec처럼 읽습니다.
- `<testId>.json`은 `classCount`와 `recordedProbes`가 0이고 `droppedProbes`가 없습니다. `classCount`가 0인데
  `droppedProbes`가 있으면 기록이 없는 테스트가 아니라 커버리지를 잃은 테스트입니다(이런 테스트의 파일은 옵션과
  관계없이 쓰입니다).
- 사이드카의 `keySource`가 `control,baggage`나 `control,header`이면 요청이 그 테스트에 연결됐지만 기록된 probe가
  없었다는 뜻입니다. 서블릿 필터가 응답해 서블릿에 도달하지 않은 요청도 여기에 해당합니다(요청은 필터 체인에
  들어갈 때 연결됩니다). `control`뿐이면 그 테스트에 연결된 요청·메시지가 하나도 없었다는 뜻입니다. 다음 경우가
  여기에 해당합니다: 테스트가 요청을 보내지 않았다, 요청에 testId가 없었다, `traceKeyAutoCreate=true`에서
  트레이서(OTel/Brave)가 활성이라 요청이 testId가 아니라 trace id로 연결됐다(`testKeyHeader`로 준 헤더는 trace
  id보다 앞섭니다).
- binary stop(`format=binary`)의 응답은 그대로 204입니다. `persist`가 켜져 있으면(기본) `.exec`를 디스크에
  씁니다.
- 인-프로세스 경로(`PjacocoInProcessExtension`, JUnit 4 자동 처리)의 테스트에도 같이 적용됩니다.
- 같은 testId로 다시 `start`한 테스트(재시도)가 이번에 아무것도 기록하지 않으면 앞선 시도의 파일을 기록이
  없는 파일로 바꿉니다. 옵션이 없으면 앞선 시도의 파일이 그대로 남습니다. binary stop은 사이드카를 쓰지 않으므로,
  binary stop으로 끝낸 재시도는 `.exec`만 바꾸고 앞선 시도의 `.json`을 남깁니다.

**출력 폴더는 JVM마다 따로 둡니다.** `emptyExec=true`인 에이전트가 붙은 JVM 둘이 같은 출력 폴더를 쓰고 같은
testId의 `start`/`stop`을 받으면, 그 테스트의 코드를 실행하지 않은 JVM이 쓴 기록 없는 파일이 다른 JVM이 쓴 파일을
덮어씁니다. 여러 서비스가 한 폴더를 같이 쓰는 구성과, 서버가 별도 프로세스인데 테스트 JVM에도 에이전트를 붙인
구성(인-프로세스 확장이 같은 testId로 테스트를 끝냅니다)이 여기에 해당합니다.

요청을 보냈는데도 기록이 없는 테스트는 다음 경우에 생깁니다.

| 경우 | 설명 |
|---|---|
| 계측 대상이 아닌 코드가 응답 | 프레임워크 필터의 401/403(Spring Security), 요청 변환 실패의 400, 405, 없는 경로의 404, actuator 엔드포인트. `includes` 밖의 코드만 실행됐습니다. |
| 핸들러가 첫 줄에서 예외 | JaCoCo는 메서드의 첫 줄 앞에 probe를 두지 않습니다. 첫 줄에서 예외가 나면 그 메서드의 probe가 하나도 기록되지 않습니다. 뒤쪽 줄에서 나면 그 전에 지나간 probe까지 기록됩니다(JaCoCo는 분기와, 메서드 호출이 있는 줄의 앞에 probe를 둡니다). 표준 JaCoCo 에이전트도 같습니다. |
| 요청 스레드 밖에서 실행 | 메시지 컨슈머는 [메시지 리스너의 테스트별 귀속](#메시지-리스너의-테스트별-귀속-배치-포함)의 `testKeyHeader`로 연결합니다. 다른 스레드로 넘긴 작업은 [트레이서 trace context 소비](#트레이서-trace-context-소비-비동기-per-test-커버리지)를 참고하세요. |

**서블릿 필터의 코드는 그 요청의 테스트에 기록됩니다** (v3.0.1에는 없고 그다음 릴리스부터). 요청은 필터 체인
(`FilterChain.doFilter`)에 들어갈 때 테스트에 연결되므로, 서블릿 앞에서 실행되는 필터(Spring Security, 앱이 만든
JWT 필터)의 코드와 필터가 401/403으로 직접 응답한 경로, 서블릿이 끝난 뒤의 필터 코드가 모두 그 테스트의 exec에
들어갑니다. v3.0.1까지는 요청이 `HttpServlet.service`에서 연결되어 필터의 코드가 어느 테스트에도 들어가지
않았습니다. 테스트 JVM에서 필터를 직접 부르는 단위 테스트(`filter.doFilter(req, res, new MockFilterChain())`)는
인-프로세스 경로의 테스트 컨텍스트를 그대로 유지합니다. 알아 둘 점:

- 컨트롤러의 응답이 이미 전송된 뒤에 실행되는 코드(`chain.doFilter` 뒤의 필터 코드, 인터셉터의 `afterCompletion`)는
  클라이언트가 응답을 받은 뒤에도 실행 중일 수 있습니다. 테스트가 응답을 받자마자 `stop`하면 그 부분이 빠질 수
  있습니다.
- 연결과 집계는 요청이 아니라 디스패치 단위입니다. 필터가 `sendError`로 거절해 컨테이너가 오류 페이지(`/error`)로
  다시 디스패치하면 `fallbackActivations` 같은 수치가 그 요청에 대해 두 번 늘어납니다.
- `traceKeyAutoCreate=true`에서는 요청이 trace scope가 열릴 때 연결됩니다. 그 scope를 여는 필터(Spring Boot의
  `ServerHttpObservationFilter`)보다 먼저 실행되는 필터의 코드는 기록되지 않습니다.

**제약: 리액티브(WebFlux, reactor-netty) 앱은 요청을 테스트에 연결하지 못합니다.** Spring Cloud Gateway
(`spring-cloud-starter-gateway-server-webflux`)도 여기에 해당합니다. [범위](#범위) 참고.

## 에이전트 직접 사용 (저수준)

플러그인 없이 에이전트 jar를 직접 `-javaagent`로 다룰 수도 있습니다.

> **테스트킷 없이 붙이면 = vanilla JaCoCo 대체(aggregate 전용).** 기본 `mode=strict`라, 테스트킷의
> per-test start/stop 경계가 없으면 per-test `.exec`는 0이고 전체 실행 집계(`aggregate.exec`)만 쌓입니다
> — 이게 "빌드 수정 없이 vanilla와 동일한 전체 커버리지"를 얻는 가장 간단한 경로입니다. per-test가
> 필요해지면 위 [빠른 시작](#빠른-시작-권장)의 플러그인 + 테스트킷을 더하세요. 제어 평면이 필요 없으니
> `control=false`(또는 `port=0`)로 포트 충돌도 피할 수 있습니다.

먼저 jar를 준비합니다 — [Releases](../../releases/latest)에서 받거나 직접 빌드합니다:

```bash
# 특정 버전 받기 (버전은 Releases 페이지에서 확인)
wget https://github.com/testseam/pjacoco/releases/download/v3.0.1/pjacoco-agent-3.0.1.jar
# 또는 gh CLI로 최신 릴리스에서 받기
gh release download --repo testseam/pjacoco --pattern 'pjacoco-agent-*.jar'
# 또는 직접 빌드 (JDK 17+ 필요; 산출물은 Java 8 호환)
JAVA_HOME=<jdk17+> ./gradlew :agent:shadowJar    # → agent/build/libs/pjacoco-agent.jar
```

> ⚠️ **v1.3.0 BREAKING — agent jar 이름 변경:** `jacocoagent-parallel*.jar` → **`pjacoco-agent*.jar`**(=
> Maven artifactId `dev.testseam.pjacoco:pjacoco-agent`). **파일명이 아니라 좌표 `dev.testseam.pjacoco:pjacoco-agent`로
> 의존하세요** — 이름으로 `find`/다운로드하는 스크립트는 깨집니다. v1.3.0~v1.4.x 릴리스는 구이름
> `jacocoagent-parallel-<ver>.jar` 를 **deprecated alias 자산**으로 함께 첨부했습니다(v2.0.0에서 제거 완료 —
> 좌표 `dev.testseam.pjacoco:pjacoco-agent`로 의존하세요).

대상 앱에 부착하고, 테스트 하니스에서 제어 엔드포인트를 호출합니다:

```bash
# 1) 대상 앱에 부착
java -javaagent:pjacoco-agent.jar=destfile=coverage,port=6310,includes=com.example.* \
     -jar your-app.jar

# 2) 테스트 시작
curl -XPOST 'http://127.0.0.1:6310/__coverage__/test/start?testId=T1&shardId=s1'
# 요청마다 baggage 헤더로 testId 전파 (OTel Baggage 규약)
curl -H 'baggage: test.id=T1' 'http://app/api/...'
# 테스트 종료 → coverage/T1.exec + coverage/T1.json flush
curl -XPOST 'http://127.0.0.1:6310/__coverage__/test/stop?testId=T1&result=passed'

# (v1.4.0+) binary stop: exec 바이트를 HTTP 응답 본문으로 직접 수신 (디스크 파일 없이 수집 가능)
curl -XPOST -o T1.exec \
  'http://127.0.0.1:6310/__coverage__/test/stop?testId=T1&format=binary&persist=false'
# 응답: 200 + exec 바이트(빈 store면 204), X-Pjacoco-TestId/ClassCount/RecordedProbes/DroppedProbes/
# Persisted 메타 헤더. persist 기본값은 true(응답으로 받고도 <testId>.exec를 디스크에 씀) —
# 에이전트 옵션 persistOnStop=false 또는 쿼리 persist=false로 끕니다.

# 3) 표준 jacoco 도구로 리포트
java -jar jacococli.jar report coverage/T1.exec --classfiles app/classes --html out/T1
```

**제어 엔드포인트 계약(v1.4.1 정리):** 모든 엔드포인트는 **POST 전용**(그 외 405). 존재하지 않는
testId의 stop은 text/binary 모두 **404**(≤1.4.0의 text 경로는 거짓 `200 "stopped"`를 반환했음 —
하니스가 실패를 감지하도록 수정). 미지원 `format` 값은 **400**이며 진행 중 store를 소비하지 않습니다.
엔드포인트는 **무인증**이므로 기본 loopback 바인딩을 유지하세요 — `address=`로 외부 인터페이스에
바인딩하면 경고가 출력되며, 도달 가능한 누구든 수집을 시작/중단/flush할 수 있습니다(공유 CI 러너에서
특히 주의).

### 에이전트 옵션

**빌드 플러그인에서 옵션 주기 (v3.0.1부터).** 아래 표의 옵션 중 플러그인 설정에 항목이 따로 없는 것은
`agentOptions`에 이름과 값으로 넣습니다. `attachTo` 태스크에 연결되는 에이전트와 `pjacoco.agentJvmArg`(별도
서버용) 양쪽에 `,이름=값`으로 붙습니다.

```kotlin
pjacoco { agentOptions.put("traceKeyAutoCreate", "true") }                               // Gradle
```

```xml
<configuration><agentOptions><traceKeyAutoCreate>true</traceKeyAutoCreate></agentOptions></configuration>   <!-- Maven -->
```

- 플러그인이 직접 다루는 옵션(`destfile`/`destdir`, `port`, `includes`, `excludes`, `aggregate`, `aggregateFile`,
  `junit4Auto`)은 `agentOptions`에 넣을 수 없습니다. 각자의 설정을 쓰세요. 넣으면 빌드가 실패합니다.
- 이름은 영문자로 시작하는 영문자·숫자여야 합니다. 값은 비어 있거나, 쉼표·공백·제어 문자·따옴표를 포함하거나,
  `\`로 끝나면 안 됩니다. 어기면 빌드가 실패합니다.
- `control`과 `address`도 여기로 줍니다. 플러그인이 테스트 JVM에 주는 제어 주소는 `127.0.0.1:<port>`로 고정이므로,
  `control=false`를 주면 그 주소에는 아무것도 없고(인-프로세스 경로는 그 주소를 쓰지 않습니다), loopback이 아닌
  `address`를 주면 그 주소로 닿지 않습니다.
- `pjacoco.agentJvmArg` 값을 셸 명령줄에 직접 쓸 때는 따옴표로 감싸세요. 옵션 값의 `$`나 `;`를 셸이 해석할 수 있습니다.
- 에이전트가 모르는 이름은 플러그인이 막지 않고, 에이전트가 `unknown option` 경고와 함께 무시합니다.

| 옵션 | 의미 | 기본 |
|---|---|---|
| `destdir` / `destfile` | 출력 **디렉터리**(per-test 파일 다수). 값이 단일 파일이 아니라 디렉터리이므로 `destdir`가 더 명확한 별칭이다(둘 다 지정 시 `destdir` 우선; vanilla jacoco의 단일파일 `destfile`과 혼동 방지). | `coverage` |
| `includes`/`excludes` | 계측 대상(WildcardMatcher, jacoco와 동일). 기본 `*`는 **앱 클래스만** 계측하며 JDK 런타임 클래스(bootstrap·platform 로더: `java.*`/`sun.*`/`jdk.*`/`com.sun.*` 등)는 자동 제외한다 — 이들을 계측하면 premain이 네이티브 JPLIS 어서션으로 크래시하기 때문(jacoco `inclbootstrapclasses=false`와 동일). | `*` / `` |
| `inclbootstrapclasses` | JDK 런타임 클래스(bootstrap·platform 로더)도 계측 대상에 포함(opt-in). 기본 `false` — JDK 커버리지가 꼭 필요하고 위험을 감수할 때만 켠다. | `false` |
| `control` | 제어 엔드포인트(per-test start/stop·trace/map HTTP) 시작 여부. **순수 aggregate/in-process 사용자는 `control=false`로 포트 바인딩 비용·충돌을 모두 제거**한다(테스트킷/per-test 제어가 필요 없을 때). | `true` |
| `port`/`address` | 제어 엔드포인트 바인딩. **`port=0`이면 임의 빈 포트**를 잡아 병렬 충돌을 피하고, 실제 포트는 System property `pjacoco.control-port`로 노출된다. | `6310` / `127.0.0.1`(loopback) |
| `autoRegister` | start 없이 도착한 testId도 기록(기본은 strict: 미기록) | `false` |
| `aggregate` | 종료 시 전체 실행 집계 `.exec` 작성 | `true` |
| `aggregateFile` | 집계 파일 이름 또는 절대 경로. 파일명에 **`%p`(JVM PID) 플레이스홀더**를 쓰면(`aggregate-%p.exec`) 멀티모듈 reactor에서 모듈마다 별도 JVM이 같은 디렉터리에 써도 서로 덮어쓰지 않는다(끝나고 `jacococli merge`로 합친다). | `aggregate.exec` |
| `junit4Auto` | JUnit 4 인-프로세스 테스트를 에이전트가 자동 처리 | `true` |
| `traceKeyAutoCreate` | 트레이서(OTel/Brave) trace context를 coverage 키로 소비; 미등록 traceId 키 store 자동 생성 + Brave/OTel scope weave 설치 (비동기 per-test 귀속) | `false` |
| `maxTraceMappings` | `POST /__coverage__/trace/map` 매핑 저장소의 LRU 상한. 장기 실행 서비스 OOM 방지. | `100000` |
| `traceReaperIntervalMillis` | idle reaper 실행 간격(ms). `traceKeyAutoCreate=true` 시 백그라운드 스레드가 이 주기로 idle store를 flush+evict한다. | `10000` |
| `traceIdleFlushMillis` | traceId store를 idle로 판정하는 무업데이트 시간(ms). 이 시간 동안 업데이트가 없으면 reaper가 flush+evict한다. | `30000` |
| `traceLateWriteGraceMillis` | flush 후 store를 유지하는 grace 기간(ms). flush 직후에도 이 시간 내 늦은 쓰기가 도착하면 재flush해 유실을 방지한다. | `10000` |
| `inFlightGuardMillis` | eviction 시 최근 `inFlightGuardMillis` 이내에 업데이트된 store를 in-flight로 간주해 보호한다. 불가피한 in-flight eviction은 `evictedInFlightTraces` 카운터로 관측된다. | `traceIdleFlushMillis` 값 (기본 30s) |
| `incompleteAttributionThreshold` | 드롭 비율(`droppedProbes/(dropped+recorded)`)이 이 값을 **초과할 때만** 사이드카에 `incompleteAttribution`을 표기. 단일 active 테스트에 섞인 배경-스레드 미세 노이즈의 오표기를 억제(예 `0.05`). 기본 `0.0`=드롭 있으면 표기(현행). `droppedProbes`/`recordedProbes`는 임계와 무관하게 항상 노출. | `0.0` |
| `excludeGenerated` | Spring CGLIB(`$$SpringCGLIB$$`, `$$EnhancerBySpringCGLIB$$`, `$$FastClassBySpringCGLIB$$`, `$$EnhancerByCGLIB$$`)·Hibernate(`$HibernateProxy$`) 생성 프록시를 계측에서 제외. 사용자 `excludes`와 **합쳐서** 적용되며(`excludes=a*` → `a*:<생성 프록시 패턴>`), 원래 클래스는 그대로 계측된다. 리포트에서 매칭되지 않는 classId를 없애려는 목적. `false`면 이전 동작. | `true` |
| `unattributedExec` | 어떤 테스트에도 귀속되지 않은 probe를 카운터만 남기지 않고 진단용 exec로 저장: `_startup`(테스트 store가 생기기 전), `_unattributed`(테스트 사이, active 0개), `_ambiguous`(active 2개 이상), `_single-active`(active 1개지만 스레드 컨텍스트 없음 — 해당 테스트의 `droppedProbes`에는 계속 집계). 종료 시 `_diagnostics/<이름>-<pid>-<nonce>.exec`로 작성(같은 이름의 testId exec를 덮어쓰지 않고, 컨테이너마다 PID가 1이어도 JVM별 랜덤 nonce로 구분되어 같은 볼륨을 공유해도 충돌하지 않음). per-test exec들과 합치면 전체 실행 집계와 같다. | `false` |
| `testKeyHeader` | 지정한 헤더 값을 testId로 사용(trace id보다 우선). HTTP 요청 헤더, 그리고 메시지 컨슈머(JMS `MessageListener`(javax/jakarta), Spring JMS `SessionAwareMessageListener`, Spring Kafka 레코드·배치 리스너, Spring AMQP `MessageListener`/`ChannelAwareMessageListener`와 그 배치 리스너)의 메시지 헤더(Kafka 헤더·JMS 프로퍼티·AMQP 헤더)에서 읽는다. 리스너 호출 동안 컨텍스트를 고정(트레이서 scope가 덮어쓰지 못함)하고 끝나면 이전 컨텍스트로 되돌린다. 키는 일반 레지스트리 규칙을 따른다(strict면 `start`된 testId만, `autoRegister=true`면 자동 생성). 헤더가 있는데 거부된 경우(미등록, 또는 `/`·`\`·`..`·제어문자 포함·UTF-8 200바이트 초과)에는 trace id로 넘어가지 않고 그 요청/메시지를 어떤 테스트에도 귀속하지 않는다. 경로처럼 생긴 키는 `autoRegister`와 무관하게 거부되고 `unsafeTestKeys` 메트릭으로 집계된다. **배치 리스너**(Kafka `List<ConsumerRecord>`/`ConsumerRecords`, AMQP `onMessageBatch`)는 레코드들의 헤더로 정한다: 헤더가 모두 같은 테스트면 그 테스트로, 서로 다른 테스트가 섞여 있으면 등록된 테스트 모두에 함께 귀속하고 사이드카에 `sharedBatches`로 표시한다(이미 끝난 테스트의 레코드와 헤더 없는 레코드의 처리분은 진행 중인 테스트에 함께 붙는다). [메시지 리스너의 테스트별 귀속](#메시지-리스너의-테스트별-귀속-배치-포함) 참고. 경로처럼 생긴 키가 하나라도 있으면 그 호출 전체를 어떤 테스트에도 귀속하지 않는다. | — (끔) |
| `scheduleCapture` | 스케줄 실행(Spring `@Scheduled`, Quartz `Job`)마다 전용 store에 기록해 `_scheduled/` 아래에 남기고, 테스트 시간 구간과 겹치는 실행의 커버리지를 그 테스트에 합친다. [스케줄 실행의 테스트별 귀속](#스케줄-실행의-테스트별-귀속) 참고. | `false` |
| `scheduleAttribution` | `optin`: 스스로 표시한 테스트(`@CoversScheduled`, `start?scheduled=true`)만 스케줄 커버리지를 받는다. `all`: 명시적으로 stop된 모든 테스트가 받는다(누락은 없지만 짧은 주기 잡의 빈 틱이 모든 테스트에 붙는다). | `optin` |
| `scheduleCoalesceGapMillis` | 같은 잡이 같은 커버리지로 반복 실행될 때, 이 간격(ms) 이내로 붙은 실행을 색인의 한 구간으로 잇는다. | `1000` |
| `emptyExec` | probe를 하나도 기록하지 않고 stop된 테스트에도 파일을 쓴다: 세션 정보만 있는 `<testId>.exec`와 `classCount`·`recordedProbes`가 0인 `<testId>.json`. [기록이 없는 테스트](#기록이-없는-테스트-emptyexec) 참고. | `false` |
| `commitSha` | manifest 헤더에 기록(또는 env `PJACOCO_COMMIT`) | — |

## 산출물

```
coverage/
  T1.exec        # 바닐라 JaCoCo 동일 포맷 (jacococli/Sonar/TIA 그대로 사용)
  T1.json        # 사이드카: testId·result·classCount·retryCount·shardId·status·durationMs · droppedProbes/recordedProbes/incompleteAttribution(손실 시)
                 #   · flushCount·generation·keySource(control/header/otel/brave/baggage…)·firstProbeAtMillis·lastProbeAtMillis …
                 #   같은 testId가 다시 flush되면(generation>0) exec는 기존 파일과 OR 병합되고 사이드카의 classCount·recordedProbes는 병합된 exec 기준
                 #   · sharedBatches(헤더 값이 둘 이상 섞인 배치를 받은 횟수)·scheduledRuns·scheduledShapes·scheduledRunsTruncated(스케줄 실행을 합친 경우)
                 #   기록이 없는 테스트는 기본으로 두 파일 모두 쓰지 않는다. emptyExec=true면 세션 정보만 있는 exec와
                 #   classCount·recordedProbes가 0인 사이드카를 쓴다
                 #   classCount가 0이고 droppedProbes가 없는 사이드카에는 항상 recordedProbes 0이 들어간다(종료 시
                 #   dump·idle flush가 쓴 빈 store의 사이드카 포함)
  _diagnostics/_startup-<pid>-<nonce>.exec … # unattributedExec=true일 때만: 귀속되지 않은 probe의 진단용 exec
  _scheduled/<잡>-<모양>.exec           # scheduleCapture=true일 때만: 스케줄 실행의 커버리지(모양당 파일 하나)
  _scheduled/runs-<pid>-<nonce>-<seq>.tsv # 그 모양이 언제 실행됐는지: 시작<TAB>끝<TAB>exec 이름
  _scheduled/overflow-<pid>-<nonce>.exec  # 모양이 JVM당 1,024개를 넘었을 때만: 넘친 모양을 합친 exec
  manifest.json  # 전역 헤더: schemaVersion·jacocoVersion·commitSha·precision (premain 1회)
```

## 예시: 병렬 블랙박스 테스트의 per-test 커버리지 — spring-petclinic (Spring Boot 4 / jakarta)

[spring-petclinic](https://github.com/baekchangjoon/spring-petclinic)의 `@Tag("blackbox")` out-of-process
REST Assured 스위트(병렬 실행)에 이 에이전트를 붙여 **테스트케이스별 `.exec`** 를 얻는 전체 절차입니다.
두 레포가 한 부모 디렉터리 아래 형제로 클론돼 있다고 가정합니다.

```bash
# 두 클론을 모두 담고 있는 디렉터리에서 실행.

# 1) 커버리지 에이전트 빌드 (Gradle 실행에 JDK 17+; jar 산출물은 Java 8 호환).
( cd pjacoco && JAVA_HOME=<jdk17+> ./gradlew :agent:shadowJar )
#   → pjacoco/agent/build/libs/pjacoco-agent.jar

# 2) SUT(spring-petclinic)를 현재 소스로 빌드한 뒤, 에이전트를 붙여 기동.
#    includes = 앱 패키지. Spring Boot 4 의 jakarta.servlet / Tomcat 11 스택 지원.
( cd spring-petclinic && ./gradlew bootJar )
java -javaagent:"$PWD/pjacoco/agent/build/libs/pjacoco-agent.jar=destfile=/tmp/petclinic-coverage,port=6310,includes=org.springframework.samples.petclinic.*" \
     -jar "$PWD/spring-petclinic/build/libs/spring-petclinic-4.0.0-SNAPSHOT.jar"

# 3) (다른 셸에서) 병렬 블랙박스 스위트를 per-test 커버리지 라우팅과 함께 실행.
#    -Dpjacoco.control-url 이 있을 때만 활성화됨(없으면 평소와 동일).
( cd spring-petclinic && ./gradlew blackboxTest \
    -Dpetclinic.base-url=http://localhost:8080 \
    -Dpjacoco.control-url=http://127.0.0.1:6310 )
#   → /tmp/petclinic-coverage/<클래스#메서드>.exec   (테스트케이스당 vanilla-JaCoCo .exec 1개)

# 4) 임의 테스트의 .exec 를 표준 jacoco 도구로 리포트.
#    jacococli = org.jacoco:org.jacoco.cli:0.8.12:nodeps (Maven Central에서 받기).
java -jar jacococli.jar report "/tmp/petclinic-coverage/OwnerApiBlackBoxIT#getOwnerById.exec" \
    --classfiles spring-petclinic/build/classes/java/main \
    --sourcefiles spring-petclinic/src/main/java \
    --html /tmp/cov-OwnerGetById
```

> 앱 쪽 `test.id` 전파는 petclinic의 JUnit 5 익스텐션 `PerTestCoverageExtension` 이 담당합니다: 각 테스트
> 전후로 제어 엔드포인트를 호출하고, 모든 요청에 `baggage: test.id=<클래스#메서드>` 헤더를 붙입니다.
> `ConcurrencyBlackBoxIT` 가 띄우는 스레드도 `InheritableThreadLocal` 로 같은 `test.id` 를 상속합니다.

## 테스트 & 검증

CI(`ci.yml`)가 PR·main에서 아래를 실행합니다.

| 계층 | 내용 |
|---|---|
| **단위** (`test`) | 컴포넌트별 in-process 테스트 |
| **인-프로세스 통합** (`integrationTest`) | `GoldenEquivalenceIT`(vanilla byte-동일), `ProbeRoutingIT` |
| **E2E** (`e2eTest`) | 실제 `-javaagent` + 내장 Jetty + HTTP 블랙박스로 스펙 인수(격리·사이드카·manifest·엄격·untagged·재시도·동시성). 배치 리스너·스케줄 실행 귀속은 `BatchAndScheduleForkedE2E` |
| **OpenTelemetry E2E** (`otelWeaveE2e`) | 실제 OpenTelemetry javaagent(기본 2.11.0, `-PotelAgentVersion=`으로 변경)와 pjacoco를 함께 붙인 JVM에서 trace 귀속과 스케줄 실행 기록을 확인. javaagent jar는 빌드가 Maven Central에서 받는다 |
| **뮤테이션** (`scripts/mutation-e2e.sh`) | 에이전트 SUT에 9종 mutant 주입 → e2e KILLED/SURVIVED 측정 |
| **버전 카나리** (`jacoco-canary.yml`) | jacoco **0.8.11/0.8.12/0.8.13** 매트릭스로 후킹 호환성 |
| **커버리지** | `jacocoTestReport`로 에이전트 self-coverage 측정 + CI 요약·아티팩트 |

CI는 **JDK 11/17/21 매트릭스**로 에이전트 전체 스위트(+ `-PcondyRelease`로 Condy 경로, OpenTelemetry E2E 포함)를
돌리고, 별도 잡에서 JDK 8 testkit 호환·`samples/gradle-sample`(REST Assured 병렬 + JUnit 4)·`samples/maven-sample`·
Spring Boot 3 + Micrometer 앱(`e2e-mm-boot3`)을 검증합니다. testkit·플러그인 모듈은 각자 단위/기능 테스트를 가집니다.

```bash
# 에이전트 전체 스위트 (멀티모듈: 태스크에 :agent: 접두)
JAVA_HOME=<jdk17+> ./gradlew :agent:test :agent:integrationTest :agent:e2eTest \
                              :agent:e2eJakartaTest :agent:e2eCondyTest :agent:otelWeaveE2e \
                              :agent:jacocoTestReport
JAVA_HOME=<jdk17+> ./gradlew test            # 전 모듈 단위/기능 테스트 (testkit·플러그인 포함)
JAVA_HOME=<jdk17+> ./gradlew -p samples/gradle-sample test   # 플러그인+testkit 엔드투엔드 샘플
JAVA_HOME=<jdk17+> scripts/mutation-e2e.sh   # 뮤테이션 캠페인
```

## 프로젝트 구조 (Gradle 멀티모듈)

```
agent/                  dev.testseam.pjacoco:pjacoco-agent                   # -javaagent (Bootstrap, ProbeInstrumentation,
                                                                             #   CoverageBridge, ControlEndpoint, inbound SPI …)
testkit-core/           dev.testseam.pjacoco:pjacoco-testkit                 # 테스트킷 코어 (제어 API, 의존성 0, Java 8)
testkit-junit5/         dev.testseam.pjacoco:pjacoco-testkit-junit5          # PjacocoExtension
testkit-junit4/         dev.testseam.pjacoco:pjacoco-testkit-junit4          # PjacocoRule
testkit-restassured/    dev.testseam.pjacoco:pjacoco-testkit-restassured     # baggage 필터
gradle-plugin/          id "dev.testseam.pjacoco"                            # 에이전트 resolve + -javaagent 와이어링
maven-plugin/           dev.testseam.pjacoco:pjacoco-maven-plugin            # prepare-agent (Maven 빌드)
legacy-relocation/      io.github.beltian.pjacoco:* (POM only)               # 옛 좌표 io.github.beltian.pjacoco → 새 좌표 relocation POM
samples/                gradle-sample · maven-sample         # 바로 돌려보는 엔드투엔드 예제
spike/                  # M4 계측 메커니즘 검증 PoC (독립 빌드)
scripts/mutation-e2e.sh # 뮤테이션 캠페인 하니스
docs/                   # 설계 스펙 · 배포 가이드 · 리서치 보고서
.github/workflows/      # ci.yml(매트릭스) · release.yml(원클릭 릴리스) · jacoco-canary.yml
```

## 설계 문서

- 배치 리스너·스케줄 실행 귀속 설계 스펙: [`docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md`](docs/superpowers/specs/2026-12-22-batch-and-scheduled-attribution-design.md)
- 배치 리스너·스케줄 실행 귀속 요구사항명세(요구사항별 검증 테스트): [`docs/superpowers/requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md`](docs/superpowers/requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md)
- 트레이서 trace context 소비 설계 스펙: [`docs/superpowers/specs/2026-06-19-trace-context-per-test-coverage-design.md`](docs/superpowers/specs/2026-06-19-trace-context-per-test-coverage-design.md)
- 트레이서 trace context 소비 요구사항명세: [`docs/superpowers/requirements/2026-06-19-trace-context-per-test-coverage-requirements.md`](docs/superpowers/requirements/2026-06-19-trace-context-per-test-coverage-requirements.md)
- C1 구현 계획: [`docs/superpowers/plans/2026-06-19-trace-context-per-test-coverage-c1.md`](docs/superpowers/plans/2026-06-19-trace-context-per-test-coverage-c1.md)
- 결정 기록 — deactivate/clear 의미론: [`docs/superpowers/decisions/2026-06-19-deactivate-clear-semantics.md`](docs/superpowers/decisions/2026-06-19-deactivate-clear-semantics.md)
- 발견 기록 — OTel Kafka consumer 갭 → C3: [`docs/superpowers/decisions/2026-06-20-otel-weave-kafka-consumer-gap.md`](docs/superpowers/decisions/2026-06-20-otel-weave-kafka-consumer-gap.md)
- 배포·사용성 설계(testkit + 플러그인): [`docs/superpowers/specs/2026-06-16-pjacoco-ergonomics-design.md`](docs/superpowers/specs/2026-06-16-pjacoco-ergonomics-design.md)
- 에이전트 설계 스펙(v1): [`docs/superpowers/specs/2026-06-13-parallel-jacoco-design.md`](docs/superpowers/specs/2026-06-13-parallel-jacoco-design.md)
- 배포 가이드(발행·시크릿): [`docs/PUBLISHING.md`](docs/PUBLISHING.md)
- 서드파티 라이선스: [`THIRD-PARTY-LICENSES.md`](THIRD-PARTY-LICENSES.md)
- M4 메커니즘 조사·검증: [`docs/research/m4-mechanism/`](docs/research/m4-mechanism/)
- E2E 뮤테이션 보고서: [`docs/research/e2e-mutation-report.md`](docs/research/e2e-mutation-report.md)

## 범위

**v1 포함**: 동기 서블릿 스택과 동기 인-JVM 테스트(순수 단위·MockMvc·인-프로세스 통합), 라인 수준
바닐라 동등 `.exec`/testId, Baggage 라우팅, 제어 엔드포인트, 전체 실행 집계 파일, 실패 격리·메모리
상한·관측성, jacoco 옵션 미러링.

**인-프로세스 경로의 제약**:
- 비동기·스레드풀로 넘긴 작업의 커버리지는 그 테스트로 귀속되지 않습니다 — **baggage 경로(`test.id` 헤더 / JUnit 자동 처리)를 사용할 때**. 트레이서(OTel/Brave)가 활성이고 `traceKeyAutoCreate=true`이면 단일 서비스 내 async 핸드오프는 귀속됩니다([트레이서 trace context 소비](#트레이서-trace-context-소비-비동기-per-test-커버리지) 참고).
- **앱 배경 스레드(스케줄러·풀 등)가 계측 코드를 실행하면** context가 없어 드롭됩니다. 이때 (1) 동시 active 테스트가 **2개 이상이면 어느 테스트로도 표기하지 않고** 전역 `ambiguousDrops` 메트릭으로만 집계(병렬 오표기 방지), (2) 정확히 1개면 그 테스트의 `droppedProbes` **카운트로만** 귀속됩니다 — 커버리지가 그 테스트의 `.exec`에 들어가는 것이 아니며, "혼자 active였다"는 휴리스틱이므로 **무관한 배경 스레드(다른 테스트가 남긴 스레드 포함)의 드롭도 그 테스트에 집계될 수 있습니다**. 단일 active의 미세 노이즈 오표기는 `incompleteAttributionThreshold`로 억제하세요. **권장:** `includes`를 프로덕션 패키지로 좁히면(예 `com.foo.*`) 무관한 배경 스레드의 드롭 자체를 줄일 수 있고, **요청에서 executor로 넘어간 작업**의 커버리지가 테스트에 귀속돼야 한다면 트레이서 + `traceKeyAutoCreate=true`를 쓰세요. **스케줄러가 시계로 시작한 실행**(`@Scheduled`, Quartz)은 트레이서로 귀속되지 않습니다 — 요청에서 이어진 trace가 없어 새 traceId의 exec로 가거나 드롭됩니다. 이 경우는 `scheduleCapture=true`를 쓰세요([스케줄 실행의 테스트별 귀속](#스케줄-실행의-테스트별-귀속)).
- `@Test(timeout)` / `@Rule Timeout` 은 별도 스레드(JUnit `FailOnTimeout`)에서 실행됩니다. **동작 변화
  (v1.2.0+):** 손실 가시화를 위해 이 실행분은 빈 store로 폐기되지 않고 **`incompleteAttribution`로 표기된
  `.exec`**(+사이드카)로 flush됩니다 — 이전엔 `.exec`가 아예 없었습니다. "timeout이면 `.exec` 없음"을
  가정하던 기존 스크립트/테스트는 확인하세요(귀속은 여전히 부분적이며 사이드카의 `incompleteAttribution`
  로 식별).
- JUnit 5 파라미터화/반복 테스트는 **invocation마다 고유 testId**(`FQCN#method[1]`, `[2]`, …)로
  분리되어 실행분별 `.exec`가 각각 남습니다(v1.4.1+). 이전(≤1.4.0)에는 한 testId를 공유해 순차
  실행에서는 마지막 실행분만 남고, **병렬 실행에서는 동시 invocation이 서로의 진행 중 store를
  덮어써 `.exec`가 아예 사라질 수 있었습니다**(BUG-2). 실행분을 합치려면 리포트 단계에서
  `jacococli merge`를 쓰세요.
- 한 테스트 태스크에서 인-프로세스와 서블릿 경로를 섞으면, 태스크를 분리하거나 `autoDetectExtensions`
  / `junit4Auto` 옵트아웃으로 한쪽을 끄세요.
- JUnit 4 에이전트 자동 처리 경로의 테스트가 테스트 스레드에서 동기 인-프로세스 서블릿 호출을 하면,
  서블릿 활성화가 종료 시 해당 테스트의 per-test 컨텍스트를 지워 그 이후 부분은 귀속되지 않습니다 —
  그런 스위트는 `junit4Auto=false` 로 두거나 서블릿(블랙박스) 경로를 별도 태스크로 분리하세요.

**phase 2 (비목표)**: 리액티브(WebFlux)·gRPC, drain 모드, 시간 기반
TTL 축출, JMX, 백엔드 업로드.

> 완성 시 [TIA(Test Impact Analysis)](docs/superpowers/specs/2026-06-13-parallel-jacoco-design.md)
> 파이프라인의 JaCoCo 직렬 수집 레이어를 드롭인 교체하는 것이 목표입니다.

## 레퍼런스

- [Datadog `dd-trace-java`](https://github.com/DataDog/dd-trace-java) (Apache 2.0) — 차용·검증한 후킹 패턴의 원본
- [JaCoCo](https://www.jacoco.org/jacoco/) — 임베드한 커버리지 엔진

## 라이선스

프로젝트 자체 코드는 [MIT](LICENSE) © 2026 baekchangjoon.

> **배포 에이전트 jar 고지**: `-javaagent` jar(`dev.testseam.pjacoco:pjacoco-agent`)에는 **JaCoCo core(EPL-2.0)** 와
> **Byte Buddy(Apache-2.0)** 가 `io.pjacoco.shaded.*` 로 relocate되어 임베드됩니다. 각 컴포넌트는 자신의
> 라이선스로 유지되며(MIT로 재라이선스되지 않음), jar 내부에 원 고지(`about.html`·`META-INF/NOTICE` 등)가
> 보존됩니다. 전체 내역은 [`THIRD-PARTY-LICENSES.md`](THIRD-PARTY-LICENSES.md) 참고. (Datadog `dd-trace-java`는
> **패턴만 차용**했고 코드는 사용하지 않았습니다.)
