# 요청 경계와 중간 실패

공개 사용자는 서비스·자기 실행만 다루고, 검사기는 인증된 내부 경로로 작업을 가져가. 인증과 네트워크 경계를 별개로 설명해야 해. 아래 “없다면”은 설계상 실패 시나리오이고 모두 실습으로 공격을 재현했다는 뜻은 아니야.

## 요청을 어디서 끊나

| 경계 | 막는 장면·현재 처리 | 없다면 | 코드 |
|---|---|---|---|
| Origin + CSRF | 다른 사이트에서 쿠키를 이용한 상태 변경. 변경 요청 Origin을 대조하고 CSRF를 검사해 | 공격 사이트가 사용자의 세션으로 변경 요청을 유도할 수 있어 | [backend/src/main/kotlin/lens/web/OriginCheckFilter.kt:15](../../../backend/src/main/kotlin/lens/web/OriginCheckFilter.kt#L15) [backend/src/main/kotlin/lens/web/SecurityConfig.kt:36](../../../backend/src/main/kotlin/lens/web/SecurityConfig.kt#L36) |
| RunnerKeyFilter | 내부 경로의 무키·오키 요청은 body 파싱 전 404, 유효 키도 3MB 한도 | 인증 전에 큰 JSON을 읽고 자원을 쓸 수 있어 | [backend/src/main/kotlin/lens/web/RunnerKeyFilter.kt:24](../../../backend/src/main/kotlin/lens/web/RunnerKeyFilter.kt#L24) |
| listener 분리 | 실제 localPort와 경로를 함께 봐. 공개 포트는 내부 경로, 내부 포트는 공개 경로를 거부해 | runner key가 새면 공개 listener로 제어 요청이 들어올 수 있어 | [backend/src/main/kotlin/lens/web/ListenerBoundary.kt:74](../../../backend/src/main/kotlin/lens/web/ListenerBoundary.kt#L74) |
| Secure cookie 전달 | 내부 bootstrap 응답에서 세션 쿠키를 검증해 공개 HTTPS origin context에 설치해 | 내부 HTTP에서 받은 Secure cookie가 공개 페이지 인증으로 이어진다고 잘못 가정하게 돼 | [runner/src/worker.ts:76](../../../runner/src/worker.ts#L76) [runner/src/sessionCookie.ts:4](../../../runner/src/sessionCookie.ts#L4) |
| 생성 제한 | 기본 IP당 60초 창 5회. 기존 방문자 재사용은 새 생성으로 세지 않아 | 쿠키를 계속 버리는 클라이언트가 방문자·계정을 계속 만들 수 있어 | [backend/src/main/kotlin/lens/web/CreateRateLimiter.kt:16](../../../backend/src/main/kotlin/lens/web/CreateRateLimiter.kt#L16) [backend/src/main/kotlin/lens/web/DemoController.kt:62](../../../backend/src/main/kotlin/lens/web/DemoController.kt#L62) |
| 신뢰 IP 처리 | socket peer가 설정된 proxy CIDR일 때만 단일 X-Real-IP를 허용해 | 임의 헤더로 매번 새 IP처럼 보일 수 있어 | [backend/src/main/kotlin/lens/web/ClientIp.kt:70](../../../backend/src/main/kotlin/lens/web/ClientIp.kt#L70) |
| 검사기 origin 제한 | 외부 요청·redirect·WebSocket을 막고 Service Worker를 비활성화해 | 검사 대상 페이지가 검사기를 다른 주소로 보내거나 외부 요청에 이용할 수 있어 | [runner/src/collect/originGuard.ts:11](../../../runner/src/collect/originGuard.ts#L11) [runner/src/collect/collectCell.ts:18](../../../runner/src/collect/collectCell.ts#L18) |
| owner 조회 경계 | run·cell·이미지를 요청자의 owner와 수명으로 좁혀 | run ID만 안 다른 방문자가 증거를 읽을 수 있어 | [backend/src/main/kotlin/lens/web/RunController.kt:118](../../../backend/src/main/kotlin/lens/web/RunController.kt#L118) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:177](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L177) |

개발 모드는 internal port 설정이 없으면 listener를 분리하지 않아. 그러므로 HTTP 8075에서 유효 키로 내부 요청이 되는 실습을 배포 방어 실패로 해석하면 안 돼. deploy guard는 origin·Secure cookie·내부 포트·키·전달 헤더 전략 설정을 확인하지만, 실제 ingress 라우팅을 대신 시험하지 않아. [backend/src/main/kotlin/lens/web/ListenerBoundary.kt:36](../../../backend/src/main/kotlin/lens/web/ListenerBoundary.kt#L36) [backend/src/main/kotlin/lens/web/DeployGuard.kt:18](../../../backend/src/main/kotlin/lens/web/DeployGuard.kt#L18)

공개 환경의 ingress·프록시 IP 전달은 검증하지 않았어. 현재 프로젝트는 배포를 취소하고 로컬 개발·운영형 compose만 제공해(D48).

## 동시에 들어와도 한 번만 처리하기

| 장치 | 보호하는 조건 | 없다면 | 코드 |
|---|---|---|---|
| RUNS advisory lock | claim 선택·동시 실행 한도 확인을 트랜잭션 안에서 직렬화 | 두 worker가 빈 자리를 동시에 보고 한도를 넘길 수 있어 | [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:33](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L33) [backend/src/main/kotlin/lens/application/Runs.kt:65](../../../backend/src/main/kotlin/lens/application/Runs.kt#L65) |
| idempotencyKey | 같은 owner의 같은 생성 요청은 같은 run을 돌려줘 | 재전송이 별도 실행을 만들 수 있어 | [backend/src/main/kotlin/lens/application/Runs.kt:43](../../../backend/src/main/kotlin/lens/application/Runs.kt#L43) [backend/src/main/resources/db/migration/V3__runs_and_evidence.sql:16](../../../backend/src/main/resources/db/migration/V3__runs_and_evidence.sql#L16) |
| attemptId + running + 미기록 칸 | record가 현재 실행 시도에만 적용돼 | 오래된 worker의 늦은 결과가 현재 증거를 바꿀 수 있어 | [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:256](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L256) |
| record의 FOR SHARE | 기록 중 run 종료·정리와 경합을 조정해 | 종료와 기록이 엇갈려 조건 확인 후 증거가 끼어들 수 있어 | [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:274](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L274) |
| holdLiveOwner FOR SHARE | 생성 트랜잭션 동안 살아 있는 owner 행을 잡아 | 만료 삭제와 생성의 순서가 불명확해져 | [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:46](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L46) |
| token 행 잠금 + 소비 | 유효 token을 한 번만 bootstrap에 써 | 같은 token으로 검사 세션을 반복 생성할 수 있어 | [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:231](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L231) |

attemptId는 자동 재시도를 제공하는 큐 제품이라는 뜻이 아니야. 현재 코드는 실행 시도를 식별하고 닫힌 시도의 늦은 쓰기를 거절하는 데 사용해. 재시도 정책을 말하려면 새 run 생성과 기존 attempt를 구분해야 해. [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:209](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L209) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:279](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L279)

## 수명은 네 가지 시계를 나눠 보기

| 시계 | 기준 | 종료·만료 시 동작 |
|---|---|---|
| 방문자 1시간 | 방문자 생성 | 읽기·신규 실행의 생존 조건, 이후 sweep 삭제 |
| run 증거 15분 | 실행 생성 | 만료된 run·증거 삭제 |
| bootstrap token 60초 | claim 일괄 발급 | bootstrap 거절, 로그인 후 세션과는 별개 |
| running 90초 | startedAt | 10초 sweep에서 failed, 빈 칸 uninspected |

기본값과 삭제 경로는 [backend/src/main/kotlin/lens/application/DemoSessions.kt:72](../../../backend/src/main/kotlin/lens/application/DemoSessions.kt#L72) [backend/src/main/kotlin/lens/application/Limits.kt:13](../../../backend/src/main/kotlin/lens/application/Limits.kt#L13) [backend/src/main/kotlin/lens/application/Housekeeping.kt:12](../../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L12) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:313](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L313)에 있어. 이것들이 없으면 방문자와 증거가 쌓이고, 죽은 worker의 실행이 영원히 running으로 남아. “90초 회수”는 정확히 90.000초에 이벤트가 발생한다는 뜻이 아니고 sweep 주기와 스케줄 지연이 더해질 수 있어.

D37의 60초 token은 아직 쓰지 않은 인증 재료의 노출 기간을 줄여. D39의 선택지는 **현행 claim 시 일괄 발급 유지 vs 칸별 발급**이야. 칸별 발급은 뒤쪽 칸의 만료 위험을 줄이지만 API·경합 처리가 늘어나. Linux 실측에서 최대 token age가 10.902초여서 현재는 일괄 발급을 유지해. 표본과 환경은 [측정 요약](../verification.md)에 있어. [backend/src/main/kotlin/lens/application/Runs.kt:69](../../../backend/src/main/kotlin/lens/application/Runs.kt#L69)

worker가 강제로 죽으면 이미 기록한 칸은 남고, 90초를 넘긴 run을 sweep이 failed로 닫으며 미기록 칸을 uninspected로 채워. 이번 실습의 강제 종료 방식과 결과는 [실습 5](04-labs.md#5-검사기를-강제로-종료하기)에 있어. [backend/src/main/kotlin/lens/application/Housekeeping.kt:16](../../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L16) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:299](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L299)

IP 제한 저장소는 메모리 안에 있고 프로세스 재시작 때 지속되지 않아. 창 밖 timestamp는 해당 key 접근 때, 오래된 key는 저장소가 찼을 때 정리하므로 “모든 IP key가 정확히 60초 후 삭제된다”고 설명하면 틀려. 실습 기준 cc42ffe는 IPv6 주소 단위였지만 현재 코드는 /64로 묶어. 같은 /64 회전 8건이 모두 429가 된 후속 보안 재검증을 [검증 요약](../verification.md)에 기록했어. [backend/src/main/kotlin/lens/web/CreateRateLimiter.kt:22](../../../backend/src/main/kotlin/lens/web/CreateRateLimiter.kt#L22) [backend/src/main/kotlin/lens/web/ClientIp.kt:79](../../../backend/src/main/kotlin/lens/web/ClientIp.kt#L79)

현재 코드에는 배포 보강도 들어 있어. bb1e249 이후 deploy 시작 시 Host·보안 헤더 활성화도 강제하며 HSTS 설정을 추가했어. 이 자료의 실험 기준은 여전히 cc42ffe이고 후속 변경의 검증 결과는 [검증 요약](../verification.md)에 있어. [DeployGuard.kt:29](../../../backend/src/main/kotlin/lens/web/DeployGuard.kt#L29)
