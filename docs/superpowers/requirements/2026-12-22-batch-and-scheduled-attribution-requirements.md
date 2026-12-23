# 배치 리스너 · 스케줄 실행의 테스트별 귀속 (BSA) 요구사항명세

> 출처(design spec): [`../specs/2026-12-22-batch-and-scheduled-attribution-design.md`](../specs/2026-12-22-batch-and-scheduled-attribution-design.md)
> 구현 계획: [`../plans/2026-12-22-batch-and-scheduled-attribution.md`](../plans/2026-12-22-batch-and-scheduled-attribution.md)
> 완료 정의(DoD): 커버리지 대상 요구사항의 **모든 수용기준**이 통과하는 테스트 1개 이상과 대응한다. 테스트가
> 아닌 방법으로 확인한 수용기준은 그 방법을 적는다.

## 이 문서가 만들어진 경위

요구사항은 처음에 설계 문서 3장의 표로만 있었고, 구현이 끝난 뒤(2026-12-22) 스펙 준수 리뷰에서 따로 된
명세가 없다는 지적을 받아 이 문서로 옮겼다. REQ-ID는 설계 3장의 `BSA-REQ-0XX`를 그대로 쓴다. 번호가
비어 있는 곳(008, 009, 019 등)은 처음부터 쓰지 않은 번호다. `BSA-REQ-018`은 이 문서를 리뷰하면서 추가했다.
`BSA-REQ-023`·`024`와 `BSA-REQ-050`~`052`는 2026-12-23 독푸딩과 그 리뷰에서 드러난 문제로 추가했다(설계 13장).
`BSA-REQ-007`·`025`~`027`·`033`·`043`은 같은 날 남은 항목을 처리하면서 추가했다(설계 14장).
설계 3장의 표와 이 문서가 다르면 이 문서가 기준이다.

한 요구사항이 여러 동작을 묶고 있는 곳이 있다(예: BSA-REQ-021). ID를 쪼개지 않고 수용기준에 번호를 붙여
(`021-3`) 동작 하나를 가리킨다.

용어:

- **테스트 store**: 테스트 하나의 커버리지를 모으는 에이전트 안의 저장소. 테스트가 끝나면 `<testId>.exec`로 쓴다.
- **등록된 키**: 지금 실행 중인 테스트로 에이전트가 알고 있는 testId.
- **strict 모드**: 기본 설정(`autoRegister=false`). 에이전트가 모르는 testId에는 store를 만들지 않는다.
- **모양**: 스케줄 실행 한 번이 지나간 코드의 집합(클래스별 probe 비트)을 해시한 값. 같은 일을 한 실행은
  모양이 같다.
- **표시한 테스트**: 스케줄 커버리지를 받겠다고 스스로 밝힌 테스트(`@CoversScheduled`,
  `start?scheduled=true`, `CoverageControl.claimScheduled`).

검증 레벨:

- **Forked E2E**: 실제 shaded 에이전트 jar를 붙인 자식 JVM을 띄워 밖에서 결과 파일을 본다. 이 프로젝트에서
  가장 높은 레벨이다.
- **Integration**: 실제 Spring Kafka/AMQP/Quartz 타입에 에이전트를 붙여(self-attach) 위빙된 코드를 실행한다.
- **Unit**: 클래스 단위. 시계와 디렉터리를 주입한다.
- **Inspection**: 테스트로 고정하지 못해 코드 구조로 보장하는 것. 해당 수용기준에 이유를 적는다.

## 요구사항 목록

각 수용기준 끝의 `[…]`는 그 기준을 검증하는 테스트(`클래스#메서드`)다.

### 1. 배치 리스너

#### BSA-REQ-001 — 배치 리스너 위빙

- 유형: Functional
- 우선순위: Must
- 설명: `testKeyHeader`가 켜져 있으면 Spring Kafka 배치 리스너(`BatchMessageListener`와 그 하위 인터페이스
  3종, `List`/`ConsumerRecords` 인자)와 Spring AMQP 배치 리스너(`onMessageBatch(List<Message>[, Channel])`)를
  위빙한다. 새 옵션은 없다. `testKeyHeader`를 이미 쓰던 사용자는 옵션을 더하지 않아도 배치 리스너 귀속이
  켜진다.
- 수용기준:
  - 001-1: Given `testKeyHeader`가 설정된 에이전트, When Kafka 배치 리스너(`List` 인자 1개)가 호출되면, Then
    호출 동안 헤더가 가리키는 테스트의 store로 기록되고 호출 뒤 이전 컨텍스트로 돌아간다.
    [`MessagingWeaveIT#kafkaBatchListenerRunsUnderTheHeaderTestAndRestoresPrevious`]
  - 001-2: Given 인자가 2개·3개인 Kafka 배치 리스너, `ConsumerRecords`를 받는 리스너, When 호출되면, Then
    위빙된다. [`MessagingWeaveIT#kafkaBatchListenersWithAckAndConsumerAreWoven`, `#kafkaPollResultListenerIsWoven`]
  - 001-3: Given AMQP 배치 리스너 2종, When `onMessageBatch`가 호출되면, Then 위빙된다.
    [`MessagingWeaveIT#amqpBatchListenersAreWoven`]
  - 001-4: Given 배치 리스너가 아닌 타입(JMS 리스너, Kafka 레코드 리스너)의 `onMessage(List)` 오버로드, When
    호출되면, Then 배치로 다루지 않는다.
    [`MessagingWeaveIT#listArgumentOnANonBatchListenerIsNotWoven`, `#listOverloadOnAKafkaRecordListenerIsNotWoven`]
- 검증 레벨: Integration

#### BSA-REQ-002 — 키가 하나인 배치

- 유형: Functional
- 우선순위: Must
- 설명: 배치에서 헤더를 가진 레코드가 모두 같은 키를 가리키고 그 키가 등록돼 있으면, 리스너 호출 동안 그
  테스트 store를 고정한다. 호출 뒤 이전 컨텍스트로 되돌린다.
- 수용기준:
  - 002-1: Given 등록된 테스트 A·B와 헤더가 모두 A인 배치, When 리스너가 실행되면, Then 그 실행의 커버리지는
    A의 exec에만 있다. [`BatchAndScheduleForkedE2E#scheduledRunsAndBatchesAreAttributed`,
    `MessagingBatchAdviceTest#singleKeyBatchIsPinnedAndRestored`]
  - 002-2: Given 헤더가 없는 레코드가 섞인 배치, When 결정하면, Then 헤더 없는 레코드는 결정에 참여하지 않는다.
    [`MessagingBatchAdviceTest#recordsWithoutHeaderAreIgnoredForTheDecision`]
- 검증 레벨: Forked E2E, Unit

#### BSA-REQ-003 — 키가 섞인 배치의 공유 귀속

- 유형: Functional
- 우선순위: Must
- 설명: 배치에 서로 다른 키가 2개 이상이고 그중 하나라도 등록돼 있으면, 호출 동안 임시 store에 기록하고
  호출이 끝날 때 등록된 각 테스트 store에 OR 병합한다. 해당 테스트의 사이드카에 `sharedBatches`를 기록하고
  `mixedBatches` 메트릭을 올린다. strict 모드에서 미등록 키의 레코드 처리분도 등록된 테스트에 함께
  붙는다(계약). `autoRegister=true`에서는 기존 레코드 리스너와 같이 미등록 키도 자기 store를 얻어 공유 대상이
  된다.
- 수용기준:
  - 003-1: Given 등록된 테스트 A·B와 키가 A·B인 배치, When 리스너가 실행되면, Then 그 커버리지가 A와 B의 exec
    양쪽에 있고 두 사이드카에 `sharedBatches`가 있으며 `mixedBatches`가 1 오른다.
    [`BatchAndScheduleForkedE2E#scheduledRunsAndBatchesAreAttributed`, `MessagingWeaveIT#kafkaMixedBatchIsSharedByBothTests`,
    `MessagingBatchAdviceTest#mixedBatchIsSharedByEveryNamedTest`]
  - 003-2: Given strict 모드, 등록된 A와 미등록 키가 섞인 배치, When 실행되면, Then 차단하지 않고 A에 병합한다.
    [`MessagingBatchAdviceTest#registeredAndUnregisteredKeysShareTheBatchWithTheRegisteredTest`]
  - 003-3: Given 리스너가 예외를 던지는 경우, When 호출이 끝나면, Then 그때까지의 기록은 병합되고 컨텍스트가
    돌아간다. [`MessagingBatchAdviceTest#exitAfterAListenerFailureStillMergesAndRestores`]
  - 003-4: Given 같은 클래스의 probe가 이미 있는 store, When 병합하면, Then OR된다(빈 store면 그대로 들어간다).
    [`TestStoreMergeTest#overlappingClassIsOred`, `#mergeIntoEmptyStore`]
  - 003-5: Given 실행 요약 줄, When 출력하면, Then 새 카운터(`mixedBatches`, `scheduledExecutions`, `scheduledShapes`,
    `scheduledShapeOverflow`, `scheduledRunsMerged`)가 끝에 붙고 기존 키의 이름과 순서는 그대로다.
    [`MetricsTest#summaryAppendsBatchAndScheduleCounters`]
  - 003-6: Given 섞인 배치를 처리하는 동안 대상 테스트의 store가 닫히지 않은 채 교체된 경우(테스트 재시도),
    When 배치가 끝나면, Then 레지스트리가 그 테스트로 들고 있는 store에 병합된다.
    [`MessagingBatchAdviceTest#aStoreReplacedDuringASharedBatchIsNotMergedIntoTheDeadOne`]
- 검증 레벨: Forked E2E, Integration, Unit

#### BSA-REQ-004 — 귀속하지 않는 배치

- 유형: Functional
- 우선순위: Must
- 설명: 헤더가 하나도 없는 배치는 소비 스레드의 컨텍스트를 그대로 둔다. strict 모드에서 헤더는 있으나
  등록된 키가 하나도 없으면 차단한다. 안전하지 않은 키가 하나라도 있으면 모드와 무관하게 호출 전체를
  차단하고 `unsafeTestKeys`를 그런 키의 수(서로 다른 키 기준)만큼 올린다. 안전한 키는 기존 규칙
  (`TestKeys.isSafeExternalKey`) 그대로다: 비어 있지 않고, UTF-8로 200바이트 이하이며, `..`·`/`·`\`·제어 문자가 없다.
- 수용기준:
  - 004-1: Given 헤더 없는 배치, When 실행되면, Then 스레드의 컨텍스트가 바뀌지 않는다.
    [`MessagingBatchAdviceTest#batchWithoutHeaderChangesNothing`]
  - 004-2: Given strict 모드, 등록된 키가 없는 배치, When 실행되면, Then 그 실행은 어느 테스트에도 기록되지
    않는다. [`MessagingBatchAdviceTest#onlyUnregisteredKeysBlockTheCall`]
  - 004-3: Given 등록된 키 A와 안전하지 않은 키(경로 문자 등)가 섞인 배치, When 실행되면, Then A에도 기록되지
    않고 `unsafeTestKeys`가 오른다. [`MessagingBatchAdviceTest#unsafeKeyBlocksTheWholeBatch`]
- 검증 레벨: Unit

#### BSA-REQ-005 — 공유 귀속 중의 테스트 종료

- 유형: Functional
- 우선순위: Must
- 설명: 공유 귀속 중에 대상 테스트가 stop되면, stop 시점까지 임시 store에 쌓인 probe를 그 테스트에 병합한
  뒤 flush한다. 같은 배치가 한 테스트에 두 번 집계되지 않는다. store가 stop이 아니라 축출로 레지스트리를
  떠날 때도 같다.
- 수용기준:
  - 005-1: Given A·B가 섞인 배치를 처리 중, When A가 stop되면, Then A의 exec에 그때까지의 기록이 있고, 배치가
    끝난 뒤에도 A의 `sharedBatches`는 1이다. [`MessagingBatchAdviceTest#testStoppedDuringASharedBatch`,
    `TestStoreMergeTest#absorbThenDetachDoesNotCountTwice`]
  - 005-2: Given 섞인 배치를 처리 중인 테스트의 store, When 조용하다고 판단돼 reaper가 마지막으로 쓰고 걷어
    가면, Then 그 exec에 그때까지의 배치 기록이 있고, 배치가 끝날 때 그 store에 다시 병합하지 않는다.
    [`EvictionDuringSharedBatchTest#reaperEvictionTakesTheBatchSoFar`]
  - 005-3: Given 같은 상황, When store 수 상한 때문에 밀려나면, Then 밀려날 때 쓴 exec에 그때까지의 배치 기록이
    있다. [`EvictionDuringSharedBatchTest#capEvictionTakesTheBatchSoFar`]
  - 005-4: Given 배치가 끝나 그 기록을 store에 합치는 중, When 같은 순간에 store가 닫히면(stop, 축출), Then
    닫는 쪽이 합치기가 끝나기를 기다리고, 그 뒤에 쓰는 exec에 배치 기록이 있으며 한 번만 센다.
    [`SharedBatchEndVersusCloseTest#closingWaitsForABatchEndInProgress`]
  - 005-5: Given 이미 닫힌 store, When 배치가 끝나면, Then 더 합치지 않고 다시 세지 않는다.
    [`SharedBatchEndVersusCloseTest#aBatchEndAfterTheCloseIsANoOp`]
  - 005-6: Given 섞인 배치를 처리하는 동안 재시도된 테스트, When 새 시도가 배치보다 먼저 stop되면, Then 그 exec에
    stop 시점까지의 배치 기록이 있고 한 번만 센다(진행 중인 배치는 재시도 때 새 store로 넘어간다).
    [`MessagingBatchAdviceTest#aRetriedTestThatStopsBeforeTheBatchEndsStillGetsTheBatch`]
- 검증 레벨: Unit

#### BSA-REQ-006 — 중첩된 배치 리스너

- 유형: Functional
- 우선순위: Must
- 설명: 공유 귀속이 진행 중인 스레드에서 중첩 호출된 배치 리스너(필터링 어댑터 → 실제 어댑터)는 아무것도
  바꾸지 않는다.
- 수용기준:
  - 006-1: Given 공유 귀속 중인 스레드, When 안쪽 배치 리스너가 호출되면, Then 컨텍스트와 집계가 바뀌지 않고
    바깥 호출이 끝날 때 한 번만 병합된다. [`MessagingBatchAdviceTest#nestedBatchCallInsideASharedCallIsANoOp`]
- 검증 레벨: Unit

### 2. 스케줄 캡처

#### BSA-REQ-010 — 스케줄 진입점 위빙

- 유형: Functional
- 우선순위: Must
- 설명: `scheduleCapture=true`일 때 Spring `ScheduledMethodRunnable.run()`과 Quartz
  `Job.execute(JobExecutionContext)`(추상 상위 클래스가 선언한 것 포함)를 위빙한다. 기본값은 false이고, 그때는
  스케줄 실행을 캡처하지 않는다.
- 수용기준:
  - 010-1: Given `scheduleCapture=true`, When `@Scheduled` 메서드가 실행되면, Then `<선언 클래스>#<메서드>`
    이름의 전용 store에 기록된다. [`ScheduleWeaveIT#springScheduledMethodRunsInItsOwnStore`]
  - 010-2: Given `QuartzJobBean`처럼 추상 클래스가 `execute`를 `final`로 선언한 잡, When 실행되면, Then 한 번
    잡힌다(두 번 아님). `Job`을 직접 구현한 클래스도 잡힌다.
    [`ScheduleWeaveIT#quartzJobBeanShapeIsCapturedOnce`, `#directQuartzJobIsCaptured`]
  - 010-3: Given Quartz 잡, When 실행되면, Then 실행 이름은 `quartz-<JobDetail 키>`이고, 키를 읽을 수 없으면
    잡의 클래스 이름이다. [`ScheduleWeaveIT#quartzJobBeanShapeIsCapturedOnce`, `#quartzJobWithoutAContextIsNamedAfterItsClass`]
  - 010-4: Given 클래스 파일이 없는 인터페이스가 붙은 잡 클래스(다른 에이전트가 런타임에 덧붙인 경우), When
    로드되면, Then 위빙된다. [`ScheduleWeaveIT#jobWithAnInterfaceThatHasNoClassFileIsWoven`]
  - 010-5: Given 옵션을 주지 않은 에이전트, When 옵션을 읽으면, Then `scheduleCapture`는 false다. 그 에이전트를
    붙인 JVM에는 `_scheduled/`가 생기지 않는다.
    [`AgentOptionsScheduleTest#defaults`, `BatchAndScheduleForkedE2E#withoutTheOptionsTheSameCoverageReachesNoTest`]
  - 010-6: Given 위빙됐지만 recorder가 없는 상태, When 잡이 실행되면, Then 아무 일도 하지 않는다.
    [`ScheduleWeaveIT#captureOffDoesNothing`]
- 검증 레벨: Integration, Forked E2E, Unit
- 테스트로 고정하지 않은 것: 기본 설정에서 스케줄 클래스의 바이트코드가 변환되지 않는다는 것 자체. 변환 여부를
  가르는 곳은 `Bootstrap`의 `if (options.scheduleCapture())` 한 줄이고(Inspection), 밖에서 보이는 결과는
  010-5가 확인한다.

#### BSA-REQ-011 — 실행 전용 store를 만드는 조건

- 유형: Functional
- 우선순위: Must
- 설명: 스케줄 실행에 진입할 때 스레드에 컨텍스트가 없거나, 있더라도 트레이서 scope가 만든
  store(`keySource`가 정확히 `trace`)이면 실행 전용 store를 만들어 고정하고, 끝나면 되돌린다. 고정·차단
  상태이거나 그 밖의 컨텍스트(제어 평면·헤더·baggage·요청 진입)가 있으면 아무것도 하지 않는다. recorder가
  닫힌 뒤에는 아무것도 건드리지 않는다.
- 수용기준:
  - 011-1: Given 컨텍스트가 없는 스레드, When 실행이 시작되면, Then 전용 store가 고정되고 끝나면 지워진다.
    [`ScheduledRunRecorderTest#noContextPinsARunStoreAndClearsIt`]
  - 011-2: Given probe가 이미 있는 `trace` store, When 실행이 시작되면, Then 전용 store가 넘겨받고 끝나면 그
    store로 돌아간다. [`ScheduledRunRecorderTest#aTracerStoreWithCoverageIsTakenOverAndRestored`,
    `ScheduleWeaveIT#tracerScopeAroundTheRunIsTakenOver`]
  - 011-3: Given 테스트 자신의 컨텍스트, 고정·차단된 컨텍스트, 다른 key source가 있는 store, When 실행이
    시작되면, Then 캡처하지 않고 컨텍스트를 그대로 둔다.
    [`ScheduledRunRecorderTest#aTestContextIsNotTakenOver`, `#pinnedAndBlockedContextsAreNotTakenOver`,
    `#aRequestTraceStoreIsNotTakenOver`, `ScheduleWeaveIT#jobCalledOnATestThreadStaysWithTheTest`]
  - 011-4: Given 실행 중인 스케줄 실행, When 그 안에서 다른 잡이 호출되거나 트레이서 scope가 열리면, Then
    바깥 실행의 store가 그대로 쓰인다.
    [`ScheduleWeaveIT#nestedJobStaysInTheOuterRun`, `#tracerScopeInsideTheRunDoesNotReplaceTheRunStore`]
  - 011-5: Given 닫힌 recorder, When 실행이 시작되면, Then 캡처하지 않고 스레드의 store를 레지스트리에서 빼지도
    않는다. [`ScheduledRunRecorderTest#afterCloseNothingIsTouched`]
- 검증 레벨: Integration, Unit
- 정해 둔 것: `close()`는 JVM 종료 훅에서 한 번만 불린다. `close()`와 같은 순간에 시작하는 실행은 캡처되지
  않을 수 있고, 그 실행이 넘겨받으려던 빈 trace store는 이미 버려졌을 수 있다. 종료 중이라 출력에는 차이가
  없으므로 이 경합은 순서를 고정하지 않는다.

#### BSA-REQ-012 — 레지스트리에 부담을 주지 않음

- 유형: Non-functional
- 우선순위: Must
- 설명: 실행 전용 store는 레지스트리 밖에 둔다. 넘겨받은 trace store가 비어 있으면 레지스트리에서 버린다.
  스케줄 캡처가 활성 테스트 수·`maxStores`·reaper 부담을 늘리지 않는다.
- 수용기준:
  - 012-1: Given 실행 중인 스케줄 실행, When 레지스트리의 활성 목록을 보면, Then 실행 store는 없다.
    [`ScheduledRunRecorderTest#runStoresAreNotInTheRegistry`]
  - 012-2: Given 비어 있는 trace store를 넘겨받은 실행, When 시작하면, Then 그 store는 레지스트리에서 사라지고,
    실행이 끝난 뒤 스레드에는 컨텍스트가 없다. [`ScheduledRunRecorderTest#anEmptyTracerStoreIsDiscarded`,
    `ScheduleWeaveIT#tracerScopeAroundTheRunIsTakenOver`]
- 검증 레벨: Unit, Integration

#### BSA-REQ-013 — 모양별 exec

- 유형: Functional
- 우선순위: Must
- 설명: 실행이 끝나면 커버리지 모양을 계산한다. 처음 보는 모양이면 `_scheduled/<job>-<shape>.exec`를
  쓴다(임시 파일 → 원자적 이동). 쓰기에 실패한 모양은 다음 주기 flush와 종료 때 다시 시도한다. 파일 이름에
  쓰는 잡 이름은 평범한 파일 이름이어야 한다. 긴 이름을 자르거나 문자를 바꿀 때는 원래 이름의 해시(SHA-1 앞
  8자리, 32비트)를 붙여 서로 다른 잡을 가른다. 모양은 클래스 id 오름차순으로 probe 개수와 probe 비트를 넣은 SHA-1의 앞 12자리(48비트)다. 파일 이름은
  `<다듬은 잡 이름의 앞 80자>[-<SHA-1 8자리>]-<모양 12자리>.exec`다. 둘 다 충돌을 따로 검사하지
  않으며, 충돌하면 두 잡(또는 두 모양)이 한 exec를 같이 쓴다(실제보다 넓게 귀속하는 방향).
- 수용기준:
  - 013-1: Given 같은 코드를 지나간 실행 둘, When 끝나면, Then exec는 하나다. 다른 코드를 지나가면 exec가 하나
    더 생긴다. [`ScheduledRunRecorderTest#oneExecPerShape`]
  - 013-2: Given 모양을 계산할 때, When 클래스 순서만 다르면, Then 같은 모양이다. probe 하나, 클래스 하나, probe
    개수가 다르면 다른 모양이다. [`ShapeHasherTest` 4건]
  - 013-3: Given 계측된 코드를 지나가지 않은 실행, When 끝나면, Then 아무 파일도 남지 않는다.
    [`ScheduledRunRecorderTest#emptyRunLeavesNothing`]
  - 013-4: Given 첫 쓰기에 실패한 모양, When 다음 flush가 돌면, Then exec가 써진다.
    [`ScheduledRunRecorderTest#failedShapeWriteIsRetried`]
  - 013-5: Given 임의의 잡 이름, When 파일 이름을 만들면, Then 디렉터리를 벗어나지 않는 평범한 파일 이름이다.
    [`ScheduleNamesTest#stemsAreSafeFileNames`, `ExecWriterAttributionFieldsTest#writeSnapshotRefusesAPathEscape`,
    `#writeSnapshotWritesAReadableExec`]
  - 013-6: Given 앞 80자가 같은 긴 잡 이름 둘, 또는 치환되는 문자만 다른 이름 둘, When 파일 이름을 만들면, Then
    서로 다르다. [`ScheduleNamesTest#truncationDoesNotMergeTwoJobs`, `#replacementDoesNotMergeTwoJobs`]
  - 013-7: Given 실행마다 달라지는 프록시 접미사(CGLIB)가 붙은 클래스 이름, When 파일 이름을 만들면, Then
    접미사가 없는 이름과 같다. [`ScheduleNamesTest#generatedProxySuffixIsDroppedSoTheStemIsStableAcrossRuns`]
- 검증 레벨: Unit
- 테스트로 고정하지 않은 것: "종료 때 다시 시도". `close()`가 `flushIndex()`를 부르는 것으로 보장한다(Inspection).
  013-4가 그 `flushIndex()`의 재시도를 확인한다.

#### BSA-REQ-014 — 실행 구간 색인

- 유형: Functional
- 우선순위: Must
- 설명: 실행 구간을 색인에 남긴다. 같은 잡·같은 모양이고, 그 잡의 **가장 최근 구간**과
  `scheduleCoalesceGapMillis` 이내로 붙어 있으면 그 구간에 잇는다(시작은 min, 끝은 max). 가장 최근 구간 하나와만
  비교하므로, 순서가 뒤바뀌어 끝난 실행 셋 이상이 서로 겹치면 구간이 둘로 남을 수 있다. 이때 커버리지는 같고
  `scheduledRuns` 수만 커진다. 색인은 메모리(최근 65,536구간)와 `_scheduled/runs-<jvm>-<seq>.tsv`에 둔다.
  `scheduleCoalesceGapMillis`의 기본값은 1000이고 0 이상의 정수만 받는다. 색인 파일의 한 줄은
  `시작(ms)<TAB>끝(ms)<TAB>exec 이름(.exec 없이)`이고, `<jvm>`은 `<pid>-<8자리 16진수>`, `<seq>`는 `000000`부터
  시작하는 6자리 번호다. 디스크에는 1초 주기 flush와 종료 때 쓴다.
- 수용기준:
  - 014-1: Given 같은 잡·같은 모양의 실행이 gap 이내로 이어질 때, When 색인을 보면, Then 한 구간이다.
    [`ScheduledRunRecorderTest#adjacentRunsOfOneShapeAreOneInterval`]
  - 014-2: Given gap을 넘거나 모양이 다른 실행, When 색인을 보면, Then 새 구간이다.
    [`ScheduledRunRecorderTest#gapOrShapeChangeStartsANewInterval`]
  - 014-3: Given 겹쳐 돌다가 순서가 바뀌어 끝난 실행 둘, When 이으면, Then 전체 범위가 남는다.
    [`ScheduledRunRecorderTest#outOfOrderEndsKeepMinAndMax`]
  - 014-4: Given 넓어진 구간, When flush하면, Then 색인 파일에 새 끝으로 다시 써진다.
    [`ScheduledRunRecorderTest#widenedIntervalIsRewritten`]
  - 014-5: Given 메모리 상한을 넘는 구간 수, When 계속 넓어지는 구간이 있으면, Then 그 구간은 밀려나지 않고,
    잘림 표시 시각은 앞으로만 간다. [`ScheduledRunRecorderTest#growingIntervalSurvivesTheIntervalCap`]
  - 014-6: Given 잘못된 `scheduleCoalesceGapMillis`, When 옵션을 읽으면, Then 경고하고 기본값을 쓴다.
    [`AgentOptionsScheduleTest#badGapFallsBackWithAWarning`]
  - 014-7: Given 가장 큰 `long` 값의 gap, When 실행이 이어지면, Then 넘침 없이 한 구간으로 잇는다.
    [`ScheduledRunRecorderTest#theLargestGapStillCoalesces`]
  - 014-8: Given 문서가 약속한 메모리 상한, When 상수를 보면, Then 65,536구간이다.
    [`ScheduledRunRecorderTest#documentedLimits`]
- 검증 레벨: Unit

#### BSA-REQ-015 — 모양 수 상한

- 유형: Non-functional
- 우선순위: Must
- 설명: 모양 수가 JVM당 상한(1,024)을 넘으면 새 모양은 JVM당 하나인 overflow 모양(`overflow-<jvm>`)에
  합친다(실제보다 넓게 귀속하는 방향). `scheduledShapeOverflow` 메트릭을 올리고, 처음 넘을 때 경고를 한 번
  남긴다. overflow exec는 실행이 끝날 때마다가 아니라 주기 flush와 종료 때 쓴다.
- 수용기준:
  - 015-1: Given 상한에 도달한 recorder, When 새 모양의 실행이 끝나면, Then 새 exec를 만들지 않고 overflow exec
    하나에 합치며 메트릭이 오른다. [`ScheduledRunRecorderTest#overflowShapeHoldsTheUnion`]
  - 015-2: Given 문서가 약속한 상한, When 상수를 보면, Then 1,024개다. [`ScheduledRunRecorderTest#documentedLimits`]
- 검증 레벨: Unit

#### BSA-REQ-016 — 실행 종료와 테스트 종료의 경합

- 유형: Non-functional
- 우선순위: Must
- 설명: 실행의 종료 처리와 테스트 stop의 병합이 겹쳐도 그 실행은 "실행 중"이나 "색인" 중 정확히 한 곳에서
  보인다(빠지지도 두 번 기록되지도 않는다).
- 수용기준:
  - 016-1: Given 여러 스레드에서 끝나는 실행들, When 모두 끝나면, Then 실행 수와 남은 실행 중 목록이 맞는다
    (잃거나 두 번 센 것이 없다). [`ScheduledRunRecorderTest#endAndMergeNeverLoseOrDoubleARun`]
  - 016-2: Given 실행 중인 실행이 있는 채로 recorder가 닫힐 때(종료 훅, 부분 덤프 뒤), When 닫히면, Then 그
    실행은 닫힌 시각까지의 구간으로 한 번 색인에 남고, 그 실행이 나중에 끝나도 아무것도 더 기록되지 않는다. [`ScheduledRunRecorderTest#closeThenEndPublishesOnce`]
- 검증 레벨: Unit + Inspection. "실행 중 목록에서 빼기"와 "색인에 넣기"는 `end()`의 한 임계 구역 안에 있고,
  병합도 같은 락을 잡는다. 이 둘을 서로 다른 임계 구역으로 나누는 실수는 테스트가 잡지 못한다(실패가 확률로만
  나타나는 테스트가 된다). 그래서 이 부분은 코드 구조로 보장한다(설계 11장 F4).

#### BSA-REQ-017 — 색인 파일의 크기 제한

- 유형: Non-functional
- 우선순위: Must
- 설명: 색인 파일은 세그먼트로 돌린다(세그먼트당 125,000줄, 최근 8개 유지). 지워진 범위는 새 세그먼트 첫
  줄 `#dropped-before`로 남긴다.
- 수용기준:
  - 017-1: Given 세그먼트 줄 수를 넘는 실행 기록, When 쓰면, Then 새 세그먼트 파일이 생긴다. 세그먼트가 유지
    개수를 넘으면 가장 오래된 것이 지워지고 새 세그먼트 첫 줄에 `#dropped-before<TAB>시각`이 있다.
    [`ScheduledRunRecorderTest#indexSegmentsRollAndDropTheOldest`]
  - 017-2: Given 문서가 약속한 크기, When 상수를 보면, Then 세그먼트당 125,000줄, 8개다(JVM당 1,000,000줄).
    [`ScheduledRunRecorderTest#documentedLimits`]
- 검증 레벨: Unit

#### BSA-REQ-018 — 색인 쓰기 실패의 복구

- 유형: Non-functional
- 우선순위: Must
- 설명: 색인 파일에 쓰지 못한 구간은 버리지 않고 다음 flush에서 다시 쓴다. 리포트 시점 병합은 디스크의
  색인만 보므로, 출력 디렉터리가 잠깐 쓸 수 없었다고 해서 그 구간의 실행이 조용히 빠지면 안 된다. 같은 줄이
  두 번 써질 수 있고, 읽는 쪽은 합집합을 쓰므로 문제없다. 쓰지 못한 채 쌓인 구간은 메모리 색인과 같은 수까지만
  들고 있고, 그보다 많아지면 오래된 것부터 포기한다.
- 수용기준:
  - 018-1: Given 색인 파일에 쓸 수 없는 동안 끝난 실행, When 쓸 수 있게 된 뒤 flush가 돌면, Then 그 구간의 줄이
    색인에 있다. [`ScheduledRunRecorderTest#failedIndexWriteIsRetried`]
- 검증 레벨: Unit
- 추가 경위: 이 문서와 코드를 리뷰한 두 리뷰어가 같은 결함(쓰기 전에 대기 목록을 비움)을 지적했다. 재현
  테스트를 먼저 쓰고 고쳤다.

### 3. 스케줄 귀속

#### BSA-REQ-020 — 테스트 종료 시 병합

- 유형: Functional
- 우선순위: Must
- 설명: 테스트 종료 경로(제어 평면 stop, `CoverageControl.deactivate`, 종료 훅의 부분 덤프)에서, 스케줄
  귀속 대상 테스트는 `[store 시작, 지금]`과 겹치는 스케줄 구간의 모양을 store에 OR 병합한 뒤 flush한다.
  실행 중인 스케줄 실행은 현재 스냅샷을 병합한다.
- 수용기준:
  - 020-1: Given 표시한 테스트가 실행 중인 동안 실제 `@Scheduled` 잡이 돌았을 때, When 테스트가 stop되면, Then
    잡의 클래스가 그 테스트의 exec에 있다. [`BatchAndScheduleForkedE2E#scheduledRunsAndBatchesAreAttributed`,
    `ScheduleWeaveIT#claimingTestGetsTheWovenRun`, `ScheduledAttributionTest#claimingTestGetsOverlappingRuns`]
  - 020-2: Given 끝이 테스트 시작과 맞닿았거나 시작이 테스트 끝과 맞닿은 실행, When 병합하면, Then 겹친 것으로
    본다(`실행 시작 ≤ 테스트 끝`이고 `실행 끝 ≥ 테스트 시작`). 구간 밖의 실행은 병합하지 않는다. [`ScheduledAttributionTest#windowBoundaries`]
  - 020-3: Given stop 시점에 아직 실행 중인 실행, When 병합하면, Then 그때까지의 기록이 들어간다.
    [`ScheduledAttributionTest#inFlightRunIsMergedAsASnapshot`]
  - 020-4: Given 자기 커버리지가 없는 표시한 테스트, When 비어 있으면 버리는 종료 경로(인-프로세스
    `deactivate`)로 끝나면, Then 스케줄 커버리지가 든 exec가 남는다.
    [`ScheduledAttributionTest#scheduledCoverageKeepsAnOtherwiseEmptyTest`]
  - 020-5: Given 끝나지 않은 표시한 테스트, When JVM 종료 훅이 부분 덤프를 하면, Then 그 exec에 스케줄 커버리지가
    있다. [`ScheduledAttributionTest#shutdownDumpUnderOptinCoversOnlyClaimingTests`]
  - 020-6: Given OpenTelemetry javaagent가 함께 붙은 JVM, When 표시한 테스트가 stop되면, Then 잡의 커버리지가 그
    테스트의 exec에 있다. [`ScheduledRunOtelE2E#scheduledRunUnderTheOtelAgentReachesTheClaimingTest`]
- 검증 레벨: Forked E2E, Integration, Unit

#### BSA-REQ-021 — 귀속 대상

- 유형: Functional
- 우선순위: Must
- 설명: 기본(`scheduleAttribution=optin`)은 표시한 테스트만 대상이다. `scheduleAttribution=all`이면
  명시적으로 stop된 모든 테스트가 대상이다. 종료 훅의 부분 덤프에서는 `optin`이면 표시한 테스트만, `all`이면
  표시한 테스트와 제어 평면으로 시작한 테스트만 대상이다(어느 쪽이든 traceId store 제외). 병합은 테스트가
  닫힐 때만 한다. 살아 있는 store를 idle flush로 쓸 때는 병합하지 않는다.
- 수용기준:
  - 021-1: Given 기본 설정, When 표시하지 않은 테스트가 stop되면, Then 스케줄 커버리지를 받지 않는다. 표시한
    테스트와 함께 실행 중이었어도 같다. [`ScheduledAttributionTest#nonClaimingTestGetsNothingByDefault`,
    `BatchAndScheduleForkedE2E#scheduledRunsAndBatchesAreAttributed`]
  - 021-2: Given `POST …/test/start?testId=…&scheduled=true`, When 그 테스트가 stop되면, Then 대상이다.
    [`ControlEndpointTest#startWithScheduledFlagClaimsScheduledCoverage`]
  - 021-3: Given `CoverageControl.claimScheduled(testId)`, When 실행 중인 테스트에 부르면, Then 대상이 된다.
    실행 중이 아닌 testId는 거부한다. [`CoverageControlTest#claimScheduledMarksTheActiveTestAndIgnoresEverythingElse`,
    `ScheduledAttributionTest#claimScheduledOnAnUnknownTestIsRefused`]
  - 021-4: Given `@CoversScheduled`가 메서드, 클래스, 바깥 클래스 중 하나에 붙은 JUnit 5 테스트(블랙박스 확장),
    When 시작하면, Then 시작 요청에 `scheduled=true`가 붙는다. 붙지 않은 테스트의 요청은 이전과 같다.
    [`PjacocoExtensionTest#aMethodMarkedCoversScheduledStartsWithTheScheduledFlag`,
    `#aMarkedClassCoversItsMethodsAndItsNestedClasses`, `#anUnmarkedTestStartsExactlyAsBefore`,
    `PjacocoWindowsTest#scheduledTestSendsTheFlagAndWritesItsWindow`, `#plainTestSendsNoFlagAndWritesNoWindow`]
  - 021-5: Given 인-프로세스 JUnit 5 확장과 표시한 테스트, When 테스트가 시작되면, Then `activate` 뒤에
    `claimScheduled`가 불리고, 표시하지 않은 테스트에서는 불리지 않는다.
    [`PjacocoInProcessScheduledClaimTest` 3건]
  - 021-6: Given `scheduleAttribution=all`, When 표시하지 않은 테스트가 stop되면, Then 받는다.
    [`ScheduledAttributionTest#attributeAllCoversEveryStoppedTest`]
  - 021-7: Given 기본 설정의 종료 훅, When 표시한 테스트와 표시하지 않은 제어 평면 테스트를 덤프하면, Then 표시한
    쪽만 받는다. [`ScheduledAttributionTest#shutdownDumpUnderOptinCoversOnlyClaimingTests`]
  - 021-8: Given `scheduleAttribution=all`의 종료 훅, When 제어 평면으로 시작한 테스트와 traceId store를 덤프하면,
    Then 테스트는 받고 traceId store는 받지 않는다.
    [`ScheduledAttributionTest#shutdownDumpSkipsTracerStoresButCoversControlStartedTests`]
  - 021-9: Given 살아 있는 store의 idle flush, When 쓰면, Then `all`에서도 병합하지 않는다. 그 뒤의 stop은
    병합한다. [`IdleFlushTakesNoScheduledRunsTest#idleFlushMergesNothingAndTheStopStillDoes`]
  - 021-10: Given 구간이 겹치는 표시한 테스트 둘, When 둘 다 stop되면, Then 둘 다 받는다.
    [`ScheduledAttributionTest#overlappingClaimingTestsBothGetTheRun`]
  - 021-11: Given 알 수 없는 `scheduleAttribution` 값, When 옵션을 읽으면, Then 경고하고 `optin`을 쓴다.
    [`AgentOptionsScheduleTest#unknownAttributionFallsBackWithAWarning`]
- 검증 레벨: Unit(제어 엔드포인트는 실제 HTTP 서버로), Forked E2E(021-1)
- 테스트로 고정하지 않은 것: `@CoversScheduled`의 `@Inherited`(하위 클래스의 테스트도 대상)와, `maxStores`를
  넘어 강제로 밀려나는 store에서 병합하지 않는 것. 앞의 것은 JDK의 애너테이션 상속 규칙에 맡기고, 뒤의 것은
  밀려나는 경로가 병합을 부르는 종료 경로(`closing`)를 거치지 않는 코드 구조로 보장한다(Inspection).
  `@CoversScheduled`는 JUnit의 `ExtensionContext`를 흉내 낸 객체로 검증했다(JUnit 엔진을 띄운 검증은 아니다).

#### BSA-REQ-022 — 사이드카 기록

- 유형: Functional
- 우선순위: Must
- 설명: 스케줄 커버리지를 받은 테스트의 사이드카에 `scheduledRuns`(병합한 구간 수 + probe가 있는 실행 중
  실행 수), `scheduledShapes`(병합한 구간의 서로 다른 모양 수), 색인이 잘린 경우
  `scheduledRunsTruncated=true`를 기록한다. 0이면 필드를 쓰지 않는다. `scheduledRuns`는 실행 횟수가 아니라
  구간 수다. gap 이내로 이어진 같은 모양의 실행 N번은 1로 센다. 아직 끝나지 않은 실행만 병합된 경우에는 모양이
  정해지지 않았으므로 `scheduledShapes`가 없다.
- 수용기준:
  - 022-1: Given 모양이 다른 구간 둘이 겹친 표시한 테스트, When stop되면, Then 사이드카는 `scheduledRuns=2`,
    `scheduledShapes=2`다. [`ScheduledAttributionTest#claimingTestGetsOverlappingRuns`,
    `ExecWriterAttributionFieldsTest#fieldsWhenCoverageWasMerged`]
  - 022-2: Given 아무것도 병합하지 않았고 색인도 잘리지 않은 테스트, When 사이드카를 쓰면, Then 이 필드들이
    없다(이전과 같은 내용). [`ExecWriterAttributionFieldsTest#noFieldsWhenNothingWasMerged`]
  - 022-3: Given 메모리 색인에서 밀려난 범위에 걸친 테스트, When 병합하면, Then 병합한 것이 없어도
    `scheduledRunsTruncated=true`다. 그 범위 뒤에서 시작한 테스트에는 없다.
    [`ScheduledAttributionTest#truncatedIndexIsFlagged`]
- 검증 레벨: Unit

### 4. 리포트 시점 병합과 테스트킷

#### BSA-REQ-030 — 병합 CLI의 시간 구간 병합

- 유형: Functional
- 우선순위: Must
- 설명: `TraceMergeMain`에 `--test-windows <파일 또는 디렉터리>`와 `--schedule-slack-ms <ms>`(기본 0)를
  추가한다. 서비스 디렉터리의 `_scheduled/` 색인을 읽어, 각 테스트 구간과 겹치는 모양 exec를 그 서비스의
  `<testId>.exec`에 병합한다. 옵션이 없으면 지금과 같다. 모양 exec 하나는 전부 병합되거나 전혀 병합되지
  않는다. 색인은 JVM당 최대 1,000,000줄이므로, 구간마다 색인 전체를 보지 않는다(시작 시각으로 정렬해 이진
  탐색한다).
- 수용기준:
  - 030-1: Given 실제 에이전트가 쓴 `_scheduled/`와 실제 테스트킷이 쓴 구간 파일, When `--test-windows`로
    실행하면, Then 그 테스트의 리포트 exec에 스케줄 잡의 클래스가 있고 테스트 자신의 코드는 들어가지 않는다.
    [`BatchAndScheduleForkedE2E#reportTimeMergeTakesRealAgentOutputAndARealTestkitWindow`]
  - 030-2: Given 구간 파일과 `_scheduled/`, When 병합하면, Then 구간과 겹치는 모양만 병합된다(경계가 맞닿으면
    겹친 것). [`ScheduledWindowMergerTest#onlyOverlappingShapesAreMerged`, `#boundariesAndSlack`,
    `TraceMergeMainTest#testWindowsMergeScheduledRunsIntoTheTestExec`]
  - 030-3: Given 이미 있는 리포트 exec, When 병합하면, Then 내용이 바뀌지 않고 넓어진다(같은 클래스가 양쪽에
    있으면 probe를 OR한다). `_scheduled/`만 있는 서비스는 리포트 디렉터리가 새로 생긴다.
    [`ScheduledWindowMergerTest#existingReportExecIsExtended`, `#sameClassInTheReportAndTheShapeIsOred`,
    `TraceMergeMainTest#testWindowsMergeScheduledRunsIntoTheTestExec`]
  - 030-4: Given `--test-windows`가 디렉터리이고 같은 testId의 구간이 여럿, When 병합하면, Then 모든 `*.tsv`를
    읽어 합집합을 쓰고, 색인의 모든 세그먼트를 읽는다.
    [`ScheduledWindowMergerTest#windowsOfOneTestAreAUnionAcrossSegments`]
  - 030-5: Given `--test-windows` 없이 실행, When 끝나면, Then 출력이 이전과 같다. `_scheduled/`가 없는 서비스나
    겹치는 실행이 없는 테스트는 아무것도 만들지 않는다.
    [`TraceMergeMainTest#withoutTestWindowsScheduledRunsAreLeftAlone`, `ScheduledWindowMergerTest#nothingToDo`]
  - 030-6: Given `--schedule-slack-ms`, When 실행하면, Then 구간이 양쪽으로 그만큼 넓어진다. 가장 큰 `long` 값도
    넘침 없이 전체를 뜻한다. [`TraceMergeMainTest#scheduleSlackWidensTheWindowInServiceDirMode`,
    `ScheduledWindowMergerTest#boundariesAndSlack`, `#theLargestSlackTakesEverything`]
  - 030-7: Given 없는 구간 파일 경로, When 실행하면, Then 종료 코드 1이다. 숫자가 아니거나 음수인 slack, 값이
    빠진 옵션은 종료 코드 2다. [`TraceMergeMainTest#badScheduleArgumentsAreRejected`]
  - 030-8: Given 없거나 처음부터 읽을 수 없는 모양 exec, 형식이 틀린 구간 줄, When 병합하면, Then 건너뛰고
    나머지를 병합하며 건너뛴 개수를 센다. [`ScheduledWindowMergerTest#missingOrCorruptShapeExecIsSkipped`,
    `#malformedWindowLines`]
  - 030-9: Given 앞부분은 정상이고 뒤가 깨진 모양 exec, When 병합하면, Then 그 exec의 내용은 하나도 들어가지
    않는다. [`ScheduledWindowMergerTest#aShapeThatFailsHalfwayLeavesNothingBehind`]
  - 030-10: Given 색인이 이미 지운 범위(`#dropped-before`)에 걸친 구간, When 병합하면, Then 그런 구간의 수를
    세고, 남아 있는 것은 병합한다. [`ScheduledWindowMergerTest#windowBehindTheRetainedIndexIsReported`]
  - 030-11: Given 일찍 시작해 오래 이어진 구간과 짧은 구간 수백 개가 순서 없이 섞인 색인, When 병합하면, Then
    정렬·탐색으로 바꾼 뒤에도 겹치는 구간을 빠짐없이 찾는다.
    [`ScheduledWindowMergerTest#aLongEarlyIntervalIsFoundAmongManyShortOnes`]
  - 030-12: Given 읽을 수 없는 색인 세그먼트 하나와 정상 세그먼트 둘, When 병합하면, Then 정상 세그먼트의 모양은
    병합되고 읽지 못한 세그먼트 수를 센다. [`ScheduledWindowMergerTest#anUnreadableIndexSegmentDoesNotStopTheOthers`]
  - 030-14: Given 쓸 수 없는 테스트 exec 하나, When CLI를 실행하면, Then 나머지 테스트는 쓰고 종료 코드는 1이다.
    [`TraceMergeMainTest#anUnwritableTestExecIsExitCode1`]
  - 030-13: Given 색인을 읽을 수 없는 서비스와 정상 서비스, When CLI를 실행하면, Then 정상 서비스는 병합되고 종료 코드는
    3이다. 읽지 못한 것이 없으면 0이다. [`TraceMergeMainTest#unreadableScheduledCoverageIsExitCode3`]
- 검증 레벨: Forked E2E(030-1), Unit(CLI `run` 진입점 포함)
- 테스트로 고정하지 않은 것: 건너뛴 개수가 CLI의 요약 줄에 찍히는 것(개수 자체는 030-8·030-10·031이
  확인한다), 그리고 큰 색인에서의 소요 시간(시간을 단언하는 테스트는 실행 환경에 따라 흔들려서 넣지 않았다.
  030-11은 결과가 맞는지만 본다).

#### BSA-REQ-031 — 병합 CLI의 경로 안전

- 유형: Non-functional
- 우선순위: Must
- 설명: 리포트 시점 병합은 `testId`와 색인의 exec 이름을 `TestKeys.isSafeExternalKey`로 검사한다. 위반한
  줄은 건너뛰고 개수를 센다.
- 수용기준:
  - 031-1: Given `../`가 든 testId, When 구간 파일을 읽으면, Then 그 줄은 건너뛰고 리포트 디렉터리 밖에 아무
    파일도 생기지 않는다. [`ScheduledWindowMergerTest#unsafeTestIdsAreRejectedWhenReadingWindows`]
  - 031-2: Given `../`가 든 exec 이름이 적힌 색인, When 병합하면, Then `_scheduled/` 밖의 파일을 읽지 않고 그
    줄은 건너뛴다. [`ScheduledWindowMergerTest#unsafeExecNameInTheIndexIsSkipped`]
- 검증 레벨: Unit

#### BSA-REQ-032 — 테스트킷의 테스트 구간 기록

- 유형: Functional
- 우선순위: Must
- 설명: 테스트킷은 `-Dpjacoco.test-windows=<디렉터리>`가 있으면 스케줄 귀속 대상 테스트의
  `시작<TAB>끝<TAB>testId`를 JVM별 파일 `windows-<jvm>.tsv`에 덧붙인다. 제어 URL이 없어도 동작한다.
  구간 파일에 남는 것은 `Pjacoco.start(testId, shardId, true)`로 시작해 `Pjacoco.stop`으로 끝난 테스트뿐이다
  (블랙박스 확장의 `@CoversScheduled`가 이 경로다). 인-프로세스 경로는 에이전트가 직접 병합하므로 구간 파일을
  쓰지 않고, `scheduleAttribution=all`로만 대상이 된 표시하지 않은 테스트도 구간 파일에는 없다.
- 수용기준:
  - 032-1: Given 프로퍼티와 표시한 테스트, When 테스트가 끝나면, Then 그 JVM의 파일에 한 줄이 생긴다(제어 URL이
    없어도). 그 파일을 병합 CLI가 읽는다. [`PjacocoWindowsTest#windowIsWrittenWithoutAControlUrl`,
    `BatchAndScheduleForkedE2E#reportTimeMergeTakesRealAgentOutputAndARealTestkitWindow`]
  - 032-2: Given 병렬로 도는 표시한 테스트들, When 끝나면, Then 각자 온전한 한 줄을 가지며 시작·끝이 자기 것이다.
    [`PjacocoWindowsTest#parallelTestsWriteWholeLinesWithMatchingPairs`]
  - 032-3: Given 탭, 개행, 캐리지 리턴이 든 testId, When 끝나면, Then 쓰지 않는다.
    [`PjacocoWindowsTest#testIdWithATabOrNewlineIsNotWritten`]
  - 032-4: Given 프로퍼티가 없거나 표시하지 않은 테스트, When 끝나면, Then 아무것도 쓰지 않는다. 같은 테스트를
    두 번 stop해도 줄은 하나다. [`PjacocoWindowsTest#withoutThePropertyNoWindowIsWritten`,
    `#stopWithoutAScheduledStartWritesNothingAndASecondStopWritesNothingMore`, `#plainTestSendsNoFlagAndWritesNoWindow`]
- 검증 레벨: Unit, Forked E2E(032-1)

### 5. 호환과 안전

#### BSA-REQ-040 — 기본 설정에서 기존 동작 유지

- 유형: Non-functional
- 우선순위: Must
- 설명: `testKeyHeader`와 `scheduleCapture`를 쓰지 않는 설정에서 동작이 이전과 같다. 기존 테스트는
  `KNOWN_KEYS` 개수(26 → 29)를 고정한 테스트 한 건의 기대값을 빼고는 수정 없이 통과한다. 요청·probe마다 도는
  경로는 바뀌지 않는다(`HotPathGuardTest`의 해시가 그대로다).
- 수용기준:
  - 040-1: Given 새 옵션을 주지 않은 에이전트, When 기존 스위트 전체를 돌리면, Then 모두 통과한다.
    [전체 회귀: 아래 "검증 기록"의 명령. `HotPathGuardTest` 포함]
  - 040-2: Given 두 옵션 없이 띄운 자식 JVM, When 같은 시나리오를 돌리면, Then `_scheduled/`가 없고 스케줄·배치
    커버리지가 어느 테스트에도 들어가지 않는다.
    [`BatchAndScheduleForkedE2E#withoutTheOptionsTheSameCoverageReachesNoTest`]
  - 040-3: Given 스케줄 귀속이 연결되지 않은 레지스트리, When 테스트가 stop되면, Then exec와 사이드카가 이전과
    같다. [`ScheduledAttributionTest#withoutAttributionStopIsUnchanged`]
- 검증 레벨: Forked E2E, 전체 회귀, Unit
- 알아 둘 것: `testKeyHeader`를 이미 쓰던 사용자는 이 버전부터 배치 리스너가 함께 위빙된다(BSA-REQ-001).
  strict 모드에서 등록된 키가 하나도 없는 배치는 차단된다(BSA-REQ-004). 끄는 옵션은 따로 없다.

#### BSA-REQ-041 — 애플리케이션으로 예외를 던지지 않음

- 유형: Non-functional
- 우선순위: Must
- 설명: 새 advice와 recorder는 어떤 경우에도 애플리케이션 스레드로 예외를 던지지 않는다. 위빙 실패는 경고
  후 계속한다.
- 수용기준:
  - 041-1: Given 쓸 수 없는 출력 디렉터리, When 스케줄 실행이 끝나면, Then 잡은 예외 없이 끝난다.
    [`ScheduledRunRecorderTest#unwritableOutputDoesNotThrow`]
  - 041-2: Given 스케줄 위빙에 실패한 클래스, When 실패가 보고되면, Then 클래스당 한 번, 최대 20개 클래스까지 경고가
    남고(여러 클래스가 동시에 실패해도 20개), 보고 자체는 예외를 던지지 않는다.
    [`ScheduleWeaveFailuresTest` 4건]
  - 041-3: Given 순회할 수 없는 배치 인자나 헤더를 읽을 수 없는 레코드, When 배치 리스너의 진입·종료 코드가
    돌면, Then 예외를 던지지 않는다. [`MessagingBatchAdviceTest#aBatchThatCannotBeReadIsLeftAlone`]
  - 041-4: Given 메서드·대상·잡 정보를 읽을 수 없는 스케줄 실행 객체, When 실행 이름을 만들면, Then 예외 없이
    클래스 이름을 쓴다. 시작하지 않은 실행의 종료 호출도 아무 일 없이 끝난다. [`ScheduleAdviceNamesTest` 3건]
- 검증 레벨: Unit
- 범위: 클래스별 실패 경고는 스케줄 위빙에만 있다. 배치 리스너 위빙은 기존 메시징 위빙과 같은 설정이라
  변환에 실패한 클래스를 따로 알리지 않는다(설계 7장 "다른 위빙의 같은 위험").
- 테스트로 고정하지 않은 것: 변환에 실제로 실패하는 클래스를 만들어 "경고가 남고 애플리케이션은 계속 돈다"를
  보는 통합 테스트. 변환을 일부러 실패시키는 타입을 안정적으로 만들기 어려워서, 보고 코드(041-2)와 그 보고
  코드를 에이전트에 붙이는 한 줄(`.with(new WeaveFailures())`, Inspection)로 나눠 확인했다. 같은 원인(다른
  에이전트가 덧붙인 인터페이스)으로 위빙이 통째로 빠지던 결함의 회귀는 `ScheduleWeaveIT#jobWithAnInterfaceThatHasNoClassFileIsWoven`과
  `ScheduledRunOtelE2E`가 잡는다.

#### BSA-REQ-042 — 구버전 에이전트와의 호환

- 유형: Non-functional
- 우선순위: Must
- 설명: 구버전 에이전트에 `claimScheduled`가 없어도 테스트킷의 인-프로세스 활성화(`isReady`/`activate`/
  `deactivate`)는 그대로 동작한다.
- 수용기준:
  - 042-1: Given `claimScheduled`가 없는 제어 클래스, When 테스트킷이 메서드를 찾으면, Then 나머지 세 메서드는 쓸
    수 있다. 지금의 제어 클래스에서는 넷 다 찾는다.
    [`InProcessBridgeTest#anOlderAgentWithoutClaimScheduledKeepsItsContractMethods`, `#aCurrentAgentExposesClaimScheduled`]
  - 042-2: Given 계약 메서드(`activate` 등)가 없는 제어 클래스, When 찾으면, Then 인-프로세스 경로 전체가 꺼진다.
    [`InProcessBridgeTest#aMissingContractMethodStillDisablesTheBridge`]
  - 042-3: Given 에이전트가 없는 JVM, When `claimScheduled`를 부르면, Then 아무 일도 하지 않고 예외도 없다.
    [`InProcessBridgeTest#claimScheduledIsANoOpAndNeverThrowsWhenAbsent`]
- 검증 레벨: Unit
- 테스트로 고정하지 않은 것: 새 테스트킷이 보내는 `&scheduled=true`를 구버전 에이전트의 제어 엔드포인트가
  무시한다는 것. 그 엔드포인트는 쿼리를 이름으로 꺼내 쓰고 모르는 이름은 보지 않는다(Inspection, v3.0.0의
  `ControlEndpoint`).

### 6. 빌드 플러그인의 옵션 전달과 진단 (2026-12-23 추가)

독푸딩에서 README만 읽은 사용자가 빌드 플러그인으로는 `scheduleCapture`를 켤 수 없었고, 켜지 않은 채 표시한
테스트는 아무 신호 없이 스케줄 커버리지를 받지 못했다(아래 "검증 기록"). 그 두 가지를 요구사항으로 올린다.
BSA-REQ-024는 이 절을 리뷰하면서 추가했다(같은 종류의 조용한 설정 실수).

#### BSA-REQ-023 — 캡처가 꺼진 에이전트에서 표시하면 경고

- 유형: Functional
- 우선순위: Must
- 설명: `scheduleCapture` 없이 시작한 에이전트에서 실행 중인 테스트가 스케줄 커버리지를 받겠다고 표시하면
  (`@CoversScheduled`, `start?scheduled=true`, `CoverageControl.claimScheduled`), 에이전트가 원인과 고치는 방법을
  담은 경고를 JVM당 한 번 남긴다. 표시 요청의 결과(응답 코드, 반환값)는 이전과 같다.
- 수용기준:
  - 023-1: Given 스케줄 귀속이 연결되지 않은 레지스트리와 실행 중인 테스트 둘, When 두 테스트가 차례로 표시하면,
    Then `scheduleCapture=true`를 든 경고가 한 줄만 남고 두 호출 모두 `true`를 돌려준다.
    [`ScheduledClaimWithoutCaptureTest#aClaimWithoutCaptureIsWarnedOncePerJvm`]
  - 023-2: Given 스케줄 귀속이 연결된 레지스트리, When 테스트가 표시하면, Then 경고가 없다.
    [`ScheduledClaimWithoutCaptureTest#aClaimWithCaptureIsNotWarned`]
  - 023-3: Given 실행 중이 아닌 testId, When 표시하면, Then `false`를 돌려주고 경고가 없다.
    [`ScheduledClaimWithoutCaptureTest#aClaimForAnUnknownTestIsNotWarned`]
  - 023-4: Given `scheduleCapture=true`로 시작했지만 귀속이 아직 연결되지 않은 레지스트리(에이전트 시작 중), When
    테스트가 표시하면, Then 경고가 없다.
    [`ScheduledClaimWithoutCaptureTest#aClaimBeforeAConfiguredCaptureIsWiredIsNotWarned`]
  - 023-5: Given `scheduleCapture` 없는 제어 엔드포인트, When `start?…&scheduled=true`를 두 테스트로 부르면, Then 둘 다
    200이고 경고는 한 줄이다. 그 뒤의 `stop`도 200이다.
    [`ControlEndpointTest#aScheduledStartWithoutCaptureAnswers200AndIsWarnedOnce`]
  - 023-6: Given `scheduleCapture` 없이 띄운 자식 JVM에서 표시한 테스트가 둘, When 자식이 끝나면, Then 자식의 로그에
    그 경고가 정확히 한 줄 있다. [`BatchAndScheduleForkedE2E#aClaimWithoutCaptureIsWarnedOnce`]
  - 023-7: Given `scheduleCapture=true`로 띄운 같은 자식, When 끝나면, Then 로그에 그 경고가 없다.
    [`BatchAndScheduleForkedE2E#scheduledRunsAndBatchesAreAttributed`]
- 검증 레벨: Forked E2E, Unit
- 범위: 경고는 에이전트가 도는 JVM의 stderr에 남는다. 블랙박스 구성에서 테스트 JVM 쪽에는 신호가 없다.
- 테스트로 고정하지 않은 것: 경고가 난 테스트의 exec·사이드카가 이전과 같다는 것. 변경은 로그 한 줄을 더하는 것뿐이고
  표시 플래그를 세우는 코드는 그대로다(Inspection, `TestStoreRegistry.claimScheduled`). 023-4의 실제 시작 순서
  (`Bootstrap`이 제어 엔드포인트를 열기 전에 `scheduleCaptureConfigured()`를 부른다)도 Inspection이다. 그 구간은
  premain 안의 수 밀리초라 밖에서 안정적으로 맞출 수 없다.

#### BSA-REQ-024 — 캡처 없이 준 스케줄 옵션 경고

- 유형: Functional
- 우선순위: Must
- 설명: `scheduleAttribution`이나 `scheduleCoalesceGapMillis`를 `scheduleCapture=true` 없이 주면 에이전트가 시작할 때
  그 옵션이 효과가 없다고 경고한다. `scheduleAttribution=all`만 준 설정은 표시하는 테스트가 없어 BSA-REQ-023의
  경고도 나지 않으므로, 이 경고가 없으면 아무 신호가 없다.
- 수용기준:
  - 024-1: Given 두 옵션 중 하나를 `scheduleCapture` 없이(또는 `scheduleCapture=false`와 함께) 준 인자, When 옵션을
    읽으면, Then 그 옵션 이름과 `scheduleCapture=true`를 든 경고가 하나 있다.
    [`AgentOptionsScheduleTest#aScheduleOptionWithoutCaptureIsReported`]
  - 024-2: Given 두 옵션을 모두 `scheduleCapture` 없이 준 인자, When 읽으면, Then 두 이름을 든 경고가 하나다.
    [`AgentOptionsScheduleTest#bothScheduleOptionsWithoutCaptureGiveOneWarning`]
  - 024-3: Given 스케줄 옵션이 없는 인자, 또는 `scheduleCapture=true`와 함께 준 인자, When 읽으면, Then 경고가 없다.
    [`AgentOptionsScheduleTest#scheduleOptionsWithCaptureAreNotReported`]
- 검증 레벨: Unit
- 알아 둘 것: 캡처가 꺼져 있으면 두 옵션의 값 검사(BSA-REQ-014·021의 "잘못된 값 경고")는 하지 않고 이 경고만 낸다.
  어차피 쓰이지 않는 값이다. 옵션 경고가 시작 로그에 찍히는 것은 기존 동작이다(`AgentOptionsParseWarningsTest`).

#### BSA-REQ-050 — Gradle 플러그인의 에이전트 옵션 전달

- 유형: Functional
- 우선순위: Must
- 설명: `pjacoco { agentOptions.put("이름", "값") }`으로 준 옵션이 플러그인이 만드는 에이전트 인자에 `,이름=값`으로
  붙는다. `attachTo` 태스크에 주입되는 인자와 `pjacoco.agentJvmArg`가 같은 값을 쓴다. 붙는 순서는 이름 순이라
  같은 설정은 같은 인자를 만든다. `agentOptions`가 비어 있으면 인자는 이전과 같다.
- 수용기준:
  - 050-1: Given `agentOptions`에 `commitSha=abc123`을 준 소비자 빌드와 실제 에이전트, When `attachTo` 태스크가 돌면,
    Then 그 JVM의 에이전트가 쓴 `manifest.json`의 `commitSha`가 `abc123`이다.
    [`PjacocoAgentOptionsFunctionalTest#agentOptionsReachTheAgentOfAnAttachedTask`]
  - 050-2: Given 옵션 둘을 이름 역순으로 넣은 설정, When 인자를 만들면, Then 기존 옵션 뒤에 이름 순으로 붙는다.
    [`PjacocoArgsTest#agentOptionsAreAppendedInNameOrder`]
  - 050-3: Given 옵션이 없는(비었거나 null인) 설정, When 인자를 만들면, Then 이전과 글자까지 같다.
    [`PjacocoArgsTest#withoutAgentOptionsTheArgumentIsUnchanged`]
  - 050-4: Given `agentOptions`를 준 소비자 빌드, When 빌드 스크립트가 `pjacoco.agentJvmArg`를 읽어 찍으면, Then 그
    값이 `,commitSha=abc123`으로 끝난다(별도 서버에 넘기는 인자).
    [`PjacocoAgentOptionsFunctionalTest#agentJvmArgPropertyCarriesAgentOptions`]
  - 050-5: Given 확장에 옵션을 넣은 프로젝트, When 플러그인의 인자 조립 함수를 부르면, Then 옵션이 들어 있다.
    [`PjacocoPluginTest#theComposedArgumentCarriesAgentOptions`]
  - 050-6: Given 한 번 돈 소비자 빌드, When `agentOptions`의 값만 바꿔 다시 돌리면, Then `attachTo` 태스크가
    `UP-TO-DATE`가 아니라 다시 돌고 `manifest.json`에 새 값이 남는다.
    [`PjacocoAgentOptionsFunctionalTest#changingAnAgentOptionReRunsTheTask`]
  - 050-7: Given 값을 provider로 준 옵션, When 인자를 만들면, Then 그때의 provider 값이 붙는다.
    [`PjacocoPluginTest#anAgentOptionGivenAsAProviderIsResolved`]
- 검증 레벨: 기능 테스트(Gradle TestKit으로 실제 소비자 빌드와 실제 에이전트를 돌린다), Unit

#### BSA-REQ-051 — Maven 플러그인의 에이전트 옵션 전달

- 유형: Functional
- 우선순위: Must
- 설명: `<configuration><agentOptions><이름>값</이름></agentOptions></configuration>`으로 준 옵션이
  `prepare-agent`가 만드는 `pjacoco.argLine`의 에이전트 인자에 `,이름=값`으로, 이름 순으로 붙는다. 비어 있으면
  인자는 이전과 같다.
- 수용기준:
  - 051-1: Given 옵션 둘, When 옵션 문자열을 만들면, Then 기존 옵션 뒤에 이름 순으로 붙는다.
    [`PrepareAgentOptionsTest#agentOptionsAreAppendedInNameOrder`]
  - 051-2: Given 옵션이 없는 설정, When 옵션 문자열을 만들면, Then 이전과 같다.
    [`PrepareAgentOptionsTest#withoutAgentOptionsTheStringIsUnchanged`]
  - 051-3: Given `agentOptions`를 준 goal, When `prepare-agent`를 실행하면, Then 프로젝트 속성 `pjacoco.argLine`의
    에이전트 인자가 그 옵션으로 끝난다. [`PrepareAgentOptionsTest#theGoalPutsAgentOptionsIntoTheArgLine`]
  - 051-4: Given `agentOptions`에 `commitSha`를 준 `samples/maven-sample`과 실제 에이전트, When `mvn test`가 돌면,
    Then `target/pjacoco/manifest.json`의 `commitSha`가 그 값이다.
    [CI `maven-sample` 작업의 확인 단계(JDK 11·17·21). 로컬 실행은 "검증 기록"의 2026-12-23 항목]
- 검증 레벨: 샘플 E2E(CI 스크립트 확인), Unit

#### BSA-REQ-052 — 받지 않는 옵션 이름과 값

- 유형: Functional
- 우선순위: Must
- 설명: 두 플러그인은 `agentOptions`에서 다음을 받지 않고, 어느 옵션이 왜 안 되는지 말하며 빌드를 실패시킨다.
  (1) 플러그인 설정이 직접 다루는 이름: `destfile`, `destdir`, `port`, `includes`, `excludes`, `aggregate`,
  `aggregateFile`, `junit4Auto`. (2) 영문자로 시작하는 영숫자가 아닌 이름. (3) 비어 있거나 `,`·공백·제어 문자·
  따옴표(`"`, `'`)가 들었거나 `\`로 끝나는 값. (4) Gradle에서 값이 정해지지 않은 옵션(값 없는 provider). 그 밖의 이름은 에이전트가 아는지 따지지 않고 넘긴다(모르는 이름은 에이전트가 경고한다).
- 수용기준 (Gradle):
  - 052-1: Given (1)의 이름 여덟 개 각각, When 인자를 만들면, Then 그 이름을 든 예외가 난다. `destdir`은 대신 쓸
    설정으로 `destfile`을 알려 준다. [`PjacocoArgsTest#aNameThePluginOwnsIsRejected`]
  - 052-2: Given (2)의 이름(빈 이름, `-`·`=`·`,`·공백이 든 이름, 숫자로 시작하는 이름), When 인자를 만들면, Then 그
    이름을 든 예외가 난다. [`PjacocoArgsTest#aMalformedNameIsRejected`]
  - 052-3: Given (3)의 값(빈 값, null, 쉼표, 공백, 탭, 줄바꿈, 제어 문자 U+0001·U+007F, 따옴표 둘, `\`로 끝나는 값), When 인자를
    만들면, Then 옵션 이름을 든 예외가 난다. [`PjacocoArgsTest#aValueThatWouldBreakTheArgumentIsRejected`]
  - 052-4: Given 에이전트가 모르는 이름, When 인자를 만들면, Then 그대로 붙는다.
    [`PjacocoArgsTest#aNameTheAgentMayNotKnowIsPassedThrough`]
  - 052-5: Given `agentOptions`에 `port`를 준 소비자 빌드, When `attachTo` 태스크를 돌리면, Then 빌드가 실패하고
    출력에 `port`와 대신 쓸 설정이 나온다.
    [`PjacocoAgentOptionsFunctionalTest#anOptionThePluginOwnsFailsTheBuild`]
  - 052-11: Given 옵션 둘 중 하나의 값이 값 없는 provider(넘기지 않은 Gradle 속성)인 설정, When 인자를 만들면, Then
    `agentOptions`를 든 예외로 실패한다. 다른 옵션만 붙은 인자가 만들어지지 않는다.
    [`PjacocoPluginTest#anAgentOptionWithoutAValueFailsInsteadOfDroppingTheOthers`]
- 수용기준 (Maven. 같은 경우를 같은 값으로 본다):
  - 052-6: 052-1과 같다. 대신 쓸 파라미터는 `<destfile>`처럼 알려 준다.
    [`PrepareAgentOptionsTest#aNameThePluginOwnsIsRejected`]
  - 052-7: 052-2와 같다. [`PrepareAgentOptionsTest#aMalformedNameIsRejected`]
  - 052-8: 052-3과 같다. [`PrepareAgentOptionsTest#aValueThatWouldBreakTheArgumentIsRejected`]
  - 052-9: 052-4와 같다. [`PrepareAgentOptionsTest#aNameTheAgentMayNotKnowIsPassedThrough`]
  - 052-10: Given `agentOptions`에 `port`를 준 goal, When `prepare-agent`를 실행하면, Then `port`와 `<port>`를 든
    `MojoExecutionException`으로 실패하고 `pjacoco.argLine`은 설정되지 않는다.
    [`PrepareAgentOptionsTest#theGoalFailsTheBuildForAnOptionThePluginOwns`]
- 검증 레벨: 기능 테스트, Unit
- 알아 둘 것: `control`과 `address`는 받는다. 플러그인에 그 설정이 없어 달리 줄 방법이 없기 때문이다(순수
  인-프로세스 사용자의 `control=false`). 플러그인이 테스트 JVM에 주는 제어 주소는 `127.0.0.1:<port>`로 고정이므로,
  `control=false`나 loopback이 아닌 `address`를 주면 그 주소로는 닿지 않는다(설계 13.2).
- 테스트로 고정하지 않은 것: 실제 `mvn` 실행에서 빌드가 실패로 끝나는 것. goal의 `execute()`가 던지는 것까지를
  본다(052-10). Maven이 `MojoExecutionException`을 빌드 실패로 다루는 것은 Maven의 동작이다.

### 7. 남은 항목 (2026-12-23 추가)

#### BSA-REQ-007 — 거부한 테스트 키의 경고

- 유형: Functional / 우선순위: Must
- 설명: 밖에서 온 테스트 키를 거부하면 무엇이 왜 거부됐는지 한 줄 경고한다(종류마다 20줄까지). 키는 제어 문자를
  바꾸고 120자까지만 찍는다. 귀속과 `unsafeTestKeys`·`rejected` 집계는 그대로다.
- 수용기준:
  - 007-1: Given 경로처럼 생긴 키(줄바꿈 포함)를 실은 메시지와 배치, When 리스너가 불리면, Then 각각 한 줄씩 경고가
    남고 키의 줄바꿈이 로그 줄을 나누지 않는다. [`RefusedKeyWarningTest#aPathLikeKeyIsReported`]
  - 007-2: Given 이미 끝난 테스트의 키, When 메시지가 오면, Then "시작하지 않았거나 이미 끝났다"는 경고가 남는다.
    [`RefusedKeyWarningTest#aKeyWithoutARunningTestIsReported`]
- 검증 레벨: Unit

#### BSA-REQ-025 — `scheduled` 값 검사

- 유형: Functional / 우선순위: Must
- 수용기준:
  - 025-1: Given `scheduled`가 `true`/`false`(대소문자 무관)가 아닌 `start` 요청, When 보내면, Then 400이고 테스트가
    시작되지 않는다. 값이 `true`이면 표시되고, 없으면 이전과 같다.
    [`ControlEndpointTest#anUnknownScheduledValueIs400AndStartsNothing`]
- 검증 레벨: Unit(실제 HTTP)

#### BSA-REQ-026 — JUnit 4의 스케줄 표시

- 유형: Functional / 우선순위: Must
- 설명: `io.pjacoco.testkit.junit4.CoversScheduled`를 메서드·클래스·상위 클래스·바깥 클래스에 붙인 JUnit 4 테스트는
  스케줄 커버리지를 받는다. `PjacocoRule`, `PjacocoInProcessRule`, 에이전트의 자동 처리가 모두 이 표시를 본다.
- 수용기준:
  - 026-1: Given `PjacocoRule`과 네 위치의 표시, When 테스트가 시작되면, Then `start` 요청에 `scheduled=true`가 있고
    표시 없는 테스트에는 없다. [`PjacocoRuleTest#aMarkedTestIsStartedWithScheduled`]
  - 026-2: Given `PjacocoInProcessRule`, When 표시한 테스트가 시작되면, Then activate 뒤에 claimScheduled를 부른다. 표시
    없는 테스트는 부르지 않는다. [`PjacocoInProcessScheduledClaimTest` 2건]
  - 026-4: Given 에이전트의 자동 처리와 네 위치의 표시, When 테스트가 시작되면, Then 표시한 테스트만 표시된다.
    [`RunLeafAdviceTest#theMarkIsFoundInAllFourPlaces`]
  - 026-3: Given 룰 없는 소비자 빌드와 실제 에이전트, When 표시한 테스트가 돌면, Then 표시가 에이전트에 닿는다(캡처를
    끈 에이전트의 BSA-REQ-023 경고로 확인).
    [`PjacocoJUnit4InProcessFunctionalTest#zeroTouchReportsResultsAndHonoursTheScheduledMark`]
- 검증 레벨: 기능 테스트, Unit

#### BSA-REQ-027 — JUnit 4 자동 처리의 결과

- 유형: Functional / 우선순위: Should
- 수용기준:
  - 027-1: Given 룰 없는 JUnit 4 테스트(통과·실패·가정 실패), When 끝나면, Then 사이드카 `result`가 각각 `passed`·
    `failed`·`skipped`다(이전에는 모두 `unknown`). [`PjacocoJUnit4InProcessFunctionalTest`의 같은 테스트]
  - 027-2: Given 테스트 안에서 JUnit을 다시 돌려 실패를 확인하는 통과 테스트, When 끝나면, Then `result`는 `passed`다.
    [`RunLeafAdviceTest#anInnerFailureIsNotTheOuterResult`, 위 기능 테스트의 `runsAnInvalidClass`]
- 검증 레벨: 기능 테스트

#### BSA-REQ-033 — 병합 exec의 세션 시각

- 유형: Functional / 우선순위: Should
- 수용기준:
  - 033-1: Given 시각이 다른 trace exec 둘, When 한 테스트로 병합하면, Then 세션이 가장 이른 시작부터 가장 늦은 끝까지다.
    [`TraceMergeMainTest#theMergedSessionSpansItsInputs`]
  - 033-2: Given 테스트의 구간들, When 스케줄 커버리지를 병합하면, Then 세션이 그 구간들과 이미 있던 세션을 덮는다.
    [`ScheduledWindowMergerTest#theSessionCoversTheWindows`]
- 검증 레벨: Unit

#### BSA-REQ-043 — 앱의 로깅 구성과 무관한 계측

- 유형: Non-functional / 우선순위: Must
- 설명: 계측된 클래스의 초기화는 앱이 `java.util.logging`을 어떻게 구성하든 실패하지 않는다. JDK 클래스를 통로로 쓸 수
  없는 JVM에서만 이전 방식으로 돌아가고 그 사실을 경고한다.
- 수용기준:
  - 043-1: Given 실제 에이전트를 붙인 자식 JVM, When 레벨 초기화, `LogManager.reset()`, 둘 다, 로거를 받지 않는
    LogManager, 컨텍스트 로더별 LogManager, 기본 LogManager에서 클래스를 처음 쓰면, Then 앱이 정상 종료하고 그 클래스가
    커버리지에 있으며 경고가 없다. [`LoggingConfigForkedE2E` 6건]
  - 043-2: Given `Instrumentation` 없이 시작, When 런타임을 만들면, Then 이전 방식이 시작되고 경고가 있다.
    [`ProbeRuntimesTest#withoutAUsableJdkClassTheLoggerRuntimeIsStartedAndReported`]
- 검증 레벨: Forked E2E, Unit

## 추적 매트릭스

- 테스트는 `@DisplayName`의 `BSA-REQ-0XX:`로 찾는다. 한 테스트가 여러 요구사항을 검증하면
  `BSA-REQ-0AA/0BB:`로 적고, 아래 건수에는 각 요구사항에 한 번씩 센다.
- 테스트 위치: `agent/src/test`(Unit), `agent/src/integrationTest`(Integration, 그리고 `@Tag("e2e")`가 붙은
  Forked E2E), `agent/src/otelE2e`(OTel Forked E2E), `testkit-core/src/test`, `testkit-junit5/src/test`,
  `gradle-plugin/src/test`(BSA-REQ-026·027·050·052), `maven-plugin/src/test`(BSA-REQ-051·052),
  `testkit-junit4/src/test`(BSA-REQ-026).
  플러그인과 JUnit 4 쪽은 `./gradlew :gradle-plugin:test :testkit-junit4:test`와 `mvn -f maven-plugin/pom.xml test`로 돌린다.
- 다시 돌리는 명령:
  `./gradlew :agent:test :agent:integrationTest :agent:e2eTest :agent:otelWeaveE2e :testkit-core:test :testkit-junit5:test`.
  `BatchAndScheduleForkedE2E`는 `:agent:e2eTest`에서, `ScheduledRunOtelE2E`는 `:agent:otelWeaveE2e`에서 돈다.

| REQ-ID | 요구사항 | 수용 테스트 (건수) | Level | Status |
|---|---|---|---|---|
| BSA-REQ-001 | 배치 리스너 위빙 | `MessagingWeaveIT` (6) | Integration | 🟢 green |
| BSA-REQ-002 | 키가 하나인 배치 | `BatchAndScheduleForkedE2E` (1), `MessagingBatchAdviceTest` (2) | Forked E2E, Unit | 🟢 green |
| BSA-REQ-003 | 키가 섞인 배치의 공유 귀속 | `BatchAndScheduleForkedE2E` (1), `MessagingWeaveIT` (1), `MessagingBatchAdviceTest` (4), `TestStoreMergeTest` (2), `MetricsTest` (1) | Forked E2E, Integration, Unit | 🟢 green |
| BSA-REQ-004 | 귀속하지 않는 배치 | `MessagingBatchAdviceTest` (3) | Unit | 🟢 green |
| BSA-REQ-005 | 공유 귀속 중의 테스트 종료 | `MessagingBatchAdviceTest` (2), `TestStoreMergeTest` (1), `EvictionDuringSharedBatchTest` (2), `SharedBatchEndVersusCloseTest` (2) | Unit | 🟢 green |
| BSA-REQ-006 | 중첩된 배치 리스너 | `MessagingBatchAdviceTest` (1) | Unit | 🟢 green |
| BSA-REQ-007 | 거부한 테스트 키의 경고 | `RefusedKeyWarningTest` (2) | Unit | 🟢 green |
| BSA-REQ-010 | 스케줄 진입점 위빙 | `ScheduleWeaveIT` (6), `AgentOptionsScheduleTest` (1) | Integration, Unit | 🟢 green |
| BSA-REQ-011 | 실행 전용 store를 만드는 조건 | `ScheduleWeaveIT` (4), `ScheduledRunRecorderTest` (6) | Integration, Unit | 🟢 green |
| BSA-REQ-012 | 레지스트리에 부담을 주지 않음 | `ScheduledRunRecorderTest` (2), `ScheduleWeaveIT` (1) | Unit, Integration | 🟢 green |
| BSA-REQ-013 | 모양별 exec | `ScheduledRunRecorderTest` (3), `ScheduleNamesTest` (4), `ShapeHasherTest` (4), `ExecWriterAttributionFieldsTest` (2) | Unit | 🟢 green |
| BSA-REQ-014 | 실행 구간 색인 | `ScheduledRunRecorderTest` (7), `AgentOptionsScheduleTest` (1) | Unit | 🟢 green |
| BSA-REQ-015 | 모양 수 상한 | `ScheduledRunRecorderTest` (2), `MetricsTest` (1) | Unit | 🟢 green |
| BSA-REQ-016 | 실행 종료와 테스트 종료의 경합 | `ScheduledRunRecorderTest` (2) | Unit + Inspection | 🟢 green |
| BSA-REQ-017 | 색인 파일의 크기 제한 | `ScheduledRunRecorderTest` (2) | Unit | 🟢 green |
| BSA-REQ-018 | 색인 쓰기 실패의 복구 | `ScheduledRunRecorderTest` (1) | Unit | 🟢 green |
| BSA-REQ-020 | 테스트 종료 시 병합 | `BatchAndScheduleForkedE2E` (1), `ScheduledRunOtelE2E` (1), `ScheduleWeaveIT` (1), `ScheduledAttributionTest` (6) | Forked E2E, Integration, Unit | 🟢 green |
| BSA-REQ-021 | 귀속 대상 | `ScheduledAttributionTest` (6), `IdleFlushTakesNoScheduledRunsTest` (1), `ControlEndpointTest` (1), `CoverageControlTest` (1), `AgentOptionsScheduleTest` (1), `PjacocoExtensionTest` (3), `PjacocoInProcessScheduledClaimTest` (3), `PjacocoWindowsTest` (2) | Unit | 🟢 green |
| BSA-REQ-022 | 사이드카 기록 | `ScheduledAttributionTest` (1), `ExecWriterAttributionFieldsTest` (2), `MetricsTest` (1) | Unit | 🟢 green |
| BSA-REQ-023 | 캡처가 꺼진 에이전트에서 표시하면 경고 | `BatchAndScheduleForkedE2E` (2), `ScheduledClaimWithoutCaptureTest` (4), `ControlEndpointTest` (1) | Forked E2E, Unit | 🟢 green |
| BSA-REQ-024 | 캡처 없이 준 스케줄 옵션 경고 | `AgentOptionsScheduleTest` (3) | Unit | 🟢 green |
| BSA-REQ-025 | `scheduled` 값 검사 | `ControlEndpointTest` (1) | Unit | 🟢 green |
| BSA-REQ-026 | JUnit 4의 스케줄 표시 | `PjacocoJUnit4InProcessFunctionalTest` (1), `PjacocoRuleTest` (1), `PjacocoInProcessScheduledClaimTest` (2), `RunLeafAdviceTest` (1) | 기능 테스트, Unit | 🟢 green |
| BSA-REQ-027 | JUnit 4 자동 처리의 결과 | `PjacocoJUnit4InProcessFunctionalTest` (1), `RunLeafAdviceTest` (1) | 기능 테스트, Unit | 🟢 green |
| BSA-REQ-030 | 병합 CLI의 시간 구간 병합 | `BatchAndScheduleForkedE2E` (1), `TraceMergeMainTest` (6), `ScheduledWindowMergerTest` (13) | Forked E2E, Unit | 🟢 green |
| BSA-REQ-031 | 병합 CLI의 경로 안전 | `ScheduledWindowMergerTest` (2) | Unit | 🟢 green |
| BSA-REQ-032 | 테스트킷의 테스트 구간 기록 | `BatchAndScheduleForkedE2E` (1), `PjacocoWindowsTest` (5) | Forked E2E, Unit | 🟢 green |
| BSA-REQ-033 | 병합 exec의 세션 시각 | `TraceMergeMainTest` (1), `ScheduledWindowMergerTest` (1) | Unit | 🟢 green |
| BSA-REQ-040 | 기본 설정에서 기존 동작 유지 | `BatchAndScheduleForkedE2E` (1), `ScheduledAttributionTest` (1), 전체 회귀 | Forked E2E, 회귀, Unit | 🟢 green |
| BSA-REQ-041 | 애플리케이션으로 예외를 던지지 않음 | `ScheduleWeaveFailuresTest` (4), `ScheduleAdviceNamesTest` (3), `MessagingBatchAdviceTest` (1), `ScheduledRunRecorderTest` (1) | Unit | 🟢 green |
| BSA-REQ-042 | 구버전 에이전트와의 호환 | `InProcessBridgeTest` (4) | Unit | 🟢 green |
| BSA-REQ-043 | 앱의 로깅 구성과 무관한 계측 | `LoggingConfigForkedE2E` (6), `ProbeRuntimesTest` (1) | Forked E2E, Unit | 🟢 green |
| BSA-REQ-050 | Gradle 플러그인의 에이전트 옵션 전달 | `PjacocoAgentOptionsFunctionalTest` (3), `PjacocoArgsTest` (2), `PjacocoPluginTest` (2) | 기능 테스트, Unit | 🟢 green |
| BSA-REQ-051 | Maven 플러그인의 에이전트 옵션 전달 | `PrepareAgentOptionsTest` (3), CI `maven-sample` 확인 단계 | 샘플 E2E, Unit | 🟢 green |
| BSA-REQ-052 | 받지 않는 옵션 이름과 값 | `PjacocoAgentOptionsFunctionalTest` (1), `PjacocoArgsTest` (4), `PjacocoPluginTest` (1), `PrepareAgentOptionsTest` (5) | 기능 테스트, Unit | 🟢 green |

Coverage: 35/35 green (100%) — 대상: Must 33건, Should 2건. Could/Won't 없음, 연기한 항목 없음.
수용기준 단위로는 위 목록의 모든 기준에 테스트가 적혀 있고, 테스트로 고정하지 않은 부분은 각 요구사항의 "테스트로
고정하지 않은 것"에 이유와 함께 적었다.

## 검증 기록

위 상태는 아래 실행의 결과다.

- 브랜치: `feat/batch-scheduled-attribution`, `testseam/pjacoco` main `daf0ffe`(v3.0.0) 위. 날짜 2026-12-22.
- 환경: macOS, JDK 11.0.20(Amazon Corretto), Gradle 8.10.2. OpenTelemetry javaagent 2.11.0.
- 명령: `./gradlew :agent:test :agent:integrationTest :agent:e2eTest :agent:e2eJakartaTest :agent:e2eCondyTest
  :agent:otelWeaveE2e :testkit-core:test :testkit-junit4:test :testkit-junit5:test :testkit-restassured:test
  :legacy-relocation:check -PcondyRelease=11`.
- `ScheduledRunOtelE2E`는 건너뛰지 않고 실제로 돌아 통과했다. `:agent:otelWeaveE2e`는 OpenTelemetry
  javaagent를 의존성으로 받아 `agent/build/otel-agent/`에 두고 돈다(기본 2.11.0, `-PotelAgentVersion=`으로
  바꾼다). CI의 `gradle` 작업(JDK 11·17·21)이 이 태스크를 함께 돌리므로 020-6은 CI에서도 확인된다. 로컬에서는
  JDK 11·17·21과 OpenTelemetry javaagent 2.11.0, JDK 17과 2.34.0으로 돌렸다.
- Java 8: main 소스를 `javac --release 8`로 컴파일했고, 실제 JDK 8(Corretto 1.8.0_382)을 테스트 JVM으로 삼아
  `BatchAndScheduleForkedE2E` 3건을 돌렸다(자식 JVM도 JDK 8).
- 테스트 수와 이 브랜치에서 돌리지 못한 것은 PR 본문에 적는다.

### 2026-12-23 실행 (BSA-REQ-023·024·050·051·052 추가분)

위 2026-12-22 실행은 그날까지의 24건을 뒷받침한다. 2026-12-23에 추가한 5건과 그때 고친 코드는 아래 실행이
뒷받침한다. 기존 24건도 같은 실행에 들어 있다.

- 브랜치: `feat/plugin-agent-options`(`feat/batch-scheduled-attribution` `e736355` 위). macOS, JDK 17.0.18(Amazon
  Corretto), Maven 3.9.
- Gradle(CI `gradle` 작업과 같은 명령): `./gradlew test :agent:integrationTest :agent:e2eTest :agent:e2eJakartaTest
  :agent:e2eCondyTest :agent:otelWeaveE2e :agent:jacocoTestReport :testkit-*:verifyJarEmbedsPom
  :legacy-relocation:check -PcondyRelease=17`. 506건, 실패 0, 건너뜀 1(기존 `LegacyTramDistributedE2E`).
  `agent:test` 342, `agent:integrationTest` 56, `agent:e2eTest` 16, `agent:e2eJakartaTest` 2, `agent:e2eCondyTest` 1,
  `agent:otelWeaveE2e` 3, `gradle-plugin:test` 34, 테스트킷 네 모듈 52.
  → BSA-REQ-023(`agent:test`, `agent:e2eTest`), 024(`agent:test`), 050·052의 Gradle 쪽(`gradle-plugin:test`).
- Maven: `mvn -f maven-plugin/pom.xml install`(단위 테스트 8건, 실패 0) → BSA-REQ-051·052의 Maven 쪽.
  `mvn -f samples/maven-sample/pom.xml test` 뒤 `target/pjacoco/manifest.json`에 `"commitSha":"maven-sample"` →
  051-4. 둘 다 `-Dmaven.repo.local=<임시 디렉터리>`로 격리해 돌렸다.
- JDK 11·21과 CI의 `maven-sample` 확인 단계는 로컬에서 돌리지 않았다. PR의 CI가 돌린다.

### 독푸딩 (2026-12-23)

README만 읽은 사용자의 입장에서 기능을 써 본 기록이다. 설계 문서·소스·저장소 테스트를 보지 않는 별도 에이전트가
앱을 새로 만들어 돌렸고, 그 산출물(사이드카, `_scheduled/` 색인, `jacococli execinfo`)을 다시 열어 확인했다.
환경은 JDK 17(Corretto 17.0.18), Spring Boot 3.3.5, spring-kafka 3.2.4, 이 브랜치에서 빌드한 에이전트·테스트킷·
Gradle 플러그인이다. 자동 테스트가 아니므로 추적 매트릭스의 상태에는 넣지 않는다.

| 해 본 것 | 결과 |
|---|---|
| 별도 프로세스 Boot 앱의 `@Scheduled(fixedDelay = 300)` 잡, curl로 `start?scheduled=true`/`stop` | 표시한 테스트의 exec에 잡 클래스가 들어오고 사이드카에 `scheduledRuns`·`scheduledShapes`가 생긴다. 표시하지 않은 테스트에는 없다. `scheduleAttribution=all`에서는 표시하지 않은 테스트도 받는다 |
| Gradle 플러그인 + `@CoversScheduled`, 테스트 JVM 안의 `@SpringBootTest` | 플러그인 설정으로는 `scheduleCapture`를 켤 수 없었다. 태스크를 `attachTo`에서 빼고 `pjacoco.agentJvmArg` 뒤에 옵션을 붙여 직접 연결하니 동작했다 |
| Gradle 플러그인 + `PjacocoExtension` + `@CoversScheduled`, 서버는 별도 프로세스 | 테스트 태스크를 `attachTo`에 둔 채로는 최종 exec에 테스트 클래스만 남았다(테스트 JVM의 에이전트가 같은 이름의 파일을 썼다). 테스트 태스크에 `pjacoco.controlUrlArg`만 주면 정상이다 |
| Spring Kafka `@KafkaListener` 배치 리스너(`List<ConsumerRecord>`), 내장 브로커(EmbeddedKafka), 헤더 `x-test-id` | 두 테스트가 섞인 배치는 둘 다 받고 `sharedBatches`가 1씩 오른다. 같은 테스트만 든 배치는 그 테스트만 받는다. 끝난 테스트·`start`되지 않은 테스트·헤더 없는 레코드가 섞인 배치는 진행 중인 테스트가 전부 받는다 |
| trace 모드(Micrometer + Brave) 앱 + `TraceMergeMain --test-windows` | 손으로 쓴 구간 파일로 병합하니 리포트의 testId exec에 잡 클래스가 들어왔다 |

이 기록에서 고친 것은 README(한·영)다: 메시지 리스너 절 신설, 버전 표시, 플러그인으로 연결할 때의 옵션 전달 방법,
별도 서버 구성 안내 정정, 색인·사이드카 숫자의 단위, 구간 파일 설명, 클래스 전체 이름.

독푸딩에서 나온 문제 가운데 둘은 요구사항으로 올려 고쳤다.

- Gradle·Maven 플러그인 설정에 에이전트 옵션을 넘길 통로가 없었다. → BSA-REQ-050·051·052(`agentOptions`).
- `scheduleCapture`가 꺼진 에이전트에서 `@CoversScheduled`나 `scheduled=true`를 써도 경고가 없었다. → BSA-REQ-023.
  리뷰에서 같은 종류로 지적된 "캡처 없이 `scheduleAttribution=all`만 준 설정"은 BSA-REQ-024로 올렸다.

고친 뒤 같은 독푸딩 프로젝트를 `pjacoco { attachTo.set(listOf("test")); agentOptions.put("scheduleCapture", "true") }`로
바꿔 다시 돌렸다. 표시한 테스트의 사이드카에 `scheduledRuns` 2·`scheduledShapes` 2가 생기고 표시하지 않은 테스트에는
없었다. `agentOptions`를 비우고 돌리면 테스트 JVM의 stderr에 경고가 한 줄 남았다. `samples/maven-sample`은 격리한 로컬
저장소에 플러그인을 설치해 돌렸고 `manifest.json`에 `commitSha`가 `maven-sample`로 남았다.

코드를 고치지 않고 남긴 것은 다음과 같다(설계 13.6).

- 사이드카의 `scheduledRuns`(겹친 구간 수)와 종료 요약의 `scheduledRuns`(실행 횟수)는 이름이 같고 단위가 다르다.
- `start?…&scheduled=yes`처럼 `true`가 아닌 값은 오류 없이 무시된다.
- 병합 CLI가 쓴 exec의 세션 시각이 1970-01-01이다.

해 보지 않은 것: Quartz, 모양 1,024개 초과, `scheduledRunsTruncated`, `--schedule-slack-ms`, JUnit 4,
`CoverageControl.claimScheduled`, AMQP·JMS 배치, Kafka `ConsumerRecords` 시그니처, 별도 프로세스 Kafka 브로커,
OpenTelemetry javaagent, Maven 플러그인으로 스케줄 캡처를 켜서 쓰는 경로(Maven은 `samples/maven-sample`로
`agentOptions`의 값이 에이전트에 닿는 것만 확인했다). 시나리오마다 1~2회만 돌렸다.

### 독푸딩 2차 (2026-12-23)

1차에서 해 보지 않은 구성을 같은 방식으로 돌렸다. README만 읽은 별도 에이전트 둘이 앱을 새로 만들어 돌렸고, 그
산출물과 재현 프로젝트를 다시 확인했다. 환경은 JDK 17, Spring Boot 3.3.5, PR #44 시점(`05b803e`)에 빌드한
에이전트·테스트킷·플러그인이다. 자동 테스트가 아니므로 추적 매트릭스의 상태에는 넣지 않는다.

| 해 본 것 | 결과 |
|---|---|
| Quartz 2.3 `QuartzJobBean`과 `Job` 구현, Gradle 플러그인의 `agentOptions`, `@CoversScheduled` | 표시한 테스트만 잡의 작업 클래스를 받는다(`scheduledRuns` 3). 파일 이름은 `quartz-<그룹>.<잡 이름>-…`. 생성자와 `Job`의 setter는 잡히지 않고, `QuartzJobBean`의 JobDataMap setter는 잡힌다 |
| JUnit 4(`SpringRunner`), 여섯 가지 방법 | 자동 처리 + `CoverageControl.claimScheduled`와 `scheduleAttribution=all`은 정상. `Pjacoco.start(…, true)`를 자동 처리나 `PjacocoRule`에 덧붙이면 재시작으로 처리돼 테스트 자신의 커버리지가 빠진다 |
| Maven 플러그인의 `<agentOptions>`, surefire, JUnit 5 | 동작한다. 단 그때의 설치 스크립트로는 플러그인이 3.0.0 에이전트를 연결해 옵션이 무시됐다(스크립트를 고친 뒤 우회 없이 동작). `port`를 넣으면 빌드가 실패한다. 캡처 없이 표시하면 콘솔과 surefire 리포트에 경고가 나온다 |
| 캡처 없이 `scheduleAttribution=all`, 없는 옵션 이름 (Gradle) | 시작 경고가 콘솔에 나온다. 없는 이름은 `unknown option` 경고 뒤 무시된다 |
| Kafka 3.9 브로커(Docker), 리스너는 별도 JVM, `List<ConsumerRecord>`와 `ConsumerRecords` | README 표의 다섯 행이 모두 관측과 같다. 3파티션을 컨슈머 하나가 읽으면 한 번의 호출에 섞여 와 두 테스트가 함께 받는다. 파티션마다 컨슈머를 두면 나뉜다 |
| RabbitMQ 4 브로커(Docker), 배치 `@RabbitListener`(`onMessageBatch`) | Kafka와 행 단위로 같다 |
| 비배치 Kafka·AMQP 리스너 | 테스트마다 자기 핸들러만 받는다 |
| `autoRegister=true`와 섞인 배치 | `start`되지 않은 값과 이미 `stop`된 값이 모두 새 테스트로 만들어져 받는다 |

찾아서 고친 것은 설계 13.8에 있다. 이번 기능과 무관한 기존 결함 둘(로깅 설정이 앱을 깨뜨림, 설치 스크립트의 Maven
플러그인 버전)과 README의 틀린 곳이다.

고친 뒤의 확인:

- `LoggingConfigForkedE2E` 5건(로깅 변경 3건은 수정 전 2건 실패)과 `ChannelLoggerTest` 3건. JDK 8 툴체인에서도 E2E 5건 통과.
- 전체 회귀(CI `gradle` 작업과 같은 명령, JDK 17): 실패 0. 건수는 PR 본문에 적는다.
- 독푸딩에서 실패한 프로젝트(Spring Boot + `logging.level.root=WARN`, Gradle)를 수정한 에이전트로 다시 돌려 통과.
- CI `install-local` 작업과 같은 단계를 로컬에서 실행(`0.0.0-ci`로 설치, 설치된 POM 확인, Maven 샘플).
- `PJACOCO_MAVEN_REPO_LOCAL=<임시> ./scripts/install-local.sh 3.0.1-SNAPSHOT` 뒤, Maven 프로젝트에서 플러그인
  3.0.1-SNAPSHOT과 `<agentOptions><scheduleCapture>`만으로 표시한 테스트가 `scheduledRuns` 2를 받는다.
- Java 8: 에이전트·테스트킷·Gradle 플러그인의 main 소스를 `javac --release 8`로 컴파일. JDK 8 툴체인에서
  `BatchAndScheduleForkedE2E` 4건 통과.

해 보지 않은 것: Quartz 2.5·Spring 7.1 조합의 재확인, 트레이서와 함께, JMS, `BatchingRabbitTemplate`,
`max.poll.records`로 poll이 나뉘는 경우, 큰 배치와 동시 부하, JUnit 4 블랙박스(`PjacocoRule` + 별도 서버).

### 남은 항목 확인 (2026-12-23)

실제 제품과 부하로 확인한 것. 자동 테스트가 아니므로 매트릭스에는 넣지 않는다. 3.0.0은 Maven Central의 릴리스 jar다.

| 구성 | 3.0.0 | 이 변경 |
|---|---|---|
| 독립 실행 Tomcat 9.0.98(`catalina.sh`, JULI), JDK 17 | 웹앱 요청이 HTTP 500(`ClassCastException`) | 200, 테스트의 `classCount` 2 |
| Tomcat JULI 9.0.98 / JBoss LogManager 2.1.19 / Log4j JUL 브리지 2.24.3, JDK 8·17 | 모두 초기화 실패 | 모두 정상 |
| JDK 8·11·17·21·23 × 로깅 구성 3종, 그리고 원본 JaCoCo 에이전트 0.8.12를 앞·뒤에 함께 부착 | 안 돌림 | 25조합 정상, 경고 없음 |
| Kafka 배치 부하: 레코드 19,200건, 컨슈머 4개, 호출 116번(최대 170건), 테스트 64개 | 해당 없음 | 테스트별 클래스 집합이 배치 기록에서 계산한 기대값과 64/64 일치 |
| JMS(ActiveMQ 6, `@JmsListener` 8개), 메시지 2,560건, 테스트 64개 | 안 돌림 | 64/64가 자기 클래스만 받음 |
| Quartz + OpenTelemetry javaagent 2.11.0 | 해당 없음 | 표시한 테스트만 `scheduledRuns` 5 |
| JUnit 4 `@CoversScheduled`: 자동 처리 / `PjacocoRule` | 해당 없음 | 표시한 테스트만 `scheduledRuns` 2 |

## 요구사항으로 올리지 않은 것

**범위 밖(비목표와 한계).** 전체 목록은 설계 2장과 7장에 있다. 요약하면 다음은 이 사이클에서 하지 않는다.

- 나가는 메시지에 헤더를 심는 일, 직접 `KafkaConsumer.poll()`을 도는 코드, Spring Cloud Stream, 리액티브 소비자.
- `ScheduledExecutorService`, `TaskScheduler`에 `Runnable`을 직접 등록하는 스케줄 작업, `java.util.Timer`의
  `TimerTask`, 리액티브·코루틴 `@Scheduled`. 스케줄 실행이 다른 스레드로 넘긴 작업.
- Quartz가 `execute` 전에 하는 잡 객체 생성과 속성 주입.
- 테스트 구간이 끝난 뒤에 도는 실행. 여러 테스트의 데이터를 한 번에 처리하는 잡은 구간이 겹친 표시한 테스트
  모두에 붙는다.
- Gradle·Maven 플러그인에 새 옵션 3개의 전용 설정을 두는 일. 옵션은 이름과 값을 넘기는 `agentOptions`로
  준다(BSA-REQ-050·051).
- 확인하지 않은 조합: Spring Framework 6.2. (Quartz + Spring 6.1과 별도 프로세스 브로커를 거친 배치 리스너는
  독푸딩 2차에서 확인했다. 위 "검증 기록" 참고.)

**요구사항으로 올리지 않은 설계 동작.** 설계에 있고 구현돼 있지만 따로 요구사항으로 두지 않았다.

- `Pjacoco.start(testId, shardId, boolean)` 공개 API와, 인자 2개짜리가 `false`로 넘기는 것(BSA-REQ-021·032의
  수단이다).
- 종료 훅의 순서(reaper → 색인 flush 스레드 → 부분 덤프 → recorder 닫기 → 진단 → aggregate). 종료 때 색인이
  디스크에 남는다는 결과는 `BatchAndScheduleForkedE2E`가 확인한다.
- main 소스의 Java 8 호환, 에이전트 main에 Spring·Kafka·AMQP·Quartz 의존을 더하지 않는 것(계획의 전역 제약.
  빌드 설정과 `javac --release 8` 확인으로 본다).
- 에이전트 안 병합의 소요 시간. 테스트 하나가 닫힐 때 메모리 색인(최대 65,536구간)을 락을 잡고 한 번 훑는다.
  구간 하나의 비교는 정수 비교 두 번이라 요구사항으로 두지 않았다. 고른 모양을 store에 합치는 일은 락 밖에서
  한다.
- 모양이 메모리에서 차지하는 크기. 상한은 개수(1,024)뿐이다(설계 7장).
