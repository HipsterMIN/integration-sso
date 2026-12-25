# todo.md — 세션 인계 메모 (2026-12-11)

> 긴 세션을 비우기 전에 적었다. **새 세션은 `CLAUDE.md` 다음에 이 파일을 읽고 §2 부터 이어 간다.**
> 여기 적힌 것은 그때의 상태다 — 시작할 때 `git status -sb` · `git log --oneline -5` · 열린 PR 로 다시 확인한다.
> 순서와 근거는 `docs/post-1.0-plan.md` §0.2 · §6(분할표) · §9(진행 기록)가 정본이다. 이 파일은 2.0 동결(`v2.0.0`) 뒤에 지운다.

## 0. 지금 (2026-12-25 — 4b 의 점검 문서를 올렸고 수리를 한다)

- **할 일 1 은 끝났다**: #337 머지(main `cce3b74`). PR 실행 48682895919 · main 실행 48685647023 모두 초록.
- **할 일 2(PR-2.0-4b)**: 점검은 끝났다 — **`docs/analysis/adversarial-review-2.0.md`**(HIGH 4 · MED 14 · LOW 30 안팎). 남은 것은 수리다: **fix-8 ~ fix-16**(그 문서의 §5 — 위험 순). 끝난 수리는 플랜 §6 의 분할표와 §9 에 적는다. **끝난 것**: #338(점검 문서, main `58a9ba9`) · fix-8(hub 로그인 프런트 — H1 · H2 · M6, #339) · fix-9(gate 발급 엔진 — H3 · M1 · M2) · fix-10(SCIM 자격증명 참조 — H4) · fix-11(Back-Channel 송신 — M3 · M4) · fix-12(내부 서명 v2 — M5. `InternalSignature` · `InternalSignatureFilter` 는 idem-common 에 있다) · fix-13(이용자 계정 — M10 · M11 · M12. V39 · 새 입력값 `IDEM_HUB_LOCAL_ONBOARDING_HOURS`) · fix-14(세션 — M7 · M8. `policy.session` 은 그 서비스의 판정에만 쓴다). fix-15(설치본 — M13 · M14. Helm 의 Ingress 는 host 마다 하나 · 공개 경로만, compose 의 Redis 는 `noeviction`, 리허설은 호스트 포트가 막혀 있으면 빈 포트로). fix-16(브로커에서 돌아오는 길 — M9 · 부르는 곳 없는 엔드포인트 넷 제거). **4차 점검의 수리는 끝났다(fix-8 ~ fix-16, #339 ~ #347).** fix-17(동결 문서를 제품과 맞춰 보다 나온 수리 — Handoff 의 인증 수준 · 귀환 주소 화이트리스트)을 따로 올렸다. 
- **할 일 3(PR-2.0-4c)도 끝났다**: 매뉴얼 넷 · 제품 설명서 · 시험 항목표(95항목) · 형상 관리 · GS 착수 · 갭 분석 · 성능 보고서 양식 · README · 현황 점검을 2.0 으로 다시 썼다. docs-lint 의 이력 예외에서 매뉴얼 · 인증 문서를 뺐다. **다음**: PR-2.0-4d(재시험 · 동결) — 시험 결과 열 · 성능 측정 1회 · 화면 캡처(`scripts/dev/console-screenshots.cjs` · `login-front-screenshots.cjs`) · 2.0 의 취약점 점검 문서(main 의 CI 가 돈 Trivy · OWASP 결과로) · 버전 2.0.0(21곳). 샌드박스 스택을 다시 띄워야 한다(§6). fix-9 부터는 로컬 커밋을 하나씩 올린다(`git push origin <sha>:shipster`) — 앞 PR 이 머지된 뒤에.
- **사용자 결정(2026-12-25)**: 점검 문서를 수리보다 먼저 올린다 · 수리의 방향은 AI 가 정한다(정한 것 넷은 점검 문서 §5 — 사용자가 거두면 되돌린다).
- 이 저장소는 **공개 저장소**다. 재현 스크립트는 넣지 않았다(점검 문서에는 요청의 꼴만 있다).
- 샌드박스 스택과 스크래치의 도우미는 세션(컨테이너)이 바뀌면 없다. 스택은 `scripts/ci/start-apps.sh` 와 `scripts/ci/install-smoke.sh` 로 다시 띄운다(§6). Gradle 캐시도 비어 있을 수 있다 — 첫 빌드가 오래 걸린다.

## 1. 지금 상태

- **목표**: GS 인증 1등급 → 조달 등록. 지금은 2.0 의 7단계(재시험 · 동결)다. 1~6단계는 끝났다.
- **main**(2026-12-25): `c5036a4`(#348 머지 — 4차 점검의 수리와 fix-17 까지). 메모를 처음 쓸 때는 `f238416`(#336)이었다. main 에 Keycloak 이 없다. 오류 코드 접두는 모듈 이름(`E-HUB` · `E-GATE` · `E-REGISTRY`), 관리 API 의 기관 경로는 `/api/v1/admin/services/**`, PKCE 는 서비스별로 끌 수 있다(기본 필수).
- **작업 브랜치 `shipster`**: **PR #337 = PR-2.0-4a 동결 범위 정리**(커밋 `e10ab5e` — KR 회원 포털을 설치본에서 뺌 · 선언만 있던 프로파일 항목 다섯을 뺌)와 이 메모의 커밋. 이 메모를 쓸 때 #337 은 CI 를 기다리고 있었다. **이 파일이 main 에 있으면 #337 은 머지된 것이다.**
- 열려 있는 #207(2026-06 의 분석 문서)은 이 순서와 무관하다 — 건드리지 않는다.
- **버전 표기는 아직 1.2.0** 이다(21곳). 2.0.0 으로 올리는 것은 4d.

## 2. 할 일 (이 순서로)

- [x] **1. PR-2.0-4a(#337)를 닫는다.** #337 이 열려 있으면 CI 를 보고, 초록이면 머지한다(§5 의 머지 절차). 이미 머지됐으면 main 실행이 초록인지만 본다. 결과는 다음 PR 의 플랜 §9 에 적는다. 이 PR 의 CI 가 Helm 렌더(포털이 어느 렌더에도 없는지)를 처음 본다 — 이 환경에는 helm 이 없었다.
- [x] **2. PR-2.0-4b — 4차 적대적 점검과 수리.**
  - 대상은 2.0 에서 새로 쓴 코드다. 1.2.0(`ece26c9`) 뒤로 주 코드 366개 파일, +11,400 / −8,475 줄.
    - gate `issuer/` 5,554줄 — authorization 815 · audit 794 · login 791 · logout 736 · hub 567 · key 445 · token 287 · limit 254 · session 146 · client 119
    - hub `oidc/` 1,878줄 · `localaccount/` 1,151줄 · `login/` +629줄 · `credential/` 190줄, idem-common `web/` 251줄
    - 설치본(compose · Helm · `scripts/lib/gen-install-env.sh`)과 콘솔의 이용자 계정 화면
  - 형식은 `docs/analysis/adversarial-review-1.0.md` 를 따른다. 찾은 것은 등급을 매기고 수리 PR(fix-N)로 나눈다.
  - **워크플로우는 small 규모로 쓴다. 더 크게 써야 하면 먼저 사용자에게 묻는다**(사용자가 확인해 준다고 했다). 판정은 주 모델이 한다.
  - 점검에서 같이 볼 것(이번 세션에 눈에 띈 것):
    - hub 의 `NonOidcBrokerController`(218행 근처)와 Any-ID 플러그인 `AnyIdController`(155 · 290행 근처)는 돌아갈 주소가 없으면 `/conversion/complete` 로 보낸다. 포털의 경로다 — 포털이 없는 2.0.0 설치에서는 없는 곳이다.
    - SP 수신 API `/api/v1/sp/**`(`QimSpReceiverController`)는 저장소에 부르는 곳도, 경로를 부르는 테스트도 없다.
    - PKCE 를 끈 서비스의 경로(`requirePkce=false`) — 낮추는 길이 정말 없는가.
- [x] **3. PR-2.0-4c — 동결 문서 재작성**(D15 로 미뤄 둔 것). 문서 재작성은 Sonnet 서브에이전트에 맡기고 주 모델이 검토한다.
  - `docs/manuals/`: `test-items.md`(76행 — Keycloak 경로 15행은 다시 쓴다) · `user-manual.md` · `administrator-manual.md` · `installation-manual.md` · `product-spec.md` · `performance-report.md` · `images/`(캡처 — `scripts/dev/console-screenshots.cjs` · `login-front-screenshots.cjs`)
  - `docs/certification/`: `configuration-management.md` · `vulnerability-review-*.md` · `gs-kickoff.md`
  - 고칠 것: Keycloak 서술 전부, 옛 오류 코드 접두(`E-IDO` · `E-QS` · `E-IM` — 번호는 그대로), 옛 경로(`/api/v1/admin/agencies`), KR 회원 포털과 `--profile kr`, 뺀 프로파일 항목(`protocol.security` · `ui`), 새 기능(자체 발급 엔진 · 이용자용 아이디/비밀번호 · 단일 로그아웃 · PKCE 선택).
  - 끝나면 `scripts/ci/docs-lint.py` 의 `E_HISTORY_OK` 에서 `docs/manuals/` · `docs/certification/` 을 뺀다(`CHANGELOG.md` 만 남긴다 — 옛 경로의 N 규칙도 같은 값을 쓴다).
  - 함께: `README.md` 의 옛 본문(0.x~1.x 기록 절), `THIRD-PARTY-NOTICES.md` 의 KR 포털 항목, `docs/idem-sdk-java-usage-guide.md` · `docs/sso-agency-integration-guide.md` 머리말의 "에이전트 이름은 2.0 에서 바꾼다"(에이전트는 분리된 저장소의 몫이다 — 문구를 바로잡는다), `docs/status-report.md` 의 표(2026-12-08 기준 — 덧붙임만 달아 왔다).
- [ ] **4. PR-2.0-4d — 재시험 · 동결.**
  - 시험 항목표 전 항목 재실행과 기록. 자동 항목은 CI 와 push 훅이 돈다. 수동 항목은 사용자 환경이 필요할 수 있다.
  - 성능 측정 1회(`scripts/perf/run-k6.sh` · `summarize-k6.py`) → `performance-report.md`. 샌드박스 스택을 다시 띄워야 한다(§6).
  - 버전 2.0.0: 21곳(docs-lint 의 V 규칙이 센다) · `CHANGELOG.md` 의 `[2.0.0]`(지금의 `[Unreleased]` 항목을 묶는다) · `CLAUDE.md` 의 "현재 버전".
- [ ] **5. 사용자의 몫 — 보고할 때 다시 알린다.**
  - 태그 `v1.2.0`(`git tag -a v1.2.0 ece26c9 -m "Idem 1.2.0" && git push origin v1.2.0`)과 동결 뒤의 `v2.0.0`. 세션에서는 태그를 push 할 수 없다.
  - 공식 OpenID 적합성 시험 — 공개 주소의 OP 나 suite 이미지(`registry.gitlab.com`)가 있어야 한다. 이 환경에서는 막혀 있다. PKCE 를 끈 서비스로 돌린다.
  - Any-ID 의 끝-끝 로그인 — 벤더 SDK 가 있어야 한다.
- [ ] **6. 아직 답을 받지 않은 것**(`docs/status-report.md` §5 — 막고 있는 것은 없다).
  - Kafka 모드(5번): 2.0 에서 검증하지 않았다. 현황 보고의 권고는 "2.0 에서 뺀다" 다. 답이 없으면 동결 문서에 "지원 범위 밖(검증하지 않음)" 으로 적는다.
  - 발급 엔진의 기본값 넷(7번)과 총괄이 전한 세 가지(9번 — 정리 스크립트 · TSM 인수인계 자료 · gitleaks 와 보안 컴플라이언스).
- [ ] **7. 그 뒤**: GS 신청(보류 중 — D12), SAML 은 2.1, 회원 셀프서비스(가입 · 찾기 · 비밀번호 재설정 · 정보 수정 · 탈퇴)는 2.1 이후 — 중기부 통합회원을 다시 본다면 가장 큰 빈자리다.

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

설치본은 컨테이너 일곱(postgres · redis · gate · hub · registry · authz · console), 설치 입력값 53개다(fix-8 에서 `IDEM_PUBLIC_URL_CONSOLE` 이 빠지고 fix-13 에서 `IDEM_HUB_LOCAL_ONBOARDING_HOURS` 가 늘었다).

## 4. 사용자 결정 (이번 세션 — 플랜과 `CLAUDE.md` 에도 적혀 있다)

- **2026-12-09**: 오류 코드는 옛 모듈 접두만 바꾸고 번호는 그대로 · API 는 경로만 바꾼다(헤더 `X-Agency-*`, JSON 필드 `agencyCode` · `qimUserId`, 기관용 경로 `/api/v1/agency/**` 는 굳은 이름) · PKCE 는 서비스별 선택에 기본 필수.
- **2026-12-10**: KR 회원 포털은 2.0.0 에서 뺀다(코드는 둔다) · 선언만 있던 프로파일 항목 다섯은 스키마에서 뺀다 · 7단계는 플랜대로 전부 한다.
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

- 스크래치 폴더에 도우미가 있었다: `bin/wait-ci.py <sha> pull_request|push`(CI 가 끝나기를 기다린다) · `bin/test-summary.py <모듈>`(`test-results/test` 줄이 단위 건수다) · `boot4/gr.sh <로그> <gradle 인자>`(429 면 다시 시도) · `bin/bump-120.py`(버전 21곳 — 2.0.0 올릴 때 참고). 없으면 다시 만든다.
- **샌드박스 실제 스택은 죽어 있다**(PostgreSQL · Redis · 앱 넷). 성능 측정(4d) 때 다시 띄운다 — 스크래치의 `53/fresh.sh`(Keycloak 없는 새 설치) · `57/restart.sh` · `47/smoke.sh` · `stack/install.env`(비밀 — 출력 금지)가 남아 있으면 그것을 쓰고, 없으면 `scripts/ci/start-apps.sh` 와 `scripts/ci/install-smoke.sh` 를 본다.
- 작업 폴더 `wt-*`(스크래치의 git worktree)는 지난 PR 들의 것이다. 다 머지됐다 — 새 작업에 쓰지 않는다.
- helm 은 이 환경에 없다(CI 의 `Helm Lint & Template` 이 본다). `docker compose config` 는 된다.
- 콘솔 테스트: `idem-console-admin` 에서 `npx tsc --noEmit -p . && npx vitest run`.
