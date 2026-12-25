# Idem — 회원통합·연합인가 플랫폼 (integration-sso)

[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)

**Idem(아이뎀)** 은 이기종 회원원장을 가진 여러 기관(테넌트)의 회원을 동일인 기준으로 하나로 묶고, 기관에는 가명 ID만 전달하며, 연합 인가(역할·권한)와 세션 핸드오프를 제공하는 **IdP 위에 얹는 통합 계층** 입니다. 표준 OIDC 의 발급자(Provider)로도 동작합니다.
첫 적용 사례는 중소벤처기업부 유관기관 통합회원(중기원패스, OnePass)이며, 저장소는 2026-09-04 **Idem** 으로 개명되었습니다 — 개명 범위·매핑·미변경 항목은 [`docs/naming.md`](docs/naming.md) 참조.

> 2.0 동결 문서(PR-2.0-4c 에서 다시 쓰고 PR-2.0-4d 에서 2.0.0 으로 올렸습니다 — 2026-12-25). **빌드 버전은 2.0.0 입니다.** 태그 `v2.0.0` 은 아직 없습니다(사용자가 만듭니다). 2.0.0 은 새 설치만 지원합니다 — 1.x 에서 올리는 길은 없습니다.

| 모듈 | 역할 | 포트 |
|---|---|---|
| `idem-gate` | 인증 관문 — **표준 OIDC 발급 엔진**(인가 · 토큰 · 서명 키 · 로그아웃 · Back-Channel Logout 송신), 인증 결과 원장 | 8081 |
| `idem-registry` | 회원 원장 — 골든 레코드, 가명 ID(DI), 동의, 탈퇴 | 8082 |
| `idem-hub` | 오케스트레이션 — **로그인 프런트**, 세션 핸드오프(Handoff), 정책, 프로비저닝(웹훅 · SCIM), 감사, KMS, 본인인증 SPI, 이용자 계정(아이디 · 비밀번호) | 8083 |
| `idem-authz` | 연합 인가 — 역할 원장(SoR), SCIM 2.0 Groups, 만료·회수 전파 | 8086 |
| `idem-relay` | Transactional Outbox 분산 릴레이 배치 (ShedLock) — Kafka 를 켠 구성 전용 | 8090 |
| `idem-console-admin` | 관리 콘솔 (React + Vite, Gradle 밖) — 관리자 로그인(2단계) · 서비스 온보딩 · OIDC client · 이용자 계정 · 감사 · 관리자 관리 | 3001 |
| `editions/idem-kr-hub` · `editions/idem-kr-registry` | KR 에디션 부트 모듈 — 코어 + SMES 회원 개념(CI 조회·기업인증·회원전환·회원조회·기업회원). `IDEM_EDITION=kr` | 8083 · 8082 |
| `editions/idem-kr-portal` | KR 에디션 회원 포털(React SPA) — **2.0.0 의 설치본 · 지원 범위 밖**(코드만 남긴다) | — |
| `plugins/idem-plugin-*` | 본인확인 플러그인 — Mock(검증용, 운영 금지) · NICE/OACX · Any-ID. 벤더 SDK 는 저장소에 없다 | — |
| `idem-sdk-java` | 서비스(기관)측 Java 8+ SDK — 핸드오프 티켓 검증, HMAC | — |
| `idem-tenant-sample` | 참조 서비스 앱 (PoC·E2E용) | 8084 |
| `idem-common` | 공통 라이브러리 — SPI · 이벤트 · 오류 코드 · KMS 클라이언트 | — |

> **현재 버전**: **v2.0.0** (2026-12-05) — Keycloak 을 쓰는 마지막 판(체크포인트)입니다. 설치본의 Keycloak 환경변수 계약 변경, 26.8.2 관리 API 강화 대응, 설치 realm 정리, `snappy-java` 1.1.10.12. Idem 의 API · DB 스키마 변경은 없습니다.
> **개발 중(2.0)**: Keycloak 을 빼고 gate 가 OIDC 발급 엔진이 됩니다(ADR-016). **main 에는 Keycloak 이 없습니다**(코드 · 설치본 · CI). **2.0 은 새 설치만 지원**합니다 — 1.x 에서 올리는 길(업그레이드 · 이관 · 구 이름 호환)이 없습니다. 순서와 진행은 [`docs/post-1.0-plan.md`](docs/post-1.0-plan.md) §0.2 · §6 · §9, 변경 전체는 [`CHANGELOG.md`](CHANGELOG.md) `[Unreleased]`.
> **설치**: [`docs/install.md`](docs/install.md)(compose) · [`infra/helm/idem/README.md`](infra/helm/idem/README.md)(Helm) · 입력값 [`docs/install-inputs.md`](docs/install-inputs.md). 매뉴얼 [`docs/manuals/`](docs/manuals/README.md)(설치 · 관리자 · 사용자 · 제품 설명서 · 시험 항목 · 성능 보고서).
> **에디션**: core(Idem SSO + IM) · kr(코어 + KR 에디션 — SMES 회원 · NICE/Any-ID 플러그인). 설치본의 `IDEM_EDITION` / Helm 의 `global.edition` 으로 고르고 이미지 태그는 `<tag>-<edition>`(hub · registry).
> **문서 안내**: [`docs/README.md`](docs/README.md)

---

## 목차

1. [무엇을 하는가](#무엇을-하는가)
2. [아키텍처 (2.0)](#아키텍처-20)
3. [로그인 · 로그아웃](#로그인--로그아웃)
4. [연합 인가](#연합-인가)
5. [에디션](#에디션)
6. [기술 스택](#기술-스택)
7. [빠른 시작](#빠른-시작)
8. [보안 요점](#보안-요점)
9. [문서 안내](#문서-안내)
10. [버전 히스토리](#버전-히스토리)
11. [라이선스](#라이선스)

---

## 무엇을 하는가

서비스(기관)가 Idem 에 붙는 길은 둘이다. 서비스는 **서비스 프로파일**(관리 콘솔 · 관리 API `/api/v1/admin/services/**`)로 등록하며 프로파일이 곧 연동 설정이다.

| 길 | 프로파일의 `protocol.type` | 설명 |
|---|---|---|
| **표준 OIDC** | `OIDC_RP` | Authorization Code + PKCE(S256). gate 가 발급자다 — client_id 는 서비스 코드, client secret 은 관리 API 가 1회 보여 준다. PKCE 는 기본으로 필수이고 서비스별로 끌 수 있다(`protocol.oidc.requirePkce=false`). scope 는 `openid` · `profile`. Discovery 는 `{gate}/.well-known/openid-configuration` |
| **Handoff** | `DIRECT`(그 밖에 `BRIDGE` · `APACHE_GATE` · `INTERNAL_SSO`) | 서비스가 사용자를 hub 의 로그인 프런트(`/api/v1/handoff/login`)로 보내고, 돌아온 콜백의 티켓을 서버 간 `verify` 로 확인한다. Java 서비스는 `idem-sdk-java` 를 쓴다 |

두 길 모두 **hub 로그인 프런트 하나**를 지난다. 인증 수단은 본인확인 SPI(Mock · NICE/OACX · Any-ID 플러그인)와 이용자용 아이디 · 비밀번호(`LOCAL_PASSWORD`)다. 정책(인증 수준 · 동의 · 할당 · 세션 한도)은 토큰이나 티켓이 나가기 **전에** hub 가 판정한다.

---

## 아키텍처 (2.0)

설계의 정본은 [`docs/oidc-issuer-design.md`](docs/oidc-issuer-design.md), 결정은 [`wiki/adr/ADR-016-own-oidc-provider.md`](wiki/adr/ADR-016-own-oidc-provider.md).

```
 서비스(RP) ──① /oauth2/authorize──▶ gate (발급 엔진) ──② 로그인 요청 등록(내부 API)──▶ hub
    ▲                                  │                                                  │
    │                                  └──③ 302 ─────────────▶ hub 로그인 프런트 ◀────────┘
    │                                                           인증 수단 · 동의 · 세션 · 정책(PolicyEngine)
    │                                  ┌──④ 302 callback?tx&code ───────┘
    │                                  ▼
    └──⑥ redirect_uri?code&state── gate ──⑤ 1회용 코드 → 로그인 결과(내부 API)──▶ hub
 서비스 ──⑦ /oauth2/token──▶ gate (ID 토큰 · 액세스 토큰 · refresh 토큰)         registry(사람) · authz(할당)
```

```
 외부망   브라우저 · 서비스(기관) 시스템 · 본인확인 제공자(NICE · Any-ID 등)
 ─────────────────────────────────────────────────────────────────────────────
 공개 경로   gate :8081 (/oauth2/* · /.well-known/* · /userinfo · /connect/logout)
            hub  :8083 (/api/v1/handoff/* 로그인 · 로그아웃 프런트, 서비스용 API)
 관리 경로   idem-console-admin :3001 (nginx 가 /api/v1/admin → hub 로 같은 출처 전달)
 ─────────────────────────────────────────────────────────────────────────────
 내부망   hub  — 정책 · 세션 · 감사 · 웹훅/SCIM 발송 · KMS      gate — 서명 키(KMS 봉인) · 인가 상태
          registry :8082 (회원 원장)      authz :8086 (역할 · 할당)
          PostgreSQL 16 (DB `idem` — 스키마 idem_hub · idem_gate · idem_registry · idem_authz)
          Redis (세션 · 로그인 왕복 · 요청 한도)      Kafka 는 선택(기본은 DB 아웃박스)
```

- **gate** 는 세션을 갖지 않는다. 인가 요청마다 hub 를 한 번 다녀오고, hub 가 정책을 지난 로그인 결과를 1회용 코드로 돌려준다.
- **내부 API**(gate ↔ hub)는 내부 서명(v2 — 요청을 묶는다)으로 보호하고, 공개 경로에는 내놓지 않는다.
- 서명 키는 gate 의 키 레지스트리에 KMS 로 봉인해 두고 회전한다. 토큰 값은 DB 에 해시로만 둔다.
- **Kafka 는 필요 없다**(`IDEM_KAFKA_ENABLED=false` 가 설치본 기본). `idem-relay` 는 Kafka 를 켠 구성에서만 쓴다.

---

## 로그인 · 로그아웃

| 무엇 | 동작 |
|---|---|
| 로그인 화면 | hub 의 로그인 프런트 하나(`/api/v1/handoff/login`) — 표준 OIDC 도 Handoff 도 같은 화면을 지난다 |
| 이용자 계정 | 인증 수단 `LOCAL_PASSWORD`. 관리 콘솔의 "이용자 계정"에서 관리자가 만든다. 임시 비밀번호 → 첫 로그인에서 변경, 2단계(TOTP), 잠금. 2단계는 관리자가 연 기간(`IDEM_HUB_LOCAL_ONBOARDING_HOURS`, 기본 168시간) 안에서만 스스로 등록한다 |
| 단일 로그아웃 | hub 의 세션 종료가 gate 의 토큰 회수와 RP 통지로 이어진다 |
| RP 가 시작하는 로그아웃 | `{gate}/connect/logout` → hub 의 로그아웃 프런트 |
| Back-Channel Logout | 세션이 끝나면 gate 가 그 세션으로 토큰을 받아 간 RP 에 로그아웃 토큰을 보낸다 |
| 서비스의 세션 한도 | 프로파일의 `policy.session` 은 **그 서비스의 판정에만** 쓴다 — Idem 의 로그인 세션을 조이거나 끝내지 않는다 |

관리자 로그인(콘솔)은 별도 모듈이다 — [`docs/admin-auth.md`](docs/admin-auth.md).

---

## 연합 인가

`idem-authz` 가 서비스(기관)별 역할 카탈로그와 사용자 할당의 원장이다. 할당은 직접 부여 · 그룹 · 속성 규칙으로 하고 한시(만료) 권한을 둘 수 있다. 할당의 변경(부여 · 회수 · 만료)은 아웃박스를 거쳐 전파된다. authz 는 SCIM 2.0 Groups 를 받고, 서비스로 보내는 SCIM 아웃바운드도 hub 에 있다. 설계 · API 는 [`docs/sso-agency-developer-guide.md`](docs/sso-agency-developer-guide.md), 설치 · 운영은 [`docs/sso-agency-operations-guide.md`](docs/sso-agency-operations-guide.md).

---

## 에디션

코어는 에디션을 모른다 — 에디션이 코어를 의존한다. SMES 회원 개념은 KR 에디션(`editions/`)에만 있다.

| 에디션 | 내용 |
|---|---|
| core | Idem SSO + IM. 회원 개념 없음 |
| kr | 코어 + KR hub/registry 확장(CI 조회 · 기업인증 · 회원전환 · 기업회원) + NICE/Any-ID 플러그인. 회원 포털은 **2.0.0 에 없다** — 가입 · 찾기 · 탈퇴 같은 회원 셀프서비스는 2.1 이후 |

KR 회원 이관 도구는 [`scripts/kr-member-import`](scripts/kr-member-import).

---

## 기술 스택

| 영역 | 내용 |
|---|---|
| 언어 · 런타임 | Java 21 (SDK 는 Java 8+) |
| 프레임워크 | Spring Boot 4.2.0 · Jackson 3 · Spring Security(gate 의 authorization server) |
| 빌드 | Gradle 9.5.0 멀티모듈 (관리 콘솔 `idem-console-admin` 은 npm · Vite — Gradle 밖) |
| 데이터 | PostgreSQL 16 (Flyway) · Redis |
| 메시징 | 아웃박스(DB 폴링)가 기본. Apache Kafka 는 선택 |
| 관리 콘솔 | React 19 · TypeScript · Vite |
| 설치 | compose 단일 설치본(`infra/docker/compose.install.yml`) · Helm 차트(`infra/helm/idem`) · 오프라인 번들 — 같은 입력값 계약 |
| 테스트 · CI | JUnit 5 · Testcontainers(로컬 push 전) · k6 · GitHub Actions(PR 게이트) |

---

## 빠른 시작

**설치해서 써 보려면** [`docs/install.md`](docs/install.md) — compose 하나로 PostgreSQL · Redis · gate · hub · registry · authz · 관리 콘솔을 올리고 로그인 흐름까지 확인한다. 입력값 목록은 [`docs/install-inputs.md`](docs/install-inputs.md), K8s 는 [`infra/helm/idem/README.md`](infra/helm/idem/README.md).

**개발하려면**:

```bash
git clone https://github.com/HipsterMIN/integration-sso.git && cd integration-sso
scripts/dev/install-git-hooks.sh        # 로컬 1회 — pre-commit(docs-lint · Spotless) · pre-push(변경 모듈 테스트)
./gradlew build -x test --no-daemon     # 첫 빌드
./gradlew :idem-hub:test                # 모듈 단위 테스트 (통합 테스트는 push 훅이 Docker 가 있을 때 돌린다)
```

- 개발 브랜치는 `shipster`, 대상은 `main` 이다. 작업 순서 · 훅 · 건너뛰기 옵션은 [`docs/local-dev-workflow.md`](docs/local-dev-workflow.md), 규칙은 [`CLAUDE.md`](CLAUDE.md).
- 관리 콘솔: `cd idem-console-admin && npm ci && npm run dev`.
- 서비스(기관) 연동 개발: [`docs/sso-agency-developer-guide.md`](docs/sso-agency-developer-guide.md) · [`docs/onboarding-guide.md`](docs/onboarding-guide.md) · Java SDK [`idem-sdk-java/README.md`](idem-sdk-java/README.md).
- 레거시 WAS 용 Java 에이전트와 WAS 테스트베드는 1.1(2026-09-29)에 이 저장소 밖의 별도 저장소로 분리했다.

---

## 보안 요점

- 서비스(기관)는 외부망에 있다 — Idem 의 공개 API(HTTPS)만 쓰고 내부 Kafka · DB 에 닿지 않는다.
- 서비스에는 가명 ID 만 전달한다. CI(연계정보) 등 식별자는 registry 에서 암호화(AES-256-GCM, 키 버전 관리)해 보관한다.
- 암호 연산은 `CryptoProvider` 하나를 거친다(KMS: 로컬 마스터 키 · Vault 등 — `docs/install-inputs.md`). 비밀 값은 저장소에 없고 설치 입력값(`install.env` · Helm Secret)으로만 주입한다.
- 감사 기록은 변경 불가다(코드 가드 테스트가 막는다). 감사 이상 탐지(관찰 모드)와 WAL 폴백이 있다 — [`docs/audit-anomaly.md`](docs/audit-anomaly.md).
- 관리 API 는 관리자 세션 + 2단계 뒤에 있다. Helm 의 Ingress 는 host 마다 하나이고 공개 host 에는 공개 경로만 내며, compose 의 호스트 포트는 127.0.0.1 에만 열린다.
- 취약점 신고는 [`SECURITY.md`](SECURITY.md). 점검 기록: 적대적 점검 [`docs/analysis/adversarial-review-2.0.md`](docs/analysis/adversarial-review-2.0.md)(4차), 의존성 · 이미지 점검 [`docs/certification/`](docs/certification/).

---

## 문서 안내

전체 카탈로그는 [`docs/README.md`](docs/README.md), 위키는 [`wiki/INDEX.md`](wiki/INDEX.md).

| 하려는 일 | 문서 |
|---|---|
| 설치 · 운영 전환 | [`docs/install.md`](docs/install.md) · [`docs/install-inputs.md`](docs/install-inputs.md) · [`infra/helm/idem/README.md`](infra/helm/idem/README.md) · [`docs/manuals/installation-manual.md`](docs/manuals/installation-manual.md) |
| 관리 콘솔 · 관리자 인증 | [`docs/manuals/administrator-manual.md`](docs/manuals/administrator-manual.md) · [`docs/admin-auth.md`](docs/admin-auth.md) |
| 이용자 화면 | [`docs/manuals/user-manual.md`](docs/manuals/user-manual.md) |
| 제품 범위 · 계약 | [`docs/manuals/product-spec.md`](docs/manuals/product-spec.md) |
| 서비스(기관) 연동 | [`docs/sso-agency-integration-guide.md`](docs/sso-agency-integration-guide.md) · [`docs/sso-agency-developer-guide.md`](docs/sso-agency-developer-guide.md) · [`docs/sso-agency-operations-guide.md`](docs/sso-agency-operations-guide.md) · [`docs/onboarding-guide.md`](docs/onboarding-guide.md) |
| 발급 엔진 설계 | [`docs/oidc-issuer-design.md`](docs/oidc-issuer-design.md) · [`wiki/adr/ADR-016-own-oidc-provider.md`](wiki/adr/ADR-016-own-oidc-provider.md) |
| 이름 · 경로 대응(1.x → 2.0) | [`docs/naming.md`](docs/naming.md) |
| 기능별 현황 · 남은 일 | [`docs/status-report.md`](docs/status-report.md) · [`docs/post-1.0-plan.md`](docs/post-1.0-plan.md) |
| 시험 · 인증(GS) | [`docs/manuals/test-items.md`](docs/manuals/test-items.md) · [`docs/manuals/performance-report.md`](docs/manuals/performance-report.md) · [`docs/certification/gs-kickoff.md`](docs/certification/gs-kickoff.md) · [`docs/certification/configuration-management.md`](docs/certification/configuration-management.md) |
| 요구사항 체크리스트 | [`docs/requirements-checklist.md`](docs/requirements-checklist.md) |
| 아키텍처 결정(ADR) | [`wiki/adr/`](wiki/adr/README.md) |
| 변경 이력 | [`CHANGELOG.md`](CHANGELOG.md) · SDK [`idem-sdk-java/CHANGELOG.md`](idem-sdk-java/CHANGELOG.md) |

---

## 버전 히스토리

릴리스별 한두 줄 요약이다. **자세한 내용은 [`CHANGELOG.md`](CHANGELOG.md)** (1.0 이후의 PR 단위 기록은 [`docs/certification/configuration-management.md`](docs/certification/configuration-management.md) §1.2).

| 버전 | 요약 |
|---|---|
| **2.0.0** | 2026-12-25, #297~#349 + 동결 PR. **Keycloak 제거 — gate 가 발급 엔진.** Spring Boot 4.2 · Jackson 3, 자체 OIDC 발급 엔진(인가 · 토큰 · 서명 키 · 인가 상태 · 로그인 위임 · 로그아웃 · Back-Channel Logout · 감사 · 요청 한도), 이용자용 아이디 · 비밀번호, 오류 코드 접두 · 관리 API 경로 개명, 1.x 호환 계층 제거, 4차 적대적 점검과 수리(fix-8 ~ fix-17), 재시험(시험 항목 95 — 실패 0) · 성능 측정 · 취약점 점검 3회차. **새 설치만 지원** |
| **1.2.0** | 2026-12-05, #292~#298. Keycloak 을 쓰는 마지막 판 — Keycloak 24.0 → 26.8.2, 설치 realm 정리, `snappy-java` 보안 패치, 방향 전환 기록(ADR-016) |
| 1.1.1 ~ 1.1.7 | 2026-10, #261~#288. 시험 준비와 패치 — 오프라인 설치본 · 백업과 복구, 웹훅 서명 비밀 관리 API, docs-lint, 성능 보고(k6), 시험 항목 자동화, 감사 유실 결함 2건 · Keycloak 중계 로그인 결함 5건 · 이미지 · 프런트엔드 취약점 패치 |
| 1.1.0 | 2026-10-08, #251~#259. 기능 공백 8건 — 코어 로그인 프런트(Handoff 의 브라우저 진입), SCIM 2.0 아웃바운드, 동의 카탈로그, 감사 이상 탐지, AI 운영 보조(선택), 감사 WAL 폴백 · 규칙 할당, 할당 변경 전파 |
| 1.0.1 | 2026-09-26. 3차 적대적 점검의 후속 — 보안 · 설치본 수리 |
| 1.0.0 | 2026-09-26. **1.0 동결** — 개명 완료(Idem), 설치본(compose · Helm) · 에디션, 매뉴얼 4종 · GS 착수 문서 |
| 0.9 ~ 0.8 (연합 인가) | 2026-05 ~ 09. 연합 인가 평면 신설(`idem-authz`) · 인가 이벤트 전파, 경계 영역 보안 강화(α-1~3), KMS 안전망 · Handoff 무결성 |
| 0.8.x ~ 0.1 (SSO · 회원 전환 · 운영 고도화) | 2026-05 이전. 유관기관 SSO · 회원 전환 보안, SLO FE, Feature Flag, NICE/OACX 본인인증, 분산 락 · Resilience4j · OTel, AES 키 로테이션 · 모니터링, UUID v7, P0~P2 보안 · 개인정보 파기 |

0.x 시절의 모듈 이름은 당시의 것이다(Q-Sign = `idem-gate`, Q-IM = `idem-registry`, IdO = `idem-hub`, Q-Authz = `idem-authz`) — 대응표는 [`docs/naming.md`](docs/naming.md). 옛 Sprint 별 완료 현황 · 옛 구조 설명은 이 README 에서 걷어냈고 `CHANGELOG.md` 와 `docs/_archive/` 에 있다.

---

## 라이선스

Idem 은 [Apache License 2.0](LICENSE) 으로 배포됩니다. 제3자 구성요소 고지는 [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md), 저작권 고지는 [`NOTICE`](NOTICE) 를 보십시오.
KR 에디션 회원 포털의 프런트엔드(`editions/idem-kr-portal` — 2.0.0 의 설치본 · 배포물 밖)는 SigNoz 프런트엔드(MIT)에서 파생했습니다. 관리 콘솔(`idem-console-admin`)은 그렇지 않습니다. 벤더 SDK(NICE · OACX · Any-ID)는 이 저장소에 포함되지 않으며 각 사업자 조건을 따릅니다.
보안 취약점 신고는 [`SECURITY.md`](SECURITY.md), 기여 안내는 [`CONTRIBUTING.md`](CONTRIBUTING.md) 를 보십시오.
