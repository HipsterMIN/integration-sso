# Idem 형상·결함 관리 (GS 제출용, 2.0 동결 문서)

> 2.0 동결 문서(PR-2.0-4c, 2026-12-25 다시 씀). 시험 결과 · 측정값 · 결함 밀도는 PR-2.0-4d(2026-12-25)에서 채웠다.
> 대상: 시험원·QA. GS 인증이 묻는 "형상 관리와 결함 관리를 어떻게 하는가"를 저장소의 실제 운용으로 답한다. 빌드 버전은 `2.0.0` 이다(PR-2.0-4d 에서 올렸다). 태그 `v2.0.0` 은 아직 없다 — 사용자가 이 PR 의 머지 뒤에 만든다. 일정·제출물 상태는 `gs-kickoff.md`.

## 1. 형상 식별

| 항목 | 값 |
|---|---|
| 저장소 | GitHub `HipsterMIN/integration-sso` (단일 모노레포 — hub·gate·registry·authz·relay·SDK·관리 콘솔·에디션·설치본·문서) |
| 기본 브랜치 | `main` — 릴리스 가능한 상태만 들어간다 |
| 개발 브랜치 | `shipster` — 모든 변경은 여기서 PR(`shipster → main`) |
| 패치 브랜치 | 1.0.x 패치용으로 `release/1.0` 을 두었다(1.0 동결 때). 원격에 있다(2026-12-25 `git ls-remote` 로 확인). 2.0 의 패치 브랜치는 동결 뒤에 정한다 |
| 버전 | 루트 `build.gradle.kts` `version` 이 단일 출처(지금 2.0.0) — Helm `Chart.yaml`(version·appVersion), 콘솔 `package.json`, SDK, 웹훅 `platformVersion` 기본값, 매뉴얼 문구가 같은 값을 따른다. `docs-lint` 의 V 규칙이 어긋남을 막는다. 2.0.0 으로는 버전 커밋(PR-2.0-4d)에서 한꺼번에 올렸다 |
| 태그 | `vX.Y.Z` 를 **머지 커밋**에 단다 — 태그는 사용자가 만든다. 설치본 이미지 태그 `idem-<앱>:<X.Y.Z>-<에디션>`(hub·registry), 오프라인 번들 이름 `idem-<X.Y.Z>-<에디션>` |
| 변경 이력 | `CHANGELOG.md`(제품, Keep a Changelog) + `idem-sdk-java/CHANGELOG.md`(SDK). 2.0 의 변경은 `## [2.0.0]` 절에 PR 단위로 쌓았다 |
| 설계 결정 | `wiki/adr/` (ADR-016 = Keycloak 을 빼고 gate 가 발급 엔진이 된다), 발급 엔진 설계 `docs/oidc-issuer-design.md`, 진행 기록 `docs/post-1.0-plan.md` §9 |

### 구성 요소 (2.0, main)

| 구분 | 목록 | 근거 |
|---|---|---|
| Gradle 모듈(14) | `idem-common` · `idem-hub` · `idem-gate` · `idem-registry` · `idem-authz` · `idem-relay` · `idem-tenant-sample` · `idem-sdk-java` · 플러그인 3(`idem-plugin-mock-auth` · `-nice-oacx` · `-anyid`) · KR 에디션 3(`idem-kr-hub` · `idem-kr-registry` · `idem-kr-portal`) | `settings.gradle.kts` |
| Gradle 밖 | 관리 콘솔 `idem-console-admin/`(npm · Vite) | |
| 설치본(compose) 서비스 | postgres · redis · `idem-gate` · `idem-hub` · `idem-registry` · `idem-authz` · `idem-console-admin`, 선택 `ai` 프로파일의 `idem-ai`(ollama) | `infra/docker/compose.install.yml` |
| 앱 이미지(CI 가 만드는 것) | hub(core·kr) · registry(core·kr) · gate · authz · relay · tenant-sample · console-admin = 9 | `ci.yml` `docker-build` 매트릭스 |
| 설치본에 없는 것 | **Keycloak(컨테이너 · realm · `KC_*` 입력값)** — 2.0 에서 걷어냈다(`docs-lint` K 규칙이 돌아오는 것을 막는다). **KR 회원 포털** — 코드(`editions/idem-kr-portal`)와 CI 의 타입 검사 · 빌드(`Frontend Build (KR portal)`)는 남기고 설치본(compose · Helm) · 이미지 · 지원 범위에서 뺐다(PR-2.0-4a) | `CHANGELOG.md` 2.0 · PR-2.0-4a |
| 설치 경로 | compose 단일 설치본, Helm 차트 `infra/helm/idem`(같은 입력값 계약 — `docs/install-inputs.md`), 오프라인 번들(`scripts/release/make-offline-bundle.sh`). 에디션은 `IDEM_EDITION` / `global.edition` = core 또는 kr | |
| 설치 지원 범위 | **새 설치만.** 1.x 에서 올리는 길(업그레이드 · 이관 · 구 이름 호환)을 만들지 않는다 | `docs/post-1.0-plan.md` §0.2 |

### 1.1 릴리스 목록

> **태그**: `v1.0.0` ~ `v1.1.7` 은 원격에 있다(사용자가 만들었다 — 대조 표 `../post-1.0-plan.md` §0.1). `v1.2.0` 은 CHANGELOG 의 `[1.2.0]` 절과 버전 커밋(`ece26c9`)이 있고, 태그는 원격에 아직 없다(2026-12-25 확인 — §4). **2.0.0 은 빌드 버전이 2.0.0 이지만 태그 `v2.0.0` 은 아직 없다** — 버전 커밋은 PR-2.0-4d, 태그는 사용자.

| 버전 | 태그 | 날짜 | 내용 | PR |
|---|---|---|---|---|
| 1.0.0 | `v1.0.0` | 2026-09-26 | 1.0 동결 — 제품 CHANGELOG·매뉴얼 4종·GS 착수 문서 | #240(S9 PR-4), #241·#242 |
| 1.0.1 | (태그 없음 — 사용자 결정, 플랜 §1 #8) | 2026-09-26 | 3차 적대적 점검(HIGH 10·MED 17·LOW 20) 후속 — 보안 PR-A, 설치본 PR-B, 기능·문서 PR-C | #243~#246 |
| 1.1.0 | `v1.1.0` | 2026-10-08 | 1.1 기능 공백 해소 8건(PR-1~PR-9) + 버전 커밋 | #251~#260 |
| 1.1.1 | `v1.1.1` | 2026-10-09 | G1 시험 준비 — 오프라인 설치본·백업/복구, 웹훅 서명 비밀 API·네 앱 지표, 콘솔 보완 3건 + 버전 커밋 | #261~#264 |
| 1.1.2 | `v1.1.2` | 2026-10-10 | 보안·결함 패치 — 의존성·이미지 취약점 점검 1회차 조치(Spring Boot 3.5.16 등), 동의 화면 CSP·변경 사유 헤더 결함, docs-lint. DB·설정·API 변경 없음 | #266~#270 |
| 1.1.3 | `v1.1.3` | 2026-10-15 | 보안·결함 패치 — 성능 측정이 드러낸 감사 유실 결함 2건(`handoff_audit.auth_result_id` V32, `X-Correlation-Id` 규격 `TraceparentFilter`), 성능 측정 자산·보고서, Spring Boot 4 이행 평가·서드파티 이미지 Trivy. DB 변경 V32(열 넓힘), 설정·API 변경 없음 | #271~#273 |
| 1.1.4 | `v1.1.4` | 2026-10-16 | 결함 패치 — Keycloak 26 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건(hub 캐시 SpEL·완료 콜백 화이트리스트, gate 주체 키·jsonb 바인딩·`idp_provider` V6; 1.0.0 부터 한 번도 끝까지 간 적 없던 경로) + Keycloak 26 올림 영향 평가. DB 변경 gate V6(행 3건), 설정·API 변경 없음 | #274~#275 |
| 1.1.5 | `v1.1.5` | 2026-10-17 | 결함 패치(LOW) + 시험 자동화 — 매핑 없는 브로커 이름에 `kc_idp_hint` 를 붙이지 않음(Keycloak 26 WARN 노이즈, G2-12), 시험 항목표 수동 항목 7건을 UT·IT·CI 리허설로(A-2·G-2·B-8·A-5·C-7·E-6·G-5, G2-13~G2-17)·D-8 SLO 프로브; 설정·API·DB 변경 없음 | #276~#282 |
| 1.1.6 | `v1.1.6` | 2026-10-21 | 보안 패치(이미지 OS 층) — 1.1.5 머지 뒤 Trivy 가 보인 alpine libexpat CVE-2026-77214(앱 이미지 8종)·libx11 CVE-2026-88806(KR 포털)을 앱 이미지 6종 런타임 단계 `apk upgrade` 와 CI 빌드 `no-cache-filters` 로(G2-19). 제품 코드·설정·API·DB 변경 없음 — 네 앱·콘솔·SDK 코드는 1.1.5 와 같다 | #283~#284 |
| 1.1.7 | `v1.1.7` | 2026-10-27 | 보안 패치(프런트엔드) + CI 정의 — 취약점 점검 2회차(G2-22)의 관리 콘솔 `vite` 7.3.7(lockfile)·KR 포털 `dompurify` 3.4.17·`js-cookie` 3.0.7·KR 포털 빌더 Node 20(지원 종료) → 22, CI 액션 Node 24 세대·`trivy-action` v0.36.0 고정(G2-23). 제품 코드·설정·API·DB 변경 없음 — 네 앱·SDK 코드는 1.1.6 과 같고 콘솔·KR 포털 이미지의 정적 번들만 바뀐다 | #285~#288 |
| 1.2.0 | `v1.2.0` | 2026-12-05 | **Keycloak 을 쓰는 마지막 판(체크포인트)** — Keycloak 24.0 → 26.8.2(설치본의 Keycloak 환경변수 계약 변경 · 26.8.2 관리 API 강화 대응 · 이미지 태그 패치 고정), 설치 realm 정리(비밀번호가 공개된 기본 계정 제거), `snappy-java` 1.1.10.12, 보수 창 · 컨테이너 리허설 기록. Idem 의 API · DB 스키마 변경 없음 | #292~#296, #298 |
| 2.0.0 | (태그는 사용자 — 아직 없다) | 2026-12-25(버전 커밋 = PR-2.0-4d) | Keycloak 제거 — gate 가 표준 OIDC 발급 엔진, 이용자용 아이디 · 비밀번호(`LOCAL_PASSWORD`), Spring Boot 4.2 · Jackson 3, 오류 코드 접두 · 관리 API 경로 개명, 호환 계층 제거, 4차 적대적 점검과 수리. **새 설치만 지원.** 변경 전체는 `CHANGELOG.md` `[2.0.0]` | #297 ~ #349 + PR-2.0-4d(§1.2) |

### 1.2 PR 목록 (1.0 동결 이후)

표의 번호 · 날짜는 `git log --merges --first-parent` 의 병합 커밋이고, 각 PR 이 무엇인지는 `CHANGELOG.md` 의 항목 제목과 `docs/post-1.0-plan.md` §9(진행 기록)에서 맞췄다. 2.0 구간(#297~)은 병합 커밋의 제목이 `Merge pull request #N` 뿐이어서 §9 의 기록과 PR 가지의 마지막 커밋 제목을 대조했다.

**2.0 (#297 ~)** — 최신부터. 맨 위가 동결 PR(#350, main `cc49f19`)이다.

| PR | 병합일 | 제목(요지) | 분류 |
|---|---|---|---|
| #350 | 2026-12-25 | PR-2.0-4d: 재시험 · 동결 — 버전 2.0.0, Tomcat 11.0.30 · 관리 콘솔 `vite` 7.3.8, 화면 캡처 · 성능 측정 · 취약점 점검 3회차, 시험 항목표 실행 결과 | 릴리스 |
| #349 | 2026-12-25 | PR-2.0-4c: 동결 문서 재작성(매뉴얼 · 인증 문서 · README · 현황 점검) | 문서 |
| #348 | 2026-12-25 | PR-2.0-fix-17: 동결 문서를 제품과 맞춰 보다 나온 수리 — Handoff 진입이 서비스의 최소 인증 수준을 청한다 · 귀환 주소 화이트리스트(설정 값 · 경계) | 결함 |
| #347 | 2026-12-25 | PR-2.0-fix-16: 브로커에서 돌아오는 길 · 부르는 곳이 없는 API(엔드포인트 넷)를 지운다 | 결함·정리 |
| #346 | 2026-12-25 | PR-2.0-fix-15: 설치본 — Helm Ingress 는 host 마다 하나 · 공개 경로만, 예시 환경 파일, compose Redis `noeviction`, 요청 주소 | 결함(설치) |
| #345 | 2026-12-25 | PR-2.0-fix-14: 세션 — 서비스의 한도는 그 서비스의 판정에만 · 끝난 세션은 되살아나지 않는다 | 결함 |
| #344 | 2026-12-25 | PR-2.0-fix-13: 이용자 계정 — 세워 둔 로그인(`credential_version`, V39) · 해시의 상한 · 2단계 등록의 기간(`mfa_enroll_until`) | 결함(보안) |
| #343 | 2026-12-25 | PR-2.0-fix-12: 내부 서명 v2 — 서명이 요청(보낸 쪽·받는 쪽·메서드·경로·본문)을 묶는다, 1회용 값 · 스모크의 내부 경로 401 | 결함(보안) |
| #342 | 2026-12-25 | PR-2.0-fix-11: Back-Channel Logout 송신 — 주소 검사(IPv4 를 품은 IPv6) · 멎지 않는 송신 | 결함(보안) |
| #341 | 2026-12-25 | PR-2.0-fix-10: SCIM 의 자격증명 참조는 그 서비스의 토큰만 가리킨다 | 결함(보안) |
| #340 | 2026-12-25 | PR-2.0-fix-9: 발급 엔진 — 인가 요청의 크기 · 요청 한도 밖의 경로 · 감사 상한 | 결함(보안) |
| #339 | 2026-12-25 | PR-2.0-fix-8: 로그인 프런트 — 프록시 뒤의 form 제출 · 로그인 CSRF · 동의로 재인증 건너뛰기 | 결함(보안) |
| #338 | 2026-12-25 | PR-2.0-4b: 4차 적대적 점검 문서(`docs/analysis/adversarial-review-2.0.md`) — HIGH 4 · MED 14 · LOW 30 안팎 | 점검 |
| #337 | 2026-12-11 | PR-2.0-4a: 동결 범위 정리 — KR 회원 포털을 설치본 · 지원 범위에서 뺀다, 선언만 있던 프로파일 항목(`protocol.security` · `ui`) 제거 | 범위 |
| #336 | 2026-12-10 | PR-2.0-fix-7: 이미지 빌드의 Gradle 호출이 저장소의 일시 오류(429 등)에 다시 시도한다 | CI |
| #335 | 2026-12-10 | PR-2.0-2j: PKCE 를 서비스별로 끌 수 있다(기본은 필수) | 기능 |
| #334 | 2026-12-10 | PR-2.0-3b · 3c: 오류 코드의 접두를 모듈 이름으로(`E-HUB-…` 등), 관리 API 의 기관 경로를 `/api/v1/admin/services/**` 로, SP 수신 API 이동 | 개명 |
| #333 | 2026-12-10 | PR-2.0-3a: 1.0 개명의 호환 계층과 Keycloak 의 남은 것을 지운다 | 정리 |
| #332 | 2026-12-10 | PR-2.0-2i: OpenID 적합성 대조 프로브(`scripts/dev/oidc-conformance-probe.py`) + 토큰 엔드포인트 401 의 `WWW-Authenticate` | 시험·결함 |
| #331 | 2026-12-10 | PR-2.0-2h-3: Keycloak 제거 ③ — 설치본 · 스크립트 · CI · 문서에서 걷어낸다(docs-lint K 규칙) | 정리 |
| #330 | 2026-12-10 | PR-2.0-2h-2: Keycloak 제거 ② — 중계 로그인과 Keycloak 세션 | 정리 |
| #329 | 2026-12-10 | PR-2.0-2h-1: Keycloak 제거 ① — 표준 OIDC 의 Keycloak 길 | 정리 |
| #328 | 2026-12-09 | PR-2.0-fix-6: fix-5 가 잘못 가른 입력값 하나(브로커 제공자 목록) 수리 | 결함(설치) |
| #327 | 2026-12-09 | PR-2.0-2g-2: k6 · 단일 로그아웃 프로브 · 기관 샘플 RP 를 새 issuer 로 | 시험 도구 |
| #326 | 2026-12-09 | PR-2.0-fix-5: compose 설치본이 선택 입력값을 컨테이너에 넘기지 않던 것 + docs-lint I 규칙 | 결함(설치) |
| #325 | 2026-12-09 | PR-2.0-2g-1: 설치본(compose · Helm)에서 발급 엔진과 아이디 · 비밀번호 로그인을 켠다 | 설치 |
| #324 | 2026-12-09 | PR-2.0-2f-3: 관리 콘솔의 이용자 계정 화면 | 기능 |
| #323 | 2026-12-09 | PR-2.0-2f-2: 인증 수단 `LOCAL_PASSWORD` 와 로그인 화면 | 기능 |
| #322 | 2026-12-09 | PR-2.0-2f-1: 이용자 계정 — 공통부 추출 · 계정 저장소 · 관리 API | 기능 |
| #321 | 2026-12-09 | PR-2.0-2e-4b: 요청 한도와 요청 주소(`X-Forwarded-For` 처리, `IDEM_TRUSTED_PROXIES`) | 기능·보안 |
| #320 | 2026-12-08 | 중간 점검 문서(`docs/status-report.md`) · 문서 색인 | 문서 |
| #319 | 2026-12-08 | PR-2.0-fix-4: 밖에서 온 글의 제어 문자 · 정리 묶음의 상한 | 결함 |
| #318 | 2026-12-08 | PR-2.0-2e-4a: gate 의 사건(토큰 발급 · client 인증 실패 등)을 hub 의 감사로 | 기능 |
| #317 | 2026-12-06 | PR-2.0-fix-3: hub webhook — 본문에 한글이 있으면 요청이 나가지 못하던 것 | 결함 |
| #316 | 2026-12-06 | PR-2.0-fix-2: 주소 검증 조이기 — 와일드카드 콜백의 스킴 · 경로의 점 구간 · 등록하는 주소의 형식 | 결함(보안) |
| #315 | 2026-12-06 | PR-2.0-fix-1: hub 가 주소를 조립하는 세 곳의 결함 | 결함 |
| #314 | 2026-12-06 | PR-2.0-2e-3: RP 가 시작하는 로그아웃 | 기능 |
| #313 | 2026-12-06 | PR-2.0-2e-2: 세션이 끝나면 RP 에 알린다 — Back-Channel Logout 송신 | 기능 |
| #312 | 2026-12-06 | PR-2.0-2e-1: 세션이 끝나면 gate 가 그 세션의 토큰을 끊는다 · 물러난 refresh 토큰의 재사용 탐지 | 기능 |
| #311 | 2026-12-06 | PR-2.0-2d-3: gate 와 hub 를 잇는다 — 실제 hub 호출 · 로그인 왕복의 Redis 저장소 · 실제 스택에서 끝-끝 | 기능 |
| #310 | 2026-12-06 | PR-2.0-2d-2: 표준 OIDC 로그인의 hub 쪽 — 로그인 요청과 결과 API · 로그인 프런트의 OIDC 갈래 | 기능 |
| #309 | 2026-12-06 | PR-2.0-2d-1: 표준 OIDC client 의 hub 쪽 — client API · secret 은 해시로 | 기능 |
| #308 | 2026-12-06 | PR-2.0-2c-4: 발급 체인 — 인가 · 토큰 · JWKS · Discovery · userinfo · introspect · revoke | 기능 |
| #307 | 2026-12-05 | PR-2.0-2c-3: 발급 엔진의 인가 상태 저장소 — PostgreSQL, 토큰은 해시만 | 기능 |
| #306 | 2026-12-05 | PR-2.0-2c-2: 발급 엔진의 서명 키 — KMS 로 봉인한 키 레지스트리 · 회전 · JWT 인코더 | 기능 |
| #305 | 2026-12-05 | PR-2.0-2c-1: KMS 클라이언트를 idem-common 으로 | 리팩터링 |
| #304 | 2026-12-05 | PR-2.0-2b: 발급 엔진의 기반 — gate 의 무인증 경로 제거 · Spring Security | 기능·보안 |
| #303 | 2026-12-05 | PR-2.0-2a: 자체 발급 엔진 설계(`docs/oidc-issuer-design.md`) | 문서 |
| #302 | 2026-12-05 | PR-2.0-1b-3: Jackson 3 전환(`com.fasterxml.jackson` → `tools.jackson`) | 이행 |
| #301 | 2026-12-05 | PR-2.0-1b-2: 준비 리팩터링 — 매퍼 공장 `JsonMappers` · 트리 읽기 `JsonNodes` | 리팩터링 |
| #300 | 2026-12-05 | PR-2.0-1b-1: 직렬화 계약 골든 테스트 | 테스트 |
| #299 | 2026-12-05 | PR-2.0-1a: Spring Boot 3.5.16 → 4.2.0, Jackson 2 공존 (+ OWASP 단계의 Gradle 힙) | 이행 |
| #298 | 2026-12-05 | 1.2.0 체크포인트 — 버전 1.2.0, CHANGELOG [1.2.0] | 릴리스 |
| #297 | 2026-12-05 | 방향 전환 기록 — Keycloak 은 2.0 에서 뺀다(ADR-016), GS 신청 보류, 플랜 §0.2 | 문서 |

**1.0 ~ 1.2** — 번호 순(최신부터). 분류 열은 당시의 것이다.

| PR | 머지일 | 제목(요지) | 분류 |
|---|---|---|---|
| #296 | 2026-12-05 | 1.2 PR-1.2-3(남은 몫): 보수 창·연동기관 공지 — 설치 매뉴얼 §5 "0. 보수 창 전에"·기관 운영 가이드 §6.2(기관 앱이 겪는 것·공지 예문)·운영 메뉴얼 §2.4, compose 컨테이너 리허설 기록(영향 평가 §10 — 1.1.7 설치 → 업그레이드 3회 → 되돌리기 → 1.2 새 설치), `scripts/dev/broker-login-probe.py` 가 닿지 않는 홉을 실패 판정으로 알리게 | 문서·시험 도구 |
| #295 | 2026-11-14 | 1.2 PR-1.2-3a: 설치 realm 정리 — realm import(compose·Helm)에서 기본 시험 계정 `poc-testuser` 제거(비밀번호가 저장소에 공개돼 있던 기본 계정)·표시 이름 Idem·국제화 ko·자리표시자 카카오 제공자 끔·`sslRequired` external, `scripts/upgrade/keycloak-realm-1.2.sh` ④~⑦(기존 realm 정리), 시험 도구의 임시 사용자(`scripts/dev/kc-test-user.py`), `docs-lint` R 규칙·설치본 스모크 ④ 검사 둘 + hub·gate IT 의 PostgreSQL 15 → 16 | 보안(기본 계정)·설치본·테스트·문서 |
| #294 | 2026-11-13 | 1.2 PR-1.2-3b: `snappy-java` 1.1.10.5 → **1.1.10.12** 덮어쓰기(앱 이미지 8종 HIGH 2건 — CVE-2026-108106·CVE-2026-93451; kafka-clients 전이, 루트 `dependencyManagement`) + 가드 `KafkaCompressionCodecTest`(코덱 5종 왕복·바닥 버전) + push 전 훅이 gate·KR hub `integrationTest` 도 붙이도록 + 로컬 IT 전량 실행 기록(Testcontainers 25 클래스 106건) + 관찰 기록(Keycloak `26.8.2` 태그 digest 변경·IT 의 PostgreSQL 15) | 보안 패치·테스트·문서 |
| #293 | 2026-11-13 | 1.2 PR-1.2-2: **main 수리** — Keycloak 26.8.2 의 관리 API 강화 2건 대응(`kc-admin-api` scope·audience 401, protocol mapper 허용 목록 403: realm export 두 벌·`scripts/upgrade/keycloak-realm-1.2.sh`·hub `KeycloakAdminClient`/gate `KeycloakLogoutService` 의 401 캐시 폐기와 조치 안내) + 이미지 태그 `26.8.2` 패치 고정(`docs-lint` K 규칙) + 설치본 스모크 ④′ + CI `k6 설치` 를 릴리스 tarball(v2.3.0 + sha256)로(`ubuntu-latest` 가 26.04 로 넘어가 apt 키링이 깨짐) + D-19 프로브 `scripts/dev/broker-login-probe.py` + 리허설 기록(새 설치·업그레이드·롤백·D-19 — 영향 평가 §8) + 업그레이드 절차(설치 매뉴얼 §5) + `third-party-scan` 26 첫 결과·main run Trivy 기록(2회차 문서 §8) + 플랜 §5.5 후속 3a·3b·3c | 설치본·코드(hub·gate)·CI·문서 |
| #292 | 2026-11-12 | 1.2 PR-1.2-1: Keycloak 24.0 → 26.8 설치본 계약(compose·개발 compose 2종·CI 스모크·Helm — hostname v2·proxy-headers·부트스트랩 관리자(설치본 키 그대로)·`KC_HTTP_HOST`·프로브 9000), `third-party-scan` 26.8, 문서; D9·D10 결정 기록(실행 계획 §8·플랜 §5.5·GS 착수·2회차 문서 §5); D10 반영 억제 만료 2027-06-30 | 설치본·CI·문서 |
| #291 | 2026-10-29 | G2-27: 태그 현황 정정 — `v1.1.1`~`v1.1.7` 생성 확인(10-28 01:16 UTC, main 머지 커밋 일치), 플랜 §0.1·GS 착수 §2·형상 관리 §1.1 의 "태그 없음" 문구를 해결로 | 문서 |
| #290 | 2026-10-28 | G2-26: 플랜 §0.1 '2026-10-27 현황'(목표·판정, 태그 누락과 생성 명령, 된 것, 임계 경로, Keycloak 26·Spring Boot 4 권고, 결정 대기) + GS 착수 §2·형상 관리 §1.1 태그 현황 주석 | 문서 |
| #289 | 2026-10-27 | G2-25: '1.1.7 후' 기록(main 2eb5586 run 40475341080 — Trivy 이미지 10종 0건·서드파티 3종 동일·Node 20 경고 0건, 점검 문서 §8) + 플랜 1.2 범위 초안(§5.5·§0·§6 — Keycloak 26.8 먼저, Spring Boot 4 는 1.3 또는 2.0) + 실행 계획 §8 결정 항목 D9·D10 | 문서 |
| #288 | 2026-10-27 | 버전 1.1.7 — CHANGELOG [1.1.7](G2-22 프런트엔드 패치·빌더 Node 22 + G2-23 CI 액션)·업그레이드 메모(콘솔·KR 포털 이미지 태그만 — `v1.1.6` 태그의 KR 포털 Dockerfile 은 Node 20 빌더·구 yarn.lock 이라 새 태그가 필요)·시험 항목 재실행 기록(run 40466089318 = 1.1.7 코드 상태, ci.yml 변경으로 전체 CI)·SDK CHANGELOG·GS 착수·플랜 | 릴리스 |
| #287 | 2026-10-27 | G2-23: CI 액션 Node 24 세대 — checkout v7·cache v6·upload v7/download v8·setup-java v6·setup-node v7·build-push v7·buildx v4·login v4·codeql v4·paths-filter v4·setup-helm v5, trivy-action v0.36.0 고정(+스캐너 v0.76.1), build record 아티팩트 끔(ci.yml·cd.yml) | CI |
| #286 | 2026-10-27 | G2-22: 취약점 점검 2회차 — `vulnerability-review-2026-11.md`(Trivy 1.1.6 0건·서드파티 변화·Java 최신판 조사·OWASP 재실행 0건·결정안), 콘솔 vite 7.3.7(lock), KR 포털 dompurify 3.4.17·js-cookie 3.0.7·빌더 Node 22 | 보안 패치(프런트엔드)·문서 |
| #285 | 2026-10-26 | G2-21: '1.1.6 후' 기록 — main run 40332554665 Trivy 이미지 10종 0건(alpine 3.24.3), 서드파티 3종 변화(redis 0·postgres gosu 26·keycloak OS 22 + ca-certificates CRITICAL), OWASP 수동 재실행은 NVD 503 으로 중단(2026-11 회차에) — 점검 문서 §4.4·§7, 플랜 §9 | 문서 |
| #284 | 2026-10-21 | 버전 1.1.6 — CHANGELOG [1.1.6](G2-19 이미지 OS 층 패치)·업그레이드 메모(이미지 태그만 — `v1.1.5` 태그로 만든 이미지에는 수정이 없으므로 새 태그가 필요)·시험 항목 재실행 기록(run 39544746680 = 1.1.6 코드 상태, 빌드 로그의 libexpat·libx11 올림 확인)·점검 문서 '후' 기록(main run 39550082266 Trivy 이미지 10종 0건) | 릴리스 |
| #283 | 2026-10-21 | G2-19: 이미지 OS 층 패치 — 1.1.5 '후' Trivy 가 보인 alpine libexpat(앱 8종 HIGH 1)·libx11(KR 포털): 앱 이미지 6종 런타임 단계 `apk upgrade`, CI 빌드 `no-cache-filters`(마지막 단계 매번 새로), 점검 문서 §7·§4.3 | 보안 패치(이미지) |
| #282 | 2026-10-17 | 버전 1.1.5 — CHANGELOG [1.1.5](G2-12 kc_idp_hint LOW + G2-13~G2-17 시험 자동화·CI 운영 DB 복구 리허설·SLO 프로브)·업그레이드 메모(설정·API·DB 변경 없음)·시험 항목 재실행 기록(run 38866996154, K8s 리허설·오프라인 설치본은 run 39015412056) | 릴리스 |
| #281 | 2026-10-16 | G2-17: G-5 운영 DB 복구를 CI 스모크 단계로(앱 정지 → `restore.sh` 운영 DB 복구 → `scripts/ci/start-apps.sh` 재기동 → Discovery·기존 관리자 로그인·기관 목록 → k6) + 샌드박스 direct 리허설; 집계 자동 73→74·수동 3→2 | CI·문서 |
| #280 | 2026-10-16 | G2-16: D-8 SLO 끝-끝 프로브 `scripts/dev/slo-probe.py`(기관 RP 둘, 13 단계 — RP1 로그아웃 → RP2 Back-Channel 수신·Keycloak 세션 0·옛 토큰 401) + 샌드박스 실스택 13/13 기록, 로컬 개발 문서 §7 | 도구·문서 |
| #279 | 2026-10-16 | G2-15: 수동 항목 자동화 3차 — E-6(KR 기업회원 이관: 이관 도구의 registry 호출 순서를 KR registry 실제 PostgreSQL IT 로 — 신규 201·convert·재실행 existing·409→GET=exists·401) + 도구 UT(CI `문서 정합성` 잡); 집계 자동 72→73·수동 4→3 | 테스트·문서·CI |
| #278 | 2026-10-16 | G2-14: 수동 항목 자동화 2차 — A-5(구 스키마 `ido` 자동 rename·체크섬 repair·기동 거부, 실제 PostgreSQL IT)·C-7(승인: INACTIVE 등록 → RP 판정 거부 → 사유 달아 ACTIVE 저장 → 허용·감사·이력 IT); 집계 자동 70→72·수동 6→4 | 테스트·문서 |
| #277 | 2026-10-16 | G2-13: 시험 항목표 수동 항목 자동화 1차 — A-2(CAST 키 없이 기동 거부 UT)·G-2(감사 불변 가드 UT + 인가 매트릭스 UT + IT)·B-8(테넌트 범위 IT + UT); 집계 자동 67→70·수동 9→6 | 테스트·문서 |
| #276 | 2026-10-16 | G2-12: G2 잔여 정리 — 결함 밀도 참고치·76항목 산식(§3.3), 설치 소요 시간 CI 참고치(설치 매뉴얼 §3), `kc_idp_hint` 정리(hub·gate — 매핑 없는 브로커 이름은 파라미터를 붙이지 않는다, LOW) | 문서·결함 |
| #275 | 2026-10-16 | 버전 1.1.4 — CHANGELOG [1.1.4]·업그레이드 메모(gate V6 자동 적용, hub·gate 동시 올림)·시험 항목 재실행 기록(run 38706630581, K8s 리허설·오프라인 설치본은 run 38847819956)·점검 문서 '1.1.4 후'(main run 38847381374, 이미지 10종 0건) | 릴리스 |
| #274 | 2026-10-15 | G2-10: Keycloak 26 올림 영향 평가(26.8.1 샌드박스 시험 — 업그레이드·새 설치·스모크·k6 12·브로커 로그인) + 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건(hub 캐시 SpEL·완료 콜백 화이트리스트, gate 주체 키·jsonb 바인딩·`idp_provider` V6) + IT 2종(D-19) | 문서·결함 |
| #273 | 2026-10-15 | 버전 1.1.3 — CHANGELOG [1.1.3]·업그레이드 메모(V32 자동 적용, `X-Correlation-Id` 규격)·시험 항목 재실행 기록(run 38670726832, K8s 리허설·오프라인 설치본은 run 38680800783)·점검 문서 '1.1.3 후' | 릴리스 |
| #272 | 2026-10-15 | G2-8: 성능 보고 — 1.1 계약의 k6 시나리오 3종(Handoff 로그인·발급 API+200 tps·OIDC 토큰 교환)·실행기·보고서 양식, 샌드박스 측정 + 측정 중 발견한 감사 유실 결함 2건(V32·`TraceparentFilter`) | 문서·시험 자산·결함 |
| #271 | 2026-10-13 | G2-7: Spring Boot 4 이행 영향 평가·서드파티 이미지 Trivy 잡·1.1.2 '후' 기록 | 문서·CI |
| #270 | 2026-10-10 | 버전 1.1.2 — CHANGELOG [1.1.2]·업그레이드 메모·시험 항목 재실행 기록·취약점 점검 '후' 결과 | 릴리스 |
| #269 | 2026-10-10 | G2-5: 의존성·이미지 취약점 점검 1회차 — Spring Boot 3.5.16·BOM 덮어쓰기·BC 1.86·nginx 1.30·프런트엔드 패치, 억제 3건 가드 | 보안 패치 |
| #268 | 2026-10-10 | G2-4: 사용자 매뉴얼 화면 캡처 자동화 + 동의 화면 CSP form-action 결함 | 문서·결함 |
| #267 | 2026-10-10 | G2-3: 관리 콘솔 화면 캡처 자동화 + 변경 사유 헤더 결함 | 문서·결함 |
| #266 | 2026-10-09 | G2-2: 문서 정합성 검사 docs-lint(CI 잡·pre-commit) | CI·문서 결함 |
| #265 | 2026-10-09 | G2-1: 사용자 매뉴얼 신규·시험 항목표 실행 결과 열·형상·결함 관리 문서 | 문서 |
| #264 | 2026-10-09 | 버전 1.1.1 — CHANGELOG [1.1.1]·업그레이드 메모·GS 착수 상태 | 릴리스 |
| #263 | 2026-10-09 | G1-3: 관리 콘솔 보완 3건 — 할당 관리 화면·기관 목록 페이징·검색·2단계 등록 QR | 기능 |
| #262 | 2026-10-09 | G1-4: 웹훅 서명 비밀 KMS 봉인·회전 API + 네 앱 Prometheus 지표 | 기능·결함 |
| #261 | 2026-10-09 | G1-2: 오프라인 설치본 + 백업·복구 스크립트 — CI 자동 검증·매뉴얼 | 설치 검증 |
| #260 | 2026-10-08 | 버전 1.1.0 — CHANGELOG [1.1.0]·업그레이드 메모 | 릴리스 |
| #259 | 2026-10-08 | 1.1 PR-9: 동의 카탈로그 | 기능 |
| #258 | 2026-10-08 | 1.1 PR-8: 감사 로그 이상 탐지(관찰 모드) | 기능 |
| #257 | 2026-10-08 | 1.1 PR-7: AI 운영 보조(선택 컨테이너) | 기능 |
| #256 | 2026-10-07 | 1.1 PR-6: K8s 실배포 리허설(kind·업그레이드·롤백) | 설치 검증·결함 |
| #255 | 2026-09-29 | 1.1 PR-5: SCIM 2.0 아웃바운드 | 기능 |
| #254 | 2026-09-29 | 1.1 PR-4: Java 에이전트 저장소 분리 | 정리 |
| #253 | 2026-09-29 | 1.1 PR-3: 코어 로그인 프런트 — Handoff 브라우저 진입 + FE 세션 쿠키 수리 | 기능·결함 |
| #252 | 2026-09-29 | 1.1 PR-2: 감사 WAL 폴백 + 그룹·속성 규칙 할당 | 기능 |
| #251 | 2026-09-28 | 1.1 PR-1: 연합 인가 정합성 + 할당 변경 전파 + SLO IdP 재시도 큐 | 기능 |
| #250 | 2026-09-28 | 1.0 이후 실행 플랜(`post-1.0-plan.md`) | 계획 |
| #249 | 2026-09-27 | 기관 연동 개발자·운영 가이드 1.0.1 기준 재작성, 에이전트·SDK 실태 정정 | 문서 |
| #248 | 2026-09-27 | 기관 연동 가이드 3종 개명 잔재 정정 | 문서 |
| #247 | 2026-09-27 | 1.0.1 문서 불일치 정정 — 스키마 이름·비밀 21종·시험 58항목·개명 잔재 | 문서 |
| #246 | 2026-09-26 | 1.0.1 PR-C — 프로파일 limits 배선(H9), 문서 정정, 개명 잔재·가드 사각, 버전 1.0.1 | 결함·문서 |
| #245 | 2026-09-26 | 1.0.1 PR-B(설치본) — H4~H8 + M1·M6~M10, 로컬 마스터 키 KMS | 결함(설치) |
| #244 | 2026-09-26 | 1.0.1 PR-A(보안) — H1·H2·H3 + M2·M3·M4·M15·M17, 405/415·authz 404 계약 | 결함(보안) |
| #243 | 2026-09-26 | 1.0 적대적 점검(3차) 보고서 — HIGH 10·MED 17·LOW 20, 실기동 재현, 1.0.1 조치 계획 | 점검 |
| #242 | 2026-09-25 | CI — relay·tenant-sample Dockerfile 누락 build.gradle.kts(main docker-build 실패), PR docker-build-check 전 Dockerfile 매트릭스 | 결함(CI) |
| #241 | 2026-09-25 | registry — 없는 경로는 404 표준 오류 본문(catch-all 이 500 으로 바꾸던 문제) | 결함 |
| #240 | 2026-09-25 | S9 PR-4: 1.0 동결 — 버전 1.0.0·제품 CHANGELOG·1.0 매뉴얼 4종 초안·GS 착수 문서 | 릴리스 |

## 2. 변경 통제

1. **모든 변경은 PR** — 개발 브랜치 `shipster` → `main`(`CLAUDE.md`). 작업 순서: 코드 수정 → 즉시 커밋 → `git fetch origin main && git rebase origin/main` → `git push origin shipster` → PR. 커밋 작성자는 프로젝트 계정, AI 세션은 커밋 트레일러로 남긴다.
2. **머지**: 2026-12-05 사용자 지시로 `docs/post-1.0-plan.md` §0.2 의 순서에 든 PR 은 **CI 가 초록이면 AI 가 머지**한다(머지 방식 merge, 머지 직전에 head SHA 확인, 단계마다 보고). 사용자가 거두면 "머지는 사용자 지시"로 되돌아간다. 태그는 사용자가 만든다. 그 전(1.x)은 사용자가 지시한 머지였다.
3. **CI 게이트**(`.github/workflows/ci.yml`, PR 마다 — 잡 이름은 파일의 `name:`): `Build & Unit Test` · `문서 정합성`(docs-lint + 이관 도구 단위 테스트) · `Frontend Build`(관리 콘솔) · `Frontend Build (KR portal)`(코드만 — 설치본 밖) · `k6 Smoke Test`(실기동 스택 앞에서 설치본 스모크 `scripts/ci/install-smoke.sh` · 백업/복구 · 운영 DB 복구 리허설 · 적합성 프로브 · k6) · `Docker Build Check`(이미지 8종 — hub core·kr, registry core, gate, authz, relay, tenant-sample, console-admin) · `Helm Lint & Template`(렌더 · "Keycloak 없음" 검사) · `K8s 실배포 리허설 (kind)`(차트 · 스크립트 · Dockerfile 변경 PR) · `오프라인 설치본`(스크립트 · compose 변경 PR). main 푸시에서는 `Docker Build (Multistage)`(이미지 9종 GHCR push) · `서드파티 이미지 Trivy` 가 더 돈다. `OWASP Dependency-Check` 는 수동 실행이다. 실패하면 머지하지 않는다 — 설치본 · 이미지 빌드의 일시 오류(저장소 429 등)는 `scripts/ci/gradle-retry.sh` 가 다시 시도하고, 그래도 실패한 잡은 그 잡만 다시 돌린다(실행 기록은 `post-1.0-plan.md` §9).
4. **로컬 훅**(`scripts/dev/install-git-hooks.sh`, 상세 `docs/local-dev-workflow.md`): **pre-commit** — 문서 · 버전 파일 · 설치본 파일이 스테이징되면 `docs-lint`, Java 파일은 Spotless(origin/main 대비 변경 파일만). **pre-push** — 변경 모듈과 의존 모듈의 단위 테스트 + 저장소 전체를 훑는 가드 테스트 + Docker 가 있으면 변경된 hub · gate · KR hub 의 통합 테스트(Testcontainers). CI 는 Docker 가 없어 통합 테스트를 건너뛴다(`DOCKER_UNAVAILABLE=true`) — **통합 테스트는 로컬 push 전에만 돈다.**
5. **가드 테스트**가 규칙을 코드로 지킨다: `NamingGuardTest`(구 식별자 · 옛 오류 코드 접두 · 옛 경로 금지), `GeneralizationGuardTest`(코어에 고객 고유값 금지), `CryptoBoundaryGuardTest`(암호 연산은 `CryptoProvider` 경유), `AuditImmutabilityGuardTest` · `AuditCategoryGuardTest`(감사 행을 고치거나 지우는 코드 금지 · 분류), `JsonUsageGuardTest`(Jackson 3 사용 규칙), `DockerBuildInputsGuardTest`(Dockerfile 의 빌드 입력 · Gradle 재시도 래퍼), `FailSecureBootGuardTest`(잘못된 구성이면 기동 거부), `GateExistingPathsGuardTest`. 문서는 `docs-lint`(버전 단일 출처 · 오류 코드 · 구 이름 · 옛 경로 · 상대 링크 · 설치 입력값이 compose 에 닿는지 · 설치본에 Keycloak 이 없음)가 지킨다. (1.x 에 있던 `SpringAdvisoryGuardTest` 는 이 작업 트리에서 찾지 못했다 — §4.)
6. **동결 규칙**: 오류 코드는 **모듈 이름의 접두**(`E-HUB-…` · `E-GATE-…` · `E-REGISTRY-…` · `E-AUTHZ-…`, 번호는 1.x 와 같다 — 기관 한도 `E-AGENCY-306` 같은 `E-AGENCY-…` 도 있다)를 쓰고 정의는 `idem-common` 의 `PlatformErrorCode` 하나다. 없어진 번호(Keycloak client 프로비저닝 실패 코드)는 다시 쓰지 않는다 — `docs-lint` E 규칙의 `E_RETIRED` 가 지킨다. API 경로의 개명 대응은 `docs/naming.md` §5. 2.0 동결(4d) 뒤 변경은 보안 · 결함 수정만이고, 매 패치는 CI 초록 + 시험 항목 재실행 기록이다.
7. **릴리스 절차**: 버전 커밋 PR(버전 문자열 · CHANGELOG · 시험 항목 재실행 기록) → 머지 → 태그(사용자) → 오프라인 번들(`scripts/release/make-offline-bundle.sh`, `SHA256SUMS`) → 설치 매뉴얼의 체크섬 · 크기 기록. 2.0 의 이 절차는 4d 에서 버전 커밋까지 밟았다. 태그와 오프라인 번들은 사용자가 · 태그가 생긴 뒤에 한다.

## 3. 결함 관리

### 3.1 흐름

- **발견 경로**: ① 적대적 점검(1.0 3차까지 `docs/analysis/adversarial-review-1.0.md`, **2.0 4차** `docs/analysis/adversarial-review-2.0.md` — 리뷰어 넷의 읽기 점검 + 실기동 확인), ② CI(스모크 · 리허설 · 가드 테스트 · 적합성 프로브), ③ 개발 중 조사(기능 PR 안에서 드러난 결함은 같은 PR 에서 고치거나 순서 밖 수리 `PR-2.0-fix-N` 으로 따로 올리고 CHANGELOG 에 "수리한 결함"으로 적는다), ④ 시험 — 재시험(4d, 2026-12-25 했다)과 GS 시험원의 결과(GitHub 이슈 + 시험 항목표 "실행 결과" 열).
- **기록**: 심각도(HIGH · MED · LOW — 점검 기준), 수정 PR, 회귀 테스트(UT · IT · 스모크 단계)를 CHANGELOG 와 PR 본문에 남긴다. **공개 저장소이므로 재현 절차 · 공격 절차는 문서에 적지 않는다.**
- **종결 기준**: 수정 PR 의 CI 초록 + 회귀 테스트 + CHANGELOG 반영. 4차 점검의 HIGH · MED 는 추가로 재시험(4d)의 실제 스택에서 막혔음을 한 번 더 본다(점검 문서 §5 의 완료 기준) — 2026-12-25 에 했다: H1 ~ H3 · M1 · M2 · M6 의 재확인 16건 모두 막혀 있다.

### 3.2 1.0 동결 이후 수리한 결함 (제품 코드)

#### 2.0 개발 중(#299 ~ ) — 4차 적대적 점검과 순서 밖 수리

4차 점검(`docs/analysis/adversarial-review-2.0.md`)은 2.0 에서 새로 쓴 코드를 대상으로 **HIGH 4 · MED 14 · LOW 30 안팎**을 찾았다. 남의 계정이나 토큰을 얻는 길은 찾지 못했고, 그러나 점검 시점의 main 은 그대로 동결할 수 없다고 판정했다. 수리는 fix-8 ~ fix-16 으로 나눠 위험 순으로 했다. 아래 표의 "수정" 은 PR 번호이고 모두 main 에 병합됐다(§1.2).

| 발견 | 결함(요약) | 등급 | 수정 | 회귀 검사 |
|---|---|---|---|---|
| 4차 점검 H1 | compose 설치본을 TLS 프록시 뒤에 두면 로그인 프런트의 form 제출이 거절돼 이용자 로그인이 안 됨 | HIGH | fix-8 #339 | 공개 주소의 `Origin` 으로 form 제출하는 테스트 |
| 4차 점검 H2 | 로그인 요청이 브라우저에 묶여 있지 않아 다른 브라우저가 진행 중인 로그인을 이어 갈 수 있음(로그인 CSRF — 세션의 무결성) | HIGH | fix-8 #339 | 다른 브라우저의 이어가기가 세션을 만들지도 끝내지도 않는 테스트 |
| 4차 점검 M6 | 동의 제출이 재인증 조건(`prompt` · `max_age` · `acr_values`)을 다시 보지 않음 | MED | fix-8 #339 | 조건에 맞지 않는 세션의 동의 제출 테스트 |
| 4차 점검 H3 | 인가 요청의 크기에 상한이 없어 익명 요청이 세션 저장소(Redis)를 채울 수 있음(가용성) | HIGH | fix-9 #340 | 상한을 넘는 요청 → `invalid_request` · 저장 0 · hub 호출 0 |
| 4차 점검 M1 | 켜지 않은 프레임워크 엔드포인트 두 곳이 요청 한도 밖에서 client 인증에 닿음 | MED | fix-9 #340 | 체인이 잡는 경로 ⊆ 한도 목록 |
| 4차 점검 M2 | 인증 전의 실패가 감사 상한을 비켜 가고 요청이 댄 아무 서비스의 "토큰 요청 거절" 로 적힘 | MED | fix-9 #340 | 깨진 client 인증은 상한 안에서만 감사에 적힘 |
| 4차 점검 H4 | SCIM 의 자격증명 참조가 다른 기관의 것을 가리킬 수 있음(테넌트 격리 — 1.1 부터의 코드) | HIGH(보안) | fix-10 #341 | 남의 기관을 가리키는 참조 → 저장 거절 · 릴레이 거절 |
| 4차 점검 M3 | Back-Channel Logout 의 주소 검사가 IPv4 를 품은 IPv6 주소로 풀리는 이름을 통과시킴 | MED(보안) | fix-11 #342 | 변환하지 않은 mapped · NAT64 주소를 직접 만들어 검사하는 테스트 |
| 4차 점검 M4 | 송신 스레드가 응답을 끝내지 않는 RP 하나에 묶여 모든 RP 의 통지가 멎음 | MED(가용성) | fix-11 #342 | 응답을 끝내지 않는 RP 뒤에서도 다른 RP 의 통지가 나감 |
| 4차 점검 M5 | 내부 서명이 요청을 묶지 않음(재사용 · 반대 방향 · 다른 본문) | MED(보안) | fix-12 #343 | 다른 경로 · 다른 본문 · 반대 방향 · 재사용 → 거절, 스모크의 내부 경로 401 |
| 4차 점검 M10~M12 | 이용자 계정: 세워 둔 로그인이 비밀번호 변경 · 초기화 뒤에도 이어짐(M10), 인증 전 비밀번호 해시 계산 남용(M11), 2단계 등록이 비밀번호만으로 됨(M12) | MED | fix-13 #344 | 재발급 뒤의 세워 둔 로그인 · 창 밖의 등록 · 한 건의 제출 횟수 |
| 4차 점검 M7·M8 | 서비스의 세션 한도가 여러 서비스가 함께 쓰는 로그인 세션을 조임(M7), 끝낸 세션이 되살아남(M8) | MED | fix-14 #345 | 엄격한 서비스가 다른 서비스의 세션을 끊지 않음 · 끝난 세션에 쓰지 않음 |
| 4차 점검 M13·M14 | Helm Ingress 가 hub · gate 를 통째로 공개 host 에 내보냄(M13), 예시 환경 파일의 줄 끝 주석이 완료 판정과 `--from-env-file` 을 어긋나게 함(M14) | MED | fix-15 #346 | Helm 렌더의 경로 비교(CI) · 예시 파일에 돌린 완료 판정 |
| 4차 점검 M9 | 직접 브로커(KR 에디션)에서 돌아오는 주소를 대조하지 않음 + 부르는 곳이 없는 엔드포인트 넷 | MED | fix-16 #347 | `returnUrl` 대조 테스트 |
| 동결 문서의 화면 확인(4d 준비) | Handoff 진입이 서비스의 최소 인증 수준을 청하지 않음 — 최소 수준 L2 인 서비스에 `level` 없이 들어온 이용자 계정이 2단계를 묻지 않고 끝나 `E-HUB-105` 로 거절됨(표준 OIDC 의 길은 정상) | MED(기능) | fix-17 #348 | 청하는 수준 · 수준이 모자란 세션의 재인증(`HandoffLoginControllerTest`) |
| 4차 점검 §3(LOW) + 동결 문서의 대조 | hub 설정 파일의 귀환 주소 화이트리스트 값 뒤에 옛 목록의 줄이 이어 붙음(§3) · 화이트리스트를 앞머리만 견줌(대조에서 새로 찾음) — 2.0.0 의 설치본에는 이 값을 쓰는 화면이 없다 | LOW | fix-17 #348 | 설정 값이 주소의 목록으로 읽힌다 · 주소의 경계(`ReturnUrlAllowListTest`) |
| 동결 준비(4d) — 설치본 | fix-15 의 Helm Ingress 가 점이 든 경로(`/.well-known`)를 `pathType: Prefix` 로 내 ingress-nginx 의 경로 검사에 걸렸다 — `helm install` 이 거절됨. 머지 전에 CI 의 K8s 리허설이 잡아 같은 PR 의 둘째 커밋으로 고쳤다(그 경로만 `ImplementationSpecific`). 출시 전 결함이라 제품 결함 밀도에 넣지 않는다 | — | fix-15 #346 | K8s 실배포 리허설(CI) |
| 취약점 점검 3회차(4d) | 의존성 Tomcat CVE-2026-118028(제품은 그 기능 RewriteValve 를 쓰지 않는다) · 관리 콘솔의 빌드 도구 `vite`(개발 서버의 결함 — 배포물에는 들지 않는다) | — (점검 문서 §5) | PR-2.0-4d — Tomcat 11.0.30 · vite 7.3.8 | `vulnerability-review-2026-12.md` |
| 4차 점검 LOW 30 안팎 | 각 수리 PR(fix-8 ~ fix-16)이 자기 영역의 LOW 를 함께 다룬다. 항목별 처리 현황은 점검 문서 §3 과 CHANGELOG 의 fix-N 항목에 있다 | LOW | fix-8 ~ fix-16 | PR 별 |
| 순서 밖 fix-1 | hub 가 주소를 조립하는 세 곳(Handoff 콜백의 `state`, 할당 해제 사유, 기관이 등록한 주소로 보내는 요청)이 값을 잘못 인코딩 — 1.1 부터 | — (등급 미기재) | fix-1 #315 | hub 단위 테스트 · 통합 테스트(CHANGELOG fix-1 항목) |
| 순서 밖 fix-2 | 콜백 화이트리스트의 와일드카드가 스킴을 보지 않음 · 경로의 점 구간을 막지 않음 · 등록하는 주소의 형식 검사 부족 | — (등급 미기재) | fix-2 #316 | hub 단위 테스트(CHANGELOG fix-2 항목) |
| 순서 밖 fix-3 | webhook 의 `Content-Length` 가 글자 수라 본문에 한글이 있으면 요청이 나가지 못함 | — (등급 미기재) | fix-3 #317 | hub 단위(실제 소켓) · 통합 테스트 |
| 순서 밖 fix-4 | 밖에서 온 글의 제어 문자(0 바이트)가 줄 · 감사 기록을 실패시킴, 정리 SQL 의 묶음 상한이 듣지 않을 수 있음 | — (등급 미기재) | fix-4 #319 | 단위 · 통합 테스트(실제 PostgreSQL) |
| 순서 밖 fix-5 | compose 설치본이 `install.env` 의 선택 입력값을 컨테이너에 넘기지 않음(1.0.1 · 1.1 부터) — 오류도 경고도 없었다 | — (등급 미기재) | fix-5 #326 | docs-lint I 규칙(compose 전달 일치) |
| 순서 밖 fix-6 | fix-5 가 잘못 가른 입력값 하나(브로커 제공자 목록) | — (등급 미기재) | fix-6 #328 | docs-lint |
| 적합성 리허설 2i | 토큰 엔드포인트의 client 인증 실패 401 에 `WWW-Authenticate` 가 없음(RFC 6749) | — (등급 미기재) | #332 | 적합성 프로브 41/41(CI 단계) |

fix-7(#336)은 제품 결함이 아니라 CI 의 견고성(이미지 빌드가 저장소의 429 에 실패하던 것)이다 — 위 표에 넣지 않았다. 등급을 "—" 로 둔 행은 CHANGELOG 항목에 등급이 적혀 있지 않다는 뜻이다(지어내지 않았다).

#### 1.x 의 기록 (1.0.1 ~ 1.1.7)

아래 행의 "수정" 은 당시의 PR 번호이고, 이름(Keycloak · q-sign · ido 등)은 당시의 것이다. 이 결함 가운데 **Keycloak 중계 로그인 경로의 5건(G2-10)과 `kc_idp_hint`** 는 2.0 에서 그 코드 자체가 없어졌다.

| 발견 | 결함 | 심각도 | 수정 | 회귀 검사 |
|---|---|---|---|---|
| 3차 적대적 점검 | HIGH 10 · MED 17 · LOW 20 (보안 H1~H3·설치 H4~H8·기능 H9·문서 H10, M1~M17) | HIGH/MED/LOW | 1.0.1 PR-A/B/C (#244~#246) | UT·IT·스모크(1.0.1 항목 A-7·B-11·B-12·C-8·D-11·D-13·D-14·G-7) |
| 1.0 동결 직후 | registry 없는 경로가 500(catch-all 이 `NoResourceFoundException` 을 삼킴) | MED | #241 | UT |
| 1.1 PR-3 조사 | FE 세션 쿠키 이름 불일치(발급 API·CAST 가 `Fe-Session-Id` 를 읽어 브라우저 발급 불가), 발급 API 기관 바인딩 없음, q-sign 모드 쿠키 미전달 | HIGH | #253 | IT `HandoffLoginIntegrationTest`, 스모크 ⑦b, D-16·D-17 |
| 1.1 PR-6 리허설 | Keycloak production 모드 auto-build OOMKilled(1536Mi) | HIGH(설치) | #256 — 한도 2Gi, `keycloak.optimized`, `KC_PROXY_HEADERS` | K8s 리허설(CI) |
| 1.1 PR-6 리허설 | 리허설 스크립트: 롤링 갱신 직후 옛 Pod 를 실패로 셈·port-forward 가 옛 Pod 에 붙음·providers 조회 창 | LOW(검증 도구) | #256 | K8s 리허설(CI) |
| G1-4 조사 | 관리 API 로 만든 기관의 웹훅 설정 INSERT 가 조용히 실패(FK 미flush·NOT NULL) — 웹훅 비밀이 저장되지 않았다 | HIGH | #262 — `saveAndFlush`, NOT NULL 해제, 실패는 오류 | IT `WebhookSecretIntegrationTest`, 스모크 ⑧b, B-15 |
| G1-4 조사 | `agency_meta.webhook_enabled` 를 아무 코드도 켜지 않아 관리 API 기관은 발송 대상이 아님 | MED | #262 | IT, 스모크 ⑧b |
| G1-4 조사 | 네 앱 모두 Prometheus 레지스트리 미등록 — `/actuator/prometheus` 404(시험 항목 G-3 의 기록이 잘못돼 있었음) | MED(운영) | #262 — `micrometer-registry-prometheus` | 스모크 ⑧a, prod 단계, K8s 리허설, G-3 |
| G1-3 조사 | 웹훅 비밀이 `signing_secret_hash` 컬럼에 원문으로 저장(이름과 달리 해시가 아님) | HIGH(보안) | #262 — KMS 봉인 + 첫 기동 자동 봉인 | IT, B-15 |
| G2-3 화면 캡처 | 콘솔이 한글 변경 사유를 `X-Change-Reason` 헤더에 원문으로 넣어 브라우저 fetch 가 거부 — 프로파일 저장 실패 | MED(기능) | #267 — percent-encoding + hub 디코드 | UT `ChangeReasonTest`, 콘솔 `api.test.ts`, 화면 캡처 |
| G2-4 화면 캡처 | 동의 화면 CSP `form-action 'self'` 를 Chromium 이 form POST 뒤 **콜백 302 에도 적용**해 "동의하고 계속"·"동의하지 않음" 뒤 서비스로 돌아가지 못함(화면이 그대로 남음, Firefox 는 통과 — 서버 단 테스트로는 안 잡힘) | HIGH(기능) | PR-G2-4 — 동의 화면 CSP 에 기관 콜백 출처 추가(`SecurityHeadersFilter.allowFormActionOrigin`) | UT, IT `consentFlow`(헤더), 브라우저 E2E(`login-front-screenshots.cjs`) |
| G2-8 성능 측정 | 코어 로그인 프런트(1.1) 발급의 `handoff_audit.auth_result_id`(VARCHAR(36)) 에 제공자 txId(MOCK 41자)가 안 들어가 감사 INSERT 실패 → 같은 트랜잭션의 outbox(HANDOFF_ISSUED) 적재까지 실패, 둘 다 '무시' 로그로 조용히 유실(발급은 성공) — 1.1.0 부터 | HIGH | #272 — Flyway V32 100자 | IT `HandoffLoginIntegrationTest`(감사·outbox 행 확인) |
| G2-8 성능 측정 | 호출자 `X-Correlation-Id` 무검증 — 37자 이상이면 `handoff_audit`·`audit_log` 의 correlation_id INSERT 실패 → WAL → 재생 때 제약 위반으로 폐기(감사 유실), outbox 실패. 기관 키를 가진 호출자가 헤더로 감사를 비울 수 있었다 | HIGH(보안) | #272 — `TraceparentFilter` 규격 검사(`[A-Za-z0-9._:-]` 1~36자)·대체 + 요청 래퍼 | UT `TraceparentFilterTest`, IT `HandoffIntegrationTest` |
| G2-10 Keycloak 26 시험 | hub `ProviderConfigRepository.findByCode` 의 `@Cacheable(unless = "#result.isEmpty()")` — Spring 이 `Optional` 의 `#result` 를 벗겨 넘겨 SpEL 이 항상 던짐 → 브로커 인증 시작(`/api/v1/broker/{provider}/authorize`)이 **항상 500**(모든 브로커 모드·제공자) + 캐시 값에 타입 정보가 없어 적중 시 `LinkedHashMap` — 1.0.0 부터 | HIGH | #274 — `unless = "#result == null"`, `@Jacksonized`, 타입 지정 직렬화기 | IT `BrokerLoginIntegrationTest`(캐시 적중·미캐시) |
| G2-10 Keycloak 26 시험 | hub 완료 콜백(`/api/internal/v1/oidc/complete`)의 returnUrl 화이트리스트(`idem.hub.fe.allowed-return-urls`, 설치본 미설정)가 hub 자신의 로그인 프런트 continue 주소를 거부 → q-sign 모드 `broker:<name>` 로그인이 `INVALID_RETURN_URL` 로 종료 — 1.1.0 부터 | HIGH | #274 — `isOwnLoginContinueUrl` | UT `OidcCompleteControllerTest`, IT `BrokerLoginIntegrationTest` |
| G2-10 Keycloak 26 시험 | gate 완료 콜백 본문에 주체 키(`subjectScheme`/`subjectKey`)가 없어 hub 가 거부(`allow-ciless-identity=false` 운영 기본) — 1.0.0 부터 | HIGH | #274 — Keycloak `sub` 를 `EXTERNAL_SUB` 주체 키로 | UT `KeycloakCallbackServicePkceIssuerTest`, IT `BrokerLoginIntegrationTest`(같은 규격으로 호출) |
| G2-10 Keycloak 26 시험 | gate `auth_result.claims`·`outbox.payload`(jsonb)를 String 으로 바인딩 → PostgreSQL 이 INSERT 거부(값이 null 이어도) → 인증 결과 저장 트랜잭션 롤백 — 1.0.0 부터 | HIGH | #274 — `@JdbcTypeCode(SqlTypes.JSON)` | IT `AuthResultJpaPostgresIntegrationTest`(실제 PostgreSQL + Flyway) |
| G2-10 Keycloak 26 시험 | gate `idp_provider` 시드에 `KEYCLOAK_OIDC`(Keycloak 계정 직접 로그인)·`PASS_OIDC`·`GPKI_OIDC`(realm IdP 별칭에서 gate 가 만드는 코드) 없음 → FK 위반 — 1.0.0 부터 | MED | #274 — Flyway V6 | IT `AuthResultJpaPostgresIntegrationTest` |

문서 결함(수치·이름 불일치)은 #247·#248·#249 와 각 기능 PR 의 "문서" 항목에 적었다.

### 3.3 결함 밀도

- **산식**: 결함 밀도 = (시험에서 발견된 결함 수) / (시험 항목 수). 보조 지표로 (결함 수) / (코드 KLOC — Java·TS 본문, 테스트 제외)를 함께 낸다. 심각도별로 나누어 적는다. 시험 항목 수는 2.0 의 시험 항목표(`docs/manuals/test-items.md`)가 정한다 — 95항목(자동 93 · 수동 2).
- **입력**: 2.0 재시험(PR-2.0-4d)의 시험 항목표 "실행 결과" 열과 GS 시험원 결과. CI 가 PR 마다 잡아 머지 전에 고친 결함은 "출시 전 결함"으로 따로 센다(제품 결함 밀도에 넣지 않는다).
- 2.0 의 수치는 아래 표에 채웠다(PR-2.0-4d). 4차 점검의 HIGH 4 · MED 14 · LOW 30 안팎은 **시험 항목표 밖의 공격 점검**에서 나왔으므로 시험 결함 밀도가 아니라 참고치다.

| 구간 | 항목 수 | 발견 결함(HIGH/MED/LOW) | 밀도(결함/항목) | 비고 |
|---|---|---|---|---|
| 2.0 재시험(4d, 2026-12-25, 2.0.0 빌드) | 95 | 0 / 0 / 0 | 0 | 시험 항목표 "실행 결과" 열. 수동 부분 가운데 하지 않은 것은 "미실행" 이다. 측정 · 재시험 중 발견한 제품 결함도 없다(성능 보고서 §6) |
| 동결 준비 중에 찾아 재시험 전에 고친 것(fix-17 #348) | 95 | 0 / 1 / 2 | 참고 3/95 ≈ 0.03 | 4c 의 문서 대조 · 4d 의 화면 캡처 준비에서 찾았다. 재시험의 결과가 아니라 재시험 전의 수리라 참고치로 따로 둔다 |
| 2.0 4차 적대적 점검(2026-12-11 점검, 12-25 문서) | (시험 항목표 밖) | 4 / 14 / 30 안팎 | — | 참고치. 수리는 fix-8 ~ fix-16(§3.2) |
| GS 시험(시험원) | 동결 뒤 | (기록 예정) | — | GS 신청은 2.0 동결 뒤(보류 중) |

**1.x 의 기록** — 아래는 1.x(1.0.0 ~ 1.1.7) 때의 수치다. 2.0 의 결과가 아니다.

| 구간 | 항목 수 | 발견 결함(HIGH/MED/LOW) | 밀도(결함/항목) | 비고 |
|---|---|---|---|---|
| 3차 적대적 점검(1.0.0, 2026-09-26) | 58(당시 표) | 10 / 17 / 20 | 0.81 | 점검은 시험 항목표 밖 공격 시나리오도 포함 — 참고치 |
| AI 조사·리허설·캡처·측정·시험(1.0.1 → 1.1.7, 2026-09-26 ~ 10-27) | 76 | 11 / 5 / 1 | 0.22 | 위 1.x 표의 3차 점검 이후 17행(한 행에 여러 결함이면 1로 셈). 출시 뒤에 AI 가 실제 스택을 돌려 찾은 제품 결함이며 CI 가 머지 전에 잡은 것은 제외 — 참고치 |
| G1-1 전수 완주(1.1.4) | 76 | (기록 없음) | — | 1.x 에서 끝내 채우지 못했다(2.0 재시험으로 대체) |

## 4. 검증한 것 / 못 한 것

**한 것**
- §1 의 모듈은 `settings.gradle.kts`, 이미지는 `ci.yml` 의 `docker-build` · `docker-build-check` 매트릭스와 `compose.install.yml`, Helm 의 차트 구성은 `infra/helm/idem/templates/` 에서 읽었다.
- §1.2 의 번호 · 날짜는 `git log --merges --first-parent` 에서, PR 과 내용의 짝은 `post-1.0-plan.md` §9 와 병합 커밋의 가지 끝 커밋 제목에서 맞췄다. 1.x 구간(#240~#296)의 설명은 기존 대장에서 옮겼고 #292~#296 의 병합일은 git 의 날짜로 바로잡았다(종전 대장은 한 칸씩 어긋나 있었다). PR-2.0-4c 는 #349(2026-12-25, main `033889f`)다.
- §2 는 `CLAUDE.md` · `ci.yml` · `.githooks/` · `docs/local-dev-workflow.md` 에서 확인했다.
- §3.2 의 2.0 행은 `docs/analysis/adversarial-review-2.0.md` §2 · §5 와 CHANGELOG 의 `PR-2.0-fix-N` 항목에서 옮겼다. 재현 절차 · 공격 절차는 옮기지 않았다.
- **2.0.0 재시험(2026-12-25)**: 샌드박스 한 호스트(PostgreSQL 16 · Redis 7 컨테이너 + boot jar 넷)에서 설치본 스모크(core) 118건 통과 · 실패 0, OpenID 적합성 대조 프로브 46/46(참고 6), 4차 점검의 재확인 16건 모두 막혀 있음, 두 RP 의 단일 로그아웃 프로브 12/12. 시험 항목표 95항목에서 실패 0(§3.3).
- **테스트(2026-12-25, 2.0.0 의 코드, 로컬 · Testcontainers 포함)**: 2,512건(단위 2,267 · 통합 245), 실패 0. 모듈별 수는 `docs/status-report.md` §6. 관리 콘솔 vitest 37건 통과.
- **성능 측정 1회(2026-12-25)** 와 **취약점 점검 3회차**는 각각 `docs/manuals/performance-report.md` · `docs/certification/vulnerability-review-2026-12.md` 에 있다. 빌드 버전을 2.0.0 으로 올렸다.

**못 한 것 · 확인하지 못한 것**
- **PR-2.0-4d 는 #350** 다. PR 실행 51761493133(커밋 `92e7fad` — 버전 2.0.0 · Tomcat 11.0.30): 성공 17 · 건너뜀 3. **#350 은 2026-12-25 에 머지됐다 — main `cc49f19` 가 2.0.0 이다**(태그 `v2.0.0` 을 달 커밋). 마지막 커밋 `5d99cc3` 의 PR 실행 51764008806 은 2회차에 성공 17 · 건너뜀 3 이다(1회차는 `Helm Lint & Template` 의 kubeconform 이 스키마 파일 하나를 세 번 내려받지 못했다 — 유효성 오류는 0건). main 실행 51766215960 은 성공 19 · 건너뜀 3 이고 앱 이미지 스캔은 0건이다. 이 줄은 머지 뒤의 기록 PR 로 더했다. 직전 코드(fix-17, #348)의 CI 실행 51751102763 은 통과했고, #349 의 main 실행 51756631626 은 성공 19 · 건너뜀 3 이다.
- **태그 `v1.2.0` · `v2.0.0` 은 원격에 아직 없다**(2026-12-25 `git ls-remote --tags` 로 확인 — 가장 새 태그는 `v1.1.7`). 태그는 사용자가 만든다(`v1.2.0` 은 커밋 `ece26c9`, `v2.0.0` 은 이 PR 이 머지된 뒤의 main). `release/1.0` 브랜치는 원격에 있다. 2.0.0 의 오프라인 번들은 태그가 생긴 뒤에 만든다.
- `docker compose up --build` 로 컨테이너 일곱을 올려 설치 매뉴얼 §3.1 부터 사람이 따라 해 본 것은 하지 못했다(CI 는 compose 파일을 `config` 로 렌더하고 같은 환경 계약으로 boot jar 를 띄운다. 이미지 빌드는 `Docker Build Check` 가 본다). 설치 소요 시간은 재지 않았다.
- 폐쇄망 반입 · 오프라인 설치의 실제 실행과 번들의 크기 · 소요 시간(시험 항목 G-6 의 수동 부분).
- 공식 OpenID 적합성 시험(사용자 환경) · Any-ID 의 끝-끝 · KR 에디션의 벤더 플러그인(벤더 SDK 가 있어야 한다).
- Kafka 를 켠 구성 · 다중 인스턴스 · Redis 장애 때의 동작 · KMS 의 Vault / NHN.
- 브라우저 · OS 조합의 호환성 확인(화면 캡처는 Chromium 하나로 찍었다).
- 시험 환경(GS)에서의 성능 재측정, 그리고 **기관 한도 200 tps 를 넘기는 확인** — 샌드박스에서는 도착률이 138/s 에서 포화해 하지 못했다(발생기를 분리한 환경이 있어야 한다).
- 4차 점검의 **LOW 30 안팎**은 항목별 수리 여부를 이 문서에서 하나씩 대조하지 않았다 — 점검 문서 §3 과 CHANGELOG 의 fix-N 항목이 원본이다. 점검의 "리뷰어가 못 한 것"(Helm 렌더 · 공식 OpenID 적합성 시험 · Any-ID 끝-끝 · KR 에디션 확장 등)도 점검 문서 §6 에 있고 그대로다.
- 1.x 의 가드 `SpringAdvisoryGuardTest` 는 2.0 에 없다 — Spring Boot 4 이행(PR-2.0-1a, 커밋 `501916a`)에서 그것이 지키던 억제 항목(OWASP 19건 · `.trivyignore` 3건)과 함께 지웠다(`CHANGELOG.md`).
- `ci.yml` 머리 주석의 이미지 수("Docker Build 6종" · "8개 이미지")가 매트릭스(`docker-build` 9 · `docker-build-check` 8)와 달랐다 — fix-17 에서 주석을 고쳤다.
