# 기록이 없는 테스트의 결과 파일 (`emptyExec`) 요구사항명세

> 출처: agentic-bbtg 평가 세션의 요청 문서 `agentic-bbtg-fresh-evaluation/docs/2026-12-27-pjacoco-requests.md`
> (2026-12-27). 따로 된 design spec은 없다. 변경이 작아 설계 결정을 이 문서 2장에 적었다.
> 완료 정의(DoD): 커버리지 대상 요구사항의 **모든 수용기준**이 통과하는 테스트 1개 이상과 대응한다. 테스트가
> 아닌 방법으로 확인한 수용기준은 그 방법을 적는다.

## 1. 배경

agentic-bbtg의 평가 도구는 테스트 케이스마다 `<클래스>#<메서드>.exec`가 있는지 본다. 2026-12-27에 backend 서비스
5개에 pjacoco 3.0.x를 붙여 돌린 결과 예외 주석 36개가 달렸다. 그 가운데 28개는 결과 파일이 없는 케이스이고,
8개(order-service의 Kafka 테스트)는 파일은 있는데 클래스가 없는 케이스다. 요청 문서의 세 항목을 이 저장소에서 확인한
결과는 다음과 같다. 요청 문서의 항목 1의 28건은 항목 2의 4건을 포함한 수다.

| 요청 문서의 항목 | 건수 | 확인한 원인 | 이 문서에서 다루는가 |
|---|---|---|---|
| 1. 계측 대상이 아닌 코드가 응답 (400 요청 변환 실패, 405, 404, actuator) | 15 | 에이전트는 probe를 하나도 기록하지 않은 테스트를 쓰지 않는다(`TestStoreRegistry.persistClosed`). 의도된 동작이다. | 다룬다(EE-REQ-001~004, 006, 007) |
| 1. 보안 필터의 거절 (order-service 5, spring-petclinic 4) | 9 | 두 서비스의 JWT 필터는 계측 대상 패키지에 있는 앱 코드다. 요청이 테스트에 연결되는 지점이 `HttpServlet.service`라서 그 앞의 서블릿 필터 코드는 어느 테스트에도 기록되지 않는다. "닿은 코드가 없다"가 아니라 "닿았는데 기록하지 못했다"이다. 평가 저장소에 남은 산출물에서도 확인된다: order-service의 테스트별 exec 210개와 spring-petclinic의 118개 가운데 필터 클래스가 든 파일은 없고, spring-petclinic의 `aggregate.exec`에는 있다. | 제약으로 고정한다(EE-REQ-005). 고치는 일은 범위 밖(5장) |
| 2. 컨트롤러 안의 처리되지 않은 예외 (NPE, ClassCastException, HttpServerErrorException) | 3 | 세 건 모두 핸들러 메서드의 첫 줄에서 예외가 난다. JaCoCo는 메서드 첫 줄 앞에 probe를 두지 않으므로 기록된 probe가 0개다. 표준 JaCoCo도 같다. pjacoco의 결함이 아니다. | 재현 테스트로 고정한다(EE-REQ-002의 수용기준 3) |
| 2. JWT 필터 안의 예외 (spring-petclinic) | 1 | 위 서블릿 필터와 같은 원인. | EE-REQ-005 |
| 3. Kafka 컨슈머 스레드 (order-service) | 8 | 테스트가 레코드에 헤더를 넣지 않았고 에이전트에 `testKeyHeader`가 없었다. 설정으로 풀린다. 이 8건은 파일이 이미 있다: 그 대상 프로세스에서는 테스트가 하나씩 실행돼, 연결되지 않은 리스너의 probe가 그 테스트의 `droppedProbes`로 집계됐고(`classCount` 0, `droppedProbes` 1~47), 드롭이 있는 테스트는 원래 쓰인다. `emptyExec`는 이 8건에 아무것도 바꾸지 않는다. | 확인 테스트를 둔다(EE-REQ-008) |
| 3. Spring Cloud Gateway (reactor-netty) | 주석 없음 | 리액티브 스택은 지원 범위 밖이다(README "범위"). | 범위 밖(5장) |

## 2. 설계 결정

- **옵션 이름은 `emptyExec`, 기본값은 `false`.** 기본 동작을 바꾸면 이미 "파일이 없으면 기록이 없다"로 읽는 사용자의
  결과 폴더에 파일이 새로 생긴다. 요청 문서도 옵션으로 켜는 방식을 허용했다.
- **기록이 없는 테스트의 `.exec`는 세션 정보 하나만 있는 JaCoCo 파일이다.** 새 형식을 만들지 않는다. 에이전트의 기존
  기록 경로(`ExecWriter.writeExecFile`)가 빈 store를 그대로 쓰면 이 모양이 된다.
- **적용 범위는 `stop`이다.** 제어 엔드포인트의 text stop과 binary stop, 인-프로세스 API(`CoverageControl.deactivate`)에
  적용한다. idle flush, 축출, 종료 시 dump는 건드리지 않는다(이 경로들은 지금도 빈 store를 쓴다).
- **binary stop의 응답은 그대로 204다.** 응답 본문이 비어 있다는 계약을 바꾸지 않고, `persist`가 켜져 있을 때 디스크에
  `.exec`를 쓰는 것만 더한다. binary stop은 원래 사이드카를 쓰지 않으며 이 점도 그대로 둔다.
- **사이드카에 "요청이 연결됐는가"를 따로 적지 않는다.** 기존 `keySource`가 구분한다. `control`만 있으면 그 테스트에
  연결된 요청·메시지가 없었다는 뜻이다. 다음 경우가 모두 `control`이다: 테스트가 요청을 보내지 않았다, 요청에
  testId가 없었다, 요청이 어떤 서블릿에도 도달하지 않았다(필터가 응답을 직접 썼고 오류 페이지로도 넘어가지 않았다),
  트레이서(OTel/Brave)의 trace id가 있어 요청이 testId가 아니라 trace id로 연결됐다(`ServletAdvice`는 trace id를
  `baggage`보다 먼저 본다. `testKeyHeader`로 준 헤더는 trace id보다 앞선다). 필터가 `sendError`로 거절해 컨테이너가
  오류 페이지(`/error`)로 다시 디스패치하면 그 디스패치가 서블릿을 지나므로 `control,baggage`가 될 것이다(코드를 읽고
  판단했고 실행해 확인하지 않았다).
- **옵션을 켰을 때 기록이 없는 stop이 함께 바꾸는 두 가지.** 인-프로세스 stop도 완료된 테스트 수
  (`testsCompleted`)에 들어간다(제어 엔드포인트의 stop은 원래 기록이 없어도 셌다). 그리고 파일이 쓰였으므로 그 testId가
  "디스크에 있는 키"로 기억되어, 나중에 같은 키로 자동 생성되는 store는 그 파일을 잇는다(이어진 store).
- **`classCount`가 0이고 드롭이 없는 사이드카에는 `recordedProbes: 0`을 적는다.** 이 규칙은 사이드카를 쓰는 모든
  경로에 적용된다. 그래서 옵션이 꺼져 있어도 빈 store의 idle flush·종료 시 dump가 쓰는 사이드카에 필드가 하나
  늘어난다(EE-REQ-002의 수용기준 4).
- **사이드카 읽는 법.** `recordedProbes` 0만으로는 판정할 수 없다. 드롭이 있는 테스트도 클래스가 없으면
  `recordedProbes` 0으로 나온다(위 Kafka 8건).

  | 사이드카 | 뜻 |
  |---|---|
  | `classCount` 0, `droppedProbes` 없음 | 기록된 probe도, 그 테스트로 집계된 손실도 없다. |
  | `classCount` 0, `droppedProbes` 1 이상 | 그 테스트가 실행되는 동안 테스트에 연결되지 않은 스레드에서 probe가 발생했다. 커버리지를 잃었다. |

용어:

- **기록이 없는 테스트**: stop이 store를 레지스트리에서 뺀 시점에 store의 클래스가 0개이고 그 테스트로 집계된
  드롭(`droppedProbes`)도 0인 테스트. 이 판정은 그 한 시점에 한다. stop과 같은 순간에 진행 중이던 요청의 probe가
  판정 뒤에 도착하는 경우의 결과는 정하지 않는다(이 변경 전에도 같았고, probe 기록은 설계상 잠금 없이 한다).
- **이어진 store**: 같은 testId의 store가 한 번 파일로 쓰이고 축출된 뒤 다시 만들어진 것(`generation` 1 이상).
  `traceKeyAutoCreate`나 `autoRegister`에서만 생긴다.
- **Forked E2E / Integration / Unit / Inspection**: 검증 레벨.
  [BSA 요구사항명세](2026-12-22-batch-and-scheduled-attribution-requirements.md)의 정의와 같다.

## 3. 요구사항 목록

각 수용기준 끝의 `[…]`는 그 기준을 검증하는 테스트(`클래스#메서드`)다.

### EE-REQ-001 (Must) `emptyExec=true`면 기록이 없는 테스트도 파일로 남는다

- **001-1** Given `emptyExec=true`인 에이전트와 새로 시작된 테스트 T(이어진 store가 아니다), When T가 probe를 기록하지
  않은 채 제어 엔드포인트로 stop되면, Then `T.exec`가 생기고, JaCoCo `ExecFileLoader`로 읽으면 세션이 하나(id = T)이고
  클래스 데이터가 없다.
  [`EmptyExecForkedE2E#emptyExecWritesAHeaderOnlyExecAndASidecar`, `EmptyTestPersistenceTest#emptyExecWritesExecAndSidecar`]
- **001-2** 같은 조건에서 `T.json`이 생기고 `classCount` 0, `recordedProbes` 0, `status` `complete`, stop에 준 `result`가
  들어 있다. `droppedProbes`는 없다. [같은 두 테스트]
- **001-3** Given 같은 store와 같은 시계, When probe를 기록한 테스트를 옵션을 켠 에이전트와 끈 에이전트에서 각각
  stop하면, Then 두 `.exec`는 바이트가 같고 두 `.json`은 probe의 실제 시각 필드(`firstProbeAtMillis`,
  `lastProbeAtMillis`)를 빼면 같다. 사이드카에 `recordedProbes`가 새로 생기지 않는다.
  [`EmptyTestPersistenceTest#aRecordingTestIsByteIdenticalWithAndWithoutTheOption`,
  `EmptyTestPersistenceTest#emptyExecLeavesNonEmptyTestsAlone`]

### EE-REQ-002 (Must) 옵션이 없으면 stop은 지금과 같다

- **002-1** Given 옵션이 없거나 `emptyExec=false`, When 기록이 없는 테스트가 stop되면, Then 그 stop은 `.exec`도
  `.json`도 쓰지 않는다. (같은 testId의 파일이 그 전에 다른 경로로 쓰였다면 그대로 남는다: 앞선 시도의 stop,
  `traceKeyAutoCreate`의 idle flush.)
  [`EmptyExecForkedE2E#byDefaultAnEmptyTestLeavesNoFile`, `EmptyTestPersistenceTest#defaultWritesNothingForAnEmptyTest`]
- **002-2** binary stop과 인-프로세스 stop도 두 파일 모두 쓰지 않는다.
  [`EmptyExecForkedE2E#byDefaultAnEmptyTestLeavesNoFile`, `ControlEndpointStopBinaryTest#binaryStopEmptyStore204`,
  `EmptyTestPersistenceTest#emptyExecCoversTheInProcessStop`]
- **002-3** (요청 문서 항목 2의 재현) Given 핸들러가 첫 줄에서 예외를 던지는 요청과 둘째 줄에서 던지는 요청, When 각각
  한 테스트로 실행하면, Then 첫 줄 쪽은 기록이 없고(HTTP 500, 파일 없음) 둘째 줄 쪽은 핸들러 클래스가 `.exec`에 있다.
  [`EmptyExecForkedE2E#byDefaultAnEmptyTestLeavesNoFile`]
- **002-4** (이 변경이 옵션과 무관하게 바꾸는 한 가지) When 빈 store가 stop이 아닌 경로(종료 시 dump, idle flush,
  축출)로 쓰이면, Then 그 사이드카에 `recordedProbes` 0이 들어 있다.
  [`EmptyTestPersistenceTest#anEmptyStoreDumpedAtShutdownSaysRecordedProbesZero` — 종료 시 dump로 확인. 세 경로는 같은
  `ExecWriter.writeSidecarFile`을 쓴다]

### EE-REQ-003 (Must) 사이드카로 기록 없음과 손실을 구분하고, 요청이 연결됐는지 알 수 있다

- **003-1** Given `emptyExec=true`이고 대상 앱에 활성 트레이서 컨텍스트가 없을 때, When 테스트가 `baggage: test.id`
  헤더를 단 요청을 보냈고 그 요청이 서블릿에 도달했지만 probe를 기록하지 않았으면, Then 사이드카의 `keySource`는
  `control,baggage`다.
  [`EmptyExecForkedE2E#emptyExecWritesAHeaderOnlyExecAndASidecar`]
- **003-2** When 테스트가 요청을 보내지 않았거나, 서블릿 앞의 필터가 응답을 직접 써서 요청이 어떤 서블릿에도
  도달하지 않았으면(오류 페이지로의 디스패치 포함), Then `keySource`는 `control`이다.
  [같은 테스트(`EmptyIT#noRequest`, `EmptyIT#rejectedByLibraryFilter`), `EmptyTestPersistenceTest#emptyExecWritesExecAndSidecar`]
- **003-3** Given 클래스는 없고 드롭이 집계된 테스트, When stop되면, Then 옵션과 관계없이 같은 파일이 쓰이고 사이드카에
  `classCount` 0, `droppedProbes` 1 이상, `recordedProbes` 0, 그리고 기본 임계값(`incompleteAttributionThreshold` 0.0)에서
  `incompleteAttribution` true가 들어 있다(기록이 없는 테스트와 `droppedProbes`의 유무로 구분된다). [`EmptyTestPersistenceTest#aTestWithOnlyDropsIsNotAnEmptyTest`]

### EE-REQ-004 (Must) binary stop과 인-프로세스 stop에도 적용된다

- **004-1** Given `emptyExec=true`, When 기록이 없는 테스트를 `format=binary&persist=true`로 stop하면, Then 응답은 204이고
  `T.exec`(세션만 있는 파일)가 디스크에 생긴다. 사이드카는 생기지 않는다.
  [`EmptyExecForkedE2E#emptyExecCoversBinaryStopAndTheInProcessApi`, `ControlEndpointStopBinaryTest#binaryStopEmptyStoreWithEmptyExec`]
- **004-2** `persist=false`면 디스크에 아무것도 쓰지 않는다. [`ControlEndpointStopBinaryTest#binaryStopEmptyStoreWithEmptyExec`]
- **004-3** When 인-프로세스 API(`CoverageControl.activate` → `deactivate`)로 기록이 없는 테스트를 끝내면, Then `.exec`와
  `.json`이 생긴다. [`EmptyExecForkedE2E#emptyExecCoversBinaryStopAndTheInProcessApi`,
  `EmptyTestPersistenceTest#emptyExecCoversTheInProcessStop`]

### EE-REQ-005 (Must) 문서에 적은 제약이 실제 동작과 같다: 앱의 서블릿 필터

README의 "기록이 없는 테스트" 절은 서블릿 필터의 코드가 테스트에 기록되지 않는다고 적는다. 이 동작이 바뀌면 테스트가
실패해 문서를 함께 고치게 한다. 필터의 probe가 어디에 남는지는 그때 실행 중인 테스트의 수에 달려 있다. 테스트에
연결되지 않은 probe는 실행 중인 테스트가 정확히 하나일 때만 그 테스트의 `droppedProbes`로 집계되고, 둘 이상이면
어느 테스트에도 집계되지 않는다(`DropAttributor`).

- **005-1** (병렬 실행) Given `emptyExec=true`와 `unattributedExec=true`, 계측 대상인 서블릿 필터가 직접 401로 응답하는
  요청, 그리고 동시에 시작돼 있는 다른 테스트 하나, When 그 요청을 한 테스트로 실행하면, Then 그 테스트의 `.exec`에는
  클래스 데이터가 없고 사이드카의 `keySource`는 `control`이며, 필터 클래스는 `_diagnostics/_ambiguous-*.exec`에 있다.
  [`EmptyExecForkedE2E#anApplicationFilterIsOutsideTheTestsExec`]
- **005-2** (직렬 실행) Given `unattributedExec=true`이고 `emptyExec`는 없으며 다른 테스트가 실행 중이 아닐 때,
  When 같은 요청을 한 테스트로 실행하면, Then 그 테스트의 파일이 쓰이고(`.exec`에 클래스 데이터 없음) 사이드카에
  `droppedProbes` 1 이상과 `incompleteAttribution` true가 있으며, 필터 클래스는 `_diagnostics/_single-active-*.exec`에
  있다. 계측 대상이 아닌 필터가 응답한 테스트는 파일이 없다.
  [`EmptyExecForkedE2E#withNoOtherTestRunningTheFilterCountsAsDrops`]

### EE-REQ-006 (Must) 이미 파일이 있는 testId를 기록 없이 stop할 때

- **006-1** Given `emptyExec=true`와 probe를 기록하고 stop된 테스트 T, When T를 다시 start해(재시도) 기록 없이 text
  stop이나 인-프로세스 stop으로 끝내면, Then `T.exec`는 클래스 데이터가 없는 파일로 바뀌고 `T.json`의 `result`는 나중
  시도의 값이다. [`EmptyTestPersistenceTest#anEmptyRetryReplacesTheEarlierAttempt` — text stop으로 확인. 인-프로세스
  stop은 같은 `ExecWriter.write`를 쓴다]
- **006-2** 옵션이 없으면 앞선 시도의 두 파일이 그대로 남는다(지금 동작).
  [`EmptyTestPersistenceTest#withoutEmptyExecAnEmptyRetryLeavesTheEarlierAttempt`]
- **006-3** Given `emptyExec=true`와 text stop으로 파일이 쓰인 테스트 T, When T를 다시 start해 기록 없이
  `format=binary&persist=true`로 stop하면, Then `T.exec`는 클래스 데이터가 없는 파일로 바뀌고 `T.json`은 앞선 시도의
  것이 그대로 남는다. `persist=false`면 두 파일 모두 그대로다. 두 파일이 서로 다른 시도를 가리키게 되는 것은 binary
  stop이 사이드카를 쓰지 않는 데서 오는 기존 동작이고(기록이 있는 재시도도 같다), 이 변경에서는 바꾸지 않는다.
  [`ControlEndpointStopBinaryTest#binaryStopOfAnEmptyRetryLeavesTheEarlierSidecar`]
- **006-4** Given `emptyExec=true`와 이어진 store(앞선 세대가 디스크에 있다), When 이번 세대가 기록 없이 stop되면,
  Then `T.exec`는 앞선 세대의 커버리지를 그대로 갖고(병합), `T.json`의 `classCount`는 디스크의 파일 기준이며
  `status`는 `complete`이고 `recordedProbes`는 없다. 옵션이 없으면 stop은 아무것도 쓰지 않아 축출 때의 파일이 남는다.
  [`EmptyTestPersistenceTest#anEmptyStopOfAContinuedStoreKeepsWhatIsOnDisk`]

### EE-REQ-007 (Must) 옵션 파싱

- **007-1** `emptyExec`는 알려진 옵션이다(시작 시 `unknown option` 경고가 없다). 값이 `true`(대소문자 무관)이면 켜지고,
  그 밖의 값이거나 없으면 경고 없이 꺼져 있다. [`AgentOptionsParseWarningsTest#knownKeysSetIsFrozenForThisCycle`]
- **007-2** 빌드 플러그인에서는 `agentOptions`에 이름으로 넣는다. 플러그인은 자기가 정하는 이름(`destdir`, `port`,
  `includes` 등)과 형식이 잘못된 이름·값은 거부하지만, 에이전트가 그 이름을 아는지는 검사하지 않고 전달한다. 그래서
  플러그인을 고치지 않아도 `emptyExec`가 전달된다. [Inspection: `gradle-plugin/.../PjacocoArgs.appendAgentOptions`,
  `maven-plugin/.../PrepareAgentMojo.appendAgentOptions`. 규칙은 BSA-REQ-052, 전달은 기존 테스트 `PjacocoArgsTest`,
  `PjacocoAgentOptionsFunctionalTest`, `PrepareAgentOptionsTest`가 검증한다]

### EE-REQ-008 (Must) `@KafkaListener` 메서드를 호출하는 Spring Kafka 어댑터가 `testKeyHeader`로 테스트에 연결된다

요청 문서 항목 3의 Kafka 건에 "설정으로 풀린다"고 답하기 위한 확인이다. 기존 테스트는 앱이 직접 구현한 리스너
클래스만 다뤘다. `@KafkaListener`를 붙인 메서드는 Spring Kafka가 만든 어댑터를 거쳐 호출된다. 이 요구사항은 그 어댑터를
직접 호출했을 때의 동작까지만 다룬다.

- **008-1** Given `testKeyHeader`가 켜진 에이전트와 시작된 테스트 T, When 헤더 값이 T인 레코드를
  `RecordMessagingMessageListenerAdapter`(대상 메서드의 인자 `String`)의 `onMessage`에 주면, Then 대상 메서드는 T의
  store 아래에서 실행되고, 호출이 끝나면 스레드의 컨텍스트가 원래대로 돌아온다. 헤더가 없는 레코드는 어느 테스트
  아래에서도 실행되지 않는다. [`MessagingWeaveIT#annotatedRecordListenerMethodRunsUnderTheHeaderTest`]
- **008-2** 헤더 값이 모두 T인 배치를 `BatchMessagingMessageListenerAdapter`(대상 메서드의 인자 `List<String>`)의
  `onMessage`에 주면 같은 결과다. [`MessagingWeaveIT#annotatedBatchListenerMethodRunsUnderTheHeaderTest`]

확인하지 않은 것: 애너테이션 처리, 리스너 컨테이너, 실제 브로커를 거치는 실행은 이 문서의 테스트에 없다(테스트의
대상 메서드에는 `@KafkaListener`가 붙어 있지 않고, Spring Kafka 2.9.13의 어댑터에 에이전트를 붙여 직접 호출한다). 배치
`@KafkaListener`는 2026-12-23 독푸딩에서 Spring Kafka 3.2와 실제 브로커(EmbeddedKafka, Docker의 Kafka 3.9)로 확인한
기록이 [BSA 요구사항명세](2026-12-22-batch-and-scheduled-attribution-requirements.md)의 "검증 기록"에 있다. 레코드
하나를 받는 `@KafkaListener`를 실제 브로커로 확인한 기록은 없다.

## 4. 추적 매트릭스

| REQ-ID | 요구사항 | 수용 테스트 | 레벨 | 상태 |
|---|---|---|---|---|
| EE-REQ-001 | `emptyExec=true`면 기록이 없는 테스트도 파일로 남는다 | `EmptyExecForkedE2E` (1), `EmptyTestPersistenceTest` (3) | Forked E2E, Unit | 🟢 green |
| EE-REQ-002 | 옵션이 없으면 stop은 지금과 같다 | `EmptyExecForkedE2E` (1), `EmptyTestPersistenceTest` (3), `ControlEndpointStopBinaryTest` (1) | Forked E2E, Unit | 🟢 green |
| EE-REQ-003 | 사이드카로 기록 없음·손실·연결 여부를 구분한다 | `EmptyExecForkedE2E` (1), `EmptyTestPersistenceTest` (2) | Forked E2E, Unit | 🟢 green |
| EE-REQ-004 | binary stop·인-프로세스 stop | `EmptyExecForkedE2E` (1), `ControlEndpointStopBinaryTest` (1), `EmptyTestPersistenceTest` (1) | Forked E2E, Unit | 🟢 green |
| EE-REQ-005 | 앱 서블릿 필터의 제약이 문서와 같다 | `EmptyExecForkedE2E` (2) | Forked E2E | 🟢 green |
| EE-REQ-006 | 이미 파일이 있는 testId의 기록 없는 stop | `EmptyTestPersistenceTest` (3), `ControlEndpointStopBinaryTest` (1) | Unit | 🟢 green |
| EE-REQ-007 | 옵션 파싱 | `AgentOptionsParseWarningsTest` (1), Inspection | Unit, Inspection | 🟢 green |
| EE-REQ-008 | Spring Kafka 어댑터와 `testKeyHeader` | `MessagingWeaveIT` (2) | Integration | 🟢 green |
| EE-REQ-090 | 서블릿 필터 체인을 테스트에 연결 | — | — | 🔵 범위 밖 |
| EE-REQ-091 | 리액티브(WebFlux, reactor-netty) 요청을 테스트에 연결 | — | — | 🔵 범위 밖 |

커버리지 대상(Must) 8건 가운데 8건 green. 실행 기록(2026-12-28, JDK 11): `:agent:test`, `:agent:integrationTest`,
`:agent:e2eTest`, `:agent:e2eCondyTest`, `:agent:e2eJakartaTest`.

## 5. 범위 밖

- **EE-REQ-090 서블릿 필터 체인.** `FilterChain.doFilter`를 함께 위빙하는 설계와 구현이 2026-12-12에
  `feat/servlet-filter-baggage` 브랜치에 만들어졌고(설계 문서
  `docs/superpowers/specs/2026-12-12-servlet-filter-and-baggage-fallback-design.md`, 그 브랜치에만 있다), 같은 날
  사전 릴리스 **`v2.1.0-rc.1`** 로 나갔다(태그와 `release/2.1.0-rc.1` 브랜치, Maven Central의 옛 이름
  `io.github.beltian.pjacoco:pjacoco-agent:2.1.0-rc.1`). 그러나 정식 `v2.1.0`(2026-12-18), `v3.0.0`, `v3.0.1`에는
  들어 있지 않다. 이력(2026-12-28 확인):
  - rc.1은 PR #38의 브랜치(`feat/micrometer-b3-baggage`) 위에 필터 커밋 5개(`e0c20e5`..`b1f2324`)와 릴리스 준비 커밋
    (`ce87625`)을 쌓은 곁가지에서 나왔다. 그 5개 커밋으로 PR을 연 기록이 없다.
  - 정식 2.1.0은 PR #38이 main에 rebase 병합된 뒤(2026-12-18) main에서 나왔다. `v2.1.0-rc.1`은 `v2.1.0`·`v3.0.0`·
    `v3.0.1` 어느 것의 조상도 아니다.
  - main의 이력에 `FilterChain`을 넣거나 뺀 커밋이 없고, `v2.1.0`·`v3.0.0`·`v3.0.1` 태그의 소스에 `FilterChainAdvice`가
    없다. Maven Central의 3.0.1 jar(sha1 `219899db…`)에도 그 클래스가 없다.
  - 필터 변경을 빼기로 한 결정의 기록은 찾지 못했다. 곁가지에서 rc를 내고 정식 릴리스는 main에서 낸 흐름 때문에
    빠진 것으로 보인다(추측).
  - 같은 시나리오(`sample.emptyexec.EmptyExecChild`: 계측 대상 필터가 401로 응답, 다른 테스트가 함께 실행 중)를
    릴리스된 jar 셋으로 돌린 결과:

    | 에이전트 jar | 필터가 401로 응답한 테스트의 `.exec` | 필터 클래스 |
    |---|---|---|
    | 2.1.0-rc.1 | 있음 | 들어 있음 |
    | 2.1.0 | 없음 | — |
    | 3.0.1 | 없음 | — |

  그 뒤 main의 `ServletAdvice`가 바뀌어(`testKeyHeader`, 컨텍스트 고정) 그 커밋들은 그대로는 얹히지 않는다. 이 변경은
  트레이서 키의 폴백 규칙도 함께 바꾸므로 따로 결정해 진행한다. 들어가면 EE-REQ-005의 테스트를 반대 단언으로
  고친다.
- **EE-REQ-091 리액티브 스택.** 요청 하나가 여러 스레드의 콜백으로 나뉘어 실행되므로 서블릿처럼 진입·종료 한 쌍으로
  컨텍스트를 잡을 수 없다. 설계부터 필요한 일이다.
- **메서드 첫 줄의 예외를 기록하기.** JaCoCo의 probe 배치에 따른 것이고 표준 JaCoCo 리포트도 같은 줄을 실행되지 않은
  것으로 보인다. `.exec`가 JaCoCo와 같아야 한다는 이 프로젝트의 전제(vanilla 동등)와 충돌하므로 바꾸지 않는다.
- **binary stop이 남기는 앞선 시도의 사이드카(006-3).** 기록이 있는 재시도에도 있던 기존 동작이다. binary stop이
  사이드카를 지우거나 쓰게 하려면 그 응답을 쓰는 소비자와의 계약을 함께 정해야 한다.

- **한 출력 폴더를 여러 JVM이 같이 쓰는 구성.** `emptyExec=true`에서는 그 테스트의 코드를 실행하지 않은 JVM도 같은
  이름의 파일을 쓰므로, 같은 testId의 stop을 받은 다른 JVM의 파일을 덮어쓴다. 에이전트는 다른 JVM이 쓴 파일과 앞선
  시도가 남긴 파일을 구분할 수 없고, 재시도에서는 바꾸는 것이 요구사항(006-1)이다. 코드로 막지 않고 README에 출력
  폴더를 JVM마다 따로 두라고 적었다.

## 6. 리뷰 처리 기록 (2026-12-28)

리뷰어 둘: Claude Opus(`design-doc-reviewer`), kiro-cli `gpt-5.6-terra`. 둘 다 "조건부 승인"이었다. Gemini 슬롯은
2026-12-22의 사용자 지시에 따라 돌리지 않았다.

| 지적 | 낸 쪽 | 처리 |
|---|---|---|
| `recordedProbes` 0은 드롭이 있는 테스트에도 나오므로 "숫자 하나로 판정"이 틀렸다 | Claude | 반영. 2장의 읽는 법 표, 003-3과 테스트, README |
| 36건 가운데 Kafka 8건은 파일이 이미 있다 | Claude | 반영. 1장 |
| EE-REQ-005의 전제(다른 테스트가 실행 중, `unattributedExec`)가 빠졌고 직렬 실행의 결과가 다르다 | Claude | 반영. 005-1의 Given, 005-2와 테스트, README |
| 플러그인이 `agentOptions`의 이름을 검사하지 않는다는 문장이 틀렸다 | 둘 다 | 반영. 007-2 |
| 이어진 store와, idle flush된 파일이 있을 때의 stop이 정해지지 않았다 | Claude | 반영. 용어, 001-1의 한정, 002-1의 괄호, 006-4와 테스트 |
| binary stop으로 끝낸 재시도는 앞선 사이드카를 남긴다 | 둘 다 | 동작을 명세하고 테스트로 고정(006-3). 사이드카를 지우자는 제안(terra)은 받지 않음: 기록이 있는 재시도에도 있던 기존 동작이고 binary stop 응답의 계약과 함께 정할 일이다(5장) |
| 002-2의 테스트가 `.json`을 확인하지 않는다 | Claude | 반영. 세 테스트에 단언 추가 |
| 001-3의 테스트가 옵션을 끈 실행과 비교하지 않는다 | Claude | 반영. 바이트 비교 테스트 |
| 빈 store의 다른 경로 사이드카에 `recordedProbes`가 늘어나는 것이 요구사항에 없다 | Claude | 반영. 002-4와 테스트 |
| `keySource`가 `control`이라는 것의 뜻이 좁게 읽힌다 | Claude | 반영. 2장, 003-2, 테스트에 필터 케이스의 단언 추가 |
| "`true`일 때만"은 `Boolean.parseBoolean`과 다르다 | Claude | 반영. 007-1과 테스트 |
| (스펙 준수 리뷰, Claude Opus) 필터가 `sendError`로 거절하는 경우와 트레이서가 활성인 경우의 `keySource`가 빠졌다. 몇몇 테스트가 수용기준보다 덜 확인한다. 옵션을 켰을 때 `testsCompleted`와 키 기억이 함께 바뀐다. README의 "그 앞까지는 기록된다"가 과하다 | Claude | 반영. 2장, 003-1·003-2, 테스트 5곳의 단언, README |
| (코드 품질 리뷰) `emptyExec=true`에서 출력 폴더를 같이 쓰는 JVM끼리 파일을 덮어쓴다 | Claude | 반영. README 한·영과 5장. 코드 변경 없음(코드를 따라가 확인한 지적이고 실행해 재현하지는 않았다) |
| (코드 품질 리뷰) binary stop의 `X-Pjacoco-Persisted` 헤더가 실제로 썼는지가 아니라 요청 값을 돌려준다 | Claude | 받지 않음. 이 변경 전부터 있던 동작이고 200 응답도 같다 |
| (코드 품질 리뷰) 지적 없음, 승인 | terra | — |
| stop과 진행 중인 probe의 순서를 정하고 장벽을 두어 테스트하라 | terra | 받지 않음. 기록이 있는 테스트에도 똑같이 있는 기존 성질이고, probe 기록에 잠금을 넣으면 핫패스가 바뀐다. 판정 시점과 "정하지 않는다"는 것을 용어에 적었다 |
| EE-REQ-008이 `@KafkaListener` 전체를 검증한 것처럼 읽힌다 | terra | 반영. 요구사항을 어댑터 직접 호출로 좁히고 확인하지 않은 것을 적었다 |
