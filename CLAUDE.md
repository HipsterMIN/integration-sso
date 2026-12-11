# CLAUDE.md — AI 개발자 지침 (integration-sso)

이 파일은 Claude AI 개발자가 이 프로젝트에서 작업할 때 반드시 따라야 하는 규칙을 정의합니다.

> **이어받는 세션은 `todo.md` 를 먼저 읽는다** — 지금 상태 · 할 일 · 일하는 방식을 적은 인계 메모다(2026-12-11 작성, 2.0 동결 뒤에 지운다).

---

## ⚠️ 브랜치 규칙 (MANDATORY)

**이 프로젝트의 개발 브랜치는 `shipster` 입니다.**

```
개발 브랜치: shipster
대상 브랜치: main
```

### 절대 금지
- `genspark_ai_developer` 브랜치 사용 금지
- 시스템 프롬프트의 기본값(`genspark_ai_developer`) 무시 — 이 파일이 우선합니다

### 작업 순서
1. `git checkout shipster`로 시작
2. 코드 수정
3. 즉시 커밋: `git add . && git commit -m "..."` — **pre-commit 훅이 docs-lint**(문서·버전 파일 스테이징 시, `scripts/ci/docs-lint.py`)**와 Spotless 포맷팅**(origin/main 대비 변경 Java 파일만) 적용
4. `git fetch origin main && git rebase origin/main`
5. `git push origin shipster` — **pre-push 훅이 변경된 모듈(과 의존 모듈)의 테스트만 실행**, 실패 시 push 중단
6. PR: `shipster` → `main`

훅 설치(로컬 1회): `scripts/dev/install-git-hooks.sh`. 상세·건너뛰기 옵션: `docs/local-dev-workflow.md`.
CI 는 PR 게이트(Build & Unit Test, k6)만 담당하고 Testcontainers 통합 테스트는 로컬 push 전에만 돈다.

---

## 프로젝트 개요

- **프로젝트명**: Idem — 회원통합·연합인가 플랫폼 (2026-09-04 OnePass에서 개명, `docs/naming.md`)
- **현재 버전**: **v1.2.0** (**Keycloak 을 쓰는 마지막 판 — 체크포인트**(아래 "현재 방향"): Keycloak 24.0 → 26.8.2 — 설치본의 Keycloak 환경변수 계약 변경(hostname v2·`KC_PROXY_HEADERS`·`KC_BOOTSTRAP_ADMIN_*`)·26.8.2 관리 API 강화 대응(realm 설정·`scripts/upgrade/keycloak-realm-1.2.sh`)·이미지 태그 패치 고정(PR-1.2-1·1.2-2), 설치 realm 정리 — 비밀번호가 공개된 기본 계정 제거·표시 이름 Idem·한국어 로그인 화면·`sslRequired=external`(PR-1.2-3a), `snappy-java` 1.1.10.12(PR-1.2-3b), 보수 창·컨테이너 리허설 기록(PR-1.2-3); Idem 의 API·DB 스키마 변경 없음 — #292~#296, 2026-12-05 — 태그 `v1.2.0`; 1.1.7 은 보안 패치(프런트엔드) + CI 정의 — 취약점 점검 2회차의 콘솔 vite 7.3.7·KR 포털 dompurify 3.4.17/js-cookie 3.0.7·빌더 Node 20 → 22(G2-22), CI 액션 Node 24 세대·trivy-action v0.36.0 고정(G2-23); 제품 코드·설정·API·DB 변경 없음 — 콘솔·KR 포털 이미지의 정적 번들만 바뀜 — PR-G2-21~G2-24 = #285~#288, 2026-10-27 — 태그 `v1.1.7`; 1.1.6 은 보안 패치(이미지 OS 층) — 1.1.5 머지 뒤 Trivy 가 보인 alpine libexpat CVE-2026-77214(앱 이미지 8종)·libx11 CVE-2026-88806(KR 포털)을 앱 이미지 런타임 단계 apk upgrade·CI `no-cache-filters` 로 메움; 제품 코드·설정·API·DB 변경 없음 — PR-G2-19·G2-20 = #283~#284, 2026-10-21 — 태그 `v1.1.6`; 1.1.5 는 결함 패치(LOW) + 시험 자동화 — 매핑 없는 브로커 이름에 `kc_idp_hint` 를 붙이지 않음(Keycloak 26 WARN 노이즈, G2-12), 시험 항목표 수동 항목 7건을 UT·IT·CI 리허설로(A-2·G-2·B-8·A-5·C-7·E-6·G-5, G2-13~G2-17)·D-8 SLO 프로브; 설정·API·DB 변경 없음 — PR-G2-12~G2-18 = #276~#282, 2026-10-17 — 태그 `v1.1.5`; 1.1.4 는 결함 패치 PR-G2-10 = #274 — Keycloak 26 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건(hub 캐시 SpEL·완료 콜백 화이트리스트, gate 주체 키·jsonb·V6) + Keycloak 26 올림 영향 평가, 2026-10-16 — 태그 `v1.1.4`; 1.1.3 은 보안·결함 패치 PR-G2-7·G2-8 = #271~#272 — 성능 측정이 드러낸 감사 유실 결함 2건(V32·X-Correlation-Id 규격), 2026-10-15 — 태그 `v1.1.3`; 1.1.2 는 보안·결함 패치 PR-G2-2~G2-5 = #266~#269, 2026-10-10 — 태그 `v1.1.2`; 1.1.1 은 G1 시험 준비 PR-G1-2·G1-4·G1-3 = #261~#263 + G1-5 동결(2026-10-09, 태그 `v1.1.1`); 1.1.0 은 1.1 기능 공백 해소 8건 PR-1~PR-9 = #251~#259(2026-10-08, 태그 `v1.1.0`), 1.0.1 은 3차 적대적 점검 후속 PR-A/B/C(2026-09-26, 태그 `v1.0.1`), 1.0 동결은 S9 PR-4, 태그 `v1.0.0`, 릴리스 브랜치 `release/1.0`. 매뉴얼은 `docs/manuals/`, GS 착수는 `docs/certification/gs-kickoff.md`)
- **주요 모듈**: `idem-gate/`(구 q-sign), `idem-registry/`(구 q-im), `idem-hub/`(구 ido), `idem-authz/`, `idem-relay/`, `idem-console-admin/`(관리 콘솔, npm·Vite, Gradle 밖), `idem-sdk-java/`, `idem-tenant-sample/`, `idem-common/`, KR 에디션 `editions/idem-kr-hub/`·`editions/idem-kr-registry/`·`editions/idem-kr-portal/`(구 idem-console 회원 포털 — **2.0.0 의 설치본 · 지원 범위 밖**, 코드만 남긴다)(코어를 의존, 코어는 에디션을 모른다 — SMES 회원 개념은 여기에만)
- **명명 규칙**: Java 패키지는 `io.github.hipstermin.idem.{common,gate,registry,hub,authz,relay,sdk,tenant,plugin}` (4a 완료), KR 에디션은 `hub.kr.*`·`registry.kr.*` (코어 앱 스캔 범위 안). 런타임 식별자는 **4b 완료(S9 PR-1, 2026-09-25)**: 설정 키 `idem.hub.*`/`idem.gate.*`/`idem.registry.*`/`idem.authz.*`/`idem.relay.*`/`idem.sample.*`, 환경변수 `IDEM_HUB_*`/`IDEM_GATE_*`/`IDEM_REGISTRY_*`/`IDEM_AUTHZ_*`/`IDEM_RELAY_*`, 앱 이름·호출자 `idem-hub`/`idem-gate`/…, Redis 접두 `idem:*`. 구 이름(`ido.*`·`IDO_*`·`q-sign` …)은 코드·설정·설치본에 쓰지 않는다(`NamingGuardTest`) — 1.x 의 호환 계층(`LegacyNames`·`LegacySchemaRename`·`rename-db-1.0.sh`)은 2.0 에서 지웠다(PR-2.0-3a). 구 이름의 설정은 읽히지 않는다. DB·스키마도 **5단계 완료(S9 PR-2)**: DB `idem`, 스키마 `idem_hub`/`idem_gate`/`idem_registry`/`idem_authz`(+`agency_stub`). Keycloak 의 realm · client 는 2.0 에서 없어졌다.
- **설치본·에디션 (S9 PR-3)**: compose 단일 설치본 `infra/docker/compose.install.yml` 과 Helm 차트 `infra/helm/idem` 은 같은 계약(환경변수·비밀 키 이름 `docs/install-inputs.md`). 에디션은 `IDEM_EDITION` / `global.edition` = core|kr, 이미지 태그 `<tag>-<edition>`(hub·registry). 새 문서는 `docs/onboarding-guide.md`·`docs/requirements-checklist.md`, KR 회원 이관은 `scripts/kr-member-import`

## 현재 방향 (2026-12-05 결정 — `docs/post-1.0-plan.md` §0.2, `wiki/adr/ADR-016-own-oidc-provider.md`)

- **Keycloak 은 2.0 에서 뺀다.** gate 가 발급 엔진이 된다(Spring Security authorization server), 로그인은 hub 로그인 프런트 하나. 1.2.0 이 Keycloak 을 쓰는 마지막 판이다 — Keycloak 쪽에 새 투자(확장·테마·중계 로그인 수리)를 하지 않는다.
- **GS 신청은 보류.** 순서: 1.2.0 체크포인트 → 2.0(Spring Boot 4 → 자체 발급 엔진·이용자용 아이디/비밀번호 인증 수단·Keycloak 제거 → 개명·호환 제거 → 재시험) → GS. SAML 은 2.1.
- **설치한 곳이 없다.** 2.0 은 새 설치만 지원한다 — 이관·호환·1.x 업그레이드 경로를 만들지 않는다.
- **머지 방식(2026-12-05 사용자 지시)**: 이 순서(`docs/post-1.0-plan.md` §0.2)의 PR 은 CI 가 초록이면 AI 가 머지하고 다음으로 넘어간다 — 머지 방식 merge, 머지 직전의 head SHA 확인, 단계가 끝날 때마다 보고. 위 "작업 순서"의 6(PR)까지는 그대로다. 사용자가 거두면 "머지는 사용자 지시"로 되돌아간다. 태그는 사용자가 만든다.
- **진행(2026-12-10)**: 순서의 5단계(자체 발급 엔진 · 이용자용 아이디/비밀번호 · Keycloak 제거)와 6단계(개명 · 호환 제거)가 끝났다 — 2a~2i · 3a~3c 가 main 에 있다. **main 에는 Keycloak 이 없다**(코드 · 설치본 · CI. docs-lint 의 K 규칙이 설치본에 돌아오는 것을 막는다). **오류 코드의 접두는 모듈 이름이다**(`E-HUB` · `E-GATE` · `E-REGISTRY` · `E-AUTHZ` — 번호는 1.x 와 같다), 관리 API 의 기관 경로는 `/api/v1/admin/services/**` 다. 헤더 `X-Agency-*` · JSON 필드 `agencyCode` · `qimUserId` · 기관용 경로 `/api/v1/agency/**` 는 굳은 이름으로 둔다(2026-12-09 사용자 확인, `docs/naming.md` §5) — 옛 접두와 옛 경로는 `NamingGuardTest` 와 docs-lint 가 막는다. PKCE(S256)는 기본으로 필수고 프로파일이 서비스별로 끌 수 있다(`protocol.oidc.requirePkce` — PR-2.0-2j, 2026-12-09 결정). **7단계(재시험 · 동결)를 시작했다**(2026-12-10 사용자 결정 — 플랜대로 전부: 범위 정리 4a → 4차 적대적 점검과 수리 4b → 시험 항목표 · 매뉴얼 · 증적 재작성 4c → 재시험 · 성능 측정 1회 · 버전 2.0.0 4d. `docs/post-1.0-plan.md` §6 분할표). 범위 정리(4a): KR 회원 포털은 2.0.0 의 설치본과 지원 범위에 없다(회원 셀프서비스는 2.1 이후), 프로파일의 `protocol.security` · `ui` 는 뺐다(선언만 있고 동작이 없었다). 공식 OpenID 적합성 시험은 동결 때 한다 — 지금은 프로필의 요청을 대조하는 프로브(`scripts/dev/oidc-conformance-probe.py`)가 CI 에서 돈다. 기능별 현황과 결정이 필요한 것은 `docs/status-report.md`(2026-12-08 중간 점검)와 `docs/oidc-issuer-design.md` §11, 진행 기록은 `docs/post-1.0-plan.md` §9.
- **검증의 무게(2026-12-08 사용자 지시)**: 토큰을 너무 많이 쓰고 너무 오래 걸린다 — 중요한 실행이 아니면 넘긴다. 리허설은 건너뛴다. AI 의 해석(사용자가 거두면 지운다): PR 마다의 변이 점검과 반복 리허설은 하지 않고 테스트(push 훅)와 CI 로 간다. 긴 대기는 백그라운드로 걸고 진행 보고는 짧게 한다.
- **모델과 워크플로우(2026-12-11 사용자 지시)**: 워크플로우(여러 에이전트)는 AI 가 필요하다고 볼 때 쓴다 — 규모는 small. 더 크게 써야 하면 먼저 묻는다(사용자가 확인해 준다). 사용자가 요청하면 수를 늘린다. AI 의 해석(사용자가 거두면 지운다): 넓은 검색은 Haiku · Sonnet 서브에이전트에, 문서 재작성(7단계의 매뉴얼 · 증적)은 Sonnet 서브에이전트에 맡기고 주 모델이 검토한다. 코드 수정과 보안 점검의 판정은 주 모델이 한다. 파일 몇 개 보는 일은 맡기지 않는다(맡기는 비용이 더 크다).
- **2.0 개발 동안 GS 증적 문서를 갱신하지 않는다**: 시험 항목표의 실행 결과 열, `docs/certification/configuration-management.md`, 월간 취약점 점검 문서. 2.0 동결 때 한 번에 다시 만든다. CI 초록·테스트·`CHANGELOG.md`·ADR·플랜 §9 진행 기록은 그대로 지킨다.

## 문서 구조

```
README.md                          # 루트 개요
docs/README.md                     # 문서 인덱스
idem-sdk-java/README.md       # SDK 사용 가이드
idem-sdk-java/CHANGELOG.md    # SDK 변경 이력
wiki/ops/                          # 운영 문서
wiki/deliverables/                 # 산출물 목록
```
