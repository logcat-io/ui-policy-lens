# 검증 결과와 한계

확인일은 2026-12-07이다. 아래는 개발·QA·보안 및 학습 실습에서 남긴 실행 기록을 정리한 것이다. 공개 문서를 작성하면서 전체 시험을 다시 실행하지는 않았다. 서로 다른 버전·플랫폼에서 수행한 결과를 하나의 실행 결과로 합산하지 않는다.

프로젝트는 학습·포트폴리오 용도로 **배포하지 않는다(D48)**. E1은 운영 형태를 모사한 로컬 compose 시험의 이름이고, E2는 취소한 실제 외부 배포 단계다. SEC-01·02의 실제 공개 환경 조건은 해결했다고 표시하지 않고 한계로 남긴다.

## 자동 회귀

8090a09에 이르는 /64 집계·deploy guard·HSTS 수정 묶음의 개발 회귀 기록은 다음과 같다. 보안 설정을 꺼도 시작되던 경우 등을 먼저 시험해 18건 중 5건 실패를 관찰한 뒤 수정했다. 백엔드 86건은 8090a09의 별도 clone에서도 실패 0으로 재확인했다.

| 명령 | 기록된 결과 |
|---|---|
| `./gradlew :backend:test :backend:integrationTest --rerun-tasks` | 86 passed, 실패 0 |
| `npm run typecheck` | exit 0 |
| `npm run test:browser` | 35 passed |
| `npm run test:runner` | 27 passed |
| 빌드 뒤 `npm run test:e2e` | 91 passed, 1 skipped |

skip은 기존 bfcache 항목이다. 테스트 개수는 해당 시점의 스냅샷이며 현재 소스에서 재실행하면 변경될 수 있다. JavaScript와 브라우저 실행 명령은 [package.json](../../package.json), DB 기반 백엔드 시험 설정은 [backend/build.gradle.kts](../../backend/build.gradle.kts)에 있다.

## 정책 측정

`npm run policy:measure -- --base-url http://127.0.0.1:8070`을 cc42ffe의 개발 HTTP 앱과 호스트 Chrome worker로 실행한 기록이다. 각 정상 run은 도달 가능한 13칸을 검사한다. 중간 시도에서 브라우저 종료로 uninspected가 나왔고, 브라우저 연결 복구 처리를 추가한 뒤 아래 최종 PASS를 얻었다. 실패 시도를 최종 정상 표본에 섞지 않았다.

| 지표 | 최종 기록 |
|---|---|
| 직접 주입한 결함 | 3/3 탐지 |
| 정상 run | 20회 |
| 정상 칸 | 260/260 match |
| 거짓 경보 | 0 |
| 정상 실행의 unauthorized deliveries | 0 |
| uninspected | 0 |
| run 시간 | 최소 10.1초, 최대 11.6초 |
| 종료 | PASS, exit 0 |

그보다 앞선 개발 단계 측정도 3/3·260/260·거짓 경보 0이며 최소 9.6초·최대 10.3초였다. 이는 별도 과거 기록으로, 두 범위를 합쳐 성능 향상을 주장하지 않는다. 이후 /64·HSTS 수정에서 policy:measure 20회를 다시 돌린 기록은 없다. 측정기는 정상 칸 수·미검사·권한 없는 전달도 함께 검사한다. [cli/measure.ts:63](../../cli/measure.ts#L63)

## 운영형 로컬 compose

Linux arm64 Docker 환경의 app·runner·PostgreSQL을 사용하고 테스트 CA의 HTTPS 공개 origin과 HTTP 내부 API를 나눴다. 앱은 uid 10001, 검사기는 uid 1001로 실행했다. 호스트에는 8060만 열고 내부 8061과 DB는 직접 노출하지 않았다. 현재 구성은 [e1/compose.yaml](../../e1/compose.yaml)에 있다.

- 공개 포트에서는 올바른 runner key를 보내도 claim이 404였고, 내부 경로 변형도 차단했다. 내부에서는 정상 claim이 204였으며 공개 서비스 경로는 404였다.
- 내부 bootstrap으로 받은 쿠키는 Secure·HttpOnly·SameSite=Lax·Path=/, Domain 속성 없음이었다. 공개 HTTPS context에 설치한 뒤 수집한 브라우저 요청 174건에서 runner key와 서비스 origin 밖 요청은 각각 0건이었다. 전체 브라우저 행동의 보편적 부재 증명은 아니다.
- c661864 이미지와 8090a09 compose 설정을 사용한 후속 시험에서 정상은 match 13·unreachable 3·exit 0, hidden-leak·visible-leak·false-lock은 각각 mismatch 1·exit 1이었다.
- HSTS 기본값은 꺼짐이다. `LENS_HSTS=true`로 앱을 재생성하면 공개 정상·404·valve 거부 응답에 `max-age=31536000`이 붙고 내부 응답에는 없었다. includeSubDomains·preload는 추가하지 않았다.
- worker 컨테이너 강제 종료 시 match 5개는 유지하고 미기록 8칸을 uninspected로 채워 종료 뒤 93초에 failed를 관찰했다. 재기동 후 새 run은 match 13으로 완료했다.

구현 근거: [backend/src/main/kotlin/lens/web/ListenerBoundary.kt:74](../../backend/src/main/kotlin/lens/web/ListenerBoundary.kt#L74), [runner/src/worker.ts:76](../../runner/src/worker.ts#L76), [backend/src/main/kotlin/lens/web/DeployGuard.kt:29](../../backend/src/main/kotlin/lens/web/DeployGuard.kt#L29), [backend/src/main/kotlin/lens/application/Housekeeping.kt:12](../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L12). 일부 malformed 요청은 Tomcat parser 단계에서 먼저 거부되어 앱의 CSP가 없다. 앱이 처리한 오류와 앱 진입 전 오류를 구분한다.

## D39: 일괄 token 발급의 시간 여유

측정 환경은 운영형 compose+TLS, aarch64 Docker VM 15 CPU·7.7GiB, app 1 CPU·1GiB, runner 2 CPU·2GiB·shm 1GiB, Chromium 159.0.8154.6, PostgreSQL 19.0이다. b050635 이후 계측을 포함한 이미지에서 실행했다. cold는 app·runner 재시작 직후 첫 run이며 방문자 생성은 분당 4회 이하로 간격을 둬 기본 생성 제한을 풀지 않았다.

각 칸은 **p50 / p95 / max**, 단위는 ms다. queue는 created→claim, token age는 한 run에서 가장 늦은 bootstrap의 claim 이후 시간, run은 claim→finish, 전체는 created→finish다.

| 구간 | run 수 | queue | token age | run | 전체 |
|---|---:|---|---|---|---|
| cold | 3 | 367 / 397 / 397 | 10367 / 10538 / 10538 | 11167 / 11338 / 11338 | 11564 / 11579 / 11579 |
| warm | 20 | 291 / 422 / 471 | 9469 / 9696 / 10257 | 10239 / 10469 / 11019 | 10509 / 10940 / 11036 |
| 동시 10쌍, 2 owner | 20 | 296 / 439 / 466 | 9689 / 10017 / 10321 | 10471 / 10888 / 11125 | 10639 / 11000 / 11514 |
| 대기 후 실행 | 6 | 15896 / 25838 / 25838 | 9110 / 10902 / 10902 | 9795 / 11816 / 11816 | 25691 / 35061 / 35061 |

49개 run은 모두 completed·match 13·unreachable 3이었다. 637칸의 worker 내부 monotonic 측정은 bootstrap 왕복 5/10/53ms, 관찰·캡처 778/894/1437ms, record 전송 5/11/80ms였다. 대기 시험은 여섯 요청 202, 일곱 번째 429, 최대 동시 실행 2였다.

token age 최대 10.902초는 목표 45초보다 짧고 run 최대 11.816초는 목표 60초보다 짧았다. 이 결과에 따라 claim 일괄 발급을 유지한다. 실제 TTL은 60초이며 목표 45초는 여유를 두기 위한 판정 기준이다. 외부 네트워크·x86 환경의 보장은 아니다. [backend/src/main/kotlin/lens/application/Runs.kt:69](../../backend/src/main/kotlin/lens/application/Runs.kt#L69) [backend/src/main/kotlin/lens/application/Limits.kt:15](../../backend/src/main/kotlin/lens/application/Limits.kt#L15)

집계 도구는 [analyze-d39.ts](../../e1/tools/analyze-d39.ts)다. 최대 대기는 25.838초여서 60초 이상 queued인 경우를 이 Linux 측정으로 검증하지는 않았다. token 만료 경계와 동시 소비는 별도 백엔드 테스트 범위다.

## QA와 보안 상태

QA는 정상·결함 종료 코드, 방문자 격리, 증거 표시와 강제 종료 회수를 확인했다. WebKit 일반 전이에서는 누출 0이었지만 실제 bfcache 복원은 단순 HTML 대조군에서도 persisted=false여서 확인하지 못했다. 28분 29초의 탐색 차터를 수행했고 신규 P0·P1은 발견하지 못했다는 당시 판정이며, 취약점 부재 보증은 아니다.

| ID | 문제 | 최종 확인 범위와 남은 것 |
|---|---|---|
| SEC-01 | 새 방문자 생성으로 자원 점유 | E1 단일 /64 주소 회전 우회는 닫힘. 같은 /64의 회전 8건 모두 429, 다른 /64·IPv4는 200. 실제 proxy IP 계약과 다중 key 포화는 남음 |
| SEC-02 | 내부 제어 API의 공개 경로 노출 | 로컬 listener 분리 통과. 실제 공개 ingress는 미검증 |
| SEC-03 | 만료 방문자의 증거 조회·run 생성 | 수정 후 닫힘. 만료 캡처 404, 생성 401, bootstrap 404, queued claim 204 확인 |
| SEC-04 | key 인증 전 JSON 처리 | 수정 후 닫힘. key 없음·오류는 body 파싱 전 404, 유효 key의 3,000,001바이트부터 413 |
| SEC-05 | deploy에서 Host·보안 헤더를 꺼도 기동 | 수정 후 닫힘. 두 flag를 각각 끄면 시작 실패 |

SEC-03에서는 기존 attempt의 record·finish가 만료 후 가능해도 owner·세션·읽기 권한을 복원하지 않는다는 범위에서 수용했다. SEC-01의 /64는 주소 회전을 막는 단위이지 서로 다른 사용자를 정확히 식별하는 수단은 아니다. [backend/src/main/kotlin/lens/web/ClientIp.kt:79](../../backend/src/main/kotlin/lens/web/ClientIp.kt#L79) [backend/src/main/kotlin/lens/web/RunnerKeyFilter.kt:24](../../backend/src/main/kotlin/lens/web/RunnerKeyFilter.kt#L24) [backend/src/main/kotlin/lens/web/DeployGuard.kt:29](../../backend/src/main/kotlin/lens/web/DeployGuard.kt#L29)

## 학습 실습의 별도 재현

macOS·JDK 21.0.13·Node 24.22.3·기존 Chrome, cc42ffe의 HTTP 앱에서 실습 7개를 실행했다. 생성 5×200+429, Origin/CSRF 오류 403, locked+body 응답, token 재사용 404, SIGKILL 후 match 2 유지·uninspected 11·failed(종료 후 96.1초), CLI 0/1/2, 메모리 정답 변경을 확인했다. [실습 결과](learn/labs-results/results.jsonl)와 [방법](learn/04-labs.md)을 함께 읽는다. 최초 번들 Chromium 부재와 SIGTERM 15초 미종료 시도도 방법 문서에 남겼다.

## 한계

- 결함은 직접 심은 고정 세 가지다. 3/3은 그 실패 형태의 탐지 결과이며 미지 취약점 탐지율이 아니다.
- 로그인·상태 표·DOM 선택자·합성 콘텐츠가 이 앱에 묶여 있다. 다른 앱에 URL만 바꿔 붙이는 검사기가 아니다.
- Safari 실제 bfcache 복원은 미확인이다. WebKit 일반 전이·강제 이벤트 시험으로 대신 보증하지 않는다.
- 공개 배포를 취소했으므로 실제 ingress·proxy의 X-Real-IP 덮어쓰기·공개/내부 라우팅은 미검증이다. 로컬 CA 시험으로 실제 공개 인증서·운영 환경을 검증했다고 주장하지 않는다.
- 생성 제한은 다중 IPv4·/64로 맵을 채우면 새 key가 429다. 큰 IPv6 prefix를 가진 한 주체도 여러 /64를 만들 수 있다. 공격이 멈추고 시도가 만료돼야 회복하며 지속 유입 중 주기적 허용을 보장하지 않는다. 공유 /64 정상 사용자의 간섭, 실제 10,000 key 메모리·지연은 미측정이다(D49).
- Chromium sandbox는 꺼져 있다. non-root 상태에서 sandbox를 켜면 `No usable sandbox!`로 실패했다. 컨테이너·고정 origin·DB 격리는 sandbox의 대체 보증이 아니다. 임의 URL·사용자 업로드 검사로 확장하지 않는다.
- 2026-12-07 이미지 OSV 조회의 원 응답은 OS 후보 398 ID, CVSS v3≥7 후보 111개였다. 이 중 NodeSource를 Ubuntu 생태계와 대조한 29개는 적용 판정에서 제외했고 나머지 82개도 재현된 제품 취약점 수가 아니다. NodeSource·내장 Chromium/ICU·libstdc++ 도달 가능성 등은 판정이 끝나지 않았다. Java 58좌표 및 별도 추정 1좌표의 0 match를 OS 이미지 안전성으로 확대하지 않는다. 현재 취약점 목록을 새로 조회한 결과도 아니다.
- SIGTERM 후 worker가 15초 안에 종료하지 않은 학습 실습이 있었다. SIGKILL 회수는 확인했지만 graceful shutdown 원인·보장은 확정하지 않았다.

배포 취소는 위 항목을 해결했다는 뜻이 아니다. 향후 공개 서비스를 만들 경우 이미지와 실행 격리, 실제 ingress·IP 전달부터 새 환경에서 검증해야 한다.
