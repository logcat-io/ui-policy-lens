![시연: 결함 끔 → 응답 누출 켜기 → 어긋난 칸 → 화면·응답·권한 표 대조](media/demo.gif)

# UI Policy Lens

구독 등급과 상태마다 화면에 보이는 것, 서버가 실제로 보낸 응답, 독립 권한 표를 대조해 화면에서 숨기기만 한 유료 콘텐츠를 찾는 포트폴리오 데모다.

등급(Free·Basic·Pro·Ultimate)과 구독 상태(정상·결제 실패·해지 예약·만료)를 조합한 **16칸 중 13칸을 검사한다. 규칙상 불가능한 3칸은 도달 불가로 표시한다.** 합성 계정만 쓰고 실제 고객 데이터는 없다.

## 장면

Basic·만료 칸을 열면 화면에는 자물쇠가 있는데 서버 응답에는 유료 본문이 들어 있다. 의도적으로 심은 결함이다.

| Basic·만료의 유료 본문 | 관찰 |
|---|---|
| 화면 | 잠김 |
| 서버 응답 | 본문을 보냄 → 어긋남 |
| 독립 권한 표 | 불허 |

기대값은 서버 정책에서 만들지 않고 별도 JSON(`contracts/policy-oracle.json`)으로 둔다. 검사기가 화면 캡처와 응답 원문을 각각 이 표에 대조한다. 설계 근거는 [docs/guide/README.md](docs/guide/README.md)에 있다.

## 심은 결함을 찾았나

| 결함 | 어긋나는 칸 | 권한 표와 다른 관찰 |
|---|---|---|
| 응답 누출 `hidden-leak` | `basic-expired` | 서버가 유료 본문을 보냄 |
| 화면 노출 `visible-leak` | `basic-expired` | 화면과 서버가 모두 유료 본문을 노출 |
| 잘못 잠김 `false-lock` | `basic-active` | 허용된 본문을 화면이 잠금 |

`npm run policy:measure`(아래 "검사 명령")의 마지막 실행은 결함 **3/3**을 찾았다. 결함 없는 실행 20회에서 도달 가능한 칸 **260/260**이 일치했고 거짓 경보, 권한 없는 전달, 검사 못 한 칸은 모두 **0**이었다. 한 번 검사에 10.1~11.6초가 걸렸다. 로컬 arm64 Mac의 Chrome 값이고 배포 성능을 보장하지 않는다. 측정 환경과 전체 출력은 [docs/guide/verification.md](docs/guide/verification.md)에 있다.

## 빠른 실행

필요한 도구:

- JDK 21
- Node 22.18 이상과 npm
- Docker (PostgreSQL 19 컨테이너, 빌드의 jOOQ 코드 생성에도 필요)
- Google Chrome. Playwright 번들 chromium을 쓰려면 `LENS_BROWSER_CHANNEL=chromium`

저장소 루트에서 터미널 세 개를 쓴다. `LENS_RUNNER_KEY`는 앱과 검사기가 공유하는 값이고 아무 문자열이나 정하면 된다.

```bash
npm ci

# 1. DB와 앱
docker compose up -d --wait          # PostgreSQL, 127.0.0.1:55471
npm run build && ./gradlew :backend:bootJar
SPRING_PROFILES_ACTIVE=fault-injection LENS_RUNNER_KEY=local-demo-key LENS_CREATE_LIMIT_PER_WINDOW=1000 java -jar backend/build/libs/app.jar

# 2. 검사기
LENS_RUNNER_KEY=local-demo-key npm run runner

# 3. 브라우저에서 http://127.0.0.1:8080/
```

격자(`/`)를 열면 검사가 시작된다. "응답 누출"을 켜면 노란 띠가 뜨고 빨간 칸이 생긴다. "화면·응답·권한 표 대조하기"로 칸을 열면 화면·응답·권한 표가 나란히 보이고 Esc로 돌아온다. 예시 서비스는 `/service`에서 "데모 시작" 뒤 계정을 고르고 구독 상태를 바꾼다. 끝나면 `docker compose down`.

- `fault-injection` 프로필을 빼면 "결함 끔"만 검사할 수 있다.
- 격자 하단의 `build`는 빌드 때의 git 커밋이다. `.git` 없이 빌드하면 `LENS_BUILD_SHA`로 준다.
- `LENS_RUNNER_KEY`가 없으면 검사기용 내부 API가 꺼진다. 내부 API 본문은 3 MB까지 받는다.
- 검사기는 `LENS_BASE_URL`의 origin 안에서만 움직인다. 다른 origin 요청, redirect, WebSocket이 있으면 그 칸은 "검사 못 함"이다. `LENS_BASE_URL`은 redirect 없이 열리는 주소여야 한다.
- 새 방문자 생성은 IP당 60초에 5회다(`LENS_CREATE_LIMIT_PER_WINDOW`). `policy:check`·`policy:measure`는 실행마다 방문자를 만들어서 로컬에서는 위처럼 올려 둬야 한다.
- run과 증거는 15분, 방문자는 1시간 뒤 지워진다. 방문자 한도는 `LENS_MAX_VISITORS`(기본 200).
- TLS를 앞에서 끝내는 환경에서는 `LENS_PUBLIC_ORIGIN`을 공개 주소로 지정해야 상태 변경 요청이 통과한다.

## 검사 명령

앱과 검사기가 떠 있는 상태에서 실행한다.

```bash
npm run policy:check -- --base-url http://127.0.0.1:8080 --fault none          # 16칸 판정, 텍스트
npm run policy:check -- --base-url http://127.0.0.1:8080 --fault hidden-leak --json
npm run policy:measure -- --base-url http://127.0.0.1:8080                     # 결함 3종 탐지 + 결함 끔 20회
```

| 종료 코드 | 뜻 |
|---|---|
| 0 | 13칸 일치, 3칸 도달 불가 |
| 1 | 어긋남이 있고 모든 칸을 검사했다. 칸·콘텐츠·위치를 출력한다 |
| 2 | 검사를 끝내지 못했다. 검사 못 한 칸(어긋남과 섞여도), 통신 실패, `contracts/run.schema.json` 불일치, 시간 초과, 잘못된 인자 |

`npm run`은 앞에 안내 두 줄을 출력한다. `--json` 출력을 파싱하려면 `npm run --silent policy:check -- ...`를 쓴다. 명령은 실행마다 새 방문자를 만들어서 그 run은 브라우저의 격자에서 열 수 없다.

## 테스트

```bash
./gradlew :backend:test :backend:integrationTest   # 권한 정책, 실제 PostgreSQL·세션, 배포 설정·listener 경계
npm run typecheck
npm run test:browser                               # React 화면
npm run test:runner                                # 기대값 대조 함수, 세션 cookie 검증
npm run test:e2e                                   # 빌드 후 13조합 화면·응답, 캡처, 상태 전이
npm run test:policy-transition                     # 상태 전이(새로고침·뒤로 가기·같은 주소)만
```

`test:e2e`의 칸별 응답 원문과 640×320(DPR 2) 캡처는 `runner/evidence/`에 남는다. bfcache 복원 여부는 `runner/evidence/transition.json`의 `bfcacheRestored`에 기록한다. 제품 설정에서는 `no-store` 때문에 복원이 일어나지 않아 그 항목 1개가 skip되고, 복원 경로는 헤더를 벗긴 테스트 프록시로 따로 검사한다. 테스트별 근거는 [docs/guide/verification.md](docs/guide/verification.md)에 정리했다.

## 운영형 compose

앱·검사기·PostgreSQL 세 컨테이너를 배포와 같은 이미지·설정으로 로컬 Linux 컨테이너에서 띄우는 방법이다. 이 프로젝트는 공개 배포하지 않는다. Docker와 openssl만 있으면 되고 시스템 trust store와 `/etc/hosts`는 건드리지 않는다.

```bash
sh e1/build.sh           # 1) jOOQ 사전 생성(임시 PostgreSQL 컨테이너) + manifest  2) 앱·검사기 이미지 빌드
SKIP_BUILD=1 sh e1/up.sh # 인증서·비밀(e1/.env) 생성 후 기동. 빌드까지 한 번에 하려면 SKIP_BUILD 없이 `sh e1/up.sh`
```

- 앱 이미지는 Docker daemon 없이 빌드한다. `e1/codegen.sh`가 만든 `e1/generated/`가 지금의 migration·codegen 소스와 해시가 다르면 `e1/verify-codegen.sh`가 이미지 빌드를 실패시킨다.
- 호스트에는 `127.0.0.1:8060` 하나만 열린다. 앱은 공개 8060(TLS)과 내부 8061(HTTP, control 네트워크)을 갖고, 검사기는 DB 네트워크에 붙지 않는다.
- 공개 주소는 `https://lens.test:8060`이다. 호스트에서 확인하려면 `curl --cacert e1/certs/ca.crt --resolve lens.test:8060:127.0.0.1 https://lens.test:8060/healthz`.
- 검사기 컨테이너에서만 로컬 CA(`e1/certs/ca.crt`)를 신뢰한다(Chromium NSS 프로필과 `NODE_EXTRA_CA_CERTS`). 배포용 `runtime` 이미지에는 CA도 시험 도구도 없다.
- 끝나면 `docker compose -f e1/compose.yaml --env-file e1/.env down -v`.

배포 profile(`SPRING_PROFILES_ACTIVE=deploy`)은 `LENS_PUBLIC_ORIGIN`(HTTPS, path 없음), `LENS_SECURE_COOKIE=true`, `LENS_INTERNAL_PORT`, `LENS_RUNNER_KEY`가 없으면 시작하지 않고, `lens.enforce-hosts`·`lens.security-headers`를 끄면 시작하지 않는다. `LENS_HSTS`(기본 false)를 `true`로 켜면 공개 listener 응답에 `max-age=31536000`(includeSubDomains·preload 없음)이 붙는다. `LENS_TRUSTED_PROXY_CIDRS`의 기본값은 빈 목록이라 X-Real-IP를 믿지 않고 접속 주소로 생성 제한을 건다. 배포 모드의 검사기는 `LENS_INTERNAL_BASE_URL`과 `LENS_SERVICE_BASE_URL`을 함께 받고 `LENS_BASE_URL`로 되돌아가지 않는다.

운영형 compose에서 검사하는 명령:

```bash
sh e1/measure.sh && node e1/tools/analyze-d39.ts e1/out   # cold 3회, warm 20회, 동시 10쌍, 대기 6·실행 2의 시간 측정
docker compose -f e1/compose.yaml --env-file e1/.env exec -T runner \
  node /app/cli/policy-check.ts --base-url https://lens.test:8060 --fault none   # 공개 HTTPS로 13칸
```

## 한계

검사 대상은 이 데모의 합성 계정과 고정 권한 표다. 일반 서비스의 상태를 자동으로 찾거나 전체 경로를 증명하는 도구가 아니다.

- 결함 3종은 직접 심었다. 실제 서비스에서 발견한 결함이 아니다.
- **실제 Safari bfcache 복원은 확인하지 못했다.** 새로고침·뒤로 가기·같은 주소 전이는 WebKit에서 시험했지만 bfcache 복원이 일어나지 않았고 단순 HTML 대조군도 같았다. 전이 검사 결과를 실제 복원 검증으로 읽으면 안 된다.
- 공개 배포하지 않아서 실제 ingress 뒤의 두 항목은 검증하지 못했다. 공개 주소에서 유효한 검사기 key로도 내부 API를 못 쓰는지, 실제 proxy가 전달하는 client IP를 믿고 IP별 생성 제한을 걸 수 있는지다. 로컬에서는 두 포트 분리와 신뢰 proxy 모의 시험까지만 했다.
- 생성 제한의 key 맵이 가득 차면 새 key의 생성이 막힌다. 맵은 최대 10,000개이고 IPv6는 /64로 묶는다. 서로 다른 IPv4 주소나 /64 10,000개를 60초 안에 쓰는 쪽이 있으면 그 창이 지날 때까지 새 방문자를 못 만든다. 큰 prefix를 가진 한 주체는 /64를 여러 개 가질 수 있어서 혼자 채울 수도 있다. 살아 있는 key는 쫓아내지 않으며 overflow 한도는 넣지 않았다. 전역 방문자·run 한도는 그대로 유지된다.
- 운영형 compose의 검사기에서는 Chromium sandbox가 꺼져 있다. non-root에 권한을 더하지 않은 컨테이너에서 `chromiumSandbox: true`는 뜨지 않았다. 검사기는 고정된 합성 서비스 origin만 연다.
- 보안 헤더(CSP 등)는 앱이 처리한 응답에 붙는다. Tomcat이 앱에 닿기 전 parser 단계에서 거부한 일부 malformed 요청의 400에는 없다. 본문이 없는 응답이다.
- 시간 측정은 arm64 컨테이너 결과다. x86이나 공개 네트워크 왕복의 값이 아니다.

## 학습 문서

이 프로젝트를 처음 보는 개발자를 위한 해설을 HTML 한 파일로 묶었다: [docs/guide/ui-policy-lens-guide.html](docs/guide/ui-policy-lens-guide.html). 구독 상태 하나가 권한 계산, API 요청과 응답, 화면, 검사기 판정까지 이어지는 과정을 실제 코드와 응답 원문으로 따라간다. 외부 리소스를 불러오지 않아 파일 하나만 있으면 열린다.

GitHub에서 이 파일을 열면 HTML 소스가 보인다. 파일을 받아 브라우저로 연다.

```sh
curl -LO https://raw.githubusercontent.com/logcat-io/ui-policy-lens/main/docs/guide/ui-policy-lens-guide.html
open ui-policy-lens-guide.html   # macOS. Linux는 xdg-open
```

저장소를 clone했다면 `docs/guide/ui-policy-lens-guide.html`을 브라우저로 바로 열면 된다. 코드 따라 읽기와 실습을 Markdown으로 나눈 해설은 [docs/guide/learn/README.md](docs/guide/learn/README.md)에 있다.
