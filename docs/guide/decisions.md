# 선택한 방식과 대안

현재 결과는 로컬 실행과 검증 가능한 저장소다. 과거의 관리형 배포 제안은 배포하지 않는 결정(D48)으로 대체했다. 아래 번호는 결정의 추적용 식별자이며 이 문서에서 이유와 대안을 함께 설명한다.

| 결정 | 채택한 방식과 이유 | 버린 안·대가 | 다시 볼 조건·코드 |
|---|---|---|---|
| ADR-001 / D20 | 독립 16행 JSON으로 화면·응답을 각각 검증한다. 서버 오류가 정답으로 복제될 위험을 줄인다 | 서버 정책에서 기대값 생성: 중복은 줄지만 독립성이 사라진다. 별도 표는 변경 누락 위험이 있다 | 다중 앱 정책 관리가 필요할 때. [runner/src/worker.ts:28](../../runner/src/worker.ts#L28) [runner/src/compare/compare.ts:26](../../runner/src/compare/compare.ts#L26) |
| ADR-002 | 칸별 context에서 실제 계정의 화면·응답·PNG를 같은 실행으로 묶는다 | live iframe은 쿠키와 인증 분리가 추가로 필요하다. props story만으로 실제 서버 전달을 증명하지 못한다 | 실시간 조작이 핵심 요구가 될 때. [runner/src/collect/collectCell.ts:114](../../runner/src/collect/collectCell.ts#L114) |
| ADR-003 / D22·32 | owner별 PostgreSQL 데이터와 run 전용 계정, 메모리 세션을 둔다 | 공용 계정은 상태 충돌, JWT 등급 claim은 변경·철회 동기화가 필요하다. JDBC 세션은 재시작 복구 요구가 없어 제외했다 | 다중 replica·재시작 후 세션 보존 요구. [backend/src/main/kotlin/lens/application/Runs.kt:52](../../backend/src/main/kotlin/lens/application/Runs.kt#L52) [backend/src/main/kotlin/lens/web/ContentController.kt:45](../../backend/src/main/kotlin/lens/web/ContentController.kt#L45) [backend/src/main/kotlin/lens/web/SecurityConfig.kt:22](../../backend/src/main/kotlin/lens/web/SecurityConfig.kt#L22) |
| ADR-004 / D35 | 앱·검사기·DB를 분리하고 worker가 내부 claim을 polling한다 | 앱→worker push는 수신 서버·실패 처리가 늘고 별도 broker는 현재 실행 2개 한도에 과하다 | 지속 처리량·실시간성이 커질 때. [runner/src/worker.ts:190](../../runner/src/worker.ts#L190) [backend/src/main/kotlin/lens/application/Limits.kt:9](../../backend/src/main/kotlin/lens/application/Limits.kt#L9) |
| 화면 polling | 약 700ms 주기로 run 결과를 읽는다 | SSE·WebSocket 연결 관리 대신 조회 비용과 표시 지연을 수용한다. worker polling과는 별도 루프다 | 실시간 상호작용이 필요할 때. [frontend/src/grid/GridPage.tsx:18](../../frontend/src/grid/GridPage.tsx#L18) |
| D37 | bootstrap token을 한 번만 소비하고 발급 후 60초에 만료시킨다 | run TTL만 따르는 방식은 미사용 인증 재료를 오래 남긴다 | 인증 경로·대기 시간이 바뀔 때. [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:231](../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L231) [backend/src/main/kotlin/lens/application/Limits.kt:15](../../backend/src/main/kotlin/lens/application/Limits.kt#L15) |
| D38 | CLI 정상 0, mismatch 1, 검사 못 함·통신·계약 오류 2 | 미검사를 성공이나 일반 mismatch로 합치면 환경 실패와 정책 실패를 구별하지 못한다 | CI 소비 계약 변경. [cli/policy-check.ts:151](../../cli/policy-check.ts#L151) |
| D39 | claim 시 13개 token 일괄 발급을 유지한다. 로컬 Linux 최대 token age 10.902초가 목표 45초 이하였다 | 칸별 발급은 만료 여유를 늘리지만 API·경합 처리가 추가된다. TTL 연장은 인증 유효 기간을 늘린다 | 환경 변경 뒤 마지막 bootstrap까지 45초를 넘기거나 run이 60초를 넘을 때. [backend/src/main/kotlin/lens/application/Runs.kt:69](../../backend/src/main/kotlin/lens/application/Runs.kt#L69) |
| E1 listener | 같은 앱의 공개 8060·내부 8061을 localPort와 경로로 나눈다 | 키 인증만 두면 유효 키로 공개 경로의 제어 API를 호출할 수 있다 | 실제 ingress 도입 시 별도 재검증. [backend/src/main/kotlin/lens/web/ListenerBoundary.kt:74](../../backend/src/main/kotlin/lens/web/ListenerBoundary.kt#L74) |
| Secure cookie | 내부 Node bootstrap 후 공개 HTTPS context에 검증한 세션 쿠키를 설치한다 | Secure를 끄거나 내부 HTTP cookie jar가 공개 인증을 이어 줄 것이라고 가정하지 않는다 | 인증 방식·origin 변경. [runner/src/worker.ts:76](../../runner/src/worker.ts#L76) [runner/src/sessionCookie.ts:4](../../runner/src/sessionCookie.ts#L4) |
| IP 제한 / D49 | IPv4 주소·IPv6 /64별 60초 5회, 최대 10,000 key. 포화 시 새 key 거부, 기존 key 보존 | 공유 overflow 한도도 먼저 소진될 수 있고 기존 key 퇴출은 우회 창을 만든다. 추가 overflow는 넣지 않는다 | 정상 사용자 차단률·부하 측정이 필요할 때. [backend/src/main/kotlin/lens/web/ClientIp.kt:79](../../backend/src/main/kotlin/lens/web/ClientIp.kt#L79) [backend/src/main/kotlin/lens/web/CreateRateLimiter.kt:22](../../backend/src/main/kotlin/lens/web/CreateRateLimiter.kt#L22) |
| D48 | 배포하지 않고 저장소·시연·로컬 실행으로 학습 결과를 제공한다 | Railway 배포·과거 예산 제안은 폐기했다. 실제 ingress 검증은 수행하지 않는다 | 향후 공개 서비스를 원하면 현재 한계부터 새로 검증한다 |

D39 시간의 환경과 표본 수는 [검증](verification.md)에 있다. 로컬 arm64 결과를 다른 CPU나 외부 네트워크의 성능 보장으로 일반화하지 않는다.

캡처 계약은 640×320 CSS px·DPR 2·light이며 PNG는 1280×640이다. 넘침을 크롭하거나 가린 이미지로 성공 처리하지 않는다. 캡처에서 live iframe으로 전환하면 인증·상호작용·증거 계약을 다시 설계해야 한다. [runner/src/collect/collectCell.ts:18](../../runner/src/collect/collectCell.ts#L18) [runner/src/collect/collectCell.ts:142](../../runner/src/collect/collectCell.ts#L142)

IP 맵은 접근 시 해당 key의 오래된 시각을 정리하고, 새 key 추가 때 가득 차면 만료 key를 제거한다. 정확히 60초 뒤 모든 IP가 메모리에서 삭제되는 구조는 아니다. 여러 IPv4 또는 /64를 가진 한 주체도 포화를 만들 수 있으며, 공유 /64의 정상 사용자도 같은 제한을 나눈다. [backend/src/main/kotlin/lens/web/CreateRateLimiter.kt:22](../../backend/src/main/kotlin/lens/web/CreateRateLimiter.kt#L22) [backend/src/main/kotlin/lens/web/ClientIp.kt:79](../../backend/src/main/kotlin/lens/web/ClientIp.kt#L79)
