# 예상하고 직접 확인하는 실습 7개

아래 일곱 실습은 2026-12-07에 cc42ffe 코드로 실행한 기록이야. HTTP·프로세스 실습 1–6은 같은 준비 상태를 공유하고 7은 비교 함수 실험이야. 결과는 [results.jsonl](labs-results/results.jsonl)과 [oracle-result.json](labs-results/oracle-result.json)에 있어. 실행 ID는 공개본에서 자리표시로 바꿨어.

## 준비와 실행

기존 실행은 macOS·JDK 21.0.13·Node 24.22.3·기존 Chrome, HTTP 앱 8075, PostgreSQL 55471 환경이었어. 당시 node_modules·프런트 빌드·jOOQ 생성물을 재사용했으므로 깨끗한 환경의 전체 빌드 검증은 아니야. 아래는 공개 독자를 위해 경로와 키 생성을 일반화한 절차이며, 일반화한 셸 절차 자체를 이번 문서 작업에서 재실행하지는 않았어.

저장소 루트에서 시작해. [루트 실행 안내](../../../README.md)에 따라 JDK·Node·의존성·프런트 빌드·jOOQ 생성물과 로컬 PostgreSQL을 먼저 준비해. Chrome이 이미 설치되어 있어야 해. 전용 DB lens_lab이 없는지 확인하고, 같은 이름의 데이터가 있으면 삭제하거나 재사용하지 말고 격리 환경을 준비해. 아래 명령은 DB 하나와 앱·worker 프로세스를 만들어.

```sh
export SOURCE="$(pwd)"
export LAB="$(mktemp -d)"
git clone --no-hardlinks "$SOURCE" "$LAB"
cd "$LAB"
# 최신 코드로 재현하며, 저장된 결과의 기준은 cc42ffe야.
cp -R "$SOURCE/node_modules" ./node_modules
cp -R "$SOURCE/frontend/dist" ./frontend/dist
mkdir -p backend/build
cp -R "$SOURCE/backend/build/generated" backend/build/generated
createdb -h 127.0.0.1 -p 55471 -U lens lens_lab
cp "$SOURCE/docs/guide/learn/labs-results/labs.py" ./labs.py
cp "$SOURCE/docs/guide/learn/labs-results/oracle.mjs" ./oracle.mjs
export LENS_LAB_ROOT="$(pwd -P)"
export LENS_RUNNER_KEY="$(openssl rand -hex 32)"
# JAVA_HOME은 설치된 JDK 21 경로로 설정해.
./gradlew --offline :backend:bootJar -x :backend:generateJooq
SPRING_PROFILES_ACTIVE=fault-injection LENS_PORT=8075 \
 LENS_DB_URL=jdbc:postgresql://127.0.0.1:55471/lens_lab \
 "$JAVA_HOME/bin/java" -jar backend/build/libs/app.jar > app-lab.log 2>&1 &
LAB_APP_PID=$!
```

앱 기동 로그를 확인한 뒤 같은 셸에서 실행해. 실행기가 전용 worker를 만들고 자기 프로세스 그룹을 SIGKILL로 종료하므로 수동 worker를 추가하지 마. 종료한 worker의 run이 회수될 때까지 약 90초 기다리는 구간이 있어.

```sh
LENS_BROWSER_CHANNEL=chrome python3 labs.py > lab-results.jsonl
cat lab-results.jsonl
node oracle.mjs > oracle-result.json
cat oracle-result.json
kill "$LAB_APP_PID"
unset LENS_RUNNER_KEY
```

DB와 clone은 자동 삭제하지 않아. 반복 실행은 이전 데이터·생성 제한 창·worker 잔류를 확인한 뒤 진행해. 공개본 스크립트에서 바꾼 실행 보호 조건은 현재 디렉터리와 LENS_LAB_ROOT가 같은지 확인하는 부분뿐이고 HTTP 관찰·프로세스 종료 로직은 원본과 같아.

## 1. 같은 IP로 여섯 방문자 만들기

명령은 위 `python3 labs.py`이고, 각 CookieJar로 `/api/demo/csrf`를 읽은 뒤 Origin·CSRF를 붙여 `/api/demo/session`을 여섯 번 보내. `lab=rate` 행을 읽어. 구현은 [labs.py](labs-results/labs.py)의 visitors·rate 부분이야.

예상은 200 다섯 번, 여섯 번째 429야. 실제도 `[200,200,200,200,200,429]`였고 첫 방문자 재사용은 200이었어. 매번 다른 X-Real-IP를 보내도 기본 설정에서 임의 헤더가 새 IP로 인정되지 않았어. trusted proxy 환경의 헤더 보장까지 검증한 것은 아니야. [backend/src/main/kotlin/lens/web/DemoController.kt:62](../../../backend/src/main/kotlin/lens/web/DemoController.kt#L62) [backend/src/main/kotlin/lens/web/ClientIp.kt:70](../../../backend/src/main/kotlin/lens/web/ClientIp.kt#L70) [backend/src/main/kotlin/lens/web/CreateRateLimiter.kt:22](../../../backend/src/main/kotlin/lens/web/CreateRateLimiter.kt#L22)

## 2. Origin과 CSRF를 하나씩 빼기

같은 실행의 `lab=csrf` 행을 봐. 스크립트는 Origin 없음, CSRF 없음, 다른 Origin, 둘 다 정상인 네 요청을 만들어. 예상은 앞 세 개 403, 마지막 200이야.

실제 `no_origin=403`, `no_csrf=403`, `wrong_origin=403`, `valid=200`이었어. 쿠키가 있다고 변경 요청이 자동 승인되는 게 아니라 Origin과 토큰 검사가 추가로 필요하다는 뜻이야. [backend/src/main/kotlin/lens/web/OriginCheckFilter.kt:18](../../../backend/src/main/kotlin/lens/web/OriginCheckFilter.kt#L18) [backend/src/main/kotlin/lens/web/SecurityConfig.kt:36](../../../backend/src/main/kotlin/lens/web/SecurityConfig.kt#L36)

## 3. hidden-leak 응답 직접 읽기

같은 실행의 `lab=leak` 두 행을 비교해. 스크립트가 none·hidden-leak run을 각각 만들고 claim → basic-expired bootstrap → GET `/api/service` 순서로 직접 HTTP 요청해. 여기서는 화면을 띄우지 않고 응답만 확인해.

예상과 실제 모두 정상은 `paid: {"access":"locked"}`, 결함은 `paid: {"access":"locked","body":"결제 API 호출은 트랜잭션 밖으로 빼고, 결과를 상태 컬럼에 남겨 다시 맞춘다."}`였어. locked라는 표시는 본문을 서버에서 제외했다는 증거가 아니야. 실제 화면 관찰까지 묶는 검증은 실습 6이야. [backend/src/main/kotlin/lens/web/FaultInjection.kt:35](../../../backend/src/main/kotlin/lens/web/FaultInjection.kt#L35) [frontend/src/service/content.ts:30](../../../frontend/src/service/content.ts#L30)

## 4. bootstrap token 재사용하기

같은 실행의 `lab=token` 행을 읽어. 첫 bootstrap 성공 후 **같은 token**을 다시 보내며, 예상은 404야. none·hidden-leak 모두 실제 재사용은 404였어.

처음에는 DB의 hash·만료·실행 상태를 확인한 뒤 token을 소비해. 쿠키를 받았다는 사실과 원래 token을 다시 쓸 수 있다는 주장을 구분해 봐. 이번에는 60초 경과 시험이 아니라 한 번 소비한 token 재사용 시험이야. [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:231](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L231)

## 5. 검사기를 강제로 종료하기

같은 실행의 `lab=kill` 행을 봐. 정상 run의 match가 두 칸 이상 기록될 때까지 기다린 뒤 스크립트가 **자기가 생성한 worker 프로세스 그룹에만 SIGKILL**을 보내. 예상은 이미 쓴 결과 유지, 나머지 uninspected, run failed야.

실제 종료 직전 match 2·미기록 11·unreachable 3이었고, 종료 뒤 96.1초에 failed·match 2·uninspected 11·unreachable 3을 읽었어. 96.1초는 이 실행에서 관찰한 시간이지 보장 상한은 아니야. 기준은 startedAt+90초이고 sweep 간격·관찰 polling 지연이 더해져. [backend/src/main/kotlin/lens/application/Housekeeping.kt:12](../../../backend/src/main/kotlin/lens/application/Housekeeping.kt#L12) [backend/src/main/kotlin/lens/application/Limits.kt:13](../../../backend/src/main/kotlin/lens/application/Limits.kt#L13) [backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt:299](../../../backend/src/main/kotlin/lens/infrastructure/jooq/JooqRunStore.kt#L299)

첫 시도에서는 SIGTERM 뒤 15초 기다려도 worker가 종료되지 않아 하네스가 실패했어. 정상 종료 경로를 검증했다고 쓰지 않고, 강제 중단 실습을 SIGKILL로 바꿨어. 제품의 무한 polling 루프와 오류 재시도는 [runner/src/worker.ts:190](../../../runner/src/worker.ts#L190)에 있어. 왜 SIGTERM 뒤 남았는지의 라이브러리 내부 원인은 이번에 확정하지 않았어.

## 6. 실제 브라우저로 exit 0·1·2 확인하기

위 스크립트의 CLI 구간은 아래 명령을 fault별로 실행해. 이 명령만 따로 실행할 때는 앱·worker와 생성 제한 창을 준비해야 해. 마지막 timeout 명령은 worker를 멈춘 다음 실행해.

```sh
node cli/policy-check.ts --base-url http://127.0.0.1:8075 --fault none --json
node cli/policy-check.ts --base-url http://127.0.0.1:8075 --fault hidden-leak --json
node cli/policy-check.ts --base-url http://127.0.0.1:8075 --fault visible-leak --json
node cli/policy-check.ts --base-url http://127.0.0.1:8075 --fault false-lock --json
# worker 중지 후
node cli/policy-check.ts --base-url http://127.0.0.1:8075 --fault none --timeout 1
```

| 경우 | 예상과 실제 exit | 실제 관찰 |
|---|---|---|
| none | 0 | match 13, unreachable 3 |
| hidden-leak | 1 | basic-expired server/paid만 mismatch |
| visible-leak | 1 | basic-expired screen/paid + server/paid mismatch |
| false-lock | 1 | basic-active screen/paid mismatch |
| worker 없음 | 2 | 1초 timeout, run still queued |

세 결함은 각각 mismatch 1·match 12이고 uninspected는 없었어. 정상 1회에서 거짓 경보 0인 작은 재현이며 E1 정상 20회 기록을 대체하지 않아. exit 2는 이번에는 queued timeout으로 재현했고 실습 5의 failed run 결과를 CLI로 다시 조회한 시험은 아니야. [cli/policy-check.ts:151](../../../cli/policy-check.ts#L151) [cli/policy-check.ts:177](../../../cli/policy-check.ts#L177)

첫 worker 실행은 번들 Chromium revision 1255가 없어 실패했어. 실패 이유를 기록했고 새 설치 없이 기존 Chrome channel로 재실행했어. 이 결과를 Linux Chromium 실측이라고 부르면 안 돼.

## 7. 정답을 틀리게 바꿔 보기

`node oracle.mjs`는 실제 JSON에서 basic-expired를 읽되, 파일을 고치지 않고 메모리 복사본의 expected.paid를 false에서 true로 바꿔. 입력 관찰은 화면 false·서버 true로 고정했어. [실행 코드](labs-results/oracle.mjs)를 먼저 읽고 차이가 어느 쪽으로 이동할지 예상해 봐.

실제 결과는 변경 전 server/paid expected=false actual=true, 변경 후 screen/paid expected=true actual=false였어. 판정은 둘 다 mismatch지만 잘못됐다고 지목하는 쪽이 바뀌어. 독립 표도 틀리면 설명이 틀릴 수 있다는 실험이지 실제 브라우저 재검사는 아니야. [runner/src/compare/compare.ts:26](../../../runner/src/compare/compare.ts#L26)

## 이번 실습으로 확인하지 않은 것

[미확인] E1 두 listener·Secure cookie·TLS·프록시 IP 전달·외부 배포 경로는 이번 단일 HTTP 앱에서 시험하지 않았어. E1 compose를 별도로 띄우지 않았고 다른 실행 환경은 사용하지 않았어. [미확인] Safari 실제 bfcache 복원도 이 Chrome CLI 실행의 범위 밖이야. 준비 과정의 전체 clean build와 서비스의 장기 부하도 이번 결과로 보장하지 않아.
