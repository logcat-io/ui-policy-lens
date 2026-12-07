# 구성과 실행 흐름

UI Policy Lens는 같은 구독 상태의 화면과 서버 응답을 각각 독립 정답표에 대조한다. Basic·expired 상태에서 화면은 잠겨 있지만 응답에 유료 본문이 있으면 서버 전달 위반으로 기록한다. 관찰과 비교는 검사기에서 수행하고 앱은 검증된 실행 시도의 결과를 저장한다. [runner/src/collect/collectCell.ts:137](../../runner/src/collect/collectCell.ts#L137) [runner/src/worker.ts:148](../../runner/src/worker.ts#L148)

```mermaid
flowchart LR
    U[사용자 브라우저] --> P[앱 공개 listener HTTPS 8060]
    W[Node 검사기] --> I[앱 내부 listener HTTP 8061]
    W --> B[칸별 Playwright context]
    B --> P
    O[독립 JSON 정답표] --> W
    P --> DB[(PostgreSQL)]
    I --> DB
```

공개·내부 listener는 같은 Spring 앱 프로세스 안의 서로 다른 connector다. 운영형 로컬 compose는 app·runner·postgres 세 컨테이너로 구성하고 호스트에는 공개 8060만 연결한다. runner는 public·control 네트워크에 있고 DB data 네트워크와 DB 자격을 받지 않는다. 개발 모드에서는 내부 포트 설정을 생략해 단일 listener로 실행할 수 있다. [e1/compose.yaml:1](../../e1/compose.yaml#L1) [backend/src/main/kotlin/lens/web/ListenerBoundary.kt:36](../../backend/src/main/kotlin/lens/web/ListenerBoundary.kt#L36)

## 생성부터 결과까지

1. 브라우저가 CSRF 토큰을 준비하고 방문자를 만든다. 새 방문자 생성은 IP 제한을 통과해야 하며 살아 있는 방문자는 재사용한다. [frontend/src/demo.ts:4](../../frontend/src/demo.ts#L4) [backend/src/main/kotlin/lens/web/DemoController.kt:53](../../backend/src/main/kotlin/lens/web/DemoController.kt#L53)
2. 앱은 owner와 idempotencyKey를 확인해 run을 생성한다. 현재 수동 계정을 그대로 복사하지 않고 기본 정책의 13개 검사 계정을 새로 만든다. 4×4 cell 중 Free의 불가능한 세 칸은 unreachable이다. [backend/src/main/kotlin/lens/application/Runs.kt:38](../../backend/src/main/kotlin/lens/application/Runs.kt#L38) [backend/src/main/kotlin/lens/application/Runs.kt:52](../../backend/src/main/kotlin/lens/application/Runs.kt#L52) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:107](../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L107)
3. 검사기가 내부 API를 polling해 claim한다. 트랜잭션 advisory lock 안에서 실행 한도를 확인하고 attemptId를 정한다. 도달 가능한 모든 칸의 bootstrap token을 claim 시점에 일괄 발급하며 유효 기간은 60초다. [backend/src/main/kotlin/lens/application/Runs.kt:65](../../backend/src/main/kotlin/lens/application/Runs.kt#L65) [backend/src/main/kotlin/lens/application/Limits.kt:15](../../backend/src/main/kotlin/lens/application/Limits.kt#L15)
4. 검사기는 칸마다 새 context를 만든다. 분리 모드에서는 Node가 내부 bootstrap의 Set-Cookie를 읽고 검증한 뒤 공개 HTTPS origin에 Secure·HttpOnly 쿠키를 설치한다. [runner/src/collect/collectCell.ts:114](../../runner/src/collect/collectCell.ts#L114) [runner/src/worker.ts:76](../../runner/src/worker.ts#L76) [runner/src/sessionCookie.ts:4](../../runner/src/sessionCookie.ts#L4)
5. /service 탐색 전에 응답 수집을 연결하고, 준비된 DOM·링크와 응답 본문에서 합성 콘텐츠를 관찰한다. 같은 실행에서 독립 표와 비교하고 캡처를 만든다. 캡처 실패나 잘림은 uninspected이며 이미 찾은 차이는 보존한다. [runner/src/collect/collectCell.ts:123](../../runner/src/collect/collectCell.ts#L123) [runner/src/collect/collectCell.ts:137](../../runner/src/collect/collectCell.ts#L137)
6. record는 현재 running·attemptId·미기록 cell 조건을 만족할 때 저장된다. finish는 run을 completed로 닫고 빈 cell은 uninspected로 채운다. completed는 정책 통과를 뜻하지 않는다. [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:256](../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L256) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:279](../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L279)
7. 화면은 약 700ms 간격으로 결과를 읽는다. worker가 사라지면 10초 간격 sweep이 시작 후 90초를 넘긴 running run을 failed로 닫는다. [frontend/src/grid/GridPage.tsx:18](../../frontend/src/grid/GridPage.tsx#L18) [backend/src/main/kotlin/lens/application/Housekeeping.kt:12](../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L12) [backend/src/main/kotlin/lens/application/Limits.kt:13](../../backend/src/main/kotlin/lens/application/Limits.kt#L13)

## 데이터와 수명

| 저장 대상 | 책임 |
|---|---|
| demo_visitor | owner와 방문자 만료 |
| fixture_account | 요금제·구독 상태·revision, run 검사 계정 |
| demo_run | owner·idempotencyKey·attemptId·상태·만료 |
| demo_run_cell | 칸별 token hash·판정·응답 증거·PNG |

스키마는 [backend/src/main/resources/db/migration/V1__demo_visitor_and_accounts.sql:2](../../backend/src/main/resources/db/migration/V1__demo_visitor_and_accounts.sql#L2), [backend/src/main/resources/db/migration/V3__runs_and_evidence.sql:2](../../backend/src/main/resources/db/migration/V3__runs_and_evidence.sql#L2), [backend/src/main/resources/db/migration/V4__all_faults_token_expiry_capture.sql:9](../../backend/src/main/resources/db/migration/V4__all_faults_token_expiry_capture.sql#L9)에 있다. 인증 세션은 앱 메모리에 있어 재시작하면 유실된다. 방문자는 기본 1시간, run 증거는 15분이며 DB 정리와 조회 시 생존 조건을 함께 적용한다. [backend/src/main/kotlin/lens/web/SecurityConfig.kt:22](../../backend/src/main/kotlin/lens/web/SecurityConfig.kt#L22) [backend/src/main/kotlin/lens/application/DemoSessions.kt:72](../../backend/src/main/kotlin/lens/application/DemoSessions.kt#L72) [backend/src/main/kotlin/lens/application/Limits.kt:13](../../backend/src/main/kotlin/lens/application/Limits.kt#L13) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:313](../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L313)

run 상태는 queued → running → completed 또는 failed다. 도달 가능한 cell은 NULL에서 match·mismatch·uninspected로 바뀌며 unreachable은 생성 시 정한다. queued 실행의 증거 TTL과 running timeout은 별개다. [backend/src/main/kotlin/lens/application/RunStore.kt:9](../../backend/src/main/kotlin/lens/application/RunStore.kt#L9) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:307](../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L307)

## 독립 정답표의 역할

[정답표](../../contracts/policy-oracle.json)는 16행의 기대값을 사람이 작성한 계약이다. 앱은 Kotlin 정책으로 응답을 만들고 검사기는 별도 JSON으로 screen·server를 각각 대조한다. 서버에서 기대값을 가져오지 않아 같은 정책 오류를 양쪽에 복제할 위험을 줄이지만, 사람이 표를 틀리게 적는 위험은 남는다. [backend/src/main/kotlin/lens/domain/Entitlement.kt:27](../../backend/src/main/kotlin/lens/domain/Entitlement.kt#L27) [runner/src/compare/compare.ts:26](../../runner/src/compare/compare.ts#L26)

화면 관찰은 DOM 의미와 링크 기반이며 픽셀 차이로 권한을 판정하지 않는다. 캡처는 사람이 확인할 증거다. 브라우저가 받은 디코딩 응답·앱 전용 콘텐츠 표식 범위의 검사이며, 범용 누출 탐지의 보증은 아니다. [runner/src/collect/collectCell.ts:70](../../runner/src/collect/collectCell.ts#L70) [runner/src/collect/collectCell.ts:86](../../runner/src/collect/collectCell.ts#L86)
