# 화면과 응답을 따로 검사하는 이유

읽고 나면 Basic·expired 한 칸을 그려서 “화면은 잠겼는데 왜 실패인가”를 설명해 봐.

## 상태를 먼저 꺼내 놓기

Pure UI의 출발점은 `ui = fn(state)`야. 화면을 그리는 코드보다 먼저, 어떤 상태를 넣으면 어떤 화면이어야 하는지 드러내자는 생각으로 읽으면 돼. 원문은 한 계정으로 화면을 둘러보는 방식이 상태 공간을 충분히 설명하지 못한다는 문제를 다뤄. 이 프로젝트는 그 출발점을 이용하지만, 화면 밖의 서버 응답까지 검사 대상으로 넓혔어. [원문](https://mattrothenberg.com/notes/pure-ui-agentic-era/)을 2026-12-07에 확인했어.

이 앱은 요금제 4개 × 구독 상태 4개로 16칸을 보여 줘. Free는 active만 가능하므로 3칸은 도달 불가이고, 실제 검사 대상은 13칸이야. 도달 불가를 성공으로 더하면 검사 범위가 부풀려져. [backend/src/main/kotlin/lens/domain/Entitlement.kt:6](../../../backend/src/main/kotlin/lens/domain/Entitlement.kt#L6) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:107](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L107)

expired·past_due는 실효 권한이 Free가 되고, cancel_scheduled는 종료 시각 전까지만 현재 요금제 권한을 유지해. 그래서 Basic·expired에서는 무료 글과 광고는 있고 유료 글은 없어야 해. 이것은 결제 시스템 일반의 법칙이 아니라 이 데모가 정한 정책이야. [backend/src/main/kotlin/lens/domain/Entitlement.kt:27](../../../backend/src/main/kotlin/lens/domain/Entitlement.kt#L27)

## 같은 칸에 세 가지를 놓기

| 대상 | 무엇을 읽나 | Basic·expired 정상 |
|---|---|---|
| 독립 정답표 | 버전 관리하는 JSON의 expected | paid=false |
| 화면 관찰 | 보이는 DOM 텍스트와 링크에서 합성 콘텐츠 흔적 검색 | paid=false |
| 서버 관찰 | 수집한 응답 본문에서 같은 콘텐츠 흔적 검색 | paid=false |

화면과 서버를 각각 정답표에 대조해. 화면과 서버끼리 같다는 사실만으로 성공 처리하지 않아. 양쪽이 똑같이 잘못 열려 있어도 독립 정답표가 false라면 잡을 수 있어. [runner/src/compare/compare.ts:26](../../../runner/src/compare/compare.ts#L26) [runner/src/collect/collectCell.ts:70](../../../runner/src/collect/collectCell.ts#L70) [runner/src/collect/collectCell.ts:86](../../../runner/src/collect/collectCell.ts#L86)

hidden-leak은 `access: locked`를 그대로 두면서 paid.body를 응답에 넣어. 프런트는 locked이면 본문을 렌더링하지 않으므로 화면만 보면 정상 같아. 하지만 브라우저가 이미 받은 응답은 사용자가 읽을 수 있고, 검사기는 server/paid 차이를 기록해. [backend/src/main/kotlin/lens/web/FaultInjection.kt:35](../../../backend/src/main/kotlin/lens/web/FaultInjection.kt#L35) [frontend/src/service/content.ts:30](../../../frontend/src/service/content.ts#L30)

## 정답을 왜 서버에서 받지 않나 — D20

서버의 권한 함수로 정답도 계산하면 같은 오류가 실행 결과와 정답 양쪽에 복제될 수 있어. 지금은 검사기가 별도 JSON을 읽고 그 파일의 해시를 실행 기록에 남겨. 비교 함수는 앱의 Kotlin 정책 함수를 호출하지 않아. [runner/src/worker.ts:28](../../../runner/src/worker.ts#L28) [runner/src/compare/compare.ts:26](../../../runner/src/compare/compare.ts#L26)

대안은 서버의 기대 권한 API를 쓰거나 정책 코드를 공유하는 거야. 중복 유지 비용은 작아지지만 구현과 검증이 함께 틀릴 위험 때문에 독립 표를 택했어. 대신 사람이 정책 변경 때 표를 빠뜨리거나 처음부터 잘못 적을 수 있어. 독립이라는 말은 저장 위치와 계산 경로의 분리를 뜻하지, 정답의 무오류를 뜻하지 않아. [contracts/policy-oracle.json:1](../../../contracts/policy-oracle.json#L1)

## 검사 실패도 결과다 — D38

| CLI exit | 의미 | 후속 행동 |
|---|---|---|
| 0 | 검사 대상 전부 match | 이번 계약 범위에서 통과 |
| 1 | mismatch, uninspected 없음 | 차이의 화면·응답·정답 확인 |
| 2 | uninspected 또는 실행·통신·계약 오류 | 검사 환경·누락부터 해결 |

mismatch와 uninspected가 함께 있으면 2가 우선이야. 브라우저를 못 띄웠거나 실행 시간이 끝났는데 “위반을 못 찾았으니 통과”로 만들지 않기 위해서야. unreachable은 애초 정책상 없는 칸이고, uninspected는 있어야 할 관찰을 얻지 못한 칸이므로 구분해. [cli/policy-check.ts:151](../../../cli/policy-check.ts#L151) [cli/policy-check.ts:177](../../../cli/policy-check.ts#L177) [backend/src/main/kotlin/lens/application/RunStore.kt:9](../../../backend/src/main/kotlin/lens/application/RunStore.kt#L9)

## 직접 심은 결함으로 무엇을 검증하나

hidden-leak은 응답만 누출, visible-leak은 화면과 응답 누출, false-lock은 받아도 되는 본문을 화면에서 가리는 경우야. 세 결함을 모두 탐지하는 3/3과 정상 실행의 거짓 경보 0을 함께 봐야 “언제나 실패하는 검사기”를 걸러낼 수 있어. 측정기는 uninspected와 권한 없는 기록도 별도 실패 조건으로 둬. [backend/src/main/kotlin/lens/web/FaultInjection.kt:32](../../../backend/src/main/kotlin/lens/web/FaultInjection.kt#L32) [cli/measure.ts:63](../../../cli/measure.ts#L63)

cc42ffe의 개발 HTTP 앱·호스트 Chrome 측정은 결함 3/3, 정상 20회·260칸, 거짓 경보 0이야. 운영형 compose의 D39 시간 측정과는 별도 기록이야. 이것은 제공된 기록이고 이번 학습 실습에서 같은 20회를 다시 돌린 것은 아니야. [측정 조건과 수치](../verification.md)를 읽고 [이번 실습](04-labs.md)의 작은 재현과 구분해.

## 먼저 말할 한계

- 결함은 직접 심은 고정 세 가지야. 알려지지 않은 취약점 전체를 찾았다는 증거는 없어.
- 정책 표, DOM 선택자, 합성 콘텐츠, 로그인 경로가 이 앱에 묶여 있어. 다른 앱에 바로 붙는 범용 스캐너가 아니야. [runner/src/collect/collectCell.ts:70](../../../runner/src/collect/collectCell.ts#L70) [runner/src/collect/canaries.ts:1](../../../runner/src/collect/canaries.ts#L1)
- 화면 관찰은 DOM·링크 의미를 읽는 방식이야. 스크린샷은 사람이 볼 증거이고 픽셀 차이 자체가 권한 판정 기준은 아니야. [runner/src/collect/collectCell.ts:137](../../../runner/src/collect/collectCell.ts#L137)
- Safari에서 실제 bfcache 복원은 미확인이야. QA의 WebKit 전이 결과를 실제 Safari 복원 보증으로 확대하면 안 돼. [QA 검증 결과](../verification.md)
- SEC-01·02의 실제 공개 경로와 프록시 IP 전달은 검증하지 않았어. 현재는 배포를 취소했어(D48). 학습용 HTTP 8075 실습은 TLS, ingress, 신뢰 IP 헤더 보장을 검증하지 않아. [보안 검증 결과](../verification.md), [E1 설계](../decisions.md)

종이에 Basic·expired의 expected=false, screen=false, server=true를 써 봐. 실패 이유를 “둘이 다르다”에서 멈추지 말고 “독립 정답에 비춰 서버가 주면 안 되는 본문을 줬다”까지 설명하면 돼.
