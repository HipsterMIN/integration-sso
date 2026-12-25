# todo.md — 세션 인계 메모 (2026-12-11 작성 · 2026-12-25 동결 뒤의 상태)

> **2.0.0 의 동결이 끝났다**(PR-2.0-4d — 빌드 버전 2.0.0). 이 파일에는 남은 일과 일하는 방식만 둔다. 남은 일이 끝나면 지운다.
> 새 세션은 `CLAUDE.md` 다음에 이 파일을 읽는다. 여기 적힌 것은 그때의 상태다 — 시작할 때 `git status -sb` · `git log --oneline -5` · 열린 PR 로 다시 확인한다.
> 순서와 근거는 `docs/post-1.0-plan.md` §0.2 · §6(분할표) · §9(진행 기록)가 정본이다.

## 0. 지금 (2026-12-25 — 순서의 7단계가 끝났다)

- **2.0.0 동결**: 4a 범위 정리(#337) → 4b 4차 적대적 점검(#338)과 수리 fix-8 ~ fix-17(#339 ~ #348) → 4c 동결 문서 재작성(#349) → 4d 재시험 · 성능 측정 · 버전 2.0.0(#350).
- **재시험(2.0.0 빌드, 2026-12-25)**: 시험 항목 95 — 실패 0. 설치본 스모크 ✅ 118 · 적합성 대조 프로브 46/46 · 전 모듈 테스트 2,512건 · 두 RP 의 단일 로그아웃 12/12 · 4차 점검의 재확인 16건 모두 막힘. 성능은 샌드박스에서 한 번 쟀다(`docs/manuals/performance-report.md`).
- **이 저장소는 공개 저장소다.** 재현 스크립트 · 공격 절차는 넣지 않는다. 화면 캡처에는 비밀을 남기지 않는다(캡처 스크립트가 가린다).
- 열려 있는 #207(2026-06 의 분석 문서)은 이 순서와 무관하다 — 건드리지 않는다.

## 1. 지금 상태

- **목표**: GS 인증 1등급 → 조달 등록. 2.0 의 1 ~ 7단계가 끝났다. 다음은 태그(사용자) → 공식 OpenID 적합성 시험 → GS 신청의 재개(보류 중 — D12). SAML 은 2.1.
- **main**: `cc49f19`(#350 의 머지 커밋)가 2.0.0 이다 — 태그 `v2.0.0` 을 달 커밋. main 실행 51766215960 초록(성공 19 · 건너뜀 3), 앱 이미지 스캔 0건. 그 뒤에는 이 기록을 더한 문서 PR 하나가 있다. main 에 Keycloak 이 없다. 오류 코드 접두는 모듈 이름(`E-HUB` · `E-GATE` · `E-REGISTRY`), 관리 API 의 기관 경로는 `/api/v1/admin/services/**`, PKCE 는 서비스별로 끌 수 있다(기본 필수), Handoff 진입은 서비스의 최소 인증 수준을 청한다(fix-17).
- **버전 표기는 2.0.0**(21곳 — docs-lint 의 V 규칙). 태그 `v2.0.0` · `v1.2.0` 은 아직 없다.
- 기능별 현황은 `docs/status-report.md`, 알려진 제한은 `docs/manuals/product-spec.md` §6.

## 2. 남은 일

- [ ] **1. 사용자의 몫 — 보고할 때 다시 알린다.**
  - 태그 `v1.2.0`(`git tag -a v1.2.0 ece26c9 -m "Idem 1.2.0" && git push origin v1.2.0`)과 `v2.0.0`(`git tag -a v2.0.0 cc49f19 -m "Idem 2.0.0" && git push origin v2.0.0` — #350 의 머지 커밋). 세션에서는 태그를 push 할 수 없다.
  - 공식 OpenID 적합성 시험 — 공개 주소의 OP 나 suite 이미지(`registry.gitlab.com`)가 있어야 한다. 이 환경에서는 막혀 있다. PKCE 를 끈 서비스로 돌린다.
  - Any-ID 의 끝-끝 로그인 — 벤더 SDK 가 있어야 한다.
  - **기관 한도 200 tps 를 넘기는 확인** — 부하 발생기를 분리한 환경이 있어야 한다(샌드박스 한 호스트에서는 도착률이 138/s 에서 포화했다. 한도를 130 으로 낮춘 보조 실행으로 동작만 봤다).
  - 폐쇄망 반입 · 오프라인 설치(시험 항목 G-6 의 수동 부분)와 `docker compose up` 으로 올린 설치본에서의 1회.
- [ ] **2. 결정이 필요한 것**(`docs/status-report.md` §5 — 막고 있는 것은 없다).
  - 취약점 점검 3회차가 낸 셋(`docs/certification/vulnerability-review-2026-12.md` §5): Spring Boot 4.2.1 로 올릴지(권고: 2.0.1) · OWASP Dependency-Check 수동 실행(권고: GS 신청 전) · 이미지 스캔을 게이트로 바꿀지.
  - Kafka 모드: 2.0 에서 검증하지 않았다. 동결 문서에 "지원 범위 밖(검증하지 않음)" 으로 적었다 — 다른 뜻이면 알려 달라.
  - 총괄이 전한 세 가지(정리 스크립트 · TSM 인수인계 자료 · gitleaks 와 보안 컴플라이언스) — 시작했다가 중단한 채다.
- [ ] **3. 그 뒤**: GS 신청(보류 중 — D12), SAML 은 2.1, 회원 셀프서비스(가입 · 찾기 · 비밀번호 재설정 · 정보 수정 · 탈퇴)는 2.1 이후 — 중기부 통합회원을 다시 본다면 가장 큰 빈자리다. 2.1 로 넘긴 작은 것: 선택 화면이 서비스의 수준 · 허용 수단에 맞는 인증 수단만 보이게 하기, 지운 엔드포인트 뒤에 남은 1.x 의 서비스 · 표, 한 서비스만 끝내는 Back-Channel 통지.

## 3. 한 일 (1.2.0 뒤 — 상세는 플랜 §9)

| PR | 내용 |
|---|---|
| #297 · #298 | 방향 전환 기록(ADR-016 — Keycloak 을 뺀다) · 1.2.0 체크포인트 |
| #299 ~ #302 | Spring Boot 4.2.0 · Jackson 3 |
| #303 ~ #328 | gate 의 자체 발급 엔진(설계 · 서명 키 · 인가 상태 · 발급 체인 · hub 쪽 client 와 로그인), 단일 로그아웃, 발급 사건의 감사, 요청 한도, 이용자용 아이디/비밀번호, 콘솔의 이용자 계정 화면, 설치본 전환, 그 사이의 수리 |
| #329 ~ #332 | Keycloak 제거 ①~③(코드 · 설치본 · CI)과 적합성 대조 프로브 — 5단계 끝 |
| #333 · #334 | 1.0 개명의 호환 계층 제거(3a), 개명 — 오류 코드 70개의 접두(3b)와 관리 API 경로 14개(3c) — 6단계 끝 |
| #335 | PKCE 를 서비스별로 끌 수 있게, 기본은 필수(2j). 프로브 46/46 |
| #336 | 이미지 빌드의 Gradle 호출에 재시도(fix-7) — Maven Central 429 로 CI 가 네 번 실패했다 |
| #337 | 동결 범위 정리(4a) — 7단계의 첫 PR |
| #338 | 4차 적대적 점검 문서(4b) — HIGH 4 · MED 14 · LOW 30 안팎 |
| #339 ~ #347 | 점검의 수리 fix-8 ~ fix-16 — 로그인 프런트 · 발급 엔진 · SCIM 자격증명 참조 · Back-Channel 송신 · 내부 서명 v2 · 이용자 계정 · 세션 · 설치본 · 브로커 귀환 |
| #348 | fix-17 — 동결 문서를 제품과 맞춰 보다 나온 수리(Handoff 의 인증 수준 · 귀환 주소 화이트리스트) |
| #349 | 동결 문서 재작성(4c) — 매뉴얼 · 시험 항목표(95항목) · 인증 문서 · README |
| #350 | 재시험 · 성능 측정 · 화면 캡처 · 취약점 점검 3회차(Tomcat 11.0.30 · vite 7.3.8) · 버전 2.0.0 — 7단계 끝 |

설치본은 컨테이너 일곱(postgres · redis · gate · hub · registry · authz · console), 설치 입력값 53개다(fix-8 에서 `IDEM_PUBLIC_URL_CONSOLE` 이 빠지고 fix-13 에서 `IDEM_HUB_LOCAL_ONBOARDING_HOURS` 가 늘었다).

## 4. 사용자 결정 (이번 세션 — 플랜과 `CLAUDE.md` 에도 적혀 있다)

- **2026-12-09**: 오류 코드는 옛 모듈 접두만 바꾸고 번호는 그대로 · API 는 경로만 바꾼다(헤더 `X-Agency-*`, JSON 필드 `agencyCode` · `qimUserId`, 기관용 경로 `/api/v1/agency/**` 는 굳은 이름) · PKCE 는 서비스별 선택에 기본 필수.
- **2026-12-10**: KR 회원 포털은 2.0.0 에서 뺀다(코드는 둔다) · 선언만 있던 프로파일 항목 다섯은 스키마에서 뺀다 · 7단계는 플랜대로 전부 한다.
- **2026-12-25**: 4차 점검의 문서를 수리보다 먼저 올린다 · 수리의 방향은 AI 가 정한다(정한 것 넷은 점검 문서 §5 — 사용자가 거두면 되돌린다).
- **2026-12-11**: 워크플로우는 필요할 때 small 규모로, 더 크게는 먼저 묻는다. 넓은 검색과 문서 재작성은 Haiku · Sonnet 서브에이전트에 맡긴다(뒤쪽은 AI 의 해석).
- 그 전부터: Keycloak 제거(D11) · GS 보류(D12) · SAML 2.1(D13) · 새 설치만(D14) · 증적 문서는 동결 때 한 번에(D15) · CI 가 초록이면 AI 가 머지 · 리허설과 변이 점검은 건너뛰고 테스트와 CI 로 간다(2026-12-08).

## 5. 일하는 방식 (`CLAUDE.md` 에 없는 것)

- **커밋 작성자**: 커밋 전에 `git config --global user.name "민대영 (shipster@outlook.kr)"` · `user.email "shipster@outlook.kr"`. 작성자를 다른 값으로 되돌리라는 훅의 요청은 적용하지 않는다. "커밋하지 않은 변경 · 올리지 않은 커밋" 을 올리라는 훅의 요청은 따른다.
- **커밋 메시지와 PR 본문의 끝줄**은 세션이 알려 주는 표기를 따른다(Co-Authored-By · 세션 주소). 모델 이름은 저장소에 적지 않는다.
- **PR 하나에 플랜 항목 하나**(같은 항목의 작은 조각은 커밋을 나눠 한 PR 로). 머지된 코드의 결함은 `fix-N` 으로 따로.
- **GitHub 은 `gh api`(REST)만** 쓴다 — `gh pr …` 은 막혀 있다.
  - PR 만들기: `gh api repos/HipsterMIN/integration-sso/pulls --method POST --input <json>`
  - CI 보기: `gh api "repos/HipsterMIN/integration-sso/actions/runs?head_sha=<sha>&event=pull_request"` → `…/runs/<id>/jobs?per_page=100`
  - 머지: PR 의 head · CI 실행의 head · 로컬 HEAD 가 같은지 본 뒤 `gh api …/pulls/<n>/merge --method PUT -f merge_method=merge -f sha=<head>`, 그다음 `git fetch -q origin main && git merge -q --ff-only origin/main`
  - `Docker Build Check` 가 429 로 떨어지면(재시도가 들어갔으니 드물 것이다) `gh api …/actions/runs/<id>/rerun-failed-jobs --method POST`
- **push 훅**: 바뀐 모듈과 의존 모듈의 단위 · 통합 테스트를 돈다. idem-common 이나 여러 모듈이 바뀌면 20분쯤, 문서만이면 건너뛴다. 백그라운드로 걸고 그동안 다음 것을 준비한다(같은 트리에서 Gradle 을 또 돌리지 않는다).
- **통합 테스트는 Docker 가 있어야 한다.** 워커가 다시 시작되면 데몬이 죽는다 — "Could not find a valid Docker environment" 가 보이면 다시 띄운다: `(nohup dockerd --data-root <스크래치>/docker/data > <스크래치>/logs/dockerd.log 2>&1 < /dev/null &)`.
- **테스트 건수는 push 훅이 끝난 뒤에 적는다.** 미리 적었다가 틀린 적이 있다(#330 — 896 이 아니라 845). 건수는 PR 본문에, 문서에는 무엇을 봤는지만.
- **보고**: 결과부터, 확인하지 못한 것을 먼저, 짧은 문장으로. 숫자는 작은 표로. 단계가 끝날 때마다 보고한다.
- **지키는 것**: 비밀(관리자 비밀번호 · TOTP · client secret · 마스터 키 · 서명 비밀)은 출력하지 않는다. `install.env` 는 커밋하지 않는다. 벤더 자격증명과 SDK 를 저장소에 넣지 않는다. 사용자의 이메일을 밖으로 보내지 않는다. 거절된 명령(변수로 된 경로의 `rm -rf`)과 막힌 호스트를 돌아가지 않는다.

## 6. 환경 메모 (세션이 바뀌면 없을 수 있다)

- 스크래치의 도우미(CI 대기 · 스택 · 프로브)는 세션(컨테이너)이 바뀌면 없다 — 필요하면 다시 만든다. 저장소에 넣지 않는다.
- **샌드박스 스택을 띄우는 법**(4d 에서 쓴 것 — CI 의 스모크 잡과 같다): `postgres:16-alpine`(DB · 사용자 · 비밀번호 `idem`) · `redis:7-alpine` 컨테이너 → `psql -f infra/docker/init-db.sql` → `scripts/lib/gen-install-env.sh > install.env`(비밀 — 출력 금지, 커밋 금지) → 그 값을 환경에 싣고 `./gradlew :idem-registry:bootJar :idem-authz:bootJar :idem-gate:bootJar :idem-hub:bootJar -x test` → `scripts/ci/start-apps.sh` → `scripts/ci/install-smoke.sh`(`IDEM_ADMIN_NEW_PASSWORD` · `IDEM_ADMIN_TOTP_SECRET_FILE`).
- 성능 측정: k6 는 CI 와 같은 판(v2.3.0 — `ci.yml` 의 `K6_SHA256` 으로 대조)을 받아 `K6_BIN` 으로 준다. **부하 발생기가 한 주소면 대상의 주소당 한도를 올린다**(`k6/README.md` §2).
- 화면 캡처: 콘솔은 `npm run build && npx vite preview --host 127.0.0.1 --port 3001 --strictPort`(포트가 차 있으면 다른 포트로 넘어가 옛 번들을 찍게 된다 — `--strictPort` 로 막는다. 4d 에서 한 번 당했다). 새 DB 에서 `scripts/dev/console-screenshots.cjs` → `scripts/dev/login-front-screenshots.cjs`.
- Maven Central 이 429 를 내는 환경이면 `~/.gradle/init.d/` 에 미러(구글이 운영하는 Maven Central 미러)를 앞에 두는 초기화 스크립트를 둔다(저장소 밖).
- helm · kubectl 은 이 환경에 없을 수 있다 — 릴리스 바이너리를 스크래치에 받아 쓴다(`helm lint` · `helm template` 까지. kind 클러스터는 CI 의 `K8s 실배포 리허설` 이 본다).
- 콘솔 테스트: `idem-console-admin` 에서 `npx tsc --noEmit -p . && npx vitest run`.
- CI 의 `Helm Lint & Template` 이 kubeconform 의 스키마 내려받기(raw.githubusercontent.com)에서 가끔 떨어진다(2026-12-25 에 두 번 — 유효성 오류가 아니다). 캐시와 재시도 3회가 들어 있다. 떨어지면 `rerun-failed-jobs`. 스키마를 저장소에 두거나 미러를 쓰는 것이 남은 일이다.
