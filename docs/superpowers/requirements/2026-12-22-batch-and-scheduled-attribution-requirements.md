# 배치 리스너 · 스케줄 실행의 테스트별 귀속 (BSA) 요구사항명세

> 출처(design spec): [`../specs/2026-12-22-batch-and-scheduled-attribution-design.md`](../specs/2026-12-22-batch-and-scheduled-attribution-design.md)
> 구현 계획: [`../plans/2026-12-22-batch-and-scheduled-attribution.md`](../plans/2026-12-22-batch-and-scheduled-attribution.md)
> 완료 정의(DoD): 커버리지 대상 요구사항이 모두 1개 이상의 통과 수용 테스트를 가진다(대상 매트릭스 전부 green).

## 이 문서가 만들어진 경위

요구사항은 처음에 설계 문서 3장의 표로만 있었고, 구현이 끝난 뒤(2026-12-22) 스펙 준수 리뷰에서 따로 된
명세가 없다는 지적을 받아 이 문서로 옮겼다. REQ-ID는 설계 3장의 `BSA-REQ-0XX`를 그대로 쓴다. 번호가
비어 있는 곳(007~009, 018~019 등)은 처음부터 쓰지 않은 번호이고, 앞으로도 다른 뜻으로 쓰지 않는다.
설계 3장의 표와 이 문서가 다르면 이 문서가 기준이다.

용어:

- **테스트 store**: 테스트 하나의 커버리지를 모으는 에이전트 안의 저장소. 테스트가 끝나면 `<testId>.exec`로 쓴다.
- **등록된 키**: 지금 실행 중인 테스트로 에이전트가 알고 있는 testId.
- **모양**: 스케줄 실행 한 번이 지나간 코드의 집합(클래스별 probe 비트)을 해시한 값. 같은 일을 한 실행은
  모양이 같다.
- **표시한 테스트**: 스케줄 커버리지를 받겠다고 스스로 밝힌 테스트(`@CoversScheduled`,
  `start?scheduled=true`, `CoverageControl.claimScheduled`).

검증 레벨:

- **Forked E2E**: 실제 shaded 에이전트 jar를 붙인 자식 JVM을 띄워 밖에서 결과 파일을 본다. 이 프로젝트에서
  가장 높은 레벨이다.
- **Integration**: 실제 Spring Kafka/AMQP/Quartz 타입에 에이전트를 붙여(self-attach) 위빙된 코드를 실행한다.
- **Unit**: 클래스 단위. 시계와 디렉터리를 주입한다.

## 요구사항 목록

### 1. 배치 리스너

#### BSA-REQ-001 — 배치 리스너 위빙

- 유형: Functional
- 우선순위: Must
- 설명: `testKeyHeader`가 켜져 있으면 Spring Kafka 배치 리스너(`BatchMessageListener` 계열 4종,
  `List`/`ConsumerRecords` 인자)와 Spring AMQP 배치 리스너(`onMessageBatch(List<Message>[, Channel])`)를
  위빙한다.
- 수용기준:
  - Given `testKeyHeader`가 설정된 에이전트, When Kafka 배치 리스너(인자 1·2·3개, `ConsumerRecords`)나 AMQP
    배치 리스너가 호출되면, Then 호출 동안 헤더가 가리키는 테스트의 store로 기록되고 호출 뒤 이전 컨텍스트로
    돌아간다.
  - Given 배치 리스너 타입이 아닌 리스너, When `List` 인자를 받는 메서드가 호출되면, Then 배치로 다루지 않는다.
- 검증 레벨: Integration

#### BSA-REQ-002 — 키가 하나인 배치

- 유형: Functional
- 우선순위: Must
- 설명: 배치에서 헤더를 가진 레코드가 모두 같은 키를 가리키고 그 키가 등록돼 있으면, 리스너 호출 동안 그
  테스트 store를 고정한다. 호출 뒤 이전 컨텍스트로 되돌린다.
- 수용기준:
  - Given 등록된 테스트 A와 헤더가 모두 A인 배치, When 리스너가 실행되면, Then 그 실행의 커버리지는 A의
    exec에만 있다(다른 테스트가 함께 실행 중이어도).
  - Given 헤더가 없는 레코드가 섞인 배치, When 결정하면, Then 헤더 없는 레코드는 결정에 참여하지 않는다.
- 검증 레벨: Forked E2E, Unit

#### BSA-REQ-003 — 키가 섞인 배치의 공유 귀속

- 유형: Functional
- 우선순위: Must
- 설명: 배치에 서로 다른 키가 2개 이상이고 그중 하나라도 등록돼 있으면, 호출 동안 임시 store에 기록하고
  호출이 끝날 때 등록된 각 테스트 store에 OR 병합한다. 해당 테스트의 사이드카에 `sharedBatches`를 기록하고
  `mixedBatches` 메트릭을 올린다. 미등록 키의 레코드 처리분도 등록된 테스트에 함께 붙는다(계약).
- 수용기준:
  - Given 등록된 테스트 A·B와 키가 A·B인 배치, When 리스너가 실행되면, Then 그 커버리지가 A와 B의 exec
    양쪽에 있고 두 사이드카에 `sharedBatches`가 있으며 `mixedBatches`가 1 오른다.
  - Given 등록된 A와 미등록 키가 섞인 배치, When 실행되면, Then 차단하지 않고 A에 병합한다.
  - Given 리스너가 예외를 던지는 경우, When 호출이 끝나면, Then 그때까지의 기록은 병합된다.
- 검증 레벨: Forked E2E, Integration, Unit

#### BSA-REQ-004 — 귀속하지 않는 배치

- 유형: Functional
- 우선순위: Must
- 설명: 헤더가 하나도 없는 배치는 소비 스레드의 컨텍스트를 그대로 둔다. 헤더는 있으나 등록된 키가 하나도
  없으면 차단한다. 안전하지 않은 키가 하나라도 있으면 호출 전체를 차단하고 `unsafeTestKeys`를 올린다.
- 수용기준:
  - Given 헤더 없는 배치, When 실행되면, Then 스레드의 컨텍스트가 바뀌지 않는다.
  - Given 등록된 키가 없는 배치, When 실행되면, Then 그 실행은 어느 테스트에도 기록되지 않는다.
  - Given 등록된 키 A와 안전하지 않은 키(경로 문자 등)가 섞인 배치, When 실행되면, Then A에도 기록되지
    않고 `unsafeTestKeys`가 오른다.
- 검증 레벨: Unit

#### BSA-REQ-005 — 공유 귀속 중의 테스트 종료

- 유형: Functional
- 우선순위: Must
- 설명: 공유 귀속 중에 대상 테스트가 stop되면, stop 시점까지 임시 store에 쌓인 probe를 그 테스트에 병합한
  뒤 flush한다. 같은 배치가 한 테스트에 두 번 집계되지 않는다.
- 수용기준:
  - Given A·B가 섞인 배치를 처리 중, When A가 stop되면, Then A의 exec에 그때까지의 기록이 있고, 배치가
    끝난 뒤에도 A의 `sharedBatches`는 1이다.
- 검증 레벨: Unit

#### BSA-REQ-006 — 중첩된 배치 리스너

- 유형: Functional
- 우선순위: Must
- 설명: 공유 귀속이 진행 중인 스레드에서 중첩 호출된 배치 리스너(필터링 어댑터 → 실제 어댑터)는 아무것도
  바꾸지 않는다.
- 수용기준:
  - Given 공유 귀속 중인 스레드, When 안쪽 배치 리스너가 호출되면, Then 컨텍스트와 집계가 바뀌지 않고
    바깥 호출이 끝날 때 한 번만 병합된다.
- 검증 레벨: Unit

### 2. 스케줄 캡처

#### BSA-REQ-010 — 스케줄 진입점 위빙

- 유형: Functional
- 우선순위: Must
- 설명: `scheduleCapture=true`일 때 Spring `ScheduledMethodRunnable.run()`과 Quartz
  `Job.execute(JobExecutionContext)`(추상 상위 클래스가 선언한 것 포함)를 위빙한다. 기본값 false에서는
  아무것도 위빙하지 않는다.
- 수용기준:
  - Given `scheduleCapture=true`, When `@Scheduled` 메서드가 실행되면, Then 메서드 이름을 딴 전용 store에
    기록된다.
  - Given `QuartzJobBean`처럼 추상 클래스가 `execute`를 `final`로 선언한 잡, When 실행되면, Then 한 번
    잡힌다(두 번 아님).
  - Given 클래스 파일이 없는 인터페이스가 붙은 잡 클래스(다른 에이전트가 런타임에 덧붙인 경우), When 로드되면,
    Then 위빙된다.
  - Given 옵션을 주지 않은 에이전트, When 옵션을 읽으면, Then `scheduleCapture`는 false다.
- 검증 레벨: Integration, Unit

#### BSA-REQ-011 — 실행 전용 store를 만드는 조건

- 유형: Functional
- 우선순위: Must
- 설명: 스케줄 실행에 진입할 때 스레드에 컨텍스트가 없거나, 있더라도 트레이서 scope가 만든
  store(`keySource`가 정확히 `trace`)이면 실행 전용 store를 만들어 고정하고, 끝나면 되돌린다. 고정·차단
  상태이거나 그 밖의 컨텍스트(제어 평면·헤더·baggage·요청 진입)가 있으면 아무것도 하지 않는다. recorder가
  닫힌 뒤에는 아무것도 건드리지 않는다.
- 수용기준:
  - Given 컨텍스트가 없는 스레드, When 실행이 시작되면, Then 전용 store가 고정되고 끝나면 지워진다.
  - Given `keySource`가 `trace`뿐인 store, When 실행이 시작되면, Then 전용 store가 넘겨받고 끝나면 이전
    store로 돌아간다.
  - Given 테스트 자신의 컨텍스트, 고정·차단된 컨텍스트, 다른 key source가 있는 store, When 실행이 시작되면,
    Then 캡처하지 않고 컨텍스트를 그대로 둔다.
  - Given 닫힌 recorder, When 실행이 시작되면, Then 캡처하지 않고 스레드의 store를 레지스트리에서 빼지도 않는다.
- 검증 레벨: Integration, Unit

#### BSA-REQ-012 — 레지스트리에 부담을 주지 않음

- 유형: Non-functional
- 우선순위: Must
- 설명: 실행 전용 store는 레지스트리 밖에 둔다. 넘겨받은 trace store가 비어 있으면 레지스트리에서 버린다.
  스케줄 캡처가 활성 테스트 수·`maxStores`·reaper 부담을 늘리지 않는다.
- 수용기준:
  - Given 실행 중인 스케줄 실행, When 레지스트리의 활성 목록을 보면, Then 실행 store는 없다.
  - Given 비어 있는 trace store를 넘겨받은 실행, When 시작하면, Then 그 store는 레지스트리에서 사라진다.
- 검증 레벨: Unit, Integration

#### BSA-REQ-013 — 모양별 exec

- 유형: Functional
- 우선순위: Must
- 설명: 실행이 끝나면 커버리지 모양을 계산한다. 처음 보는 모양이면 `_scheduled/<job>-<shape>.exec`를
  쓴다(임시 파일 → 원자적 이동). 쓰기에 실패한 모양은 다음 주기 flush와 종료 때 다시 시도한다. 파일 이름에
  쓰는 잡 이름은 평범한 파일 이름이어야 하고, 서로 다른 잡이 같은 이름이 되지 않아야 한다.
- 수용기준:
  - Given 같은 코드를 지나간 실행 둘, When 끝나면, Then exec는 하나다. 다른 코드를 지나가면 exec가 하나 더
    생긴다.
  - Given 계측된 코드를 지나가지 않은 실행, When 끝나면, Then 아무 파일도 남지 않는다.
  - Given 첫 쓰기에 실패한 모양, When 다음 flush가 돌면, Then exec가 써진다.
  - Given 앞 80자가 같은 긴 잡 이름 둘, 또는 치환되는 문자만 다른 이름 둘, When 파일 이름을 만들면, Then 서로
    다르다.
- 검증 레벨: Unit

#### BSA-REQ-014 — 실행 구간 색인

- 유형: Functional
- 우선순위: Must
- 설명: 실행 구간을 색인에 남긴다. 같은 잡·같은 모양이고 두 구간이 `scheduleCoalesceGapMillis` 이내로 붙어
  있으면 한 구간으로 잇는다(시작은 min, 끝은 max). 색인은 메모리(최근 65,536구간)와
  `_scheduled/runs-<jvm>-<seq>.tsv`에 둔다.
- 수용기준:
  - Given 같은 잡·같은 모양의 실행이 gap 이내로 이어질 때, When 색인을 보면, Then 한 구간이다.
  - Given gap을 넘거나 모양이 다른 실행, When 색인을 보면, Then 새 구간이다.
  - Given 겹쳐 돌다가 순서가 바뀌어 끝난 실행들, When 이으면, Then 전체 범위가 남는다.
  - Given 잘못된 `scheduleCoalesceGapMillis`, When 옵션을 읽으면, Then 경고하고 기본값을 쓴다.
- 검증 레벨: Unit

#### BSA-REQ-015 — 모양 수 상한

- 유형: Non-functional
- 우선순위: Must
- 설명: 모양 수가 JVM당 상한(1,024)을 넘으면 새 모양은 JVM당 하나인 overflow 모양(`overflow-<jvm>`)에
  합친다(실제보다 넓게 귀속하는 방향). `scheduledShapeOverflow` 메트릭을 올린다.
- 수용기준:
  - Given 상한에 도달한 recorder, When 새 모양의 실행이 끝나면, Then 새 exec를 만들지 않고 overflow exec
    하나에 합치며 메트릭이 오른다.
- 검증 레벨: Unit

#### BSA-REQ-016 — 실행 종료와 테스트 종료의 경합

- 유형: Non-functional
- 우선순위: Must
- 설명: 실행의 종료 처리와 테스트 stop의 병합이 겹쳐도 그 실행은 "실행 중"이나 "색인" 중 정확히 한 곳에서
  보인다(빠지지도 두 번 기록되지도 않는다).
- 수용기준:
  - Given 끝나는 중인 실행과 동시에 닫히는 테스트, When 병합하면, Then 그 실행은 한 번만 집계된다.
  - Given 실행 중인 실행이 있는 채로 recorder가 닫힐 때, When 그 실행이 나중에 끝나면, Then 아무것도 더
    기록되지 않는다.
- 검증 레벨: Unit

#### BSA-REQ-017 — 색인 파일의 크기 제한

- 유형: Non-functional
- 우선순위: Must
- 설명: 색인 파일은 세그먼트로 돌린다(세그먼트당 125,000줄, 최근 8개 유지). 지워진 범위는 새 세그먼트 첫
  줄 `#dropped-before`로 남긴다.
- 수용기준:
  - Given 세그먼트 줄 수를 넘는 실행 기록, When 쓰면, Then 새 세그먼트 파일이 생기고 가장 오래된 것이
    지워지며 새 세그먼트 첫 줄에 `#dropped-before<TAB>시각`이 있다.
- 검증 레벨: Unit

### 3. 스케줄 귀속

#### BSA-REQ-020 — 테스트 종료 시 병합

- 유형: Functional
- 우선순위: Must
- 설명: 테스트 종료 경로(제어 평면 stop, `CoverageControl.deactivate`, 종료 훅의 부분 덤프)에서, 스케줄
  귀속 대상 테스트는 `[store 시작, 지금]`과 겹치는 스케줄 구간의 모양을 store에 OR 병합한 뒤 flush한다.
  실행 중인 스케줄 실행은 현재 스냅샷을 병합한다.
- 수용기준:
  - Given 표시한 테스트가 실행 중인 동안 실제 `@Scheduled` 잡이 돌았을 때, When 테스트가 stop되면, Then 잡의
    클래스가 그 테스트의 exec에 있다.
  - Given 표시한 테스트와 표시하지 않은 테스트가 함께 실행 중, When 둘 다 stop되면, Then 표시한 쪽에만 있다.
  - Given 구간의 끝이 테스트 시작과 맞닿은 실행, When 병합하면, Then 겹친 것으로 본다.
  - Given stop 시점에 아직 실행 중인 실행, When 병합하면, Then 그때까지의 기록이 들어간다.
  - Given OpenTelemetry javaagent가 함께 붙은 JVM, When 표시한 테스트가 stop되면, Then 잡의 커버리지가 그
    테스트의 exec에 있다.
- 검증 레벨: Forked E2E, Integration, Unit

#### BSA-REQ-021 — 귀속 대상

- 유형: Functional
- 우선순위: Must
- 설명: 기본(`scheduleAttribution=optin`)은 표시한 테스트만 대상이다. `scheduleAttribution=all`이면
  명시적으로 stop된 모든 테스트가 대상이다. 종료 훅의 부분 덤프에서는 `optin`이면 표시한 테스트만, `all`이면
  표시한 테스트와 제어 평면으로 시작한 테스트만 대상이다(어느 쪽이든 traceId store 제외).
- 수용기준:
  - Given 기본 설정, When 표시하지 않은 테스트가 stop되면, Then 스케줄 커버리지를 받지 않는다.
  - Given `start?scheduled=true`, `CoverageControl.claimScheduled(testId)`, `@CoversScheduled`(메서드·클래스·
    바깥 클래스) 중 하나로 표시한 테스트, When stop되면, Then 대상이다.
  - Given 인-프로세스 JUnit 5 확장과 표시한 테스트, When 테스트가 시작되면, Then `activate` 뒤에
    `claimScheduled`가 불리고, 표시하지 않은 테스트에서는 불리지 않는다.
  - Given `scheduleAttribution=all`, When 종료 훅이 traceId store를 덤프하면, Then 아무것도 병합하지 않는다.
  - Given 알 수 없는 `scheduleAttribution` 값, When 옵션을 읽으면, Then 경고하고 `optin`을 쓴다.
  - Given 구간이 겹치는 표시한 테스트 둘, When 둘 다 stop되면, Then 둘 다 받는다.
- 검증 레벨: Unit (제어 엔드포인트는 실제 HTTP 서버로)

#### BSA-REQ-022 — 사이드카 기록

- 유형: Functional
- 우선순위: Must
- 설명: 스케줄 커버리지를 받은 테스트의 사이드카에 `scheduledRuns`(병합한 구간 수 + probe가 있는 실행 중
  실행 수), `scheduledShapes`(병합한 구간의 서로 다른 모양 수), 색인이 잘린 경우
  `scheduledRunsTruncated=true`를 기록한다. 0이면 필드를 쓰지 않는다.
- 수용기준:
  - Given 스케줄 구간을 병합한 테스트, When 사이드카를 쓰면, Then 두 수가 실제 병합과 같다.
  - Given 아무것도 병합하지 않은 테스트, When 사이드카를 쓰면, Then 이 필드들이 없다(이전과 같은 내용).
  - Given 메모리 색인보다 앞에서 시작한 테스트, When 병합하면, Then `scheduledRunsTruncated=true`다.
- 검증 레벨: Unit

### 4. 리포트 시점 병합과 테스트킷

#### BSA-REQ-030 — 병합 CLI의 시간 구간 병합

- 유형: Functional
- 우선순위: Must
- 설명: `TraceMergeMain`에 `--test-windows <파일 또는 디렉터리>`와 `--schedule-slack-ms <ms>`(기본 0)를
  추가한다. 서비스 디렉터리의 `_scheduled/` 색인을 읽어, 각 테스트 구간과 겹치는 모양 exec를 그 서비스의
  `<testId>.exec`에 병합한다. 옵션이 없으면 지금과 같다.
- 수용기준:
  - Given 테스트 구간 파일과 `_scheduled/`가 있는 서비스 디렉터리, When `--test-windows`로 실행하면, Then
    구간과 겹치는 모양만 그 테스트의 exec에 병합되고, 이미 있던 exec는 바뀌지 않고 넓어진다.
  - Given `--test-windows` 없이 실행, When 끝나면, Then 출력이 이전과 같다.
  - Given `--schedule-slack-ms`, When 실행하면, Then 구간이 그만큼 넓어진다.
  - Given 없는 파일이나 숫자가 아닌 slack, When 실행하면, Then 종료 코드로 거부한다.
  - Given 없거나 깨진 모양 exec, 형식이 틀린 구간 줄, When 병합하면, Then 건너뛰고 나머지를 병합하며 개수를
    경고한다.
- 검증 레벨: Unit (CLI `run` 진입점 포함)

#### BSA-REQ-031 — 병합 CLI의 경로 안전

- 유형: Non-functional
- 우선순위: Must
- 설명: 리포트 시점 병합은 `testId`와 색인의 exec 이름을 `TestKeys.isSafeExternalKey`로 검사한다. 위반한
  줄은 건너뛰고 개수를 경고한다.
- 수용기준:
  - Given `../`가 든 testId나 exec 이름, When 병합하면, Then 출력 디렉터리 밖에 아무 파일도 생기지 않고 그
    줄은 건너뛴다.
- 검증 레벨: Unit

#### BSA-REQ-032 — 테스트킷의 테스트 구간 기록

- 유형: Functional
- 우선순위: Must
- 설명: 테스트킷은 `-Dpjacoco.test-windows=<디렉터리>`가 있으면 스케줄 귀속 대상 테스트의
  `시작<TAB>끝<TAB>testId`를 JVM별 파일 `windows-<jvm>.tsv`에 덧붙인다. 제어 URL이 없어도 동작한다.
- 수용기준:
  - Given 프로퍼티와 표시한 테스트, When 테스트가 끝나면, Then 그 JVM의 파일에 한 줄이 생긴다(제어 URL이
    없어도).
  - Given 병렬로 도는 표시한 테스트들, When 끝나면, Then 각자 온전한 한 줄을 가지며 시작·끝이 자기 것이다.
  - Given 탭이나 개행이 든 testId, When 끝나면, Then 쓰지 않는다.
  - Given 프로퍼티가 없거나 표시하지 않은 테스트, When 끝나면, Then 아무것도 쓰지 않는다.
- 검증 레벨: Unit

### 5. 호환과 안전

#### BSA-REQ-040 — 기본 설정에서 기존 동작 유지

- 유형: Non-functional
- 우선순위: Must
- 설명: 새 기능을 모두 끈 기본 설정에서 기존 테스트 전부가 그대로 통과한다. `HotPathGuardTest` 해시는
  바뀌지 않는다.
- 수용기준:
  - Given 새 옵션을 주지 않은 에이전트, When 기존 스위트 전체를 돌리면, Then 모두 통과한다.
  - Given 새 옵션 없이 띄운 자식 JVM, When 같은 시나리오를 돌리면, Then `_scheduled/`가 없고 스케줄·배치
    커버리지가 어느 테스트에도 들어가지 않는다.
- 검증 레벨: Forked E2E, 전체 회귀

#### BSA-REQ-041 — 애플리케이션으로 예외를 던지지 않음

- 유형: Non-functional
- 우선순위: Must
- 설명: 새 advice와 recorder는 어떤 경우에도 애플리케이션 스레드로 예외를 던지지 않는다. 위빙 실패는 경고
  후 계속한다.
- 수용기준:
  - Given 쓸 수 없는 출력 디렉터리, When 스케줄 실행이 끝나면, Then 잡은 예외 없이 끝난다.
  - Given 위빙에 실패한 클래스, When 실패가 보고되면, Then 클래스당 한 번, 최대 20개 클래스까지 경고가
    남고 보고 자체는 예외를 던지지 않는다.
- 검증 레벨: Unit

#### BSA-REQ-042 — 구버전 에이전트와의 호환

- 유형: Non-functional
- 우선순위: Must
- 설명: 구버전 에이전트에 `claimScheduled`가 없어도 테스트킷의 인-프로세스 활성화(`isReady`/`activate`/
  `deactivate`)는 그대로 동작한다.
- 수용기준:
  - Given `claimScheduled`가 없는 제어 클래스, When 테스트킷이 메서드를 찾으면, Then 나머지 세 메서드는 쓸 수
    있고 `claimScheduled` 호출은 아무 일도 하지 않는다.
  - Given 계약 메서드(`activate` 등)가 없는 제어 클래스, When 찾으면, Then 인-프로세스 경로 전체가 꺼진다.
- 검증 레벨: Unit

## 추적 매트릭스

테스트 이름은 `@DisplayName`의 `BSA-REQ-0XX:`로 대조한다. 경로 약어: `agent/src/test`는 단위,
`agent/src/integrationTest`는 통합·포크 E2E, `agent/src/otelE2e`는 OTel 포크 E2E다.

| REQ-ID | 요구사항 | 수용 테스트 | Level | Status |
|---|---|---|---|---|
| BSA-REQ-001 | 배치 리스너 위빙 | `MessagingWeaveIT` (5건) | Integration | 🟢 green |
| BSA-REQ-002 | 키가 하나인 배치 | `BatchAndScheduleForkedE2E`, `MessagingBatchAdviceTest` (2건) | Forked E2E, Unit | 🟢 green |
| BSA-REQ-003 | 키가 섞인 배치의 공유 귀속 | `BatchAndScheduleForkedE2E`, `MessagingWeaveIT`, `MessagingBatchAdviceTest` (3건), `TestStoreMergeTest` (2건) | Forked E2E, Integration, Unit | 🟢 green |
| BSA-REQ-004 | 귀속하지 않는 배치 | `MessagingBatchAdviceTest` (3건) | Unit | 🟢 green |
| BSA-REQ-005 | 공유 귀속 중의 테스트 종료 | `MessagingBatchAdviceTest`, `TestStoreMergeTest` | Unit | 🟢 green |
| BSA-REQ-006 | 중첩된 배치 리스너 | `MessagingBatchAdviceTest` | Unit | 🟢 green |
| BSA-REQ-010 | 스케줄 진입점 위빙 | `ScheduleWeaveIT` (6건), `AgentOptionsScheduleTest` | Integration, Unit | 🟢 green |
| BSA-REQ-011 | 실행 전용 store를 만드는 조건 | `ScheduleWeaveIT` (4건), `ScheduledRunRecorderTest` (6건) | Integration, Unit | 🟢 green |
| BSA-REQ-012 | 레지스트리에 부담을 주지 않음 | `ScheduledRunRecorderTest` (2건), `ScheduleWeaveIT` | Unit, Integration | 🟢 green |
| BSA-REQ-013 | 모양별 exec | `ScheduledRunRecorderTest` (3건), `ScheduleNamesTest` (3건), `ExecWriterAttributionFieldsTest` (2건) | Unit | 🟢 green |
| BSA-REQ-014 | 실행 구간 색인 | `ScheduledRunRecorderTest` (6건), `AgentOptionsScheduleTest` | Unit | 🟢 green |
| BSA-REQ-015 | 모양 수 상한 | `ScheduledRunRecorderTest` (2건) | Unit | 🟢 green |
| BSA-REQ-016 | 실행 종료와 테스트 종료의 경합 | `ScheduledRunRecorderTest` (2건) | Unit | 🟢 green |
| BSA-REQ-017 | 색인 파일의 크기 제한 | `ScheduledRunRecorderTest` (2건) | Unit | 🟢 green |
| BSA-REQ-020 | 테스트 종료 시 병합 | `BatchAndScheduleForkedE2E`, `ScheduledRunOtelE2E`, `ScheduleWeaveIT`, `ScheduledAttributionTest` (4건) | Forked E2E, Integration, Unit | 🟢 green |
| BSA-REQ-021 | 귀속 대상 | `ScheduledAttributionTest` (4건), `ControlEndpointTest`, `CoverageControlTest`, `AgentOptionsScheduleTest`, `PjacocoExtensionTest` (3건), `PjacocoInProcessScheduledClaimTest` (3건), `PjacocoWindowsTest` (2건) | Unit | 🟢 green |
| BSA-REQ-022 | 사이드카 기록 | `ScheduledAttributionTest`, `ExecWriterAttributionFieldsTest` (2건) | Unit | 🟢 green |
| BSA-REQ-030 | 병합 CLI의 시간 구간 병합 | `TraceMergeMainTest` (4건), `ScheduledWindowMergerTest` (8건) | Unit | 🟢 green |
| BSA-REQ-031 | 병합 CLI의 경로 안전 | `ScheduledWindowMergerTest` (2건) | Unit | 🟢 green |
| BSA-REQ-032 | 테스트킷의 테스트 구간 기록 | `PjacocoWindowsTest` (3건) | Unit | 🟢 green |
| BSA-REQ-040 | 기본 설정에서 기존 동작 유지 | `BatchAndScheduleForkedE2E`, `ScheduledAttributionTest`, 전체 회귀 | Forked E2E, 회귀 | 🟢 green |
| BSA-REQ-041 | 애플리케이션으로 예외를 던지지 않음 | `ScheduleWeaveFailuresTest` (3건), `ScheduledRunRecorderTest` | Unit | 🟢 green |
| BSA-REQ-042 | 구버전 에이전트와의 호환 | `InProcessBridgeTest` (4건) | Unit | 🟢 green |

Coverage: 23/23 green (100%) — 대상: Must 23건. Should/Could/Won't 없음, 연기한 항목 없음.

상태의 근거는 2026-12-22에 `testseam/pjacoco` main(v3.0.0) 위로 rebase한 브랜치에서 돌린 결과다(JDK 11).
`ScheduledRunOtelE2E`는 CI 기본 작업에 들어 있지 않은 `:agent:otelWeaveE2e` 태스크로 돌며, OpenTelemetry
javaagent jar가 있어야 한다. jar가 없으면 건너뛴다.

## 알려진 한계 (요구사항이 아닌 것)

설계 7장에 있다. 이 사이클의 요구사항에 넣지 않은 것은 다음과 같다.

- `TaskScheduler`에 `Runnable`을 직접 등록하는 스케줄 작업, `java.util.Timer`의 `TimerTask`는 잡지 않는다.
- Quartz가 `execute` 전에 하는 잡 객체 생성과 속성 주입은 잡지 않는다.
- Gradle·Maven 플러그인에는 새 옵션 3개를 넣지 않았다(두 플러그인은 `testKeyHeader` 같은 고급 옵션도
  다루지 않는다). 에이전트 옵션 문자열로 준다.
