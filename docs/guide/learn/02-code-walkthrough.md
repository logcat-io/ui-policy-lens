# run 하나를 끝까지 따라가기

기준은 `cc42ffe` 제품 코드야. 아래 배포 그림은 listener 분리 모드이고, [실습](04-labs.md)은 단일 HTTP listener 개발 모드야. 실제 순서는 **관찰 → 비교 → record**야. 서버가 record 뒤에 독립 정답을 계산하는 구조는 아니야. [runner/src/collect/collectCell.ts:137](../../../runner/src/collect/collectCell.ts#L137) [runner/src/worker.ts:148](../../../runner/src/worker.ts#L148)

```mermaid
sequenceDiagram
    participant U as 사용자 브라우저
    participant P as 앱 공개 listener
    participant I as 앱 내부 listener
    participant W as 검사기 Node + 격리 브라우저
    participant D as PostgreSQL
    U->>P: CSRF 준비 / 방문자 생성
    P->>D: owner + 기본 13계정
    U->>P: POST run (idempotencyKey)
    P->>D: run + 새 검사 계정 + 16 cells
    W->>I: claim (runner key)
    I->>D: queued → running / attemptId / token hashes
    I-->>W: run, attemptId, 13 tokens
    loop 도달 가능한 각 칸
        W->>I: bootstrap(token)
        I->>D: token 1회 소비
        I-->>W: Set-Cookie
        Note over W: 공개 HTTPS origin context에 Secure cookie 설치
        W->>P: /service → /api/service
        P->>D: 현재 검사 계정 조회
        P-->>W: HTML / 콘텐츠 응답
        Note over W: DOM·응답 관찰 → 독립 JSON과 비교
        W->>I: record(attemptId, 판정, 증거)
        I->>D: 조건부 cell 기록
    end
    W->>I: finish(attemptId, oracleRevision)
    I->>D: completed / 빈 칸 uninspected
    U->>P: run polling
    P->>D: owner로 제한한 조회
    P-->>U: 격자·판정, 상세에서 증거
```

## 1. 방문자 만들기

프런트는 CSRF 쿠키를 먼저 준비하고 변경 요청에 토큰을 보낸다. 서버는 살아 있는 방문자가 있으면 재사용하고, 새 방문자일 때 IP 생성 제한을 통과시킨 뒤 owner와 도달 가능한 계정을 만든다. 인증을 기억할 때 세션 ID도 바꿔. [frontend/src/demo.ts:4](../../../frontend/src/demo.ts#L4) [frontend/src/grid/api.ts:7](../../../frontend/src/grid/api.ts#L7) [backend/src/main/kotlin/lens/web/DemoController.kt:53](../../../backend/src/main/kotlin/lens/web/DemoController.kt#L53) [backend/src/main/kotlin/lens/web/DemoController.kt:115](../../../backend/src/main/kotlin/lens/web/DemoController.kt#L115) [backend/src/main/kotlin/lens/application/DemoSessions.kt:32](../../../backend/src/main/kotlin/lens/application/DemoSessions.kt#L32)

## 2. 실행 생성

프런트가 fault·fixtureRevision·새 idempotencyKey를 보내면 서버는 owner 생존과 같은 key의 기존 run을 확인해. 새 run은 검사 전용 기본 13계정과 16개 cell을 만들고, 도달 불가 세 칸을 미리 표시해. **사용자가 수동으로 바꾼 기존 계정 전체를 그대로 복사하는 흐름은 아니야.** [frontend/src/grid/api.ts:11](../../../frontend/src/grid/api.ts#L11) [backend/src/main/kotlin/lens/application/Runs.kt:38](../../../backend/src/main/kotlin/lens/application/Runs.kt#L38) [backend/src/main/kotlin/lens/application/Runs.kt:52](../../../backend/src/main/kotlin/lens/application/Runs.kt#L52) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:68](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L68)

## 3. claim과 token 발급

검사기가 runner key로 claim하면 서버가 RUNS advisory lock 안에서 실행 수를 확인하고 가장 오래된 queued run을 잡아. attemptId를 정한 뒤 도달 가능한 칸 전부에 token을 한꺼번에 발급하며 만료는 이 시점부터 60초야. 칸에 도착할 때마다 60초를 새로 주는 방식이 아니야. [backend/src/main/kotlin/lens/application/Runs.kt:65](../../../backend/src/main/kotlin/lens/application/Runs.kt#L65) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:195](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L195) [backend/src/main/kotlin/lens/application/Limits.kt:15](../../../backend/src/main/kotlin/lens/application/Limits.kt#L15)

## 4. bootstrap과 브라우저 context

각 칸은 새 BrowserContext를 써서 다른 칸의 쿠키와 저장소를 섞지 않아. 배포 모드에서는 Node가 내부 HTTP bootstrap으로 token을 소비하고 Set-Cookie를 읽은 뒤, 공개 HTTPS origin의 브라우저 context에 Secure·HttpOnly 세션 쿠키를 설치해. 개발 모드는 context의 request API를 통해 같은 origin에서 로그인해. [runner/src/collect/collectCell.ts:114](../../../runner/src/collect/collectCell.ts#L114) [runner/src/worker.ts:61](../../../runner/src/worker.ts#L61) [runner/src/worker.ts:76](../../../runner/src/worker.ts#L76) [backend/src/main/kotlin/lens/web/RunnerController.kt:50](../../../backend/src/main/kotlin/lens/web/RunnerController.kt#L50)

## 5. 화면과 응답 관찰

응답 이벤트를 먼저 등록하고 /service로 이동해 준비 표시와 폰트를 기다려. 화면에서는 보이는 텍스트·링크를 읽고, 서버 쪽에서는 수집한 응답의 합성 콘텐츠 흔적을 읽어. 이는 패킷 캡처나 모든 정보 유출에 대한 증명이 아니야. [runner/src/collect/collectCell.ts:70](../../../runner/src/collect/collectCell.ts#L70) [runner/src/collect/collectCell.ts:86](../../../runner/src/collect/collectCell.ts#L86) [runner/src/collect/collectCell.ts:123](../../../runner/src/collect/collectCell.ts#L123)

/api/service는 세션의 계정을 DB에서 다시 읽고 정책을 적용해 응답을 만든다. 정상 경로는 권한 없는 body 자체를 빼며, fault-injection 프로필이 실습용 결함을 덧씌운다. [backend/src/main/kotlin/lens/web/ContentController.kt:26](../../../backend/src/main/kotlin/lens/web/ContentController.kt#L26) [backend/src/main/kotlin/lens/web/ContentController.kt:45](../../../backend/src/main/kotlin/lens/web/ContentController.kt#L45) [backend/src/main/kotlin/lens/web/ServiceResponse.kt:41](../../../backend/src/main/kotlin/lens/web/ServiceResponse.kt#L41) [backend/src/main/kotlin/lens/web/FaultInjection.kt:27](../../../backend/src/main/kotlin/lens/web/FaultInjection.kt#L27)

## 6. 비교하고 증거 만들기

compareCell은 screen과 server의 리소스 존재 여부·notice를 각각 독립 정답표와 비교해. 이후 캡처가 잘렸거나 관찰 과정이 실패하면 uninspected가 될 수 있으므로, 단순히 텍스트 대조가 끝났다는 이유만으로 match가 확정되는 것은 아니야. [runner/src/compare/compare.ts:26](../../../runner/src/compare/compare.ts#L26) [runner/src/collect/collectCell.ts:137](../../../runner/src/collect/collectCell.ts#L137) [runner/src/collect/collectCell.ts:164](../../../runner/src/collect/collectCell.ts#L164)

## 7. record

worker가 attemptId와 판정·차이·응답·스크린샷을 내부 API에 보낸다. DB는 해당 run이 여전히 running이고 attemptId가 맞으며 아직 기록되지 않은 칸인지 확인해 저장한다. 409면 이미 닫힌 시도라 추가 전송을 멈춘다. [runner/src/worker.ts:148](../../../runner/src/worker.ts#L148) [backend/src/main/kotlin/lens/web/RunnerController.kt:68](../../../backend/src/main/kotlin/lens/web/RunnerController.kt#L68) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:256](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L256)

## 8. finish와 실패 회수

worker가 oracleRevision과 함께 finish하면 run을 completed로 닫고 남은 빈 칸은 uninspected로 채운다. completed는 작업 종료 상태이지 정책 통과라는 뜻이 아니야. worker가 사라지면 10초 간격 sweep이 시작 후 90초를 넘긴 running run을 failed로 닫는다. [backend/src/main/kotlin/lens/application/Runs.kt:91](../../../backend/src/main/kotlin/lens/application/Runs.kt#L91) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:279](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L279) [backend/src/main/kotlin/lens/application/Housekeeping.kt:12](../../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L12) [backend/src/main/kotlin/lens/application/Limits.kt:13](../../../backend/src/main/kotlin/lens/application/Limits.kt#L13)

## 9. 화면에 표시하기

화면은 약 700ms 간격으로 run을 조회하고 실행 중에는 pending 표현을 유지해. generation 값으로 예전 요청의 늦은 응답이 최신 실행을 덮지 못하게 해. 서버의 run 목록 응답에서는 본문을 제외하고, 상세 조회에서 증거를 얻어. [frontend/src/grid/GridPage.tsx:18](../../../frontend/src/grid/GridPage.tsx#L18) [frontend/src/grid/GridPage.tsx:36](../../../frontend/src/grid/GridPage.tsx#L36) [frontend/src/grid/GridView.tsx:26](../../../frontend/src/grid/GridView.tsx#L26) [backend/src/main/kotlin/lens/web/RunController.kt:91](../../../backend/src/main/kotlin/lens/web/RunController.kt#L91)

SSE나 WebSocket도 대안이지만 이 데모는 짧은 실행의 진행·완료 조회면 충분해 polling을 골랐어. 이 결정은 양방향 연결 관리 비용을 줄이는 대신 주기적 조회 비용과 최대 한 주기 수준의 표시 지연을 받아들인 거야. 구현 근거는 위 polling 루프이고 worker polling과 화면 polling의 차이는 [결정 요약](../decisions.md)에 있어.

## 데이터와 상태를 그리기

| 테이블 | 책임 | 근거 |
|---|---|---|
| demo_visitor | owner 생존·만료 경계 | [backend/src/main/resources/db/migration/V1__demo_visitor_and_accounts.sql:2](../../../backend/src/main/resources/db/migration/V1__demo_visitor_and_accounts.sql#L2) |
| fixture_account | 요금제·상태, run에 속한 검사 계정 | [backend/src/main/resources/db/migration/V1__demo_visitor_and_accounts.sql:9](../../../backend/src/main/resources/db/migration/V1__demo_visitor_and_accounts.sql#L9) / [backend/src/main/resources/db/migration/V3__runs_and_evidence.sql:21](../../../backend/src/main/resources/db/migration/V3__runs_and_evidence.sql#L21) |
| demo_run | owner, idempotency, 상태, attempt, 만료 | [backend/src/main/resources/db/migration/V3__runs_and_evidence.sql:2](../../../backend/src/main/resources/db/migration/V3__runs_and_evidence.sql#L2) |
| demo_run_cell | 칸의 판정·증거·token 정보 | [backend/src/main/resources/db/migration/V3__runs_and_evidence.sql:26](../../../backend/src/main/resources/db/migration/V3__runs_and_evidence.sql#L26) / [backend/src/main/resources/db/migration/V4__all_faults_token_expiry_capture.sql:9](../../../backend/src/main/resources/db/migration/V4__all_faults_token_expiry_capture.sql#L9) |

run은 queued → running → completed, 또는 running → failed로 닫혀. timeout sweep은 running에 적용되고, queued가 자동으로 running처럼 90초 후 failed가 되는 것은 아니야. run 자체의 TTL 삭제는 별도야. [backend/src/main/kotlin/lens/application/RunStore.kt:9](../../../backend/src/main/kotlin/lens/application/RunStore.kt#L9) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:307](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L307)

cell의 도달 가능한 초기 DB verdict는 NULL이고 화면에서 pending으로 표현해. 기록 후 match·mismatch·uninspected가 되며, unreachable은 생성 때 정해져. 종료 시 빈 칸을 uninspected로 채우고 기존 증거는 남긴다. [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:107](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L107) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:299](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L299)

화이트보드에서는 브라우저 → 공개 앱 → DB, 검사기 → 내부 앱 → DB를 먼저 그려. 그다음 검사기의 별도 브라우저가 다시 공개 앱을 본다는 화살표와, 독립 정답표가 검사기 옆에 있다는 점을 추가해.
