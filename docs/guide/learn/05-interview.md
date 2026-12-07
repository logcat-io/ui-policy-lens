# 설명 연습

답은 이해한 내용을 자기 말로 바꾸기 위한 예시야. AI 에이전트이 작성·실행한 일을 작성자의 직접 경험으로 바꾸어 말하지 마. 각 답을 가리고 먼저 설명한 뒤 근거를 열어 봐.

## 1. 무엇을 만든 프로젝트야?

구독 상태별로 화면과 서버 응답이 정책에 맞는지 함께 검사하는 데모야. 16칸 중 가능한 13칸을 브라우저로 관찰하고 독립 정답표와 비교해. 권한 검사를 범용으로 증명하는 도구라고 소개하지는 않아. [backend/src/main/kotlin/lens/domain/Entitlement.kt:13](../../../backend/src/main/kotlin/lens/domain/Entitlement.kt#L13) [runner/src/compare/compare.ts:26](../../../runner/src/compare/compare.ts#L26)

## 2. 화면이 잠겼는데 왜 실패야?

잠금 화면과 서버가 본문을 보내지 않았다는 것은 다른 사실이야. hidden-leak은 locked를 유지한 채 paid.body를 응답에 넣고 프런트는 그 본문을 가려. 사용자는 응답을 읽을 수 있으므로 서버 관찰에서 paid=true를 잡아야 해. [backend/src/main/kotlin/lens/web/FaultInjection.kt:35](../../../backend/src/main/kotlin/lens/web/FaultInjection.kt#L35) [frontend/src/service/content.ts:30](../../../frontend/src/service/content.ts#L30)

## 3. 직접 심은 결함을 잡는 게 무슨 의미냐?

검사기가 노리는 세 실패 형태를 실제로 구별하는지 확인하는 양성 대조군이야. 정상 실행의 거짓 경보 0도 함께 봐서 무조건 실패시키는 검사기를 걸러. 직접 심은 세 결함의 탐지 결과를 미지의 취약점 탐지율로 일반화할 수는 없어. [backend/src/main/kotlin/lens/web/FaultInjection.kt:32](../../../backend/src/main/kotlin/lens/web/FaultInjection.kt#L32) [cli/measure.ts:63](../../../cli/measure.ts#L63)

## 4. 다른 앱에 붙일 수 있냐?

관찰과 독립 정답을 분리하는 구조는 가져갈 수 있어. 지금 구현은 이 앱의 로그인, DOM 선택자, 콘텐츠 표식과 상태 표에 묶여 있어. 다른 앱에는 그 계약과 어댑터를 먼저 정의해야 하므로 URL만 바꾸는 제품은 아니야. [runner/src/collect/collectCell.ts:70](../../../runner/src/collect/collectCell.ts#L70) [runner/src/collect/canaries.ts:1](../../../runner/src/collect/canaries.ts#L1) [runner/src/worker.ts:61](../../../runner/src/worker.ts#L61)

## 5. Storybook·Playwright로 하면 되지 않냐?

브라우저 실행 자체는 이미 Playwright를 사용하고 있어. Storybook처럼 상태별 화면을 제시하는 접근에 더해, 여기서는 실제 서버 응답과 독립 정책 표까지 비교할 필요가 있었어. 기존 도구를 대체한다고 말하기보다 상태 생성·관찰·판정·실패 보고를 이 앱의 계약으로 묶었다고 설명해. [runner/src/worker.ts:180](../../../runner/src/worker.ts#L180) [runner/src/collect/collectCell.ts:137](../../../runner/src/collect/collectCell.ts#L137)

## 6. AI가 짰는데 네가 이해한 게 맞냐?

구현 대부분은 AI 에이전트이 작성했다는 사실부터 말해야 해. 이해의 근거는 내 기여를 부풀리는 말이 아니라 한 run을 코드로 추적하고 예상한 실패를 직접 재현하는 능력이야. 내가 아직 실행하지 않은 실습은 문서 작성 에이전트의 기록이라고 구분하고, 직접 한 검증만 내 경험으로 설명할 거야. [runner/src/worker.ts:117](../../../runner/src/worker.ts#L117) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:256](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L256)

## 7. 가장 어려웠던 결정은?

설명할 만한 핵심 선택은 독립 정답표 유지 비용을 받아들일지였어. 서버 정책을 재사용하면 편하지만 같은 오류가 정답에도 복제될 수 있어서 별도 JSON을 택했어. 대신 표의 변경 누락과 정책 해석 오류가 남는다는 대가를 말해야 하고, 개인적으로 가장 어려웠다는 표현은 실제 경험에 맞춰 고쳐야 해. [runner/src/worker.ts:28](../../../runner/src/worker.ts#L28) [runner/src/compare/compare.ts:26](../../../runner/src/compare/compare.ts#L26)

## 8. 왜 16칸 중 13칸만 검사해?

Free의 inactive 구독 상태 세 개를 정책상 허용하지 않기 때문이야. 그 세 칸은 unreachable로 생성하고 검사 성공 개수에 더하지 않아. 도달 가능한데 브라우저가 실패한 uninspected와는 의미가 달라. [backend/src/main/kotlin/lens/domain/Entitlement.kt:13](../../../backend/src/main/kotlin/lens/domain/Entitlement.kt#L13) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:107](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L107)

## 9. run 완료면 통과야?

completed는 작업이 종료됐다는 상태이고 정책 통과 여부는 cell 판정으로 봐. 정상 종료라도 mismatch나 uninspected가 남을 수 있어. CLI는 uninspected를 먼저 보고 2, 그다음 mismatch면 1, 모두 정상일 때 0을 반환해. [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:279](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L279) [cli/policy-check.ts:151](../../../cli/policy-check.ts#L151)

## 10. 서버가 검사 결과를 다시 검증해?

현재 독립 비교는 worker의 compareCell에서 먼저 수행해. 서버는 record 요청의 형식과 attempt·상태·칸 조건을 확인해 저장하지만 독립 정답표로 다시 판정하지는 않아. 따라서 runner key와 내부 경로는 결과를 기록할 수 있는 신뢰 경계야. [runner/src/collect/collectCell.ts:138](../../../runner/src/collect/collectCell.ts#L138) [backend/src/main/kotlin/lens/web/RunnerController.kt:68](../../../backend/src/main/kotlin/lens/web/RunnerController.kt#L68) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:256](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L256)

## 11. 왜 polling을 선택했어?

이 데모는 짧은 run의 진행과 완료를 읽으면 돼서 약 700ms polling을 썼어. SSE·WebSocket의 연결 관리 대신 주기적인 조회 비용과 표시 지연을 받아들인 거야. 늦게 온 이전 응답은 generation 확인으로 최신 화면을 덮지 못하게 해. [frontend/src/grid/GridPage.tsx:18](../../../frontend/src/grid/GridPage.tsx#L18) [frontend/src/grid/GridPage.tsx:36](../../../frontend/src/grid/GridPage.tsx#L36)

## 12. worker가 둘이면 같은 run을 가져가지 않아?

서버의 RUNS advisory lock 안에서 한도 확인과 claim을 직렬화해. 잡은 run에는 attemptId가 생기고 record는 그 시도와 running 상태를 확인해. 프로세스 안의 변수만으로 동시 실행을 통제하는 구조는 아니야. [backend/src/main/kotlin/lens/application/Runs.kt:65](../../../backend/src/main/kotlin/lens/application/Runs.kt#L65) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:195](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L195) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:256](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L256)

## 13. 검사기를 죽이면 증거는 어떻게 돼?

이미 저장한 cell 증거는 남아. 시작 후 90초를 넘긴 running run은 sweep이 failed로 닫고 빈 칸을 uninspected로 채워. 즉시 완료로 바꾸거나 실패한 관찰을 match로 채우지 않아. [backend/src/main/kotlin/lens/application/Housekeeping.kt:12](../../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L12) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:299](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L299)

## 14. token을 왜 60초로 했고 언제 발급해?

미사용 bootstrap 인증 재료의 유효 기간을 짧게 제한하는 설정이야. 현재는 claim에서 13개를 일괄 발급해서 뒤쪽 칸도 같은 발급 시계에 묶여 있어. 칸별 발급으로 바꿀지는 Linux에서 마지막 bootstrap까지 걸린 시간을 보고 판단해야 하며, 칸별로 이미 발급한다고 설명하면 틀려. [backend/src/main/kotlin/lens/application/Runs.kt:69](../../../backend/src/main/kotlin/lens/application/Runs.kt#L69) [backend/src/main/kotlin/lens/application/Limits.kt:15](../../../backend/src/main/kotlin/lens/application/Limits.kt#L15)

## 15. 내부 API에 키가 있는데 listener도 왜 나눠?

키 인증과 공개 접근 차단은 다른 방어야. 분리 모드에서는 공개 localPort에서 내부 경로를 먼저 거절하므로 유효 키만으로 공개 경로를 통해 제어할 수 없게 해. 개발 모드와 실제 배포 ingress 검증을 구분하고 Edge Rules는 추가 방어로 둬. [backend/src/main/kotlin/lens/web/ListenerBoundary.kt:74](../../../backend/src/main/kotlin/lens/web/ListenerBoundary.kt#L74) [backend/src/main/kotlin/lens/web/RunnerKeyFilter.kt:24](../../../backend/src/main/kotlin/lens/web/RunnerKeyFilter.kt#L24)

## 16. 내부 HTTP 로그인으로 공개 HTTPS에 어떻게 로그인해?

배포 worker의 Node 요청이 bootstrap을 수행하고 Set-Cookie를 받아. 쿠키의 이름·속성을 검사한 뒤 공개 HTTPS origin에 해당하는 새 context에 Secure 쿠키를 설치해. 내부 HTTP cookie jar가 공개 인증까지 알아서 이어 준다고 가정하지 않아. [runner/src/worker.ts:76](../../../runner/src/worker.ts#L76) [runner/src/sessionCookie.ts:4](../../../runner/src/sessionCookie.ts#L4)

## 17. IP 제한이면 악용 방지가 끝나?

아니야, 현재는 단일 프로세스 메모리 창으로 새 방문자 생성을 제한해. 신뢰 proxy CIDR에서 온 경우만 IP 헤더를 읽지만 프록시가 헤더를 보장하는지와 origin 우회는 배포 환경에서 검증해야 해. 여러 IP 대역으로의 분산·프로세스 재시작까지 해결됐다고 말하면 안 돼. [backend/src/main/kotlin/lens/web/CreateRateLimiter.kt:16](../../../backend/src/main/kotlin/lens/web/CreateRateLimiter.kt#L16) [backend/src/main/kotlin/lens/web/ClientIp.kt:70](../../../backend/src/main/kotlin/lens/web/ClientIp.kt#L70)

## 18. 브라우저 뒤로 가기도 완전히 안전해?

페이지를 떠날 때 콘텐츠를 비우고 복원 시 다시 읽도록 처리해. 하지만 실제 Safari bfcache 복원은 QA에서 확인하지 못한 상태라 완전 보장을 말하지 않아. 일반 전이와 강제로 발생시킨 이벤트 테스트를 실제 복원 증거와 구분해야 해. [frontend/src/service/useServiceContent.ts:16](../../../frontend/src/service/useServiceContent.ts#L16) [frontend/src/service/useServiceContent.ts:35](../../../frontend/src/service/useServiceContent.ts#L35)

## 19. 지금 바로 공개 출시해도 돼?

현재는 공개 배포를 하지 않는 프로젝트야(D48). 직접 심은 고정 결함, 앱 전용 계약, Safari 실제 복원 미확인과 SEC-01·02의 공개 환경 미검증 범위를 먼저 말해야 해. 나중에 배포하려면 listener·Secure cookie·IP 헤더의 실제 경로를 새로 검증해야 해. [backend/src/main/kotlin/lens/web/DeployGuard.kt:18](../../../backend/src/main/kotlin/lens/web/DeployGuard.kt#L18) [backend/src/main/kotlin/lens/web/ClientIp.kt:70](../../../backend/src/main/kotlin/lens/web/ClientIp.kt#L70)

## 30초 소개

“구독 상태별로 화면과 서버 응답을 독립 정책 표에 대조하는 데모야. 화면이 잠겨 있어도 응답에 유료 본문이 들어 있으면 누출로 잡는 게 대표 장면이야. 직접 심은 세 결함으로 검사기를 확인했고, 검사하지 못한 경우는 통과와 구분해. 범용 보안 검사기나 실제 서비스 전체의 안전 보증은 아니야.”

근거는 [원리](01-principles.md)와 [이번 실행 기록](labs-results/results.jsonl)이야. 소리 내어 읽는 속도에 따라 길이는 달라져.

## 2분 소개

“처음 질문은 상태별 화면을 잘 보여 주는 것만으로 권한 정책을 검증할 수 있느냐였어. 이 데모는 4개 요금제와 4개 구독 상태를 격자로 놓고, 실제 가능한 13칸을 검사해. Basic·expired를 예로 들면 유료 본문이 없어야 하는데, 화면은 잠겨 있어도 응답에 본문을 섞어 보내면 화면 테스트만으로 놓칠 수 있어.

그래서 검사기는 각 칸의 브라우저 context를 새로 만들고 화면과 응답을 따로 관찰해. 두 관찰을 서버 정책 함수와 공유하지 않는 JSON 정답표에 각각 대조하고 차이와 캡처를 저장해. 정답을 독립시킨 대신 사람이 표를 잘못 적을 수 있다는 유지 비용은 남아.

사용자 요청은 공개 앱, claim·bootstrap·record는 내부 listener를 거쳐. DB에서는 claim과 한도 확인을 직렬화하고 attemptId로 늦은 기록을 거절해. 검사기가 죽으면 이미 쓴 증거를 남기고 미기록 칸을 검사 못 함으로 정리해. CLI도 mismatch와 실행 실패를 1과 2로 구분해서 관찰을 못 얻은 상태를 통과시키지 않아.

구현 대부분은 AI 에이전트이 작성했어. 내가 설명할 때는 코드를 따라 읽은 범위와 직접 실행한 실습을 구분할 거야. 직접 심은 세 결함을 잡은 증거는 있지만 이 앱에 묶인 데모이고, Safari 실제 복원과 SEC-01·02의 공개 배포 경로는 미검증이야. 배포는 취소했어(D48).”

근거는 [코드 경로](02-code-walkthrough.md), [경계](03-boundaries.md), [QA 검증 결과](../verification.md), [보안 검증 결과](../verification.md)야. 발표 전에 직접 수행한 범위와 현재 검증 상태로 문장을 갱신해.
