# 설계: 배치 리스너 · 스케줄 실행의 테스트별 귀속 (BSA)

- 날짜: 2026-12-22
- 기준 커밋: `testseam/pjacoco` main `daf0ffe` (v3.0.0). 처음에는 fork의 `5e1c381`(v2.1.0 + PoC 귀속 수정)
  위에서 작성·구현했고, 2026-12-22에 v3.0.0 main 위로 rebase했다(11장)
- 구현 계획: [`../plans/2026-12-22-batch-and-scheduled-attribution.md`](../plans/2026-12-22-batch-and-scheduled-attribution.md)
- REQ 네임스페이스: `BSA-REQ-0XX`
- 상태: **개정 2, 구현됨** — 외부 리뷰(Gemini Neon, GPT Terra) 반영. 항목별 처리는 9장
- 작업 저장소: `testseam/pjacoco`. 구현은 `baekchangjoon/parallel-per-test-coverage`에서 했고, rebase하면서
  옵션 개수·좌표 전제를 다시 확인했다(11장)

## 1. 배경: 실측으로 확인한 빈틈

실제 shaded 에이전트를 자식 JVM에 붙여(`unattributedExec=true,testKeyHeader=X-Test-Id`) 실행한 결과다.
각 시나리오 1회 실행, 브로커 없이 리스너를 직접 호출했다.

| 시나리오 | 테스트 exec에 들어감 | 실제로 간 곳 |
|---|---|---|
| 순차, Spring `@Scheduled` | 아니오 | `_single-active` (테스트에는 `droppedProbes`만) |
| 병렬 2개, Spring `@Scheduled` | 아니오 | `_ambiguous` |
| 순차·병렬, Kafka 레코드 리스너 + 헤더 | 예 | — |
| 순차, Kafka **배치** 리스너 + 헤더 | 아니오 | `_single-active` |
| 병렬 2개, Kafka **배치** 리스너 + 헤더 | 아니오 | `_ambiguous` |
| Brave, 스케줄러가 새 trace 생성 | 아니오 | 별도 `<traceId>.exec` (테스트와 매핑 불가) |
| Brave, 스케줄러에 span 없음 | 아니오 | `_ambiguous` |

원인은 두 가지다.

1. **배치 리스너는 위빙 대상이 아니다.** `MessagingInboundActivator.onMessageMethods()`는 첫 인자가
   `ConsumerRecord`/`Message`인 `onMessage`만 잡는다. 배치는 `List<ConsumerRecord>`를 받는다.
2. **스케줄 실행에는 테스트 식별 값을 실어 올 운반체가 없다.** 시계가 실행을 시작시키므로 헤더도
   부모 trace도 없다. 컨텍스트 없는 probe는 `DropAttributor`로 가고, 테스트 exec에는 들어가지 않는다.
   `_single-active` 진단 exec는 JVM 전체에 하나라 테스트별로 나뉘지 않는다.

README의 "배경 스레드 커버리지가 테스트에 귀속돼야 한다면 트레이서 + `traceKeyAutoCreate`"는 요청에서
넘어간 스레드에만 맞고, 스케줄러에는 맞지 않는다(위 표의 Brave 두 행).

## 2. 목표와 비목표

### 목표

- **G1 (메시지):** 메시지에 심은 id로 가르는 기존 방식(`testKeyHeader`)을 배치 리스너까지 넓힌다.
- **G2 (스케줄 캡처):** 스케줄 실행마다 id를 자동 생성해 그 실행의 커버리지를 지정된 위치
  (`<destfile>/_scheduled/`)에 따로 남긴다.
- **G3 (스케줄 귀속):** 테스트의 시간 구간과 겹치는 스케줄 실행의 커버리지를 그 테스트의 exec로 가져온다.
- **G4:** 기능을 켜지 않으면 동작·성능·출력이 지금과 같다. probe 핫패스(`recordCoverage`,
  `TestStore.record`)는 바꾸지 않는다.

### 비목표 (이번 사이클에서 하지 않음)

- SUT가 발행하는 메시지로 테스트 id 옮기기(outbound 전파). 테스트가 직접 메시지를 보내거나,
  앱·트레이서가 헤더를 옮겨 주는 경우만 대상이다.
- 리스너 인터페이스를 거치지 않는 소비자: 직접 `KafkaConsumer.poll()` 루프, Spring Cloud Stream 함수형
  소비자, 리액티브 소비자.
- Spring `@Scheduled`와 Quartz 이외의 스케줄 진입점: `TaskScheduler.schedule(Runnable)` 직접 호출,
  `ScheduledExecutorService`, 리액티브·코루틴 `@Scheduled`.
- 스케줄 실행 안에서 다른 스레드·다른 서비스로 넘어간 작업의 귀속.
- 틱 한 번이 여러 테스트의 데이터를 함께 처리한 경우를 테스트별로 나누는 것(원리상 불가, §7).

## 3. 요구사항

수용기준(Given-When-Then)과 추적 매트릭스는 요구사항명세에 있다:
[`../requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md`](../requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md).
아래 표는 요약이고, 둘이 다르면 요구사항명세가 기준이다.
2026-12-23에 추가한 BSA-REQ-023·024·050·051·052는 이 표에 없다. 13장과 요구사항명세 6절에 있다.

| ID | 요구사항 | 검증 |
|---|---|---|
| BSA-REQ-001 | `testKeyHeader`가 켜져 있으면 Spring Kafka 배치 리스너(`BatchMessageListener` 계열 4종, `List`/`ConsumerRecords` 인자)와 Spring AMQP 배치 리스너(`onMessageBatch(List<Message>[, Channel])`)를 위빙한다 | `MessagingWeaveIT` |
| BSA-REQ-002 | 배치의 헤더 보유 레코드가 모두 같은 키를 가리키고 그 키가 등록돼 있으면, 리스너 호출 동안 그 테스트 store를 고정(pinned)한다. 호출 뒤 이전 컨텍스트로 되돌린다 | `MessagingBatchAdviceTest`, 포크 E2E |
| BSA-REQ-003 | 배치에 서로 다른 키가 2개 이상이고 그중 하나라도 등록돼 있으면, 호출 동안 임시 store에 기록하고 호출이 끝날 때 등록된 각 테스트 store에 OR 병합한다(공유 귀속). 해당 테스트 사이드카에 `sharedBatches`를 기록하고 `mixedBatches` 메트릭을 올린다. 미등록 키의 레코드 처리분도 등록된 테스트에 함께 붙는다(계약으로 명시, D1) | `MessagingBatchAdviceTest`, 포크 E2E |
| BSA-REQ-004 | 헤더가 하나도 없는 배치는 소비 스레드의 컨텍스트를 그대로 둔다. 헤더는 있으나 등록된 키가 하나도 없으면 차단(blocked)한다. **안전하지 않은 키가 하나라도 있으면 호출 전체를 차단**하고 `unsafeTestKeys`를 올린다 | `MessagingBatchAdviceTest` |
| BSA-REQ-005 | 공유 귀속 중에 대상 테스트가 stop되면, stop 시점까지 임시 store에 쌓인 probe를 그 테스트에 병합한 뒤 flush한다. 같은 배치가 한 테스트에 두 번 집계되지 않는다 | `MessagingBatchAdviceTest` |
| BSA-REQ-006 | 공유 귀속이 진행 중인 스레드에서 중첩 호출된 배치 리스너(필터링 어댑터 → 실제 어댑터)는 아무것도 바꾸지 않는다(바깥 호출이 결정) | `MessagingBatchAdviceTest` |
| BSA-REQ-010 | `scheduleCapture=true`일 때 Spring `ScheduledMethodRunnable.run()`과 Quartz `Job.execute(JobExecutionContext)`(추상 상위 클래스가 선언한 것 포함)를 위빙한다. 기본값 false에서는 아무것도 위빙하지 않는다 | `ScheduleWeaveIT` |
| BSA-REQ-011 | 스케줄 실행에 진입할 때 스레드에 컨텍스트가 없거나, 있더라도 트레이서 scope가 만든 store(`keySource`가 정확히 `trace`)이면 실행 전용 store를 만들어 고정하고, 끝나면 되돌린다. 고정·차단 상태이거나 그 밖의 컨텍스트(제어 평면·헤더·baggage·요청 진입)가 있으면 아무것도 하지 않는다 | `ScheduledRunRecorderTest`, `ScheduleWeaveIT` |
| BSA-REQ-012 | 실행 전용 store는 레지스트리 밖에 둔다. 넘겨받은 trace store가 비어 있으면 레지스트리에서 버린다. 스케줄 캡처가 `DropAttributor`의 활성 테스트 수·`maxStores`·reaper 부담을 늘리지 않는다 | `ScheduledRunRecorderTest` |
| BSA-REQ-013 | 실행이 끝나면 커버리지 모양(클래스별 probe 비트의 해시)을 계산한다. 처음 보는 모양이면 `_scheduled/<job>-<shape>.exec`를 쓴다(임시 파일 → 원자적 이동). 쓰기에 실패한 모양은 다음 주기 flush와 종료 때 다시 시도한다 | `ScheduledRunRecorderTest` |
| BSA-REQ-014 | 실행 구간을 색인에 남긴다. 같은 잡·같은 모양이고 두 구간이 `scheduleCoalesceGapMillis` 이내로 붙어 있으면 한 구간으로 잇는다(시작은 min, 끝은 max). 색인은 메모리(최근 65,536구간)와 `_scheduled/runs-<jvm>-<seq>.tsv`에 둔다 | `ScheduledRunRecorderTest` |
| BSA-REQ-015 | 모양 수가 JVM당 상한(1,024)을 넘으면 새 모양은 JVM당 하나인 overflow 모양(`overflow-<jvm>`)에 합친다(과귀속 방향). `scheduledShapeOverflow` 메트릭을 올린다 | `ScheduledRunRecorderTest` |
| BSA-REQ-016 | 실행의 종료 처리와 테스트 stop의 병합이 겹쳐도 그 실행은 "실행 중"이나 "색인" 중 정확히 한 곳에서 보인다(빠지지도 두 번 기록되지도 않는다) | `ScheduledRunRecorderTest` |
| BSA-REQ-017 | 색인 파일은 세그먼트로 돌린다(세그먼트당 125,000줄, 최근 8개 유지). 지워진 범위는 새 세그먼트 첫 줄 `#dropped-before`로 남긴다 | `ScheduledRunRecorderTest` |
| BSA-REQ-018 | 색인 파일에 쓰지 못한 구간은 버리지 않고 다음 flush에서 다시 쓴다(같은 줄이 두 번 써질 수 있고, 읽는 쪽은 합집합을 쓴다). 쌓인 구간은 메모리 색인과 같은 수까지만 든다 | `ScheduledRunRecorderTest` |
| BSA-REQ-020 | 테스트 종료 경로(제어 평면 stop, `CoverageControl.deactivate`, 종료 훅의 부분 덤프)에서, 스케줄 귀속 대상 테스트는 `[store 시작, 지금]`과 겹치는 스케줄 구간의 모양을 store에 OR 병합한 뒤 flush한다. 실행 중인 스케줄 실행은 현재 스냅샷을 병합한다 | `ScheduledAttributionTest`, 포크 E2E |
| BSA-REQ-021 | 귀속 대상: 기본(`scheduleAttribution=optin`)은 스스로 표시한 테스트만이다(`start?scheduled=true`, `CoverageControl.claimScheduled(testId)`, 테스트킷 `@CoversScheduled`). `scheduleAttribution=all`이면 명시적으로 stop된 모든 테스트가 대상이다. 종료 훅의 부분 덤프에서는 `optin`이면 표시한 테스트만, `all`이면 표시한 테스트와 제어 평면으로 시작한 테스트만 대상이다(어느 쪽이든 traceId store 제외) | `ScheduledAttributionTest`, `ControlEndpointTest` |
| BSA-REQ-022 | 스케줄 커버리지를 받은 테스트의 사이드카에 `scheduledRuns`(병합한 구간 수 + probe가 있는 실행 중 실행 수), `scheduledShapes`(병합한 구간의 서로 다른 모양 수), 색인이 잘린 경우 `scheduledRunsTruncated=true`를 기록한다. 0이면 필드를 쓰지 않는다 | `ScheduledAttributionTest` |
| BSA-REQ-030 | `TraceMergeMain`에 `--test-windows <파일 또는 디렉터리>`와 `--schedule-slack-ms <ms>`(기본 0)를 추가한다. 서비스 디렉터리의 `_scheduled/` 색인을 읽어, 각 테스트 구간과 겹치는 모양 exec를 그 서비스의 `<testId>.exec`에 병합한다. 옵션이 없으면 지금과 같다 | `TraceMergeMainTest`, `ScheduledWindowMergerTest` |
| BSA-REQ-031 | 리포트 시점 병합은 `testId`와 색인의 exec 이름을 `TestKeys.isSafeExternalKey`로 검사한다. 위반한 줄은 건너뛰고 개수를 경고한다 | `ScheduledWindowMergerTest` |
| BSA-REQ-032 | 테스트킷은 `-Dpjacoco.test-windows=<디렉터리>`가 있으면 스케줄 귀속 대상 테스트의 `시작<TAB>끝<TAB>testId`를 JVM별 파일 `windows-<jvm>.tsv`에 덧붙인다. 제어 URL이 없어도 동작한다 | `PjacocoWindowsTest` |
| BSA-REQ-040 | 새 기능을 모두 끈 기본 설정에서 기존 테스트 전부가 그대로 통과한다. `HotPathGuardTest` 해시는 바뀌지 않는다 | 전체 회귀 |
| BSA-REQ-041 | 새 advice와 recorder는 어떤 경우에도 애플리케이션 스레드로 예외를 던지지 않는다. 위빙 실패는 경고 후 계속한다 | `ScheduleWeaveFailuresTest`, `ScheduleAdviceNamesTest`, `MessagingBatchAdviceTest`, `ScheduledRunRecorderTest` |
| BSA-REQ-042 | 구버전 에이전트에 `claimScheduled`가 없어도 테스트킷의 인-프로세스 활성화(`isReady`/`activate`/`deactivate`)는 그대로 동작한다 | `InProcessBridgeTest` |

## 4. 설계

### 4.1 공통 기반: `TestStore`의 병합과 진행 중 출처

`TestStore`에 비-핫패스 메서드를 추가한다. `record()`는 바꾸지 않는다.

```java
public void mergeFrom(Map<Long, ClassProbes> snapshot)   // classId별 OR
public void attachLiveSource(TestStore source)           // 공유 귀속 진행 중인 임시 store 등록
public boolean detachLiveSource(TestStore source)        // 아직 붙어 있었으면 true
public void absorbLiveSources()                          // 테스트 종료 시: 붙어 있는 것을 모두 병합하고 닫음
```

- `mergeFrom`: 같은 classId는 길이가 같은 probe 배열끼리 OR한다. 길이가 다르면(클래스 재정의) 건너뛴다.
  없으면 복사해 넣는다. `firstProbeAtMillis`가 0이면 채우고 `writes`를 올린다.
- 진행 중 출처는 store 안의 작은 락으로 보호한다. `absorbLiveSources`는 붙어 있는 임시 store의 현재
  스냅샷을 병합하고 `sharedBatches`를 올린 뒤 목록을 비우고 닫힘으로 표시한다. 닫힌 뒤의
  `detachLiveSource`는 false를 돌려주므로 같은 배치가 두 번 집계되지 않는다(BSA-REQ-005).
- 레지스트리는 테스트 종료 경로(`closeForStop`, `stopUnlessEmpty`, `dumpRemainingAsPartial`)에서 빈 store
  판정 **전에** 한 곳(`closing(store, explicitStop)`)을 거친다. 여기서 `absorbLiveSources`와 4.4.1의
  스케줄 병합을 호출한다. idle flush와 축출은 스케줄 병합을 하지 않는다. 다만 store가
  레지스트리에서 빠지는 축출(reaper의 마지막 flush, cap 축출)에서는 진행 중인 공유 배치의 그때까지 기록을
  stop 때와 같이 받아 둔다(12장).

### 4.2 배치 리스너 (G1)

**위빙.** `MessagingInboundActivator`에 배치용 매처를 추가한다.

| 타입 | 메서드 | 첫 인자 |
|---|---|---|
| `org.springframework.kafka.listener.BatchMessageListener`와 그 하위 인터페이스 | `onMessage` | `java.util.List` 또는 `org.apache.kafka.clients.consumer.ConsumerRecords` |
| `org.springframework.amqp.core.BatchMessageListener` | `onMessageBatch` | `java.util.List` |
| `org.springframework.amqp.rabbit.listener.api.ChannelAwareBatchMessageListener` | `onMessageBatch` | `java.util.List` |

`@KafkaListener` 배치는 `BatchMessagingMessageListenerAdapter`를 거치므로 어댑터가 잡힌다. 브리지·합성
메서드와 JDK·JaCoCo·ASM·에이전트 타입은 기존 규칙대로 제외한다. 첫 인자가 `List`인 `onMessage`는
Kafka `BatchMessageListener` 하위 타입에서만 잡는다(리스너 컨테이너가 배치로 넘길지 정할 때 보는 바로 그
타입이다. 처음에는 상위의 `GenericMessageListener`로 봤는데, 그러면 `onMessage(List)` 오버로드를 가진 레코드
리스너까지 배치로 잡혀 12장에서 좁혔다). 레코드 매처(첫 인자 `ConsumerRecord`/`Message`)와
배치 매처는 첫 인자 타입으로 배타적이다.

**결정 로직.** `MessagingAdvice.activateBatch(Object batch)`:

1. 이 스레드에서 공유 귀속이 이미 진행 중이면 `null`(아무것도 바꾸지 않음, BSA-REQ-006).
2. `batch`를 `Iterable`로 돌며 각 원소에서 기존 `readHeader`로 키를 읽어, 순서를 지킨 중복 없는 키
   집합을 만든다. `Iterable`이 아니거나 키가 0개면 `null`.
3. 안전하지 않은 키가 하나라도 있으면 키마다 `unsafeTestKeys`를 올리고 `setBlocked()`.
4. 각 키를 `registry.active(key, "header")`로 store에 대응시킨다(strict에서 미등록이면 null).
5. 대응된 store가 0개면 `setBlocked()`.
6. 서로 다른 키가 1개면 `setPinned(store)`.
7. 서로 다른 키가 2개 이상이면 레지스트리 밖 임시 `TestStore`를 만들어 `setPinned`하고, 대응된 각
   store에 `attachLiveSource(임시)`한다. `mixedBatches`를 올리고 스레드에 진행 중 표시를 한다.

종료(`deactivateBatch`)는 예외 여부와 무관하게: 임시 store가 있으면 스냅샷을 떠서 각 대상에
`detachLiveSource`가 true일 때만 `mergeFrom` + `sharedBatches` 증가, 진행 중 표시 해제, 이전 컨텍스트 복원.

**3번(안전하지 않은 키 → 전체 차단)의 이유.** 기존 계약은 "거부된 외부 키의 커버리지는 다른 exec로 새지
않는다"이다. 경로 문자나 제어문자가 든 키는 정상 테스트 러너가 만들지 않는 입력이므로, 그 배치를 등록된
테스트에 붙이지 않는다.

**7번(공유 귀속)의 이유와 범위.** 병렬 실행에서는 한 poll에 여러 테스트의 레코드가 섞이는 것이 보통이다.
섞인 배치를 버리면 배치가 우연히 한 테스트 것일 때만 귀속돼 exec가 실행마다 달라진다. 공유 귀속은 각
테스트가 자기 레코드 처리분을 항상 받는다. 대가는 정밀도다: 같은 배치의 다른 레코드(다른 테스트, 이미
끝나 미등록이 된 테스트) 처리분이 함께 붙는다. 미등록 키가 섞였다고 배치 전체를 막으면, 먼저 끝난
테스트의 남은 메시지 때문에 다른 테스트의 귀속이 실행마다 달라지므로 막지 않는다. `sharedBatches`로
드러낸다. → **결정 D1**

### 4.3 스케줄 캡처 (G2)

새 패키지 `io.pjacoco.agent.schedule`.

**위빙 (`ScheduleInboundActivator`, `scheduleCapture=true`일 때만).**

| 대상 타입 | 메서드 | 잡 이름 |
|---|---|---|
| `org.springframework.scheduling.support.ScheduledMethodRunnable` | `run()` (무인자) | `getMethod()`의 `<선언 클래스>#<메서드>`. 못 읽으면 `getTarget()`의 클래스 이름, 그것도 없으면 runnable 자신의 클래스 이름 |
| `org.quartz.Job`의 하위 타입 중 `execute`를 선언한 클래스(인터페이스·합성 제외, **추상 포함**) | `execute(JobExecutionContext)` (추상·브리지 제외) | `quartz-<JobDetail 키>`, 못 읽으면 실행 객체의 클래스 이름 |

- 타입 매처는 기존 메시징 매처와 같은 틀이다: 인터페이스·합성·JDK·에이전트·JaCoCo·ASM 제외 +
  `declaresMethod(named("execute"))` + `HasSuperTypeNamed("org.quartz.Job")`(상위 타입의 이름을 먼저 보고,
  해석할 수 없는 상위 타입은 건너뛴다. 10장의 결함 수정으로 `failSafe(hasSuperType(..))`에서 바꿨다). 추상 클래스를
  빼지 않는다. `QuartzJobBean`은 추상 클래스이고 `execute`를 `final`로 선언하므로, 빼면 그 하위 잡이
  하나도 잡히지 않는다.
- advice는 `ScheduleAdvice.Spring`과 `ScheduleAdvice.Quartz` 두 내부 클래스로 나눈다(ByteBuddy는 advice
  클래스당 진입·종료 한 쌍이다).
- 잡 이름은 리플렉션으로 읽는다(에이전트는 Spring·Quartz에 의존하지 않는다).

**잡 이름 → 파일 stem (`ScheduleNames`).**

1. CGLIB 접미사(`$$SpringCGLIB$$…`, `$$EnhancerBySpringCGLIB$$…` 등)를 뗀다.
2. `[A-Za-z0-9._$#-]` 밖의 문자와, 다른 `.` 바로 뒤의 `.`, 맨 앞의 `.`을 `_`로 바꾼다.
3. 앞 80자 + `-` + 1단계를 거친 이름(공백을 다듬고 프록시 접미사를 뗀 이름, UTF-8)의 SHA-1 앞 8자리. 프록시
   접미사는 실행마다 달라질 수 있어서, 떼기 전의 이름을 해시하면 같은 잡의 stem이 실행마다 달라진다.

손실 변환(치환·절단)으로 서로 다른 잡이 같은 stem이 되지 않게 원래 이름의 해시를 붙인다. exec 이름은
`<stem>-<shape 12자리>`이고 최대 102바이트다.

**실행 수명주기 (`ScheduledRunRecorder`).**

```
begin(jobName):
  닫혔거나 pinned면 → null
  prev = CoverageContext.get()
  prev가 있고 prev.keySource()가 "trace"가 아니면 → null     // 테스트·요청의 컨텍스트는 그대로 둔다
  prev가 있고 비어 있으면 → registry.discardIfEmpty(prev), prev = null   // BSA-REQ-012
  store = new TestStore(jobStem, now, null)                   // 레지스트리 밖
  락 안에서 inFlight에 등록, CoverageContext.setPinned(store)
  return Run(jobStem, store, startMillis, prev)

end(run):
  CoverageContext.restore(run.prev, false)
  snapshot = store.snapshot()                                 // 이 스레드만 쓰므로 여기서 확정
  shape = sha1(정렬된 classId + probe 비트)[0..12)             // 비어 있으면 생략
  락 안에서:
    inFlight.remove(run)이 false면 → return                    // close()가 이미 처리
    비어 있지 않으면: 모양 등록(4.3.2) + 구간 게시(4.3.1)
  락 밖에서: 저장 안 된 모양 exec 쓰기

close():                                                      // 종료 훅
  락 안에서: 닫힘 표시, inFlight의 각 실행을 현재 스냅샷·현재 시각으로 게시하고 비움
  락 밖에서: 저장 안 된 모양 exec 쓰기, 색인 flush
```

색인 flush는 쓰지 못한 줄을 대기 목록에 되돌려 다음 flush에서 다시 쓴다(BSA-REQ-018). 파일이 오류 없이 닫힌
줄만 쓴 것으로 친다. 대기 목록은 메모리 색인과 같은 수(65,536)까지만 들고, 넘으면 오래된 것부터 포기한다.

- **원자성 (BSA-REQ-016):** `begin`·`end`·`close`·`mergeInto`(4.4.1)는 recorder 락 하나를 쓴다. `end`는
  "inFlight 제거 + 구간 게시"를 한 임계 구역에서 한다. 스냅샷과 해시는 락 밖에서 먼저 만들므로, 그 사이의
  `mergeInto`는 이 실행을 inFlight에서 온전한 스냅샷으로 본다. 디스크 쓰기는 락 밖이다.
- **트레이서 scope를 넘겨받는 이유:** OTel javaagent의 스케줄링 계측은 `ScheduledMethodRunnable.run()`
  바깥에서 새 root span의 scope를 연다. 그러면 진입 시점에 이미 `TraceScopeBridge.enter`가 만든 traceId
  store가 컨텍스트에 있다. 이 store는 `keySource`가 `trace` 하나뿐이다(요청 스레드의 store는
  `ServletAdvice`가 `otel`·`brave`·`baggage`·`header`를, 테스트 스레드의 store는 `control`을 남긴다).
- **빈 trace store를 버리는 이유:** 넘겨받은 traceId store를 레지스트리에 두면 실행마다 빈 store가 40초
  (idle 30초 + 유예 10초)씩 남는다. 100ms 주기 잡이면 400개가 쌓여 `maxStores`(1,000)와 활성 테스트 수를
  잠식하고 빈 exec를 틱마다 만든다. 진입 시점에는 그 store를 다른 스레드가 쓰고 있을 수 없으므로(scope를
  연 직후이고 앱 코드가 아직 돌지 않았다) 비어 있으면 레지스트리에서 뺀다. 실행 중에 다른 스레드가 같은
  trace로 scope를 열면 레지스트리가 새 store를 만든다. 진입 시점에 이미 probe가 있으면(예: `includes=*`로
  Spring 래퍼까지 계측) 버리지 않고 두며, 그 store는 지금처럼 매핑 안 된 trace exec가 된다.
- **고정(pinned)하는 이유:** Spring 6.1+의 observation과 Sleuth는 `run()` 안에서 새 trace scope를 연다.
  고정하지 않으면 `TraceScopeBridge.enter`가 컨텍스트를 traceId store로 바꾼다. 고정하면 트레이서 유무와
  관계없이 `_scheduled/`로 모인다.

#### 4.3.1 구간 색인

구간 = `(startMillis, endMillis, execStem)`.

- **잇기:** 같은 잡의 직전 구간과 모양이 같고 두 구간이 `scheduleCoalesceGapMillis`(기본 1000) 이내로
  붙어 있으면(`새 시작 ≤ 직전 끝 + gap` 이고 `새 끝 ≥ 직전 시작 − gap`) 직전 구간을
  `시작 = min, 끝 = max`로 넓힌다. 같은 잡의 겹친 실행이 순서가 바뀌어 끝나도 범위를 잃지 않는다.
- **잇기의 오차:** 두 실행 사이의 빈 시간에 완전히 들어가는 테스트도 그 모양을 받는다. 오차는 gap 이하의
  시간이고, 붙는 것은 바로 앞뒤에 실행된 같은 모양이다.
- **메모리:** 삽입 순서를 지키는 집합에 최근 65,536구간을 둔다. 넓어진 구간은 꼬리로 옮긴다(계속 이어지는
  구간이 가장 오래된 칸에 머물다 밀려나지 않게). 밀려난 구간은 잡별 "직전 구간" 표에서도 지우고
  `truncatedBefore = max(truncatedBefore, 밀려난 구간의 끝)`으로 기억한다. 테스트 시작 시각이
  `truncatedBefore` 이하면 잘린 것으로 본다.
- **파일:** `runs-<jvm>-<seq>.tsv`, 한 줄에 `start<TAB>end<TAB>execStem`. `<jvm>`은 `DropAttributor`의
  JVM 토큰(`<pid>-<nonce>`)과 같은 방식이다. 덧붙이기만 한다. 넓어진 구간은 새 값의 줄이 다시 쓰인다.
  읽는 쪽은 "어느 줄이든 겹치면 그 모양을 포함"으로 해석하므로 중복 줄은 무해하다.
- **쓰는 시점:** 1초 주기 데몬 스레드(`pjacoco-sched-flush`)와 `close()`. 제어 평면 stop에서는 쓰지 않는다
  (에이전트 안 귀속은 메모리 색인을 쓰고, 리포트 시점 귀속은 drain 대기 뒤에 읽는다).
- **세그먼트 (BSA-REQ-017):** 세그먼트가 125,000줄에 이르면 `<seq>`를 올려 새 파일을 연다. 9번째 세그먼트를
  열 때 가장 오래된 것을 지우고, 지운 줄들의 최대 끝 시각을 새 세그먼트 첫 줄
  `#dropped-before<TAB><millis>`로 남긴다. 디스크의 색인은 JVM당 최대 1,000,000줄이다.

#### 4.3.2 모양

- 모양 = 스냅샷의 `(classId 오름차순, probe 비트)`에 대한 SHA-1 앞 12자리. 키는 `<jobStem>-<shape>`.
- recorder 락 아래의 맵에 `키 → (불변 스냅샷, 저장 여부)`로 둔다. 처음 보는 키만 등록한다.
- **상한과 overflow (BSA-REQ-015):** 등록된 모양이 1,024개면 새 모양은 등록하지 않고 JVM당 하나인 overflow
  누적기에 OR한다(copy-on-write: 새 맵을 만들어 참조를 바꾼다). 그 실행의 구간은 `overflow-<jvm>`를
  가리킨다. overflow 파일은 변경이 있을 때 주기 flush에서 다시 쓴다. 파일 이름에 JVM 토큰이 들어가므로
  출력 디렉터리를 같이 쓰는 다른 JVM과 겹치지 않는다. 잡 수와 무관하게 overflow는 JVM당 파일 하나다.
- **저장 실패 복구 (BSA-REQ-013):** "관측한 모양"과 "저장에 성공한 모양"을 구분한다. 새 모양은 그
  실행의 `end` 뒤에 한 번 쓰고, 그때 저장하지 못한 모양은 주기 flush와 `close()`에서 다시 쓴다. 끝내 실패하면 종료 때 경고한다.
- **모양 exec의 내용:** 세션 id는 exec 이름, 시각은 그 모양을 처음 본 실행의 시작·끝이다. 같은 내용의
  파일을 여러 JVM이 써도 원자적 이동이라 결과가 같다. 사이드카 JSON은 쓰지 않는다.

### 4.4 스케줄 귀속 (G3)

**겹침 규칙.** 구간 `[s, e]`와 테스트 구간 `[ts, te]`가 `s ≤ te && e ≥ ts`면 겹친다.

#### 4.4.1 에이전트 안에서 (제어 평면 · 인-프로세스)

에이전트가 테스트의 시작·끝과 스케줄 구간을 같은 시계로 안다.

- **대상 표시:** `TestStore.claimsScheduled` 플래그.
  - `POST /__coverage__/test/start?testId=..&scheduled=true`
  - `CoverageControl.claimScheduled(String testId)` — 추가 메서드다. `activate` 뒤에 부른다. 기존
    `activate`/`deactivate` 서명은 그대로다.
- **연결:** 레지스트리는 널 가능한 `ScheduleAttribution` 인터페이스 하나만 안다.
  ```java
  void onTestClosing(TestStore store, long nowMillis, boolean explicitStop)
  ```
  4.1의 `closing(store, explicitStop)`이 호출한다. `closeForStop`과 `stopUnlessEmpty`는
  `explicitStop=true`, `dumpRemainingAsPartial`은 `false`다.
- **대상 판정 (BSA-REQ-021):** `store.claimsScheduled()`이면 대상이다. `scheduleAttribution=all`이면
  `explicitStop`이거나 `keySource`에 `control`이 있는 store도 대상이다. 종료 훅에서 남은 traceId store는
  표시하지 않은 한 대상이 아니다.
- **병합:** recorder 락 안에서 `[store.startedAtMillis(), now]`와 겹치는 구간의 모양과, 실행 중인 실행의
  현재 스냅샷을 고르고, 락을 놓은 뒤 `store.mergeFrom`한다(스냅샷은 바뀌지 않는 값이다. 클래스가 많은 병합이
  스케줄 스레드의 `begin`/`end`를 막지 않게 한다). 결과(구간 수, 모양 수, 잘림)를 store에 남겨 사이드카에 쓴다.
- trace 모드의 idle flush와 cap 축출에서는 병합하지 않는다. 그 store는 traceId이고 테스트 구간을
  에이전트가 모른다. 이 경우는 4.4.2로 처리한다.

#### 4.4.2 리포트 시점 (trace 모드 · 분산)

`TraceMergeMain`에 옵션을 추가한다.

```
--test-windows <파일 또는 디렉터리>   # 줄마다: startMillis<TAB>endMillis<TAB>testId. 디렉터리면 그 안의 *.tsv 전부
--schedule-slack-ms <ms>             # 테스트 구간을 앞뒤로 넓힌다. 기본 0
```

- 기존 병합이 끝난 뒤, `TraceMergeMain`이 서비스 디렉터리마다 `ScheduledWindowMerger`를 부른다
  (`DistributedCollector`·`DistributedCoverageMerger`·`TraceCoverageMerger`는 고치지 않는다).
- `_scheduled/runs-*.tsv`를 모두 읽어 시작 시각으로 정렬하고, 각 테스트 구간에 대해 "구간의 끝 이전에 시작한
  줄"을 이진 탐색으로 찾은 뒤 거기서 앞으로 가며 겹치는 줄을 모은다(그 앞의 어느 줄도 충분히 늦게 끝나지
  않으면 멈춘다). 색인은 JVM당 최대 1,000,000줄이라 구간마다 전체를 훑지 않는다.
- 겹치는 줄의 exec를 리포트의 `<service>/<testId>.exec`에 OR 병합한다. 모양 exec는 따로 읽어서 끝까지 읽히고
  기존 내용과 맞을 때만 합친다. 중간에 깨진 exec의 앞부분이 테스트 exec에 남지 않는다. 파일이 없으면 만든다. 리포트 디렉터리가 없으면 만든다
  (`_scheduled/`만 있는 서비스는 기존 병합이 디렉터리를 만들지 않는다).
- **경로 안전 (BSA-REQ-031):** `testId`(`TestIdNormalizer.normalize` 뒤)와 색인의 exec 이름은
  `TestKeys.isSafeExternalKey`를 통과해야 한다. 위반한 줄은 건너뛰고 개수를 경고한다.
- **오류 처리:** `--test-windows` 경로가 없으면 종료 코드 1. `--schedule-slack-ms`가 숫자가 아니거나
  음수면 2. 색인이 가리키는 exec가 없거나 손상됐으면 경고 후 계속한다. 형식이 틀린 줄은 건너뛰고 개수를
  경고한다.
- **색인 잘림:** `#dropped-before` 시각 이하에서 시작하는 테스트 구간이 있으면 그 수를 경고한다.
- **시계:** 구간 시각은 러너 시계, 색인 시각은 SUT 시계다. 호스트가 다르면 `--schedule-slack-ms`로 보정한다.

#### 4.4.3 테스트킷

- `testkit-core`
  - `Pjacoco.start(testId, shardId, boolean scheduled)`: 기존 2인자는 `false`로 위임한다. `scheduled`면
    요청에 `&scheduled=true`를 붙이고 `ConcurrentHashMap<String, Long>`에 시작 시각을 넣는다(testId는
    invocation마다 고유하다).
  - `Pjacoco.stop`: 맵에서 항상 꺼낸다. 꺼낸 값이 있고 `-Dpjacoco.test-windows=<디렉터리>`가 있으면
    `windows-<pid>-<nonce>.tsv`에 한 줄을 덧붙인다(디렉터리 생성, 정적 락, 줄 하나를 한 번의 write로).
    JVM마다 파일이 달라 포크된 테스트 JVM끼리 겹치지 않는다. 탭·개행이 든 testId는 쓰지 않는다. 실패는
    삼킨다.
  - 창 기록은 `Pjacoco.enabled()`(제어 URL 유무)와 무관하다. 제어 평면 없이 trace 모드로 도는 테스트도
    창을 남긴다.
  - `InProcessBridge.claimScheduled(testId)`: 메서드 조회를 **별도의 try/catch**로 한다. 구버전
    에이전트에서 조회가 실패해도 `isReady`/`activate`/`deactivate` 핸들은 살아 있다(BSA-REQ-042).
- `testkit-junit5`
  - `@CoversScheduled`(클래스·메서드, `@Inherited`). 메서드 → 클래스 → 그 클래스를 감싼 바깥 클래스 순으로
    찾는다. 그래서 표시한 클래스의 `@Nested` 테스트와 하위 클래스의 테스트도 대상이다.
  - `PjacocoExtension`: 표시가 있으면 `start(…, true)`.
  - `PjacocoInProcessExtension`: `activate` 뒤에 `claimScheduled`. 인-프로세스 경로는 에이전트 안 귀속을
    쓰므로 창 파일을 쓰지 않는다.
- JUnit 4는 코어 API를 직접 부르거나 `scheduleAttribution=all`을 쓴다.

### 4.5 옵션 · 메트릭 · 출력

**에이전트 옵션 (`KNOWN_KEYS` 26 → 29).**

| 옵션 | 기본값 | 의미 |
|---|---|---|
| `scheduleCapture` | `false` | 스케줄 진입점 위빙과 `_scheduled/` 기록 |
| `scheduleAttribution` | `optin` | `optin`: 표시한 테스트만 병합. `all`: 명시적으로 stop된 모든 테스트에 병합 |
| `scheduleCoalesceGapMillis` | `1000` | 같은 잡·같은 모양의 구간을 잇는 최대 간격 |

- 잘못된 값(`scheduleAttribution`이 `optin`·`all`이 아님, gap이 숫자가 아니거나 음수)은 `parse()`에서 바로
  경고를 남기고 기본값을 쓴다(시작 로그에 보인다).
- 배치 리스너는 새 옵션 없이 `testKeyHeader`를 따른다.
- Gradle·Maven 플러그인에는 넣지 않는다. 두 플러그인은 지금도 기본 옵션(`destfile`, `port`, `includes`,
  `excludes`, `aggregate`, `junit4Auto`)만 다루고 `testKeyHeader`·`traceKeyAutoCreate`·`unattributedExec`는
  `-javaagent` 인자로 직접 준다. (2026-12-23에 바뀌었다. 옵션마다 설정을 두는 대신 이름과 값을 넘기는
  `agentOptions`를 두 플러그인에 넣었다. 13장.)

**메트릭 (`Metrics.summary` 끝에 덧붙임, 기존 키 이름·순서 유지).**
`mixedBatches`, `scheduledExecutions`, `scheduledShapes`, `scheduledShapeOverflow`, `scheduledRunsMerged`.

**출력 구조.**

```
<destfile>/
  <testId>.exec / <testId>.json        # 사이드카에 sharedBatches·scheduledRuns·scheduledShapes·
                                       # scheduledRunsTruncated (있을 때만)
  _scheduled/
    <job>-<shape>.exec                 # 모양당 하나
    overflow-<jvm>.exec                # 모양 상한을 넘었을 때만
    runs-<jvm>-<seq>.tsv               # 구간 색인 세그먼트
  _diagnostics/ ...                    # 기존
```

### 4.6 스레드 안전 · 실패 격리 · 종료 순서

- recorder 락은 실행의 시작·끝과 테스트 종료 때만 잡는다. probe 경로에서는 잡지 않는다.
- advice 진입·종료는 `suppress = Throwable.class`이고, recorder의 공개 메서드는 모든 `Throwable`을
  삼키고 `swallowedExceptions`를 올린다.
- 파일 쓰기 실패는 경고 후 메모리 색인만으로 계속한다(에이전트 안 귀속은 그대로 동작).
- **종료 훅 순서:** reaper 정지 → `pjacoco-sched-flush` 정지(`shutdown` 후 2초 대기, 진행 중인 쓰기를 끊지
  않는다) → `dumpRemainingAsPartial`(실행 중 실행의 스냅샷을 병합하려면 recorder가 살아 있어야 한다) →
  `recorder.close()` → 진단 exec → aggregate → 제어 엔드포인트 정지 → trace-map → summary.
- `close()` 뒤의 `begin`은 null을 돌려주고, 늦게 도착한 stop의 병합은 메모리 색인으로 그대로 동작한다.

## 5. 결정이 필요한 항목

| # | 질문 | 이 문서의 선택 | 대안 |
|---|---|---|---|
| D1 | 키가 섞인 배치 | 등록된 모든 테스트에 공유 귀속. 안전하지 않은 키가 있으면 전체 차단 | 아무에게도 주지 않고 `_ambiguous` (정밀하나 병렬에서 실행마다 결과가 달라짐) |
| D2 | 시간 구간이 겹치는 스케줄 테스트가 둘 | 둘 다에 병합 (과선택 있음, 누락 없음). 정밀도가 필요하면 `@ResourceLock`으로 스케줄 테스트끼리 직렬화 | 겹치면 병합하지 않음 |
| D3 | 스케줄 exec의 단위 | 모양당 파일 하나 + 구간 색인 | 실행당 파일 하나 (단순하나 파일 수 = 실행 시간/주기) |
| D4 | 귀속 대상 기본값 | 표시한 테스트만 (`optin`) | 모든 테스트 (`all`): 누락은 없으나 짧은 주기 잡의 빈 틱이 모든 테스트에 붙음 |
| D5 | AMQP 배치 리스너 포함 여부 | 포함 (같은 advice, 매처 2줄) | Kafka만 하고 후속으로 미룸 |

## 6. 대안 검토

- **활성 테스트가 1개일 때 컨텍스트 없는 probe를 그 테스트에 직접 기록** (`DropAttributor` n==1 분기
  변경): 기각. trace 모드에서는 traceId store가 idle 30초 + 유예 10초 동안 활성으로 남아 n==1이 거의
  성립하지 않는다(실측: 테스트가 하나인데 `_ambiguous`로 감). 다른 테스트를 전부 멈춰야 하고, 스케줄과
  무관한 배경 스레드의 코드까지 붙는다.
- **트레이서가 만든 `<traceId>.exec`를 그대로 스케줄 실행 exec로 사용:** 기각. 트레이서와 버전에 따라
  스케줄 실행에 trace가 있을 수도 없을 수도 있다. 파일 수가 실행 수에 비례한다. 스케줄 실행과 다른 고아
  trace를 구분할 수 없다.
- **핫패스에서 여러 store로 동시 기록(fan-out store):** 기각. `TestStore.record`에 분기가 추가된다.
  호출이 끝날 때 병합하는 방식으로 같은 결과를 얻는다.
- **trace store가 비어 있을 때만 넘겨받기:** 기각. 기본값 `includes=*`에서는 Spring의 실행 래퍼가 먼저
  probe를 남겨, OTel + Spring 조합에서 넘겨받기가 일어나지 않는다. 이 조건이 막으려던 경우(테스트의
  trace가 흐르는 소비자 스레드가 `Job.execute`를 직접 부름)는 7장의 한계로 둔다.

## 7. 한계

- **일괄 처리 잡:** 틱 한 번이 테스트 A와 B의 데이터를 함께 처리하면 그 실행은 나눌 수 없다. 구간이
  겹치는 스케줄 테스트 모두에 붙는다.
- **빈 틱:** 할 일이 없는 틱의 커버리지도 구간이 겹치면 붙는다. `optin` 기본값으로 범위를 스케줄 테스트로
  좁힌다.
- **오래 도는 실행:** 실행이 끝나야 모양이 확정된다. 에이전트 안 귀속은 실행 중 스냅샷을 병합하지만,
  리포트 시점 귀속은 끝나지 않은 실행을 종료 훅에서만 본다.
- **실행이 넘긴 작업:** 스케줄 실행이 executor·메시지·HTTP로 넘긴 작업은 스케줄 store로 가지 않는다.
- **테스트 구간 이후의 실행:** 테스트는 스케줄 실행이 일어날 때까지 스스로 기다려야 한다(Awaitility 등).
  stop 이후에 시작된 실행은 그 테스트에 붙지 않는다.
- **trace가 흐르는 스레드의 직접 호출:** 서블릿이 아닌 진입점(메시지 소비자, WebFlux, gRPC)에서 테스트의
  trace가 흐르는 스레드가 `ScheduledMethodRunnable.run()`이나 `Job.execute(ctx)`를 직접 부르면, 그
  store도 `keySource`가 `trace`뿐이라 스케줄 실행으로 넘겨받는다. 그 부분은 테스트의 trace exec가 아니라
  `_scheduled/`로 간다. 넘겨받을 때 그 trace store가 비어 있었으면 레지스트리에서 빠지므로, 실행이 끝난 뒤 같은
  scope에서 이어지는 코드는 컨텍스트 없이 돌아 드롭으로 집계된다.
- **공유 귀속 중 stop:** 섞인 배치를 처리하는 도중 stop된 테스트는 stop 시점까지의 probe만 받는다.
- **공유 귀속 중 store 교체·축출:** 배치를 처리하는 동안 대상 테스트가 재시도되어 store가 바뀌면, 진행 중인
  배치는 새 store로 넘어가 거기에 병합된다(첫 시도의 store는 지금처럼 버려진다). store가 축출되면(조용한 store를 걷어 가는
  reaper, store 수 상한) stop 때와 같이 축출 시점까지의 기록만 받는다.
- **모양이 차지하는 메모리:** 모양마다 지나간 클래스의 probe 배열을 JVM이 끝날 때까지 메모리에 둔다(최대
  1,024개 모양). 기본값 `includes=*`에서 잡 한 번이 수천 클래스를 지나고 실행마다 조금씩 달라지면 수백 MB가 될
  수 있다(추정). 그런 서비스는 `includes`를 애플리케이션 패키지로 좁힌다. 상한에 닿으면 경고를 한 번 남긴다.
- **구간 잇기는 가장 최근 구간과만:** 같은 잡의 실행 셋 이상이 겹쳐 돌다 순서가 바뀌어 끝나면 구간이 둘로
  남을 수 있다. 커버리지는 같고 `scheduledRuns` 수만 커진다.
- **종료와 같은 순간에 시작한 실행:** recorder가 닫히는 것과 동시에 시작한 스케줄 실행은 캡처되지 않을 수 있다.
- **중첩 배치 어댑터:** 필터링 어댑터가 일부 레코드를 걸러도 바깥 호출이 본 키 전체에 귀속한다.
- **색인 보존:** 메모리 색인은 최근 65,536구간, 디스크 색인은 JVM당 최근 1,000,000줄이다. 그보다 오래된
  범위에 걸친 테스트는 `scheduledRunsTruncated`(에이전트 안) 또는 병합기 경고(리포트 시점)로 드러난다.
- **기존 경로의 미검증 testId:** `TraceCoverageMerger`는 trace-map의 testId를 검사 없이 파일 이름으로
  쓴다(이 사이클 이전부터). 이번에는 새 병합기만 검사한다.
- **검증 범위:** 10장에 실제 앱으로 확인한 조합이 있다. 확인하지 않은 것: Spring Framework 6.2,
  Quartz와 Spring 6.1의 조합, 실제 브로커를 거친 배치 리스너.
- **Quartz 잡의 생성·주입:** Quartz는 `execute`를 부르기 전에 잡 객체를 만들고 속성을 주입한다. 잡 클래스의
  생성자와 setter는 스케줄 실행으로 잡히지 않고 컨텍스트 없이 돈다.
- **실제 샘플에서 본 대상 밖 진입점:** `ThreadPoolTaskScheduler`에 `Runnable`을 직접 등록하는 상주 데몬
  (TERASOLUNA 비동기 배치 데몬 방식), `java.util.Timer`의 `TimerTask`. 둘 다 2장의 비목표에 해당하며 지금은
  잡히지 않는다.
- **다른 위빙의 같은 위험:** 10장의 결함(다른 에이전트가 런타임 생성 인터페이스를 덧붙인 클래스의 변환
  실패)은 이번에 스케줄 위빙에서만 고쳤다. 메시징·서블릿 등 기존 위빙은 Byte Buddy 기본 설정 그대로다.
  리스너 클래스가 `Runnable`·`Callable`이기도 하면 OTel과 함께 쓸 때 같은 실패가 날 수 있다.

## 8. 테스트 전략

| 층 | 대상 | 방법 |
|---|---|---|
| 단위 (`agent/src/test`) | `TestStore` 병합·진행 중 출처, `MessagingAdvice.activateBatch`, `ScheduleNames`, `ScheduledRunRecorder`(모양·잇기·상한·세그먼트·경합), 에이전트 안 귀속, `ScheduledWindowMerger`, 옵션·메트릭 | 가짜 시계 주입, 임시 디렉터리, 래치로 순서를 고정한 경합 테스트 |
| 통합 (`integrationTest`) | 실제 Spring Kafka/AMQP 배치 리스너 타입과 `ScheduledMethodRunnable`·Quartz `Job`(추상 상위 클래스 포함) 위빙 | ByteBuddy self-attach, 기존 `MessagingWeaveIT` 방식 |
| 포크 E2E (`e2e` 태그) | 실제 shaded jar를 붙인 자식 JVM에서 순차·병렬 `@Scheduled`, Kafka 배치(단일 키·섞인 키) | 1장의 실험을 회귀 테스트로 옮김. 옵션을 끄면 실패하는지 확인 |
| 회귀 | 기본 설정에서 기존 스위트 전체 | `:agent:test :agent:integrationTest :agent:e2eTest :agent:e2eCondyTest :agent:e2eJakartaTest`, 테스트킷 4개 모듈, `:gradle-plugin:test`. main 소스는 `javac --release 8`로 Java 8 API만 쓰는지 따로 확인 |

## 9. 외부 리뷰 반영 (개정 2)

리뷰어: Gemini Neon, GPT Terra (기준 `43486bb`). 판정은 설계 needs_revision 2건, 계획 needs_revision 1건 +
approved_with_conditions 1건이었다.

| 항목 | 처리 | 반영 위치 / 기각 근거 |
|---|---|---|
| A1 Quartz 매처가 `QuartzJobBean`을 놓침 | 반영 | 4.3 위빙 표, BSA-REQ-010. 타입에서 추상을 빼지 않고 메서드에서 추상·브리지를 뺀다 |
| A2 `end()`의 inFlight 제거와 색인 추가 사이 공백 | 반영 | 4.3 수명주기, BSA-REQ-016 |
| A3 잇기의 순서·축출 결함 | 반영 | 4.3.1 (min/max, 꼬리로 이동, `truncatedBefore = max`, 비교는 이하) |
| A4 overflow 누적의 동시성·손실 | 반영 | 4.3.2. 잡별이 아니라 JVM당 overflow 하나로 줄여 버킷 수 문제도 없앴다 |
| A5 잡 이름 절단 충돌 | 반영 | 4.3 `ScheduleNames` |
| A6 리포트 시점 병합의 경로 안전·오류 동작 | 반영 | 4.4.2, BSA-REQ-031 |
| A7 테스트킷 창 기록의 상태·동시성 | 반영 | 4.4.3, BSA-REQ-032 (JVM별 파일, 제어 URL과 무관) |
| B1 넘겨받은 빈 trace store 누적 | 반영 | 4.3, BSA-REQ-012 (비어 있으면 진입 시 버림) |
| B2 섞인 배치 병합과 stop의 경합 | 반영 | 4.1 진행 중 출처, BSA-REQ-005 |
| B3 종료 훅 덤프에서의 스케줄 귀속 범위, 메서드 이름 불일치 | 반영 | 4.4.1, BSA-REQ-021 (`onTestClosing(store, now, explicitStop)`로 통일) |
| B4 넘겨받기를 store가 비어 있을 때로 한정 | **기각** | 기본 `includes=*`에서 Spring 래퍼가 먼저 probe를 남겨 OTel + Spring에서 넘겨받기가 동작하지 않게 된다. 남는 경우는 7장에 적었다 |
| B5 `InProcessBridge.resolve()`의 try 분리 | 반영 | 4.4.3, BSA-REQ-042 |
| B6 `ControlEndpoint` 배선, flush 데몬 종료 | 반영 | stop 시 색인 flush를 없애 배선 자체가 필요 없다(4.3.1). 데몬은 graceful 종료(4.6) |
| B7 advice 클래스 분리, 테스트 이름 불일치 | 반영 | 4.3, 3장의 테스트 이름 |
| B8 중첩 어댑터 이중 집계, 집계 경계 | 반영 | 4.2 1번, BSA-REQ-006, BSA-REQ-022 |
| B9 종료 순서, 옵션 검증 시점, 출력 트리, 회귀 명령 | 반영 | 4.5, 4.6, 8장 |
| C1 등록된 키 + 안전하지 않은 키 | 반영 | 4.2 3번, BSA-REQ-004 (전체 차단) |
| C1 등록된 키 + 미등록 키 | **계약으로 명시** | 차단하지 않는다. 먼저 끝난 테스트의 남은 메시지가 다른 테스트의 귀속을 실행마다 바꾸기 때문이다(4.2, BSA-REQ-003) |
| C2 모양 exec 첫 쓰기 실패 복구 | 반영 | 4.3.2, BSA-REQ-013 |
| C3 Gradle·Maven 플러그인에 옵션 추가 | **기각** | 두 플러그인은 지금도 고급 옵션(`testKeyHeader` 등)을 다루지 않는다. 이번 옵션만 넣으면 일관되지 않는다(4.5). 2026-12-23에 옵션별 설정이 아닌 `agentOptions` 통로로 해결했다(13장) |
| C4 색인 줄 상한 도달 뒤 조용한 누락 | 반영 | 4.3.1 세그먼트, BSA-REQ-017, 4.4.2 경고 |
| testseam/pjacoco main으로 rebase | 반영 (2026-12-22) | 개정 2 시점에는 하지 않았고, 구현이 끝난 뒤 v3.0.0 main 위로 옮겼다(11장) |

## 10. 실제 앱 검증 (2026-12-22)

리뷰와 단위·통합 테스트로는 "Spring 6.1+ · OTel javaagent와의 실제 상호작용"을 확인하지 못했다. 그래서
실제 Spring Boot 앱에 시계로 도는 잡을 로컬에서만 추가해(원본 저장소는 건드리지 않음) 에이전트를 붙여
돌렸다. 두 테스트를 동시에 시작해 하나만 `scheduled=true`로 표시하고, 잡이 일하게 한 뒤 stop했다.

| 앱 (저장소) | Spring Framework | 추적기 | 캡처 끔 | 캡처 켬 |
|---|---|---|---|---|
| tainted-spring-notification (Boot 3.3.5) | 6.1.14 | 없음 | 잡 코드가 `_ambiguous`로 감 | 표시한 테스트 exec에 들어감 |
| 같음 | 6.1.14 | OTel javaagent 2.11.0 (`run()` 밖에서 scope) | 잡 코드가 traceId exec 15개로 감 | 표시한 테스트 exec에 들어감, 남는 traceId exec 0개 |
| 같음 + `micrometer-tracing-bridge-brave` | 6.1.14 | Micrometer + Brave (`run()` 안에서 scope) | 잡 코드가 traceId exec 15개로 감 | 표시한 테스트 exec에 들어감, 남는 traceId exec 0개 |
| backend-samples/spring-petclinic (Boot 4.0.0) | 7.0.1 | 없음 | 잡 코드가 `_ambiguous`로 감 | 표시한 테스트 exec에 들어감 |
| 같음 | 7.0.1 | OTel javaagent 2.34.0 | 잡 코드가 traceId exec로 감 | 표시한 테스트 exec에 들어감 (traceId exec에 남은 잡 클래스 1건은 기동 중 생성자) |
| Spring Batch 6.1.1 공식 샘플 `BatchMetricsApplication` (Boot 없음, `@Scheduled` 3개가 배치 잡을 실행) | 7.1.1 | 없음 | 잡 코드가 `_ambiguous`로 감 | 표시한 테스트 exec에 `JobScheduler`와 두 배치 잡의 스텝이 들어감 |
| 같음 | 7.1.1 | OTel javaagent 2.34.0 | 잡 코드가 traceId exec 9개로 감 | 표시한 테스트 exec에 들어감 (traceId exec에 남은 1건은 기동 trace) |
| 같은 샘플의 `JobLauncherDetails`(`QuartzJobBean`)를 실제 Quartz 2.5.2 스케줄러로 실행 | 7.1.1 | 없음 | 잡 코드가 `_ambiguous`로 감 | 표시한 테스트 exec에 잡과 그 잡이 돌린 배치 스텝이 들어감 |
| 같음 | 7.1.1 | OTel javaagent 2.34.0 | 잡 코드가 traceId exec 3개로 감 | 표시한 테스트 exec에 들어감 (traceId exec에 남은 1건은 기동 trace) |

모든 조합에서 표시하지 않은 테스트에는 잡 코드가 들어가지 않았다. 조합마다 1회 실행했다.

Spring Batch 샘플에서 따로 확인된 것:

- `@Scheduled` 메서드 3개가 각자의 잡 이름(`…JobScheduler#launchJob1` 등)으로 따로 기록됐다.
- 스케줄 메서드가 `JobOperator.start`로 배치 잡을 동기 실행하면, 그 잡의 스텝 코드도 같은 스케줄 실행으로
  잡힌다.
- Quartz 워커가 겹쳐 돌아 먼저 시작한 실행이 나중에 끝나도 구간이 맞게 남았다.
- **Quartz 잡 객체의 생성과 속성 주입은 잡히지 않는다.** Quartz는 `execute` 전에 잡 인스턴스를 만들고
  JobDataMap으로 setter를 부른다. 이 4개 probe는 `execute` 밖이라 컨텍스트 없이 돌았다(7장).
- 샘플의 Quartz XML 설정은 없어진 클래스(`CronTriggerBean`, `JobDetailBean`)를 가리켜 그대로는 뜨지 않는다.
  그래서 같은 잡 클래스를 현재의 팩토리 빈으로 연결하는 설정을 로컬에서 추가했다. `BatchMetricsApplication`은
  코드를 바꾸지 않고 `-parameters` 컴파일 옵션만 켰다(없으면 에이전트 없이도 뜨지 않는다).

**이 검증에서 찾은 결함.** OTel javaagent를 붙이면 Spring `@Scheduled` 캡처가 전혀 동작하지 않았다
(`scheduledRuns=0`, 경고도 없음).

- 원인: OTel javaagent는 모든 `Runnable` 구현체에 런타임에 만든 인터페이스
  (`VirtualFieldAccessor$…`)를 덧붙인다. 이 인터페이스는 클래스 파일이 없다. Byte Buddy 기본 설정은
  변환 대상의 메서드 그래프 전체를 만들면서 상위 타입을 클래스 파일에서 찾으므로
  `ScheduledMethodRunnable` 변환이 `NoSuchTypeException`으로 실패했고, 기본 리스너가 없어 조용히 넘어갔다.
- 수정 (`ScheduleInboundActivator`):
  - `MethodGraph.Compiler.ForDeclaredMethods`로 선언된 메서드만 본다(advice를 붙이는 데 충분하다).
  - `TypeValidation.DISABLED`: 변환한 타입을 Byte Buddy가 다시 검증하면서 상위 타입을 해석하지 않게 한다.
  - Quartz 타입 매처를 `failSafe(hasSuperType(..))`에서 `HasSuperTypeNamed`로 바꿨다. 이름을 먼저 보고,
    해석할 수 없는 상위 타입은 건너뛴다(그런 인터페이스가 `Job`보다 앞에 있으면 전체가 불일치로 끝났다).
  - 변환 실패를 클래스당 한 번 경고한다(최대 20개).
- 회귀 테스트:
  - `ScheduleWeaveIT#jobWithAnInterfaceThatHasNoClassFileIsWoven` — 클래스 파일이 없는 인터페이스를 가진
    잡을 런타임에 만들어 재현한다. 항상 돈다.
  - `ScheduledRunOtelE2E` — 실제 OTel javaagent와 실제 Spring 스케줄러를 붙인 포크 E2E.
    `otelWeaveE2e` 태스크에 속한다. 이 태스크는 OTel javaagent를 의존성으로 받아 돌고(12장), CI의 `gradle`
    작업에 들어 있다. 수정을 되돌리면 두 테스트 모두 실패하는 것을 확인했다.

**저장소 조사 결과.** `tainted-spring-*`와 `backend-samples`의 본 코드에는 `@Scheduled`, Quartz, Kafka 배치
리스너가 없다(`order-service`의 `BatchEventConsumer`는 목록 페이로드를 받는 레코드 리스너다). 그래서
잡을 로컬에서 추가했다. Postgres·Kafka가 필요한 서비스는 Docker가 없는 환경이라 띄우지 못했다.

## 11. v3.0.0 main으로 rebase, 스펙 준수 리뷰 (2026-12-22)

**rebase.** 구현 13커밋을 fork의 `5e1c381`에서 `testseam/pjacoco` main `daf0ffe`(v3.0.0) 위로 옮겼다. 충돌은
없었다. 머리말이 요구한 전제를 다시 확인했다.

- 옵션 개수: main의 `KNOWN_KEYS`는 26개이고 이 사이클이 3개를 더해 29개다. 전제 그대로다.
- 좌표: v3.0.0은 Maven 좌표만 `dev.testseam.pjacoco`로 옮겼고 Java 패키지는 `io.pjacoco`다. 새 코드와 문서에
  옛 groupId나 버전 문자열은 없다.
- 회귀 명령(8장)의 Gradle 태스크는 main에 모두 있다. main에 새로 생긴 `:legacy-relocation:check`도 함께 돌렸다.

**스펙 준수 리뷰.** 구현을 3장·4장과 계획에 대조했다. 판정은 조건부 적합이고 치명 결함은 없었다.

| 항목 | 처리 | 반영 위치 / 기각 근거 |
|---|---|---|
| F1 rebase 뒤 낡은 문서 전제 | 반영 | 머리말, 9장 마지막 행, 계획 머리말 |
| F2 인-프로세스 JUnit 5 경로의 claim 호출이 검증되지 않음 | 반영 | `PjacocoInProcessScheduledClaimTest`(호출 순서와 표시하지 않은 테스트) |
| F3 "위빙 실패는 경고 후 계속"을 단언하는 테스트가 없음 | 반영 | `ScheduleWeaveFailuresTest`. 쓰면서 결함 하나를 찾았다: 보고 코드가 예외를 던질 수 있었다(클래스 이름이 null). 보고 전체를 try/catch로 감쌌다 |
| F4 BSA-REQ-016 경합 테스트가 임계 구역 분리를 잡지 못함 | **기각** | 두 동작을 한 임계 구역에 두는 것은 코드 구조로 보장한다. 반복 경쟁 테스트는 실패를 확률로만 잡아 불안정한 테스트가 된다 |
| F5 운영 상수가 테스트로 고정되지 않음 | 반영 | `ScheduledRunRecorderTest#documentedLimits` |
| F6 Spring 잡 이름의 마지막 fallback | 문서를 코드에 맞춤 | 4.3 위빙 표 |
| F7 stem 해시의 입력 | 문서를 코드에 맞춤 | 4.3 `ScheduleNames` 3단계 |
| F8 `begin()`의 검사 순서 | 반영 | `closed`를 가장 먼저 본다. `ScheduledRunRecorderTest#afterCloseNothingIsTouched` |
| F9 설계 문서 안의 불일치 4건 | 반영 | 4.3(Quartz 매처), 4.3.2(재시도 시점), 10장(수정 목록), 계획의 위험 표 |
| F10 AMQP 배치 타입을 타입 목록에 추가하지 않음 | 문서를 코드에 맞춤 | 두 타입은 `MessageListener`를 상속하므로 기존 타입 목록으로 잡힌다(`MessagingWeaveIT`가 이 경로를 탄다). 계획 과제 4 |
| F11 REQ 표시 이름 누락 | 반영 | `InProcessBridgeTest`, `TraceMergeMainTest`, `ControlEndpointTest`, `CoverageControlTest`, `PjacocoExtensionTest` |
| F12 표시를 바깥 클래스까지 찾는 동작이 문서에 없음, 창 파일 이름을 클래스 로드 때 계산 | 반영 | 4.4.3, README. 파일 이름은 첫 창 기록 때 계산한다 |
| F13 README에 overflow 파일·모양 상한·JUnit 4 안내가 없음 | 반영 | README(ko/en) |
| F14 요구사항이 설계 3장의 표로만 있음, BSA-REQ-021 문구 | 반영 | 요구사항명세를 따로 만들었다([`../requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md`](../requirements/2026-12-22-batch-and-scheduled-attribution-requirements.md)). 3장의 문구도 고쳤다 |

## 12. 코드 품질 리뷰와 요구사항명세 리뷰 (2026-12-22)

rebase와 스펙 준수 리뷰 반영(11장) 뒤에 코드 변경분과 요구사항명세를 다시 리뷰했다. 고친 결함은 모두
실패하는 테스트를 먼저 쓰고 고쳤다.

| 대상 | 리뷰어 | 판정 |
|---|---|---|
| 코드 전체 변경분 | Claude Fable | 조건부 승인 |
| 코드 전체 변경분 | GPT Sol | 수정 필요 |
| 코드 전체 변경분 | Gemini 자리 | Neon과 Carbon이 각각 10분 시간 초과로 실패했다. 폴백 모델(GLM-5)의 출력은 중간에 잘렸고, 읽을 수 있는 지적 2건은 코드와 달라 기각했다(아래 표) |
| 요구사항명세 | Claude Fable | 조건부 승인 |
| 요구사항명세 | GPT Sol | 조건부 승인 |
| 요구사항명세 | Gemini Carbon(Neon 시간 초과 뒤 폴백) | 수정 필요. 고쳐 쓰기 전의 판을 읽어, 지적 대부분은 이미 반영된 뒤였다 |
| 리뷰 반영으로 고친 코드(이 표의 수정분) | GPT Terra | 1회차: 수정 필요(지적 2건: 1건 반영, 1건 기각). 2회차(1회차 반영분): 수정 필요(지적 1건, 반영). 3회차(2회차 반영분): 수정 필요(지적 1건, 반영). 4회차(3회차 반영분): 수정 필요(지적 1건, 기각) |

| 항목 | 지적한 리뷰어 | 처리 | 반영 위치 / 기각 근거 |
|---|---|---|---|
| 색인 줄을 쓰기 전에 대기 목록을 비워, 쓰기에 한 번 실패하면 그 구간이 리포트 시점 병합에서 영영 빠짐 | 코드 2, 명세 1 | 반영 | BSA-REQ-018, 4.3. `ScheduledRunRecorderTest#failedIndexWriteIsRetried` |
| 깨진 모양 exec의 앞부분이 테스트 exec에 남음 | 코드 1 | 반영 | 4.4.2, 요구사항 030-9. `ScheduledWindowMergerTest#aShapeThatFailsHalfwayLeavesNothingBehind` |
| Kafka 매처가 `GenericMessageListener`라서 `onMessage(List)` 오버로드를 가진 레코드 리스너도 배치로 잡음 | 코드 1 | 반영 | 4.2, 요구사항 001-4. `MessagingWeaveIT#listOverloadOnAKafkaRecordListenerIsNotWoven` |
| 리포트 병합이 구간마다 색인 전체를 훑음(구간 수 × 색인 줄 수) | 코드 1, 명세 1 | 반영 | 4.4.2(정렬 + 이진 탐색), 요구사항 030-11 |
| gap·slack에 아주 큰 값을 주면 덧셈이 넘쳐 반대로 동작 | 명세 1 | 반영 | 요구사항 014-7, 030-6 |
| 위빙 실패 경고의 상한(20)이 동시에 실패하면 넘을 수 있음 | 명세 1 | 반영 | 요구사항 041-2. `ScheduleWeaveFailuresTest#theCapHoldsUnderConcurrency` |
| 섞인 배치의 대상 store가 닫히지 않고 교체·축출되면 죽은 store에 병합됨 | 코드 1 | 반영 | 7장. `MessagingBatchAdviceTest#aStoreReplacedDuringASharedBatchIsNotMergedIntoTheDeadOne` |
| 테스트가 닫힐 때의 병합이 recorder 락을 잡은 채 OR을 함 | 코드 1 | 반영 | 4.4.1(고르기만 락 안에서) |
| 모양 스냅샷이 차지하는 메모리에 상한이 개수뿐임 | 코드 1 | **부분 반영** | 상한에 닿으면 경고를 한 번 남기고 7장에 적었다. probe 배열을 모양 사이에 공유하는 구조 변경은 하지 않았다(실측 없이 추정만 있는 문제에 자료구조를 바꾸는 것은 이번 범위를 넘는다) |
| 구간 잇기가 가장 최근 구간과만 비교해 구간이 둘로 남을 수 있음 | 명세 1 | **기각(문서화)** | 커버리지는 같고 구간 수만 달라진다. 잡마다 구간을 정렬해 두는 구조가 필요해 얻는 것에 비해 크다. 7장, 요구사항 BSA-REQ-014 설명 |
| `begin`과 `close`의 경합 순서가 정해져 있지 않음 | 명세 1 | **기각(문서화)** | `close`는 종료 훅에서 한 번만 불리고, 그 순간의 실행은 어차피 출력에 남지 않는다. 7장, 요구사항 BSA-REQ-011 |
| 에이전트 안 병합이 메모리 색인을 락 안에서 훑음 | 명세 1 | **기각** | 구간 하나의 비교는 정수 비교 두 번이고 최대 65,536번이다. OR은 락 밖으로 옮겼다 |
| 잡 이름·모양의 해시가 짧아 "절대 겹치지 않는다"고 할 수 없음 | 명세 1 | 문서를 고침 | 요구사항 BSA-REQ-013 설명(32비트, 48비트, 겹치면 넓게 귀속) |
| OTel E2E가 CI에서 돌지 않는데 매트릭스가 green | 명세 1 | 반영 | `:agent:otelWeaveE2e`가 OTel javaagent를 의존성으로 받게 하고(`prepareOtelAgent`, 기본 2.11.0) CI의 `gradle` 작업에 넣었다. 기존 `OtelWeaveE2E` 2건도 이제 CI에서 돈다. 요구사항 "검증 기록" |
| 요구사항명세의 수용기준 누락·부정확(종료 훅의 optin, idle flush, strict 전제, 빈 trace store, 종료 코드 등) | 명세 1 | 반영 | 수용기준에 번호를 붙이고 기준마다 테스트를 적었다. 테스트 9건 추가 |
| 리포트 시점 경로를 손으로 쓴 픽스처로만 검증 | 명세 1 | 반영 | `BatchAndScheduleForkedE2E#reportTimeMergeTakesRealAgentOutputAndARealTestkitWindow`(실제 에이전트 출력 + 실제 테스트킷 구간 파일) |
| 계획에 BSA-REQ-040 매핑과 나중에 추가된 테스트가 없음 | 명세 1 | 반영 | 계획 과제 8·10·11·13 |
| 변환에 실제로 실패하는 클래스로 "경고 후 계속"을 보는 통합 테스트 | 명세 1 | **기각** | 변환을 일부러 실패시키는 타입을 안정적으로 만들기 어렵다. 보고 코드의 단위 테스트와 회귀 테스트 2건으로 나눠 확인한다(요구사항 BSA-REQ-041) |
| 섞인 배치의 대상 store가 축출되고 그 테스트가 더는 등록돼 있지 않으면 여전히 죽은 store에 병합됨 | 수정분 리뷰(GPT Terra) | 반영 | reaper의 마지막 flush와 cap 축출이 진행 중인 배치의 그때까지 기록을 받아 쓴다. 요구사항 005-2, 005-3. `EvictionDuringSharedBatchTest` |
| 리포트 exec에 이미 있는 클래스에 모양을 더할 때 `ExecutionDataStore.put`이 기존 probe를 덮어씀 | 수정분 리뷰(GPT Terra) | **기각** | JaCoCo의 `put`은 같은 클래스 id가 있으면 OR 병합한다. 같은 클래스에 서로 다른 probe를 둔 테스트(`ScheduledWindowMergerTest#sameClassInTheReportAndTheShapeIsOred`)를 추가해 확인했고 통과한다 |
| 배치가 끝날 때 `detachLiveSource`가 false여도 병합해 두 번 셈 | Gemini 자리 폴백(GLM-5) | **기각** | 코드는 false이면 그 대상을 건너뛴다(`continue`) |
| `SHARED_IN_PROGRESS`를 finally에서 지워야 함 | Gemini 자리 폴백(GLM-5) | **기각** | 공유 분기의 첫 문장에서 지우고, 그 앞에는 예외를 던질 코드가 없다 |
| 배치 종료가 "출처 떼기"와 "합치기" 사이에 있을 때 store가 닫히면 배치 기록 없이 써짐(stop·축출 모두) | 수정분 리뷰 2회차(GPT Terra) | 반영 | 떼기·합치기·세기를 store의 닫힘과 한 단계로 묶었다(`TestStore.completeLiveSource`). 요구사항 005-4, 005-5. `SharedBatchEndVersusCloseTest`(합치기를 락 밖으로 뺀 변형에서 실패하는 것을 확인) |
| 재시도로 바뀐 store가 배치 종료 직전에 닫히면 배치 기록이 어디에도 남지 않음 | 수정분 리뷰 3회차(GPT Terra) | 반영 | 재시도로 store를 바꿀 때 진행 중인 배치를 새 store로 넘긴다(새 store가 보이기 전에). 배치 종료는 넘겨받은 store에서 마무리한다. 요구사항 005-6. `MessagingBatchAdviceTest#aRetriedTestThatStopsBeforeTheBatchEndsStillGetsTheBatch` |
| 재시도로 store를 바꾸는 바로 그 순간(넘기기와 새 store 공개 사이)에 배치가 끝나면, 배치가 끝날 때가 아니라 새 store가 닫힐 때 병합됨 | 수정분 리뷰 4회차(GPT Terra) | **기각** | 커버리지는 빠지지 않는다. 배치는 새 store에 붙은 채로 남고, 그 store가 닫힐 때(stop, 축출, 종료 덤프) 한 번 병합되고 한 번 세어진다. exec는 어차피 닫힐 때 써지므로 디스크의 결과는 같다. 이 순간까지 맞추려면 배치가 끝날 때마다 리스너 스레드가 레지스트리 락을 잡아야 한다 |

## 13. 독푸딩 뒤 추가: 플러그인의 옵션 전달과 경고 (2026-12-23)

### 13.1 드러난 문제

README만 읽은 사용자의 입장에서 기능을 써 본 결과(요구사항명세 "검증 기록"의 독푸딩 표), 기능은 문서대로
동작했지만 두 군데에서 사용자가 막혔다.

- **플러그인으로는 켤 수 없었다.** 4.5에서 "플러그인에는 넣지 않고 `-javaagent` 인자로 직접 준다"고 정했는데,
  플러그인 사용자에게는 그 인자를 손댈 방법이 없었다. Gradle은 `pjacoco.agentJvmArg`가 읽기 전용이라
  `attachTo`를 포기하고 직접 연결해야 했고(시도 3번), Maven은 `pjacoco.argLine`이 따옴표로 닫혀 있어 덧붙일 수도
  없었다. 빠른 시작이 플러그인을 권장 경로로 안내하므로, 권장 경로에서 새 기능을 쓸 수 없는 상태였다.
- **꺼진 채로 표시하면 아무 신호가 없었다.** `scheduleCapture` 없이 `@CoversScheduled`를 붙인 테스트는 통과하고,
  로그·사이드카·요약 어디에도 "받지 못했다"는 표시가 없었다. 위 문제와 겹치면 README 예시를 그대로 따른 사용자는
  이유를 알 수 없다.

### 13.2 플러그인의 `agentOptions` (BSA-REQ-050·051·052)

| 대안 | 판단 |
|---|---|
| A. 새 옵션 3개에 전용 설정 추가(`scheduleCapture.set(true)`) | 기각. 4.5의 이유가 그대로다. `testKeyHeader`·`traceKeyAutoCreate` 등 이미 빠져 있는 옵션이 20개 가까이 있고, 에이전트에 옵션이 생길 때마다 두 플러그인을 고쳐야 한다 |
| B. 이름과 값을 그대로 넘기는 통로 하나(`agentOptions`) | **채택.** 지금 빠진 옵션과 앞으로 생길 옵션을 한 번에 다룬다. 플러그인과 에이전트의 버전이 달라도 된다 |
| C. `agentJvmArg`를 사용자가 바꿀 수 있게 열기 | 기각. `attachTo`의 주입, 제어 주소, 태스크 출력 디렉터리가 같은 값에서 나오는데 문자열을 통째로 바꾸면 서로 어긋난다 |

규칙:

- **붙는 곳.** 플러그인이 만드는 에이전트 인자의 끝에 `,이름=값`으로 붙는다. Gradle에서는 `attachTo` 태스크에
  주입되는 인자와 `pjacoco.agentJvmArg`가 같은 문자열을 쓰므로 별도 서버에도 그대로 간다.
- **순서.** 이름 순. 같은 설정이 같은 인자를 만들어야 Gradle의 태스크 입력 비교가 흔들리지 않는다. 인자는 이미
  태스크 입력(`@Input`)이므로 옵션 값이 바뀌면 태스크가 다시 돈다.
- **받지 않는 이름.** 플러그인이 자기 설정에서 만드는 옵션(`destfile`, 그 별칭 `destdir`, `port`, `includes`,
  `excludes`, `aggregate`, `aggregateFile`, `junit4Auto`)은 거부하고 대신 쓸 설정을 알려 준다. `port`와
  `destfile`은 제어 주소와 태스크 출력 디렉터리에도 쓰이므로 여기서 덮어쓰면 서로 달라진다.
- **받지 않는 값.** 빈 값, 쉼표(에이전트가 인자를 쉼표로 나눈다), 공백·제어 문자·따옴표(Maven의 `argLine`에서
  인자가 쪼개지거나 깨진다), `\`로 끝나는 값(Maven은 인자를 큰따옴표로 감싸는데 끝의 `\`가 닫는 따옴표를 지운다.
  코드 품질 리뷰에서 surefire 3.2.5로 재현). 이름은 영문자로 시작하는 영숫자만 받는다. `$`·`;`·`|` 같은 셸 문자는
  막지 않는다. Gradle과 surefire는 셸을 거치지 않고, `pjacoco.agentJvmArg`를 셸 명령줄에 직접 쓸 때 따옴표로 감싸는
  것은 그 명령줄을 쓰는 쪽의 일이다(README에 적는다).
- **값이 정해지지 않은 옵션.** Gradle의 `agentOptions`에는 provider를 값으로 넣을 수 있다. 그 provider에 값이 없으면
  `MapProperty` 전체가 "값 없음"이 된다. 이때 빈 맵으로 대신하면 다른 옵션까지 조용히 빠지므로(코드 품질 리뷰에서
  재현) 빌드를 실패시킨다.
- **모르는 이름.** 플러그인은 에이전트의 옵션 목록을 갖지 않는다. 에이전트가 `unknown option` 경고를 남기고
  무시한다(기존 동작). 플러그인이 목록을 가지면 에이전트 버전을 `agentVersion`으로 바꿔 쓰는 경우에 어긋난다.
- **실패 방식.** Gradle은 `InvalidUserDataException`, Maven은 `MojoExecutionException`으로 빌드를 멈추고 옵션
  이름과 이유를 말한다. 조용히 빼지 않는다.
- **`control`과 `address`는 받는다.** 두 옵션도 플러그인이 주입하는 제어 주소(`-Dpjacoco.control-url=http://127.0.0.1:<port>`)와
  관계가 있지만, 플러그인에 설정이 없어 여기 말고는 줄 방법이 없다. README가 순수 인-프로세스 사용자에게 권하는
  `control=false`를 플러그인 사용자는 지금까지 쓸 수 없었다. `control=false`를 주면 주입된 제어 주소에는 아무것도
  없고(인-프로세스 경로는 그 주소를 쓰지 않는다), loopback이 아닌 `address`를 주면 `127.0.0.1`로는 닿지 않는다.
  사용자가 고른 결과이므로 막지 않고 README에 적는다.

두 플러그인은 서로 다른 빌드(Gradle 모듈과 독립 Maven 프로젝트)라 검증 코드를 공유하지 않고 같은 규칙을 각각
둔다. 규칙이 어긋나지 않도록 두 쪽에 같은 경우를 같은 값으로 넣은 테스트를 둔다(`PjacocoArgsTest`와
`PrepareAgentOptionsTest`의 이름 순서·빈 설정·플러그인 소유 이름·잘못된 이름·쓸 수 없는 값·모르는 이름 6건).

### 13.3 표시 경고 (BSA-REQ-023)

- **위치.** `TestStoreRegistry.claimScheduled`. 제어 엔드포인트(`start?scheduled=true`)와 인-프로세스
  (`CoverageControl.claimScheduled`, `@CoversScheduled`)가 모두 이 메서드를 지난다.
- **조건.** `scheduleCapture` 없이 시작한 에이전트에서 실행 중인 테스트가 표시했을 때. JVM당 한 번. 테스트마다
  내면 표시한 테스트 수만큼 같은 줄이 반복된다.
- **시작 구간.** "귀속 객체가 연결돼 있지 않다"만으로 판단하면 틀린다. `Bootstrap`은 제어 엔드포인트를 먼저 열고
  위빙을 설치한 뒤에야 recorder를 레지스트리에 연결하므로, 그 사이에 들어온 `start?scheduled=true`는
  `scheduleCapture=true`인 에이전트에서도 "꺼져 있다"는 경고를 받는다(스펙 준수 리뷰와 GPT Terra가 같이 지적).
  그래서 옵션 값 자체를 엔드포인트를 열기 전에 레지스트리에 알린다(`scheduleCaptureConfigured()`). 그 구간에 한
  표시는 store에 남아 있다가 recorder가 연결된 뒤 테스트가 끝날 때 정상으로 병합된다.
- **바꾸지 않는 것.** 표시 호출의 반환값과 제어 엔드포인트의 응답. 실패로 바꾸면 캡처를 일부 환경에서만 켜 두는
  스위트가 깨진다.
- **한계.** 경고는 에이전트가 도는 JVM의 stderr에 남는다. 별도 서버 구성에서는 서버 로그이고 테스트 JVM에는
  신호가 없다. 테스트킷에 신호를 주려면 `start` 응답에 정보를 실어야 하는데, 구버전 테스트킷·에이전트와의 계약을
  바꾸는 일이라 하지 않았다.

- **표시 없이 생기는 같은 문제 (BSA-REQ-024).** `scheduleAttribution=all`만 주고 `scheduleCapture`를 빼면 표시하는
  테스트가 없어 위 경고가 나지 않고, 아무 테스트도 스케줄 커버리지를 받지 못한다. 옵션을 읽을 때
  `scheduleAttribution`이나 `scheduleCoalesceGapMillis`가 `scheduleCapture=true` 없이 있으면 "효과가 없다"고 경고한다
  (시작 로그). 이 경우 두 옵션의 값 검사는 건너뛴다. 쓰이지 않는 값이라 경고를 둘 낼 이유가 없다.

### 13.4 문서

- README(한·영): 메시지 리스너 절 신설(헤더 이름, 보내는 쪽 코드, 배치 규칙 표), 이 기능이 v3.0.0에 없다는 표시,
  플러그인의 `agentOptions` 사용법, 별도 서버 구성 안내 정정(에이전트는 서버에만, 테스트에는 제어 주소만),
  색인·사이드카·요약 숫자의 단위, 구간 파일 설명, 클래스 전체 이름, CI 설명, 설계 문서 목록.
- 영문 README: 한글판에만 있던 트레이서 절(생명주기, 활성화, traceId → testId 매핑, 서비스 간 병합)과 옵션 7개를
  채웠다.

### 13.5 수용 테스트

요구사항명세 6절이 기준이다. 바깥 루프는 다음 셋이다.

- `PjacocoAgentOptionsFunctionalTest`: Gradle TestKit으로 실제 소비자 빌드를 돌리고, 실제 에이전트가 쓴
  `manifest.json`으로 옵션이 전달됐는지 본다. 받지 않는 옵션으로 빌드가 실패하는 것도 본다.
- `samples/maven-sample` + CI `maven-sample` 작업의 확인 단계: 실제 Maven 빌드에서 같은 것을 본다.
- `BatchAndScheduleForkedE2E#aClaimWithoutCaptureIsWarnedOnce`: 실제 에이전트를 붙인 자식 JVM의 로그.

Maven의 goal은 `PrepareAgentOptionsTest`가 `execute()`를 직접 불러 `pjacoco.argLine`과 실패 예외를 본다.

### 13.6 하지 않은 것

- 사이드카의 `scheduledRuns`(겹친 구간 수)와 종료 요약의 `scheduledRuns`(실행 횟수)는 이름이 같고 단위가 다르다.
  이름을 바꾸면 이미 문서에 나간 필드가 바뀌므로 README에 단위를 적는 데서 그쳤다.
- `start?…&scheduled=yes`처럼 `true`가 아닌 값은 오류 없이 무시된다(README에 `true`만 인식한다고 적었다).
- 병합 CLI가 쓴 exec의 세션 시각이 1970-01-01이다.
- 병합 CLI가 색인 세그먼트(`runs-*.tsv`) 파일을 읽지 못하면 그 서비스의 스케줄 병합이 통째로 빠지고 경고만
  남는다(종료 코드 0). 이번 추가분의 문서 리뷰에서 GPT Terra가 BSA-REQ-030의 빈틈으로 지적했다. 리포트 시점 병합은
  이번 변경의 범위가 아니라 고치지 않았고, 요구사항명세 BSA-REQ-030의 "알아 둘 것"에 지금 동작을 적었다.
- 별도 서버 구성에서 테스트 JVM 쪽에 "캡처가 꺼져 있다"는 신호를 주는 일(13.3의 한계).
- `agentOptions`의 값에 쉼표를 넣는 방법(예: `includes`처럼 목록인 옵션). 지금 대상이 되는 옵션에는 쉼표가 드는
  값이 없다.

### 13.7 리뷰 반영 (2026-12-23)

리뷰어는 Claude Opus(스펙 준수, 코드 품질, 문서)와 GPT Terra(코드, 문서) 둘이다.

| 리뷰 | 판정 | 지적 | 처리 |
|---|---|---|---|
| 스펙 준수 (Claude Opus) | 조건부 적합, 중대 없음 | `scheduleCapture=true`인 에이전트도 시작 직후에는 "꺼져 있다"고 경고할 수 있음 | 반영. 13.3 "시작 구간" |
| | | 잘못된 이름 테스트가 이름을 확인하지 않음, `pjacoco.agentJvmArg` 속성을 실제로 읽는 테스트 없음, Maven 쪽에 모르는 이름 통과·실패 예외·제어 문자 테스트 없음 | 반영. 테스트 추가(요구사항명세 050-4, 052-2·3·9·10) |
| | | README의 받지 않는 값 목록에 제어 문자와 이름 규칙이 없음, 독푸딩 기록의 Maven 서술이 모호함, `CoverageControl.claimScheduled` 주석이 낡음 | 반영 |
| 코드 (GPT Terra) | 수정 필요 | 위의 시작 구간 문제(같은 지적) | 반영 |
| 코드 품질 (Claude Opus) | 1건 수정 후 가능 | Gradle `agentOptions`의 값 하나가 값 없는 provider이면 모든 옵션이 조용히 빠짐(재현) | 반영. 빌드를 실패시킨다(052-11) |
| | | Maven에서 `\`로 끝나는 값이 닫는 따옴표를 지워 surefire가 인자를 읽지 못함(재현) | 반영. 두 플러그인이 그런 값을 받지 않는다 |
| | | 값 검사 주석이 "셸 명령줄"을 이유로 들지만 `$`·`;`는 받음 | 반영. 주석을 고치고 README에 따옴표로 감싸라고 적음. 셸 문자를 막지는 않는다 |
| 설계·요구사항 (Claude Opus) | 조건부 승인 | 050-3이 가리킨 테스트가 기준과 다름, Maven의 빌드 실패·모르는 이름 통과가 검증되지 않음, 검증 기록이 새 요구사항을 뒷받침하지 않음, 독푸딩 기록의 Maven 서술이 서로 다름 | 반영 |
| | | `control`·`address`를 받는 이유가 없음 | 반영. 13.2에 결정을 적음(받는다) |
| | | 023에 HTTP 경로와 응답 코드 기준이 없음 | 반영. 023-5(`ControlEndpointTest`) |
| | | `scheduleAttribution=all`만 주고 캡처를 뺀 설정도 조용함 | 반영. BSA-REQ-024 |
| | | 3장 표에 새 요구사항이 없음, 계획에 추가분의 회귀 단계가 없음, 수용기준 하나가 여러 동작을 묶음 | 반영. 3장에 안내 한 줄, 계획 과제 17, 6절을 동작 하나당 기준 하나로 다시 씀 |
| 요구사항 (GPT Terra) | 조건부 승인 | 검증 기록의 명령에 플러그인 테스트가 없음 | 반영. 2026-12-23 실행 기록 추가 |
| | | 병합 CLI가 색인 세그먼트를 읽지 못할 때의 계약이 없음(BSA-REQ-030) | **보류.** 지적은 사실이다(서비스 단위로 빠지고 종료 코드 0). 리포트 시점 병합은 이번 변경의 범위가 아니어서 지금 동작을 요구사항명세에 적고 13.6에 남겼다 |

### 13.8 독푸딩 2차 (2026-12-23)

1차에서 해 보지 않은 구성을 같은 방식(README만 읽은 별도 에이전트 둘)으로 돌렸다. 시나리오와 결과 표는
요구사항명세 "검증 기록"의 "독푸딩 2차"에 있다. 배치·스케줄 귀속은 Quartz, JUnit 4, Maven 플러그인, 실제 Kafka·
RabbitMQ 브로커에서 모두 문서대로 동작했다. 거기서 나온 문제와 처리는 다음과 같다.

**① 앱의 로깅 설정이 에이전트가 붙은 앱을 깨뜨림 (기존 결함, v3.0.0도 같음).**

- 증상: Gradle 테스트 태스크의 Spring Boot 앱에 `logging.level.root=WARN`만 더하면 컨텍스트가 뜨지 못한다.
  `ClassCastException: java.lang.Long cannot be cast to [Z`가 `$jacocoInit`에서 난다. 이번 기능과 무관하다.
- 원인: 에이전트는 JaCoCo의 `LoggerRuntime`을 쓴다(`ProbeInstrumentation.install`). 계측된 클래스는 처음 쓰일 때
  `Logger.getLogger("jacoco-runtime").log(Level.INFO, key, args)`로 probe 배열을 받는다. Logback의
  `LevelChangePropagator`(Spring Boot가 켠다)는 모든 JUL 로거의 레벨을 지우고 루트 레벨을 앱의 루트 레벨로 맞춘다.
  루트가 WARN이면 INFO 호출이 레벨 검사에서 걸러져 배열이 채워지지 않는다. 에이전트의 예외가 아니라 앱 클래스의
  초기화 실패이므로 "애플리케이션을 깨뜨리지 않는다"는 원칙을 어긴다.
- 수정: 런타임을 만들기 전에 `jacoco-runtime`이라는 이름으로 레벨을 고정한 로거(`ProbeInstrumentation.ChannelLogger`:
  `setLevel` 무시, `isLoggable` 항상 참)를 `LogManager`에 먼저 등록한다. `LoggerRuntime`은 이름으로 로거를 찾으므로
  이 로거를 쓴다. 같은 이름의 로거가 이미 있으면 바꿀 수 없어 경고만 남긴다.
- 핸들러는 고정하지 않는다. 처음에는 `LogManager.reset()`에도 대비해 `removeHandler`도 막았는데, JaCoCo의 핸들러는
  닫힐 때 자신을 다시 등록하므로(reset 대비책이 이미 있다) 핸들러가 두 번 등록돼 한 요청에 두 번 답했다
  (`[Z cannot be cast to Long`). 재현 테스트의 reset 시나리오가 이것을 잡았다.
- 검증: `LoggingConfigForkedE2E` 5건(실제 에이전트를 붙인 자식 JVM에서 레벨 초기화, `LogManager.reset()`, 둘 다.
  수정 전 2건 실패. 로거를 받지 않는 `LogManager`와 기본 `LogManager`의 경고 유무 2건), `ChannelLoggerTest` 3건,
  JDK 8 툴체인에서 같은 E2E, 그리고 독푸딩에서 실패한 프로젝트를 수정한 에이전트로 다시 돌려 통과. 코드 리뷰어는
  빌드한 에이전트 jar를 JDK 8·11·17·21에서 따로 돌려 같은 결과를 확인했다.
- 이 수정이 닿지 않는 `LogManager`(코드 품질 리뷰에서 확인, 모두 수정 전부터 있던 한계):
  - 밖에서 준 로거를 받지 않는 것(JBoss LogManager, Log4j의 JUL 브리지). 에이전트의 로거를 넣을 수 없어 이전과
    같다. 이 경우 `LogManager` 이름을 든 경고를 남긴다. Log4j의 JUL 브리지는 JUL 핸들러를 부르지 않으므로 레벨과
    무관하게 계측된 클래스가 초기화되지 못할 것으로 보인다(소스로만 확인, 실행하지 않음).
  - 스레드의 컨텍스트 클래스 로더별로 로거를 따로 두는 것(Tomcat JULI의 `ClassLoaderLogManager`). 웹앱 스레드는
    JaCoCo 핸들러가 없는 새 로거를 받는다. 흉내 낸 `LogManager`로 같은 `ClassCastException`이 재현됐다. 실제
    독립 실행 Tomcat에서는 돌려 보지 않았다. Spring Boot의 내장 Tomcat은 이 `LogManager`를 쓰지 않는다.
  JUL을 쓰지 않는 런타임으로 바꾸는 것이 근본 수정이다(아래 "대안").
- 대안: 초기 설계(`docs/research/m4-mechanism/03-spike-code.md`)는 정식 에이전트가 JaCoCo 에이전트와 같은
  `ModifiedSystemClassRuntime`을 쓴다고 적었지만 구현은 `LoggerRuntime`으로 남았다. 런타임을 바꾸면 JUL 의존이
  없어지지만 계측 경로 전체를 다시 검증해야 해서 이번에는 하지 않았다.
- 모르는 것: 같은 앱이 Maven surefire에서는 실패하지 않았다. 이유는 확인하지 못했다.

**② `install-local.sh <버전>`이 Maven 플러그인을 맞추지 못함 (기존 결함).** 스크립트는 `-Dpjacoco.agent.version`만
넘겨서, 설치된 플러그인은 `pom.xml`의 버전(3.0.0) 그대로였고 그 POM이 가리키는 에이전트도 3.0.0이었다. 소비자는
Maven Central의 3.0.0 에이전트를 받아 새 옵션이 `unknown option`으로 무시됐다. 버전을 주면 POM 사본의 플러그인
버전과 에이전트 버전을 함께 바꿔 그 사본으로 빌드하게 고쳤다. `PJACOCO_MAVEN_REPO_LOCAL`로 `~/.m2`가 아닌
디렉터리에 설치할 수도 있다. 격리 디렉터리에 설치한 뒤 우회 없이 Maven 플러그인으로 스케줄 캡처가 켜지는 것을
확인했다.

**③ README가 틀렸거나 빠진 곳.** 모두 고쳤다.

- Quartz: "setter는 잡히지 않는다"는 `QuartzJobBean`에는 맞지 않는다(`execute` 안에서 JobDataMap을 setter로 넣는다).
  생성자와 잡 팩토리의 주입은 문서대로 잡히지 않는다. Quartz 파일 이름(`quartz-<그룹>.<잡 이름>-…`)과 2.3 확인을 더했다.
- JUnit 4: `Pjacoco.start(testId, shardId, true)`를 기본 구성(에이전트의 자동 처리)에서 부르면 같은 testId의 재시작으로
  처리돼 테스트 자신의 커버리지가 빠진다. 구성별로 쓸 방법을 나눠 적었다.
- 배치: "파티션 키로 나눈다"는 틀렸다. 컨슈머 하나가 여러 파티션을 읽으면 한 번의 poll에 섞여 온다. `mixedBatches`의
  뜻, `autoRegister`에서 이미 끝난 값도 다시 만들어지는 것, AMQP 구성과 헤더, 확인한 구성 목록을 고쳤다.
- 그 밖: 경고가 빌드 도구별로 어디에 나오는지, `pjacoco.agentJvmArg` 값을 꺼내는 방법, 빈 테스트의 파일 규칙,
  v3.0.0 이하의 로깅 문제와 피하는 방법.

**④ 이번 수정분의 리뷰.**

| 리뷰 | 판정 | 지적 | 처리 |
|---|---|---|---|
| 코드 (GPT Terra) | 조건부 승인, 코드 결함 없음 | 설치 스크립트의 버전 지정·저장소 지정 경로를 돌리는 자동 테스트가 없음 | 반영. CI `install-local` 작업(임시 저장소에 `0.0.0-ci`로 설치, 설치된 POM 확인, 그 저장소로 Maven 샘플 실행) |
| 코드 품질 (Claude Opus) | 조건부 승인, 중대 없음 | 로거를 받지 않는 `LogManager`에서 "이미 있다"는 경고가 사실과 다름 | 반영. `LogManager` 이름을 들고 아는 것만 말한다. 자식 JVM 테스트 추가 |
| | | 컨텍스트 클래스 로더별 `LogManager`에서는 같은 실패가 남음(기존 한계) | 기록만 함(위 ①). 런타임 교체는 따로 정한다 |
| | | 등록 직후 로거의 강한 참조가 지역 변수뿐임, 스크립트의 저장소 경로가 상대 경로면 저장소 루트 기준이 됨 | 반영 |

**⑤ 고치지 않고 남긴 것.**

- 에이전트의 probe 전달 통로를 JUL에서 떼어 내는 일(`ModifiedSystemClassRuntime`/`InjectedClassRuntime`). 위 ①의 남은
  한계(JBoss LogManager, Log4j JUL 브리지, Tomcat JULI)를 없애는 수정이다.

- JUnit 4에는 테스트를 표시할 수단이 없다(`PjacocoRule`과 자동 처리 모두). 지금은 `claimScheduled`를 직접 부르거나
  `scheduleAttribution=all`을 쓴다. 룰이나 애너테이션으로 표시하게 하는 것은 새 공개 API라 따로 정해야 한다.
- 경로처럼 생긴 테스트 키는 요약의 `unsafeTestKeys`로만 드러나고 경고 줄이 없다.
- 메시지의 미등록 키 경고 문구가 `request for unregistered testId`다(요청이 아니라 메시지).
- JUnit 4 자동 처리 테스트의 사이드카 `result`가 통과해도 `unknown`이다.

## 14. 남은 항목 처리 (2026-12-23)

13.6과 13.8 ⑤에 남겨 둔 항목을 처리했다. 요구사항은 명세 7절이다.

- **probe 전달 통로 (BSA-REQ-043).** `ProbeRuntimes`가 JaCoCo 자신의 에이전트와 같은 방식을 쓴다. Java 9 이상은
  `java.lang`에 작은 클래스를 정의하고(`InjectedClassRuntime`), Java 8은 아직 로드되지 않은 JDK 클래스에 필드를
  더한다(`ModifiedSystemClassRuntime`). 부트스트랩 클래스의 필드는 모든 클래스 로더에서 보이고 앱이 구성할 수 없다.
  이름을 JaCoCo 에이전트와 다르게 두어 둘을 함께 붙일 수 있다. 둘 다 안 되는 JVM에서만 `LoggerRuntime`으로 돌아가고
  경고한다. 13.8 ①의 "닿지 않는 `LogManager`"는 이것으로 없어졌다. 그 절의 `ChannelLogger`는 마지막 수단에만 남는다.
  실제 독립 실행 Tomcat에서 3.0.0은 웹앱 요청을 HTTP 500으로 만들었다. 13.8에서 "추정"으로 적은 것보다 영향이 크다.
- **JUnit 4 표시 (BSA-REQ-026).** 룰의 옵션이 아니라 JUnit 5와 같은 애너테이션으로 했다. 룰 옵션은 자동 처리(룰
  없음)에 쓸 수 없고 테스트마다 다르게 줄 수 없다. 에이전트는 테스트킷에 의존하지 않고 이름으로 찾는다.
- **JUnit 4 자동 처리의 결과 (BSA-REQ-027).** `runLeaf`가 예외를 삼키므로 같은 스레드의 `RunNotifier` 호출에서
  얻는다. 시작 통지를 못 본 경우에는 `unknown`으로 둔다(위빙이 안 됐을 때 실패를 통과로 적지 않도록).
- **`PjacocoRule`의 가정 실패.** 가정이 실패한 테스트를 stop하지 않아 store가 열린 채 남던 기존 결함을 함께 고쳤다.
- **병합 CLI (BSA-REQ-030-12·13).** 색인 세그먼트를 파일 단위로 건너뛰고, 스케줄 커버리지 일부를 읽지 못했으면
  나머지를 다 쓴 뒤 종료 코드 3을 낸다. `--test-windows`는 아직 릴리스되지 않아 기존 사용자의 계약은 바뀌지 않는다.
- **이름과 값.** 종료 요약의 실행 횟수를 `scheduledExecutions`로 바꿔 사이드카의 `scheduledRuns`(구간 수)와 구분한다.
  `scheduled`의 다른 값은 400이다. 둘 다 릴리스 전이라 바꿀 수 있었다.
- **거부한 키의 경고(BSA-REQ-007), 병합 exec의 세션 시각(BSA-REQ-033).**

작업 중에 찾은 테스트 환경의 문제 둘:

- **플러그인 기능 테스트가 릴리스된 jar를 시험하고 있었다.** 소비자 빌드가 `mavenCentral()`을 먼저 보고, 소스의
  버전이 마지막 릴리스와 같은 3.0.0이라 3.0.0 공개 뒤로는 방금 빌드한 에이전트가 아니라 Central의 3.0.0을 받았다.
  Central에서 이 그룹을 찾지 않도록 막았다(`ItSupport.CENTRAL_WITHOUT_PJACOCO`). 13장의 기능 테스트 결과도 이
  상태에서 나온 것이라 고친 뒤 전체를 다시 돌려 통과를 확인했다.
- **분산 E2E가 앱 자신의 compose 프로젝트 이름으로 `down -v`를 했다.** 개발자가 같은 이름으로 띄워 둔 컨테이너와
  데이터 볼륨을 지울 수 있었다. 전용 프로젝트 이름(`pjacoco-e2e-…`)을 쓰게 했다.

CI에는 Maven Central의 429에 대비해 Google 미러를 앞세우는 단계를 넣었다(`.github/ci/`). 미러에 없는 것은 Gradle이
다음 저장소에서 찾지만, 미러가 내려가면 CI도 실패한다(예비가 아니라 대체다).

남긴 것: 별도 서버 구성에서 테스트 JVM 쪽에 "캡처가 꺼져 있다"는 신호를 주는 일, `agentOptions` 값에 쉼표를 넣는 방법.

### 14.1 리뷰 반영

| 리뷰 | 판정 | 지적 | 처리 |
|---|---|---|---|
| 스펙 준수 (Claude Opus) | 조건부 승인 | 003-5와 4장에 옛 이름 `scheduledRuns`, 테스트 위치 안내에 JUnit 4 모듈 누락, 043의 단언 일부 누락, 026·007의 일부 미검증 | 반영 |
| | | `PjacocoRule`의 가정 실패 수정에 요구사항이 없음 | **기각.** 새 동작이 아니라 기존 결함 수정이다. 테스트와 이 장의 설명으로 충분하다 |
| 코드 품질 (Claude Opus) | 조건부 승인 | 테스트 안에서 JUnit을 다시 돌리면 통과한 테스트가 `failed`로 적힘(재현) | 반영(027-2). 통지의 `Description`이 지금 테스트일 때만 받는다 |
| | | exec 하나를 못 쓰면 그 서비스의 나머지도 빠지고 "읽을 수 있는 것은 다 썼다"며 3으로 끝남(재현) | 반영(030-14). 나머지를 쓰고 1로 끝난다 |
| | | CLI 문서에 종료 코드 3 없음, E2E의 compose 이름이 고정이라 동시 실행이 충돌, 미러 장애 시 CI 실패 | 앞의 둘은 반영, 미러는 의도로 기록 |
| 코드 (GPT Terra) | 수정 필요 | Java 8 통로를 실제 JDK 8에서 돌리는 CI가 없음 | 반영. `jdk8-compat` 작업에서 에이전트 E2E 10건 |
| | | `LoggerRuntime`으로 돌아갈 때 로거 등록 실패를 알리지 않음 | **기각.** 이 경로는 등록 여부와 무관하게 "로깅 설정이 계측된 클래스를 깨뜨릴 수 있다"고 항상 경고한다 |
