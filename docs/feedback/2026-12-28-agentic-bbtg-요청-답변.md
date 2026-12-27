# agentic-bbtg 요청(2026-12-27)에 대한 pjacoco 쪽 답변

- 요청 문서: `agentic-bbtg-fresh-evaluation/docs/2026-12-27-pjacoco-requests.md`
- 확인한 날: 2026-12-28
- 확인 방법: 평가 저장소 5개(`tests/judgement/work/rest-eval/v4/*/repo`)의 테스트 소스·제품 소스·실행 스크립트와 그
  안에 남아 있는 커버리지 산출물(`build/pjacoco-coverage`, `target/coverage`)을 읽었고, 같은 상황을 pjacoco 저장소의
  테스트로 재현했다. 평가 저장소의 테스트를 직접 다시 돌리지는 않았다(order-service의 이벤트 테스트는 `/opt/kafka`와
  `/usr/lib/postgresql`이 있는 컨테이너가 필요하다).

## 1. 한눈에

예외 주석 36개를 원인별로 나누면 다음과 같다.

| 원인 | 건수 | 어디 | 결함인가 | 지금 할 수 있는 것 |
|---|---|---|---|---|
| A. 계측 대상이 아닌 코드가 응답했다 (400 요청 변환 실패, 405, 404, actuator) | 15 | legacy-tram 9, spring-petclinic 4, error-envelope-service 2 | 아니다. 기록할 probe가 없었다. | 새 옵션 `emptyExec=true` (2장) |
| B. 앱의 서블릿 필터가 실행됐는데 테스트에 기록되지 않았다 (보안 필터의 401/403, JWT 필터 안의 예외) | 10 | order-service 5, spring-petclinic 5 | 3.0.1의 결함이다. 닿은 코드가 있었다. | 고쳤다(릴리스 전). 다음 릴리스에서는 필터 코드가 그 테스트의 `.exec`에 들어간다 (3장) |
| C. 핸들러가 첫 줄에서 예외를 던졌다 | 3 | legacy-tram 2, error-envelope-service 1 | 아니다. JaCoCo의 probe 배치 때문이고 표준 JaCoCo도 같다. | `emptyExec=true` (4장) |
| D. Kafka 컨슈머 스레드 (파일은 있고 클래스가 없다) | 8 | order-service | 아니다. 설정이 빠졌다. | 에이전트 옵션 `testKeyHeader` + 레코드 헤더 (5장). `emptyExec`와는 관계없다 |
| E. Spring Cloud Gateway (reactor-netty) | 주석 없음 | gateway-service | 지원하지 않는 스택이다. | 지금 방식(케이스마다 프로세스 + 표준 JaCoCo)을 유지한다 (6장) |

요청 문서의 숫자와 맞추면 다음과 같다. 항목 2의 4건은 C 3건과 B의 JWT 필터 예외 1건이다. 항목 1의 28건은
A 15건, B의 나머지 9건, 그리고 항목 2의 4건을 합친 수다. 항목 3의 Kafka는 D 8건이다.

버전: order-service는 pjacoco 3.0.0을 쓴다. 3.0.0에는 독립 실행 Tomcat에서 웹앱이 HTTP 500으로 깨지는 결함과,
앱이 `java.util.logging` 루트 레벨을 INFO보다 높이면 계측된 클래스 초기화가 실패하는 결함이 있다. 3.0.1로 올린다.

## 2. 새 옵션 `emptyExec=true` (요청 항목 1)

probe를 하나도 기록하지 않고 `stop`된 테스트에도 파일을 쓰는 에이전트 옵션을 추가했다. 기본값은 `false`다.
**v3.0.1에는 없다.** 저장소의 `feat/empty-exec-option` 브랜치에 있고 아직 릴리스되지 않았다.

```
-javaagent:pjacoco-agent.jar=destdir=<폴더>,port=<제어 포트>,includes=<패키지>,emptyExec=true
```

옵션을 켜면 기록이 없는 테스트에 두 파일이 생긴다.

- `<testId>.exec`: 세션 정보 하나(id가 testId)만 있고 클래스 데이터가 없는 JaCoCo 파일. `ExecFileLoader`와
  `jacococli`가 다른 exec처럼 읽는다.
- `<testId>.json`: `classCount` 0, `recordedProbes` 0, `status` `complete`.

"쟀는데 닿은 코드가 없음"과 "재지 못함"은 이렇게 구분한다.

| 관측 (`emptyExec=true`) | 뜻 |
|---|---|
| 파일이 없다 | 그 testId의 `start`/`stop`이 에이전트에 도달하지 않았다(제어 주소가 틀렸거나 테스트가 돌지 않았다). |
| `classCount` 0, `droppedProbes` 없음, `keySource`가 `control,baggage`(또는 `control,header`) | 요청이 그 테스트에 연결됐고, 기록된 probe가 없었다. |
| `classCount` 0, `droppedProbes` 없음, `keySource`가 `control` | 그 테스트에 연결된 요청·메시지가 하나도 없었다. 테스트가 요청을 보내지 않았거나, 요청이 `test.id` 헤더 없이 갔거나, 어떤 서블릿에도 도달하지 않았거나, 대상 앱에 트레이서(OTel/Brave)가 활성이라 요청이 trace id로 연결됐다. |
| `classCount` 0, `droppedProbes` 1 이상 | 커버리지를 잃었다. 그 테스트만 실행 중일 때 테스트에 연결되지 않은 스레드(또는 서블릿 필터)에서 probe가 발생했다. 이 파일은 옵션과 관계없이 쓰인다. order-service의 Kafka 8건이 이 모양이다. |

`recordedProbes` 0만 보고 판정하면 안 된다. 마지막 행도 `recordedProbes`가 0이다. `droppedProbes`가 있는지를 함께
본다. 병렬 실행에서는 연결되지 않은 probe가 어느 테스트의 것인지 알 수 없어 `droppedProbes`가 채워지지 않는다.

알아 둘 점:

- binary stop(`format=binary`)의 응답은 그대로 204다. `persist`가 켜져 있으면 `.exec`만 디스크에 쓴다.
- 같은 testId로 다시 `start`한 테스트가 이번에 아무것도 기록하지 않으면 앞선 시도의 파일을 기록이 없는 파일로 바꾼다.
- 출력 폴더는 대상 프로세스마다 따로 둔다. `emptyExec=true`인 프로세스 둘이 한 폴더를 쓰고 같은 testId의
  `start`/`stop`을 받으면, 그 테스트의 코드를 실행하지 않은 쪽의 기록 없는 파일이 다른 쪽의 파일을 덮어쓴다.
  legacy-tram의 order-web과 reservation은 같은 폴더(`$COV`)를 쓰지만 테스트를 서비스별로 나눠 한 번에 한 서비스의
  제어 주소로만 `start`/`stop`을 보내므로 지금 구성에서는 해당하지 않는다.
- "기록된 probe가 없다"가 곧 "실행된 제품 코드가 없다"는 아니다. 3장과 4장의 두 경우에는 제품 코드가 실행됐다.
- 3.0.1에서는 `keySource`로 3장의 경우(필터가 응답)를 가려낼 수 없다. 필터 체인 연결이 들어간 다음 릴리스에서는
  필터가 응답한 요청도 `control,baggage`(또는 `control,header`)로 나오고, 앱의 필터라면 그 클래스가 `.exec`에 있다.

## 3. 3.0.1은 앱의 서블릿 필터를 테스트에 기록하지 않는다 — 고쳤고 다음 릴리스에 들어간다 (요청 항목 1의 일부, 항목 2의 1건)

order-service의 `io.graphrag.sample.orders.auth.JwtAuthFilter`와 spring-petclinic의
`org.springframework.samples.petclinic.security.JwtAuthenticationFilter`는 각 서비스의 `includes` 패키지에 있는 제품
코드다. `OncePerRequestFilter`라서 토큰이 없는 요청에도 `doFilterInternal`이 실행된다. 주석에 적힌 "컨트롤러 전에
거절해 닿은 코드가 없다"는 맞지 않는다. 필터 코드는 실행됐고, pjacoco가 그것을 테스트에 기록하지 못했다.

원인: pjacoco 3.0.1은 요청이 `HttpServlet.service`에 들어갈 때 그 요청을 테스트에 연결한다. 서블릿 필터는 그
앞에서 실행된다. 영향은 주석이 달린 10건에 그치지 않는다. **컨트롤러까지 간 모든 요청에서도 필터의 코드는 테스트별
`.exec`에서 빠져 있다.**

평가 저장소에 남은 산출물에서도 확인된다.

| 서비스 | 테스트별 `.exec` 수 | 그 가운데 JWT 필터 클래스가 든 파일 | 비고 |
|---|---|---|---|
| order-service (`build/pjacoco-coverage`) | 210 | 0 | 같은 패키지(`orders/auth/`)의 다른 클래스는 182개 파일에 있다 |
| spring-petclinic (`blackbox-tests/target/coverage`) | 118 | 0 | `aggregate.exec`에는 `JwtAuthenticationFilter`가 있다 |

3.0.1 jar로 재현했다(pjacoco 저장소의 `sample.emptyexec.EmptyExecChild`). 계측 대상인 필터가 401로 응답하는 요청을
한 테스트로 실행하면 3.0.1에서는 그 테스트의 `.exec`가 생기지 않고, 필터 클래스는 진단용 파일
(`unattributedExec=true`일 때 `_diagnostics/` 아래)에만 나온다.

pjacoco 쪽 이력: 필터 체인까지 연결하는 변경은 2026-12-12에 만들어져 사전 릴리스 `2.1.0-rc.1`
(`io.github.beltian.pjacoco:pjacoco-agent:2.1.0-rc.1`)로 나갔다. 그러나 정식 2.1.0, 3.0.0, 3.0.1에는 들어 있지 않다.
rc.1은 곁가지에서 나왔고 그 변경이 main에 병합된 적이 없다. 같은 시나리오를 릴리스된 jar 셋으로 돌려 확인했다.

| 에이전트 | 필터가 401로 응답한 테스트의 `.exec` | 필터 클래스 |
|---|---|---|
| 2.1.0-rc.1 | 있음 | 들어 있음 |
| 2.1.0 | 없음 | — |
| 3.0.1 | 없음 | — |

**2026-12-28에 이 변경을 3.x로 다시 넣었다**(브랜치 `feat/servlet-filter-weave`, 릴리스 전). 다음 릴리스부터:

- 요청은 필터 체인에 들어갈 때 테스트에 연결된다. 서블릿 앞의 필터(Spring Security의 필터 체인, 앱이 만든 JWT 필터)의
  코드, 필터가 401/403으로 직접 응답한 경로, 서블릿이 끝난 뒤의 필터 코드가 그 테스트의 `.exec`에 들어간다.
- 이 10건은 예외 주석 없이 결과 파일이 생긴다(필터 클래스가 들어 있다). `testKeyHeader`로 연결한 요청도 같다.
- 앱에 트레이서(`micrometer-tracing-bridge-brave` 등)가 있고 `traceKeyAutoCreate`를 켜지 않은 경우, 3.0.1에서는 trace
  id가 먼저 조회되어 헤더가 읽히지 않았다(기본 설정에서는 요청이 어느 테스트에도 연결되지 않고, `autoRegister=true`
  에서는 trace id 이름의 exec에 기록됨). 다음 릴리스에서는 `baggage`/`test.id` 헤더로 연결된다.

평가에 쓰인 spring-petclinic의 빌드된 jar로 확인했다(테스트 하나를 시작하고 `GET /api/vets`, 직렬 실행).

| 요청 | 에이전트 | 테스트의 `.exec` | 사이드카 |
|---|---|---|---|
| 토큰 없음 (403) | 3.0.1 | 클래스 없음 | `classCount` 0, `droppedProbes` 4 |
| 토큰 없음 (403) | 고친 것 | `security/JwtAuthenticationFilter` | `classCount` 1, 드롭 없음 |
| 잘못된 토큰 (403) | 3.0.1 | 클래스 없음 | `classCount` 0, `droppedProbes` 8 |
| 잘못된 토큰 (403) | 고친 것 | `security/JwtAuthenticationFilter`, `security/JwtUtil` | `classCount` 2, 드롭 없음 |

order-service로는 돌려 보지 않았다.

알아 둘 점: 컨트롤러의 응답이 전송된 뒤에 실행되는 코드(`chain.doFilter` 다음의 필터 코드)는 클라이언트가 응답을
받은 뒤에도 실행 중일 수 있다. 테스트가 응답을 받자마자 끝나면 그 부분이 빠질 수 있다.

그 전까지(3.0.1) agentic-bbtg에서 할 일:

- 이 10건의 주석 이유를 "pjacoco 3.0.1이 서블릿 필터의 코드를 테스트에 기록하지 못한다"로 고친다.
- `emptyExec=true`만으로는 이 10건의 파일 내용이 비어 있게 된다. 필터의 커버리지는 3.0.1에서 전체 실행 집계 파일
  (`aggregate.exec`)이나 `unattributedExec=true`의 진단 파일로만 볼 수 있다.
- spring-petclinic의 JWT 필터 예외 건(`AuthSuspectedDefectsTest#tokenForUnknownUserIsForbiddenNotServerError`)은
  예외와 관계가 없다. 필터 안에서 일어난 일이라 기록되지 않았다.
- rc.1은 옛 이름의 2.x라 3.0의 `testKeyHeader`, 배치 리스너 연결, 3.0.1의 결함 수정이 없으므로 평가에 rc.1을 쓰는
  것은 권하지 않는다.

## 4. 처리되지 않은 예외로 끝난 요청 (요청 항목 2)

결함이 아니다. 세 건 모두 핸들러가 **첫 줄**에서 예외를 던진다.

| 테스트 | 예외가 난 줄 |
|---|---|
| legacy-tram `ReservationSuspectedDefectsTest#missingOrderIdShouldBeRejectedWith400` (NPE) | `ReservationController.create`의 첫 줄 `((Number) body.get("orderId")).longValue()` |
| legacy-tram `ReservationSuspectedDefectsTest#nonNumericOrderIdShouldBeRejectedWith400` (ClassCastException) | 같은 줄 |
| error-envelope-service `PriceUpstreamFailureSuspectedDefectTest#price_upstream503_isBadGatewayWithErrorEnvelope` (HttpServerErrorException) | `ItemController.getItemPrice`의 첫 줄 `pricing.quote(id)`, 그리고 `PricingClient.quote`의 유일한 줄 |

JaCoCo는 메서드의 첫 줄 앞에 probe를 두지 않는다(probe는 분기와, 메서드 호출이 있는 줄의 앞에 둔다). 줄 중간에서
예외가 나면 그 줄 다음에 있는 probe에 도달하지 못한다. 그래서 첫 줄에서 예외가 나면 그 메서드의 probe가 하나도 기록되지 않고, 그 요청이 다른 제품 코드를
지나지 않았다면 테스트 전체의 기록이 0이 된다. 표준 JaCoCo 에이전트로 재도 그 줄은 실행되지 않은 것으로 나온다.

재현(`EmptyExecForkedE2E#byDefaultAnEmptyTestLeavesNoFile`): 줄 순서만 다른 두 핸들러를 같은 방식으로 호출했다. 첫
줄에서 NPE가 나는 쪽은 HTTP 500에 파일이 없고, 둘째 줄에서 나는 쪽은 HTTP 500에 핸들러 클래스가 `.exec`에 있다.
예외 때문에 이미 기록된 것이 사라지지는 않는다.

agentic-bbtg에서 할 일: `emptyExec=true`를 켜면 이 3건에 파일이 생긴다(`keySource`는 `control,baggage` 또는
`control,header`). 주석 이유는 "첫 줄에서 예외가 나 JaCoCo probe가 기록되지 않는다"가 정확하다.

## 5. Kafka 컨슈머 스레드 (요청 항목 3)

설정으로 풀린다. 두 가지가 모두 있어야 한다.

1. 에이전트 옵션에 `testKeyHeader=<헤더 이름>`을 더한다.

   ```
   -javaagent:...=destdir=...,port=...,includes=io.graphrag.sample.orders.*,testKeyHeader=test.id
   ```

2. 테스트가 보내는 레코드에 같은 이름의 헤더로 testId를 넣는다. 값은 `start`에 준 testId와 같아야 한다.

   ```java
   ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, value);
   record.headers().add("test.id", Pjacoco.currentTestId().getBytes(StandardCharsets.UTF_8));
   producer.send(record);
   ```

order-service의 `EventTestBase.send`는 헤더 없이 보내고, `EventEnv`의 에이전트 옵션에는 `testKeyHeader`가 없다. 그래서
리스너가 어느 테스트에도 연결되지 않았다. 남아 있는 사이드카 8개가 모두 `"classCount":0`, `"keySource":"control"`,
`"droppedProbes"` 1~47, `"incompleteAttribution":true`다. 리스너의 probe가 발생했지만 테스트에 연결되지 않아 손실로
집계됐다는 뜻이다. 설정을 넣으면 `keySource`가 `control,header`가 되고 리스너 클래스가 `.exec`에 들어간다. `EventExtension`이 이미 `Pjacoco.setCurrentTestId(id)`를 부르므로
`Pjacoco.currentTestId()`를 그대로 쓸 수 있다.

동작:

- `@KafkaListener` 메서드는 Spring Kafka의 어댑터를 거쳐 호출되고, 에이전트는 그 어댑터의 `onMessage`에서 레코드의
  헤더를 읽어 호출이 끝날 때까지 그 테스트에 기록한다. 레코드 하나를 받는 메서드(`onOrderEvent(String)`)와 배치를
  받는 메서드(`onBatch(List<Item>)`) 모두 해당한다.
- 배치 리스너는 v3.0.1부터 연결된다. order-service가 쓰는 3.0.0에서는 `BatchEventConsumer`가 연결되지 않는다.
  배치 안에 서로 다른 테스트의 레코드가 섞이면 그 호출의 커버리지는 배치에 이름이 나온 모든 테스트에 들어가고,
  사이드카의 `sharedBatches`로 알 수 있다.
- 헤더가 없는 레코드(예: `EventEnv`의 warmup 레코드)는 어느 테스트에도 기록되지 않는다.
- 리스너 호출 밖에서 도는 코드(역직렬화기, 컨테이너의 오류 처리기 가운데 리스너 호출 뒤에 실행되는 것)는 연결되지
  않는다.
- 같은 옵션이 HTTP 요청 헤더에도 적용된다(legacy-tram이 이미 `testKeyHeader=test.id`를 쓴다). 지정한 헤더가 있는
  요청은 `baggage`보다 그 헤더를 따른다.

확인한 범위: `@KafkaListener` 메서드가 거치는 두 어댑터(`RecordMessagingMessageListenerAdapter`,
`BatchMessagingMessageListenerAdapter`, Spring Kafka 2.9.13)에 에이전트를 붙여 직접 호출하는 테스트를 추가했다
(`MessagingWeaveIT`). 애너테이션 처리와 리스너 컨테이너, 브로커는 그 테스트에 없다. 배치 `@KafkaListener`는 2026-12-23에 Spring Kafka 3.2와 실제 브로커로 확인한 기록이 있다.
레코드 하나를 받는 `@KafkaListener`를 실제 브로커로 돌려 본 기록은 없다. order-service에서 이 설정으로 실제로
풀리는지는 그쪽에서 한 번 돌려 확인해야 한다.

## 6. Spring Cloud Gateway (요청 항목 3)

설정으로 풀리지 않는다. pjacoco는 서블릿 스택만 요청을 테스트에 연결한다. gateway-service는
`spring-cloud-starter-gateway-server-webflux`(reactor-netty)라서 `HttpServlet`이 없다. README의 "범위"에 리액티브
(WebFlux)가 지원 대상이 아니라고 적혀 있다.

`GatewayProcess`의 지금 방식(케이스마다 프로세스를 띄워 표준 JaCoCo로 잰다)을 유지한다. 리액티브 지원은 요청 하나가
여러 스레드의 콜백으로 나뉘어 실행되는 구조라 설계부터 필요한 일이고, 일정은 정해지지 않았다.

## 7. agentic-bbtg의 안내에 넣을 내용

- 에이전트 버전은 3.0.1 이상을 쓴다.
- 메시지 리스너(Kafka, RabbitMQ, JMS)를 테스트하는 경우: 에이전트에 `testKeyHeader=<이름>`을 주고, 테스트가 보내는
  메시지에 같은 이름의 헤더로 testId를 넣는다.
- `emptyExec=true`는 릴리스된 뒤에 쓴다. 그 전까지는 A·C의 18건에 예외 주석이 필요하다.
- 사이드카로 판정할 때는 `classCount` 0에 더해 `droppedProbes`가 없는지를 본다. `droppedProbes`가 있으면 커버리지를
  잃은 테스트다.
- 3.0.1에서는 서블릿 필터(Spring Security의 필터, 앱이 만든 필터)의 코드가 테스트별 `.exec`에 들어가지 않는다.
  필터가 직접 응답한 케이스는 예외 주석의 이유를 "pjacoco 3.0.1이 서블릿 필터를 테스트에 기록하지 못한다"로 적는다.
  필터 체인 연결이 들어간 릴리스로 올리면 이 주석은 필요 없다.
- 리액티브(WebFlux, Spring Cloud Gateway) 대상은 pjacoco를 쓰지 않고 케이스마다 프로세스를 띄워 표준 JaCoCo로 잰다.
