# 서블릿 필터 체인 연결과 미등록 트레이서 키의 헤더 폴백 요구사항명세

> 출처(design spec): [`../specs/2026-12-12-servlet-filter-and-baggage-fallback-design.md`](../specs/2026-12-12-servlet-filter-and-baggage-fallback-design.md)
> (2026-12-12 작성, 6장이 2026-12-28의 3.x 이식 내용)
> 구현 계획: [`../plans/2026-12-12-servlet-filter-and-baggage-fallback.md`](../plans/2026-12-12-servlet-filter-and-baggage-fallback.md)
> (2.1.0-rc.1 때의 계획. 이식에는 따로 계획 문서를 만들지 않았다)
> 완료 정의(DoD): 커버리지 대상 요구사항의 **모든 수용기준**이 통과하는 테스트 1개 이상과 대응한다. 테스트가
> 아닌 방법으로 확인한 수용기준은 그 방법과 이유를 적는다.

## 이 문서가 만들어진 경위

이 기능은 2026-12-12에 설계·구현되어 사전 릴리스 `v2.1.0-rc.1`로 나갔지만 main에 병합된 적이 없어 정식
`v2.1.0`·`v3.0.0`·`v3.0.1`에는 없었다(이력은
[emptyExec 요구사항명세](2026-12-28-empty-exec-requirements.md) 5장). 2026-12-27 agentic-bbtg 평가에서 서비스 둘의
JWT 필터가 테스트별 exec 328개 어디에도 들어 있지 않은 것이 확인되어, 2026-12-28에 사용자 지시로 rc.1의 커밋 5개
(`e0c20e5`..`b1f2324`)를 `feat/servlet-filter-weave` 브랜치(`feat/empty-exec-option` 위)로 옮겼다. rc.1 때는
요구사항명세가 없었고 설계 문서 5장의 검증 계획만 있었다. 이 문서는 그 검증 계획과, 이식하면서 3.x의
`testKeyHeader`와 합친 부분, 리뷰에서 드러난 부분을 요구사항으로 옮긴 것이다.

rc.1의 두 변경(필터 체인 연결, 미등록 트레이서 키의 헤더 폴백)을 함께 옮겼다. 사용자에게 둘을 나눌지 묻지 않고
rc.1에 나간 그대로를 옮기는 쪽을 택했다. 헤더 폴백 규칙이 필요한 경우는 요청을 해석하는 진입 시점에 trace scope가
이미 열려 있을 때다: OTel javaagent가 필터 체인보다 먼저 scope를 여는 앱(앱의 class path에 OTel API가 있을 때), 그리고
필터 체인을 거치지 않는 서블릿 진입. Spring Boot 3 + Brave에서는 scope를 여는 필터(`ServerHttpObservationFilter`)가
최외곽 진입 뒤에 실행되므로, 필터 체인 연결만으로도 헤더가 먼저 읽힌다.

용어:

- **연결**: 요청 스레드의 `CoverageContext`에 테스트 store를 두는 것. 그 뒤 그 스레드에서 발생한 probe가 그 테스트에
  기록된다.
- **디스패치**: 컨테이너가 필터 체인과 서블릿을 한 번 실행하는 것. 클라이언트 요청 하나가 디스패치 여러 번이 될 수
  있다: 원래 요청(`REQUEST`), 오류 페이지로의 재디스패치(`ERROR`, Spring Boot의 `/error`), 비동기 재디스패치
  (`ASYNC`). `FORWARD`/`INCLUDE`는 같은 스레드에서 안쪽에 중첩된다.
- **최외곽 진입**: 한 디스패치에서 처음 만나는 `FilterChain.doFilter` 또는 `HttpServlet.service`. 필터 체인은 필터마다
  다시 `doFilter`를 부르므로 진입이 중첩된다. 연결과 집계는 **디스패치 단위**다.
- **트레이서 모드**: `traceKeyAutoCreate=true`. 요청이 trace id로 연결되고 store가 자동으로 만들어진다.
- **헤더 폴백**: `baggage: test.id=…`, `test.id`, `baggage-test.id` 헤더로 연결하는 것.
- **명시 헤더**: 에이전트 옵션 `testKeyHeader`로 이름을 정한 헤더. trace id와 헤더 폴백보다 앞선다.
- 검증 레벨(Forked E2E / E2E / Unit)은
  [BSA 요구사항명세](2026-12-22-batch-and-scheduled-attribution-requirements.md)의 정의와 같다. 여기서 **E2E**는 실제
  `-javaagent`를 붙인 JVM에서 Jetty(javax 9.4, jakarta 11) 또는 Spring Boot 3 앱을 띄워 결과 파일로 확인하는 테스트다.

## 요구사항 목록

각 수용기준 끝의 `[…]`는 그 기준을 검증하는 테스트(`클래스#메서드`)다. `ReentrancyTest`는
`ServletAdviceFallbackAndReentrancyTest`의 줄임이다.

### SFW-REQ-001 (Must) 서블릿 필터의 코드가 그 요청의 테스트에 기록된다

- **001-1** Given 계측 대상인 서블릿 필터와 서블릿, 시작된 테스트 T, When T의 헤더를 단 요청이 필터 → 서블릿 → 필터
  순으로 처리되면, Then 필터의 전처리·후처리 코드와 서블릿의 코드가 모두 `T.exec`에 있다(javax, jakarta 둘 다).
  [`FilterChainCoverageE2E#preFilterServletAndPostFilterAllAttributedToSameTest`,
  `FilterChainCoverageJakartaE2E#preFilterServletAndPostFilterAllAttributedToSameTestJakarta`,
  `MmStrictBaggageAndFilterE2E#strictModeWithActiveBraveCoversFilterPrePostControllerAndEarly401`]
- **001-2** When 필터가 401로 직접 응답해 서블릿에 도달하지 않으면, Then 그 필터의 코드가 `T.exec`에 있고 서블릿의
  코드는 없다.
  [`FilterChainCoverageE2E#early401FilterShortCircuitWithoutServletIsCovered`,
  `FilterChainCoverageJakartaE2E#early401FilterShortCircuitWithoutServletIsCoveredJakarta`,
  `MmStrictBaggageAndFilterE2E#strictModeWithActiveBraveCoversFilterPrePostControllerAndEarly401`,
  `EmptyExecForkedE2E#anApplicationFilterThatAnswersIsInTheTestsExec`]
- **001-3** Given 두 테스트의 요청 60개가 8개 스레드에서 한꺼번에 필터 체인을 지날 때(한쪽은 필터 → 서블릿 → 필터,
  다른 쪽은 필터가 401), Then 각 테스트의 exec에는 자기 요청의 줄만 있고 상대의 줄은 없다.
  [`FilterChainCoverageE2E#concurrentRequestsThroughTheFilterChainStayApart`]
- **001-4** Given 요청을 보내지 않는 다른 테스트가 함께 시작돼 있을 때, Then 필터의 probe는 그 요청의 테스트에만
  들어가고, 다른 테스트의 exec나 진단 파일(`_diagnostics/_ambiguous-*`)에 들어가지 않으며, 사이드카의 `keySource`는
  `control,baggage`다. [`EmptyExecForkedE2E#anApplicationFilterThatAnswersIsInTheTestsExec`]
- **001-5** Given 그 테스트만 실행 중일 때(직렬), Then 필터의 probe가 그 테스트의 `droppedProbes`로 집계되지 않고
  exec에 기록된다. 계측 대상이 아닌 필터가 응답한 테스트는 여전히 기록이 없다(파일 없음).
  [`EmptyExecForkedE2E#withNoOtherTestRunningTheFilterIsRecordedNotDropped`]

### SFW-REQ-002 (Must) 디스패치가 끝나면 스레드에 아무것도 남지 않고, 중간에는 유지된다

- **002-1** Given 필터 체인이 세 겹이고 그 안에서 서블릿이 실행될 때, Then 서블릿이 끝난 뒤에도 바깥 필터의
  후처리 동안 컨텍스트가 유지되고, 최외곽 진입이 끝날 때에만 지워진다.
  [`ReentrancyTest#nestedFilterChainPreservesContextUntilOutermostExit`]
- **002-2** When 필터가 예외를 던지면, Then 프레임이 풀리고 다음 요청이 영향을 받지 않는다.
  [`FilterChainCoverageE2E#throwingFilterUnwindsFrameAndDoesNotCorruptNextRequest`,
  `FilterChainCoverageJakartaE2E#throwingFilterUnwindsFrameAndDoesNotCorruptNextRequestJakarta` — 이 두 E2E는 다음
  요청이 같은 스레드에서 처리된다고 보장하지 않는다. 같은 스레드의 재사용은 002-3의 단위 테스트가 확인한다]
- **002-3** 짝이 맞지 않는 종료 호출과 스레드 재사용(헤더가 있는 요청 뒤에 헤더가 없는 요청)에서 프레임과
  컨텍스트가 새지 않는다. [`ReentrancyTest#unbalancedExitAndSequentialThreadReuseStayClean`]
- **002-4** Given 스레드에 이미 컨텍스트가 있을 때(인-프로세스 경로의 테스트 스레드), Then 진입은 그것을 그대로 쓰고
  헤더가 없다고 보고하지 않는다. 서블릿에 도달한 디스패치는 끝날 때 컨텍스트를 지운다(v3.0.1의
  `HttpServlet.service`와 같다. MockMvc 호출이 여기에 해당한다).
  [`ReentrancyTest#mockMvcPreBoundContextEmitsNoMissingSignal`]
- **002-5** Given 스레드에 이미 컨텍스트가 있고, When 서블릿에 도달하지 않는 필터 체인이 직접 호출되어(필터의 단위
  테스트: `filter.doFilter(req, res, new MockFilterChain())`나 손으로 만든 체인) 스스로는 아무것도 연결하지 않으면,
  Then 체인이 끝난 뒤에도 그 컨텍스트가 그대로 남아 테스트 메서드의 나머지가 기록되고, 헤더가 없다고 보고되지
  않는다. 체인이 헤더로 요청을 직접 연결했으면(이미 있던 것과 같은 store여도) 끝날 때 지운다: 단위 테스트의 가짜
  요청에 받아들여지는 `baggage`나 명시 헤더를 넣은 경우가 여기에 해당한다. 트레이서 모드에서 체인보다 먼저 열린
  scope가 둔 store도 서블릿에 도달하지 않은 체인은 그대로 두고, 그 scope가 닫힐 때 정리된다.
  [`ReentrancyTest#filterChainWithoutServletLeavesAPreBoundContext`,
  `ReentrancyTest#filterChainWithoutServletThatBoundTheRequestClears`,
  `ReentrancyTest#filterChainThatBoundTheSameStoreAsBeforeStillClears`,
  `ReentrancyTest#tracerModeChainWithoutServletLeavesThePreBoundScopeStore`,
  `EmptyExecForkedE2E#aFilterUnitTestKeepsItsInProcessContext`]
- **002-6** 헤더는 서블릿 인터페이스(`HttpServletRequest`)를 거쳐 읽으므로, 패키지 전용·익명 요청 래퍼에서도
  읽힌다. [`ReentrancyTest#packagePrivateAndAnonymousRequestWrappersResolveHeadersSafely`]

### SFW-REQ-003 (Must) 명시 헤더(`testKeyHeader`)는 필터 체인 진입에서도 가장 앞선다

rc.1에는 없던 조합이다. 3.0에서 `HttpServlet.service` 진입에 있던 규칙을 최외곽 진입으로 옮겼다.

- **003-1** Given `testKeyHeader`가 켜져 있고 시작된 테스트 T, When 그 헤더 값이 T인 요청이 필터 체인에 들어가면,
  Then 최외곽 진입에서 T에 연결되고 고정되어(트레이서 scope가 바꾸지 못한다) 필터와 서블릿, 바깥 필터의
  후처리까지 유지되며, 디스패치가 끝나면 고정이 풀린다. 트레이서가 활성이어도 서블릿 쪽 진입은 trace id의 store를
  만들지 않는다(체인보다 먼저 열린 scope가 이미 만든 store는 남지만 이 요청의 probe는 거기에 들어가지 않는다).
  사이드카의 `keySource`는 `control,header`다.
  [`ReentrancyTest#testKeyHeaderBindsAndPinsAtTheOutermostFilterChainEntry`,
  `EmptyExecForkedE2E#theTestKeyHeaderBindsTheFilterToo`]
- **003-2** When 그 헤더가 받아들여지지 않으면, Then 디스패치 전체가 차단되어 필터와 서블릿의 probe가 어느 테스트에도,
  trace id의 store에도 들어가지 않고, 같은 요청의 `baggage` 헤더로도 넘어가지 않으며, `missingTestIdInbound`는 늘지
  않는다. 받아들여지지 않는 경우는 둘이다: strict에서 시작되지 않은 테스트를 가리킬 때(`rejected` 1 증가), 값이 파일
  이름으로 쓸 수 없을 때(`autoRegister=true`에서도. `unsafeTestKeys` 1 증가). `autoRegister=true`에서 모르는 이름은
  store가 만들어지고 고정된다.
  [`ReentrancyTest#refusedTestKeyHeaderBlocksTheWholeRequest`,
  `TestKeyHeaderTest#pathLikeHeaderKeyIsRefusedEvenInLenientMode`, `TestKeyHeaderTest#headerKeyFollowsTheRegistryContract`
  — 뒤의 둘은 3.0의 기존 테스트로, 프레임 없이 `activate`를 직접 부른다]
- **003-3** 옵션이 켜져 있어도 요청에 그 헤더가 없으면 아래 규칙(SFW-REQ-004~005)대로 연결된다.
  [`ReentrancyTest#absentTestKeyHeaderLeavesBaggageResolutionAtTheFilterChain`]

### SFW-REQ-004 (Must) `traceKeyAutoCreate`가 꺼져 있으면, 등록되지 않은 trace id는 헤더 폴백을 막지 않는다

v3.0.1까지는 요청을 `HttpServlet.service`에서 해석했고 그때는 트레이서의 scope가 이미 열려 있어, 앱에 트레이서(예:
`micrometer-tracing-bridge-brave`)가 있으면 trace id가 먼저 조회됐다. 그 id로 시작된 테스트가 없으면 strict에서는
요청이 거부되고(`rejected` 증가) `autoRegister=true`에서는 trace id 이름의 store가 만들어졌으며, 어느 쪽이든 헤더는
읽히지 않았다. 집계가 바뀌는 변경이다.

- **004-1** Given strict, 진입 시점에 이미 활성인 트레이서, 그 trace id로 시작된 테스트 없음, When 요청이 헤더 3종 중
  하나로 시작된 테스트를 가리키면, Then 그 테스트에 연결되고 `rejected`는 0, `fallbackActivations`가 디스패치마다 1
  늘어난다.
  [`ReentrancyTest#strictUnregisteredTracerKeyFallsBackToAllThreeBaggageHeaders`(프레임 없이),
  `ReentrancyTest#unregisteredTraceAlreadyActiveAtTheFilterChainEntryFallsBackToBaggage`(필터 체인 진입).
  `MmStrictBaggageAndFilterE2E#strictModeWithActiveBraveCoversFilterPrePostControllerAndEarly401`은 Brave 앱에서의 최종
  결과(`rejected` 0, 헤더의 테스트에 필터와 컨트롤러가 기록됨)를 확인한다. 그 앱에서는 scope가 최외곽 진입 뒤에
  열리므로 이 E2E가 "등록되지 않은 trace id를 넘어간다"는 분기 자체를 지나지는 않는다]
- **004-2** Given `autoRegister=true`, 같은 조건, Then 헤더의 testId로 store가 만들어지고 trace id 이름의 store는
  만들어지지 않는다. [`ReentrancyTest#lenientUnregisteredTracerKeyFallsBackToBaggageWithoutCreatingTraceStore`]
- **004-3** trace id와 같은 이름으로 미리 시작된 테스트가 있을 때:
  - 진입 시점에 그 trace의 scope가 이미 열려 있으면 그 테스트에 연결된다(헤더보다 앞선다).
    [`ReentrancyTest#strictPreRegisteredTracerKeyTakesPrecedenceOverBaggage`]
  - 최외곽 진입에서 헤더가 거부됐고 그 뒤 체인 안에서 scope가 열리면, 서블릿 진입에서 그 테스트에 연결된다.
    [`ReentrancyTest#strictMidChainPreRegisteredTracerKeyNotBlockedByEarlierUnregisteredBaggage`]
  - 최외곽 진입에서 헤더가 **받아들여졌으면** 그 헤더의 테스트가 디스패치 전체를 갖는다. 체인 안에서 그런 trace의
    scope가 열려도 바뀌지 않는다(요청이 둘로 나뉘지 않게 한다). v3.0.1에서는 이 경우 trace id의 테스트가 받았다.
    [`ReentrancyTest#headerAcceptedAtTheOutermostEntryOwnsTheDispatch`]
- **004-4** (집계가 바뀌는 경우) Given 진입 시점에 활성인 트레이서, 등록되지 않은 trace id, 헤더 없음, Then strict에서는
  `rejected`가 아니라 `missingTestIdInbound`가 1 늘고, `autoRegister=true`에서는 trace id 이름의 store가 만들어지지
  않는다. [`ReentrancyTest#strictUnregisteredTracerKeyWithNoBaggageCountsAsMissingTestId`,
  `ReentrancyTest#lenientUnregisteredTracerKeyWithNoBaggageDoesNotCreateTraceStore`]
- **004-5** 헤더 폴백은 디스패치당 한 번만 평가된다. 시작되지 않은 testId는 중첩된 진입을 거쳐도 `rejected`가 1만
  늘고, 파일 이름으로 쓸 수 없는 testId는 무시되어 `unsafeTestKeys`가 1만 늘며 헤더가 없는 요청으로 집계된다.
  [`ReentrancyTest#strictUnregisteredBaggageThroughNestedChainCountsOnce`,
  `ReentrancyTest#unsafeBaggageKeyIsIgnoredAtTheFilterChain`]
- **004-6** 헤더가 없는 요청은 중첩된 필터를 몇 개 지나든 디스패치당 `missingTestIdInbound`가 한 번만 늘고, 필터가
  일찍 응답한 경우에도 같다. [`ReentrancyTest#untaggedNestedFiltersCountMissingOnceAndEarlyFilter401Activates`]
- **004-7** (집계가 바뀌는 경우) 디스패치마다 따로 해석하고 센다. 필터가 `sendError`로 거절해 컨테이너가 오류 페이지로
  다시 디스패치하면 `fallbackActivations`(또는 `rejected`, `missingTestIdInbound`, `unsafeTestKeys`)가 그 요청에 대해
  두 번 늘어난다. v3.0.1에서는 서블릿에 도달한 `/error` 디스패치에서만 한 번 셌다.
  [`ReentrancyTest#eachDispatchIsResolvedAndCountedOnItsOwn`. 실제 앱에서는 아래 "실제 앱으로 확인한 것"의 수치]

### SFW-REQ-005 (Must) 트레이서 모드에서는 `REQUEST` 디스패치가 헤더와 trace id로 나뉘지 않는다

- **005-1** Given `traceKeyAutoCreate=true`, When 필터 체인의 최외곽 진입 시점에 아직 trace scope가 열리지 않았고
  요청에 `baggage` 헤더가 있으면, Then 그 시점에는 헤더로 연결하지 않고, 안쪽 필터가 연 trace scope의 store가 그
  뒤의 처리를 갖는다(`fallbackActivations` 0, 헤더 이름의 exec 없음). **scope가 열린 뒤에 실행되는** 필터의
  전처리·후처리와 컨트롤러가 trace id의 exec에 있다(E2E의 `AuthHeaderFilter`는 `ServerHttpObservationFilter` 뒤에
  실행되도록 순서를 준 필터다). scope보다 먼저 실행되는 필터는 기록되지 않는다(알려진 한계).
  [`ReentrancyTest#tracerModeFilterChainDefersBaggageSoMidChainScopeWeaveOwnsRequestWithoutSplit`,
  `MmStrictBaggageAndFilterE2E#tracerModeWithBaggageHeaderDoesNotSplitFilterAndControllerCoverage`]
- **005-2** 같은 조건에서 그 필터가 401로 직접 응답해 서블릿에 도달하지 않아도, 필터의 코드는 trace id의 exec에 있고
  헤더 이름의 exec는 생기지 않는다.
  [`MmStrictBaggageAndFilterE2E#tracerModeEarly401StaysInTheTraceStore`]
- **005-3** 진입 전에 trace scope 위빙이 이미 store를 연결해 두었으면(OTel javaagent만 있는 앱) 그것을 유지하고
  헤더로 덮어쓰지 않는다. [`ReentrancyTest#tracerModePreservesPreBoundScopeWeaveContextWithoutBaggageOverwrite`]
- **005-4** 트레이서가 없는 앱에서 트레이서 모드를 켠 경우, 헤더 폴백은 서블릿 진입에서 이루어진다. strict에서는
  시작된 testId만 연결되고(`traceKeyAutoCreate`만으로는 헤더의 testId로 store가 만들어지지 않는다.
  `autoRegister=true`면 만들어진다), 필터가 서블릿 전에 응답하면 헤더가 없다고 잘못 보고하지 않는다.
  [`ReentrancyTest#tracerModeWithoutTracerFallsBackAtServletAndEnforcesReqMm006`,
  `ReentrancyTest#tracerModeEarlyFilterExitWithBaggageDoesNotEmitFalseMissingTestId`]

### SFW-REQ-006 (Must) 기존 동작을 깨지 않는다

- **006-1** 필터가 하나도 없는 서블릿 요청(Jetty는 이때 필터 체인을 거치지 않는다)과 기존 서블릿 E2E, 트레이서
  경로 E2E, Boot 3 E2E가 그대로 통과한다. [`:agent:e2eTest`의 `SpecAcceptanceE2E` 등 기존 테스트,
  `:agent:e2eJakartaTest`의 `SpecAcceptanceJakartaE2E`, `e2e-mm-boot3`의 `MmBoot3BootE2E`·`MmTracerPathE2E`·
  `MmDistributedFieldE2E`]
- **006-2** probe 기록 경로(`CoverageBridge.recordCoverage`)는 바뀌지 않는다. [`HotPathGuardTest`]
- **006-3** 필터 체인 위빙을 설치하지 못해도 서블릿 위빙은 설치된다. [Inspection:
  `ServletInboundActivator.install`이 서블릿 위빙을 먼저 설치하고, 필터 쪽 설치만 `try`로 감싼다. 테스트로 고정하지
  않은 이유: 두 번째 설치만 실패하게 하려면 제품 코드에 테스트용 주입 지점을 넣어야 한다]

## 디스패치 유형별 동작

| 유형 | 동작 | 확인 방법 |
|---|---|---|
| `REQUEST` | 최외곽 진입에서 연결, 끝날 때 정리 | 위 E2E 전부 |
| `FORWARD`, `INCLUDE` | 같은 스레드에서 안쪽에 중첩되어 같은 연결을 쓴다 | 설계(프레임의 깊이 계산). 전용 테스트 없음 |
| `ERROR` | 앞선 디스패치가 끝난 뒤의 새 최외곽 진입이다. 요청의 헤더로 다시 연결된다 | 단위 `eachDispatchIsResolvedAndCountedOnItsOwn`, 아래 실제 앱 실행(Spring Boot의 `/error`) |
| `ASYNC` | `ERROR`와 같이 새 최외곽 진입으로 다시 연결된다. 그 사이 다른 스레드에서 실행된 작업은 트레이서 모드가 아니면 연결되지 않는다 | 설계. 전용 테스트 없음 |

## 추적 매트릭스

| REQ-ID | 요구사항 | 수용 테스트 | 레벨 | 상태 |
|---|---|---|---|---|
| SFW-REQ-001 | 서블릿 필터의 코드가 그 요청의 테스트에 기록된다 | `FilterChainCoverageE2E` (3), `FilterChainCoverageJakartaE2E` (2), `MmStrictBaggageAndFilterE2E` (1), `EmptyExecForkedE2E` (2) | E2E, Forked E2E | 🟢 green |
| SFW-REQ-002 | 디스패치가 끝나면 남지 않고 중간에는 유지된다 | `FilterChainCoverageE2E` (1), `FilterChainCoverageJakartaE2E` (1), `EmptyExecForkedE2E` (1), `ReentrancyTest` (8) | E2E, Forked E2E, Unit | 🟢 green |
| SFW-REQ-003 | 명시 헤더는 필터 체인 진입에서도 가장 앞선다 | `EmptyExecForkedE2E` (1), `ReentrancyTest` (3), `TestKeyHeaderTest` (2) | Forked E2E, Unit | 🟢 green |
| SFW-REQ-004 | 등록되지 않은 trace id는 헤더 폴백을 막지 않는다 | `MmStrictBaggageAndFilterE2E` (1), `ReentrancyTest` (12) | E2E, Unit | 🟢 green |
| SFW-REQ-005 | 트레이서 모드에서 `REQUEST` 디스패치가 나뉘지 않는다 | `MmStrictBaggageAndFilterE2E` (2), `ReentrancyTest` (4) | E2E, Unit | 🟢 green |
| SFW-REQ-006 | 기존 동작을 깨지 않는다 | 기존 E2E, `HotPathGuardTest`, Inspection | E2E, Unit, Inspection | 🟢 green |

`ReentrancyTest`는 27건이다(002에 8, 003에 3, 004에 12, 005에 4). 커버리지 대상(Must) 6건 가운데 6건 green.
실행 기록(2026-12-28): `:agent:test`, `:agent:integrationTest`, `:agent:e2eTest`, `:agent:e2eCondyTest`,
`:agent:e2eJakartaTest`(JDK 11), `e2e-mm-boot3`의 `test`(JDK 17).

## 실제 앱으로 확인한 것 (테스트 밖, 2026-12-28)

agentic-bbtg 평가에 쓰인 spring-petclinic의 빌드된 jar(Spring Boot 4, Tomcat 11, Spring Security, 앱의
`JwtAuthenticationFilter`)에 에이전트를 붙여, 테스트 하나를 시작하고 `GET /api/vets`를 보낸 뒤 stop했다(직렬,
`includes=org.springframework.samples.petclinic.*`). 두 요청 모두 Spring Security가 403으로 거절한다.

| 요청 | 에이전트 | 테스트의 exec | 사이드카 |
|---|---|---|---|
| 토큰 없음 | 3.0.1 (Central의 jar) | 클래스 없음 | `classCount` 0, `droppedProbes` 4 |
| 토큰 없음 | 이식본 | `security/JwtAuthenticationFilter` | `classCount` 1, 드롭 없음 |
| `Authorization: Bearer not-a-jwt` | 3.0.1 | 클래스 없음 | `classCount` 0, `droppedProbes` 8 |
| `Authorization: Bearer not-a-jwt` | 이식본 | `security/JwtAuthenticationFilter`, `security/JwtUtil` | `classCount` 2, 드롭 없음 |

두 쪽 모두 `keySource`는 `control,baggage`, `rejected`와 `missingTestIdInbound`는 0이다. 3.0.1에서 `control,baggage`인
것은 Spring Boot가 거절된 요청을 `/error`로 다시 디스패치하고 그 디스패치가 `DispatcherServlet`을 지나기 때문이다.
이식본에서는 `fallbackActivations`가 요청당 2다(원래 요청과 `/error` 디스패치가 각각 최외곽 진입이다).
Spring Security의 필터 체인(`FilterChainProxy`의 내부 체인)을 지나는 요청에서 연결과 정리가 동작함을 이 실행으로
확인했다. 자동화된 테스트에는 Spring Security가 없다.

## 알려진 한계

- **응답이 전송된 뒤에 실행되는 코드.** Spring MVC는 컨트롤러의 반환값을 쓰면서 응답을 전송한다. 그 뒤에 실행되는
  필터 코드(`chain.doFilter` 다음 줄)는 클라이언트가 응답을 다 받은 뒤에도 실행 중일 수 있어, 테스트가 응답을
  받자마자 `stop`하면 그 부분이 빠진다. 에이전트가 바꿀 수 없는 순서다. 응답이 후처리보다 먼저 전송된다는 것은
  확인했다(Boot 3 테스트 앱의 응답에, 후처리에서 넣는 `X-Filter-Post` 헤더가 없다). `e2e-mm-boot3`의
  `MmStrictBaggageAndFilterE2E`가 이식 중 전체 실행에서 한 번 실패한 것(단독 3회는 통과)은 이 순서 때문일 가능성이
  가장 높다고 보지만, 그 한 번의 실패를 다시 만들어 확인하지는 않았다. 필터가 후처리를 끝냈다는 로그 줄을 테스트가
  기다리게 고친 뒤로는 전체 실행 5회에서 실패가 없었다.
- **트레이서 모드에서 trace scope보다 먼저 도는 필터.** Brave의 scope는 `ServerHttpObservationFilter`가 연다. 그보다
  먼저 실행되는 필터의 코드는 트레이서 모드에서 기록되지 않는다(Spring Security의 필터 체인은 그 뒤에 실행된다).
- **트레이서 모드의 `ERROR` 디스패치.** `ServerHttpObservationFilter`는 `ERROR` 디스패치에서 실행되지 않아(상속한
  `shouldNotFilterErrorDispatch`가 참) 그 디스패치에는 trace scope가 없다. 그래서 오류 처리 코드는 어느 테스트에도
  연결되지 않거나, 요청에 헤더가 있으면 서블릿 진입에서 그 헤더의 테스트로 간다(원래 디스패치는 trace id의 exec에
  있다). 코드를 읽고 판단한 것이고 실행해 확인하지 않았다. v3.0.1도 같았다. OTel javaagent만 있는 앱의 경우는 설계
  문서 2장에 따로 적혀 있다.
- **트레이서 모드 + 트레이서 없는 앱 + 필터가 일찍 응답.** 헤더 폴백이 서블릿 진입으로 미뤄지므로 그 필터의 코드는
  기록되지 않는다.
- **필터 안에서 요청 래퍼가 덧붙인 명시 헤더.** v3.0.1은 `HttpServlet.service`에서 헤더를 읽었으므로 필터가 래퍼로
  덧붙인 `testKeyHeader`도 보였다. 이제는 최외곽 진입에서 헤더 폴백이나 trace id로 이미 연결됐으면 서블릿 진입에서
  다시 보지 않는다.
- **스레드에 남아 있던 컨텍스트와 서블릿 없는 체인(002-5).** 필터의 단위 테스트를 위해, 서블릿에 도달하지 않고
  스스로 연결하지도 않은 체인은 끝날 때 스레드의 컨텍스트를 건드리지 않는다. 컨테이너의 스레드에 어떤 이유로 낡은
  컨텍스트가 남아 있었다면 헤더 없는 요청을 필터가 응답한 경우 그것이 그대로 남는다(v3.0.1에서도 이 경우 아무것도
  건드리지 않았다). 헤더가 있는 요청이나 서블릿에 도달한 요청은 끝날 때 지운다.
- **컨테이너.** 자동화된 테스트는 Jetty 9.4·11과 Spring Boot 3의 내장 Tomcat이다. Spring Boot 4의 내장 Tomcat 11과
  Spring Security는 위 수동 실행으로 확인했다. Undertow와 독립 실행 Tomcat은 확인하지 않았다(`FilterChain` 구현
  클래스를 이름이 아니라 인터페이스로 찾으므로 같은 방식으로 걸릴 것으로 본다. 추측이다).
- 리액티브(WebFlux) 스택은 대상이 아니다.

## 리뷰 처리 기록 (2026-12-28)

리뷰어: Claude Opus(문서 겸 스펙 준수 `design-doc-reviewer`, 코드 품질 `pr-review-toolkit:code-reviewer`), kiro-cli
`gpt-5.6-terra`(문서, 코드). Gemini 슬롯은 2026-12-22의 사용자 지시에 따라 돌리지 않았다.

| 지적 | 낸 쪽 | 처리 |
|---|---|---|
| 테스트 스레드에서 `FilterChain`을 직접 부르면(Spring의 `MockFilterChain` 등) 체인이 끝날 때 테스트의 컨텍스트가 지워진다. v3.0.1에는 없던 회귀 | Claude 둘 다 (한쪽은 jar로 재현) | 고침. 서블릿에 도달하지 않고 스스로 연결하지 않은 체인은 컨텍스트를 그대로 둔다(002-5). 재현 테스트를 먼저 실패시킨 뒤 수정. 수정분만 다시 리뷰받아(Claude) 문제없다는 판정과 함께 지적 둘을 반영: "스스로 연결했는가"만으로 결과가 갈리는 테스트 추가, 판정 중 예외가 나면 지우는 쪽으로 처리 |
| 004-3이 체인 안에서 scope가 열리는 경우에 거짓이다(받아들여진 헤더가 이긴다) | Claude | 규칙을 사실대로 적고(004-3) 테스트로 고정. 서블릿 진입에서 trace id를 다시 보는 안은 받지 않음: 요청이 둘로 나뉜다 |
| 집계가 요청 단위가 아니라 디스패치 단위다 | Claude, terra | 반영. 용어, 004-1·5·6, 004-7과 테스트, 디스패치 유형 표 |
| `/error` 한계는 OTel만의 것이 아니다. SFW-REQ-005의 범위가 넓다 | Claude | 반영. 005 제목을 `REQUEST`로 한정, 알려진 한계에 추가(코드 근거) |
| Boot 3 E2E는 "등록되지 않은 trace id를 넘어간다"를 지나지 않는다. 두 변경을 함께 넣는 근거가 넓다 | Claude | 반영. 004-1의 설명, 경위의 근거를 좁힘, 필터 체인 진입에서의 단위 테스트 추가 |
| 003-1, 005-3(지금의 005-4)에 조건이 빠졌다 | Claude | 반영 |
| 명시 헤더의 나머지 분기와, 래퍼가 덧붙인 헤더 | Claude | 반영. 003-2, 알려진 한계 |
| 인용한 테스트가 기준보다 덜 확인한다(서블릿 클래스가 없음, 함께 실행 중인 테스트, 같은 스레드) | Claude | 반영. 단언 2개 추가, 002-2에 한정 문구 |
| 경합이 원인이라는 것이 추정인데 사실처럼 적혔다 | Claude | 반영. 확인한 것과 추정을 나눠 적음 |
| 문서에 남은 낡은 문장 넷 | Claude | 반영(emptyExec 명세 5장, 결정 기록, 설계 4.5, README의 "어느 테스트에도 연결되지 않았다") |
| 옮겨 온 테스트에 REQ-ID가 없다 | Claude | 반영. 단위 16건, E2E 8건에 `@DisplayName` |
| 005-1이 scope 전의 필터까지 포함하는 것처럼 읽힌다 | terra | 반영 |
| 겹치는 요청을 필터 체인으로 보내는 E2E가 없다 | terra | 반영. 001-3과 `concurrentRequestsThroughTheFilterChainStayApart` |
| 006-3을 테스트로 검증하라 | terra | 받지 않음. 두 번째 설치만 실패시키려면 제품 코드에 테스트용 주입 지점이 필요하다. Inspection으로 두고 이유를 적음 |
| 디스패치 유형별 계약을 적어라 | terra | 반영. 표. `FORWARD`/`INCLUDE`/`ASYNC`는 전용 테스트가 없다고 적음 |
| (코드) 트레이서 모드에서 필터가 401로 응답하는 실제 앱 E2E가 없다 | terra | 반영. 005-2와 `tracerModeEarly401StaysInTheTraceStore` |
| (코드) 트레이서 모드에서 이미 연결된 컨텍스트를 트레이서에 묻지 않고 유지한다(낡은 컨텍스트 가능성) | Claude (신뢰도 낮음) | 받지 않음. rc.1의 설계 결정이고(설계 4.3의 1단계) OTel javaagent만 있는 앱에서 필요하다 |
