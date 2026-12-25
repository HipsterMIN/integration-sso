# Idem 2.0 제품 설명서

> 2.0 동결 문서(PR-2.0-4c 에서 다시 썼고 PR-2.0-4d, 2026-12-25 에 재시험 · 화면 캡처 · 성능 측정을 반영했다). 이 문서는 코드와 `CHANGELOG.md` 를 읽고 쓴 것에 그 결과를 더한 것이다. 재시험과 측정은 샌드박스 한 호스트의 boot jar 로 했고 `docker compose up` 으로 올린 것이 아니다 — 확인하지 못한 것은 §6.3 에 남겼다.

> 대상: 시험원(GS)·구매 담당. **제품이 무엇을 하고, 무엇으로 이루어졌고, 어디서 도는가.** 기능별 시험은 `test-items.md`, 설치는 `installation-manual.md`.

## 1. 제품 개요

**Idem(아이뎀)** 은 여러 기관(테넌트)의 회원을 동일인 기준으로 하나로 묶고, 기관 서비스에는 표준 OIDC 또는 1회용 암호화 티켓(Handoff)으로 로그인 결과를 전달하며, 역할·할당 기반의 연합 인가를 제공하는 **회원통합·연합인가 플랫폼**이다. 2.0 은 표준 OIDC 의 발급을 제품 안(`idem-gate`)에서 한다 — 외부 인증 서버(Keycloak)를 쓰지 않는다. 어느 운영기관이든 설치할 수 있고, 연동기관의 요구는 코드 수정 없이 **서비스 프로파일(설정)** 로, 그 밖은 플러그인으로 수용한다.

| 항목 | 값 |
|---|---|
| 제품명 / 버전 | Idem 2.0.0 (태그 `v2.0.0` — 사용자가 만들며 **아직 없다**. 빌드 버전 2.0.0, 2026-12-25. 직전 출시는 1.2.0, Keycloak 을 쓰는 마지막 판) — **이 문서는 2.0.0 동결의 코드 상태를 적는다** |
| 라이선스 | Apache-2.0 (저장소 공개) |
| 에디션 | **core** — Idem SSO + Idem IM · **kr** — 코어 + KR 에디션(SMES 회원 개념·NICE/Any-ID 본인확인 플러그인). 에디션은 설치 입력값 `IDEM_EDITION`(Helm 은 `global.edition`)이 정하고 hub · registry 의 이미지와 플러그인만 다르다. KR 회원 포털은 2.0.0 의 설치본에 없다(§6) |
| 제품 구성 | 제품 1 Idem SSO(`idem-gate`·`idem-hub`) · 제품 2 Idem IM(`idem-registry`·`idem-authz`) · 관리 콘솔 · 기관 연동 도구(SDK·참조 앱) |
| 설치 | 새 설치만 지원한다. 1.x 에서 올리는 길(업그레이드 · 이관 · 구 이름 호환)이 없다 |

2.0 에서 달라진 것(1.x 와의 차이): 표준 OIDC 의 발급 엔진이 gate 로 들어왔다 · 로그인 화면이 hub 의 로그인 프런트 하나다 · 이용자용 아이디·비밀번호(2단계 포함)가 코어에 있다 · 오류 코드의 접두가 모듈 이름이다(`E-HUB-…` · `E-GATE-…` · `E-REGISTRY-…` · `E-AUTHZ-…`, 번호는 1.x 와 같다) · 관리 API 의 기관 경로는 `/api/v1/admin/services/**` 다. 근거는 `wiki/adr/ADR-016-own-oidc-provider.md`, `docs/oidc-issuer-design.md`, `docs/naming.md`.

## 2. 기능 목록

기능 번호(F1 …)는 `test-items.md` 가 가리킨다 — 1.x 와 같은 번호를 쓰고, 2.0 에서 새로 생긴 기능은 뒤 번호(F26 …)로 더했다.

### 2.1 인증·SSO (Idem SSO)

| # | 기능 | 설명 | 위치 |
|---|---|---|---|
| F1 | 표준 OIDC 제공(OIDC_RP) | **gate 가 OIDC Provider 다**(Spring Security authorization server). issuer 는 gate 의 공개 주소(경로 없이, `IDEM_PUBLIC_URL_GATE`), Discovery 는 `{gate}/.well-known/openid-configuration`. Authorization Code 흐름 + PKCE(S256 — 기본은 필수, 서비스별로 `protocol.oidc.requirePkce=false` 로 끌 수 있다). scope 는 `openid` · `profile`. 엔드포인트: `/oauth2/authorize` · `/oauth2/token` · `/oauth2/jwks` · `/userinfo` · `/oauth2/introspect` · `/oauth2/revoke` · `/connect/logout`. client 는 서비스 프로파일 그 자체다(client_id = 서비스 코드, secret 은 관리 API 가 한 번 보여 주고 해시만 보관 · 회전 시 옛 secret 을 겹쳐 받는 기간 0~7일). 토큰: 액세스 5분 · ID 토큰 30분 · refresh 는 쓸 때마다 바뀌고(회전) 세션이 끝나면 끝난다. 토큰 값은 DB 에 저장하지 않고 해시로만 찾는다. 서명은 RS256, 키는 KMS 로 봉인하고 회전한다. refresh · userinfo 는 hub 에 다시 묻는다(정책 판정). `sub` 는 서비스별 가명이 기본이다(`PAIRWISE_HMAC`) | gate(발급) + hub(로그인 · 정책 판정) |
| F2 | Handoff(1회용 암호화 티켓) | AES-256-GCM + HMAC 서명, 60초·1회 소비, 기관 서버가 `POST /api/v1/handoff/verify` 로 검증(기관 API 키). 브라우저 진입은 로그인 프런트 `GET /api/v1/handoff/login?service=&callback=&state=` — 로그인·발급 뒤 `callback?ticketId=` 로 복귀, 기관 키는 브라우저에 없다. 연동 방식은 `DIRECT` · `BRIDGE` · `APACHE_GATE` · `INTERNAL_SSO` 넷이다 | hub |
| F3 | 본인확인 브로커(SPI) | `IdentityVerificationProvider` 플러그인 — Mock(설치 검증), KR: NICE OACX·Any-ID. 직접 브로커(Any-ID 등)는 끝나면 로그인 프런트로 돌아온다. **외부 OIDC · 소셜 사업자 중계는 2.0 에서 없어졌다**(Keycloak 과 함께) — 2.1 후보 | hub + plugins |
| F4 | 인증 수준 L1/L2/L3 | 서비스 프로파일 `policy.minAuthLevel`, 재인증 규칙(`prompt=login` · `max_age` · `acr_values`) | hub PolicyEngine |
| F5 | 세션·로그아웃 | 세션은 hub 의 로그인 세션 하나다(유휴 30분 · 절대 8시간 — 설치본 기본값). 로그아웃은 셋이다: ① **hub 의 단일 로그아웃**(세션 종료 → 연동 서비스에 알림 — Handoff 는 웹훅, OIDC 는 gate 가 토큰을 끊는다) ② **RP 가 시작하는 로그아웃**(`{gate}/connect/logout?id_token_hint&client_id&post_logout_redirect_uri&state` → hub 의 로그아웃 프런트가 그 브라우저의 세션을 끝낸다. 돌아갈 주소는 프로파일에 등록된 것과 글자까지 같아야 한다) ③ **OIDC Back-Channel Logout 송신**(gate 가 그 세션으로 토큰을 받아 간 모든 client 에 로그아웃 토큰을 보낸다 — 실패하면 간격을 늘려 다시, 24시간 뒤 포기하고 감사에 남긴다). 서비스의 세션 한도(`policy.session`)는 그 서비스의 판정에만 쓴다 — Idem 의 로그인 세션을 조이거나 끝내지 않는다 | gate·hub |
| F6 | 기관 간 SSO(CAST) | Ed25519 서명 토큰으로 A기관 → B기관 재로그인 없이 이동, 원자 소비 | hub |
| F7 | 레거시 WAS 연동 | `idem-sdk-java`(Java 8+, 의존성 0 — 게이트웨이·상태 조회) · 콜백 서블릿 + Handoff verify. 에이전트(`idem-agent`, -javaagent)는 별도 저장소의 것이고 이 제품의 연동 수단이 아니다 | 도구 |

### 2.2 통합 회원(Idem IM)

| # | 기능 | 설명 |
|---|---|---|
| F8 | 동일인 식별·골든 레코드 | 주체 스킴(CI/EMAIL/PHONE/EXTERNAL_SUB/PLATFORM_ID)별 identifierHash 로 registerOrGet, 상태(ACTIVE/SUSPENDED/WITHDRAWAL_SCHEDULED/WITHDRAWN) |
| F9 | 기관별 가명 식별자 | `PAIRWISE_HMAC`(기본) — 기관 간 결합 불가. CI 는 registry 밖으로 나가지 않는다 |
| F10 | 속성 카탈로그·마스킹·매핑 | 프로파일 `identity.attributes/attributeMapping`, 필수 속성 없으면 거부(E-HUB-114). 표준 OIDC 의 토큰에는 `sub` 와 `idem_*` 클레임만 나가고 프로파일의 속성은 Handoff 에서만 전달된다(§6) |
| F11 | 탈퇴·파기·보존 | 즉시/예약/기관요청/관리자 탈퇴, 개인정보 파기 스케줄, 상태 이력 |
| F12 | 상태변경 전파 | 아웃박스 → 이벤트 피드(DB 폴링, Kafka 없음) / 웹훅(서명) / SCIM 2.0 아웃바운드(서비스별 opt-in `protocol.scim` — 할당·역할·상태 변경을 기관 SCIM 서버의 Users·Groups 로 반영, 전체 동기화 관리 API). Kafka 를 켠 구성은 2.0 에서 검증하지 않았다(§6) |
| F13 | KR: 기업회원·CI 조회·회원전환 | `biz_member`, `/api/v1/internal/member/lookup-by-ci`, 회원전환 API. **회원 포털(화면)은 2.0.0 의 설치본에 없다** — 회원전환의 화면도 포털에 있었으므로 2.0.0 에는 API 만 있다(§6) |

### 2.3 연합 인가(Idem AuthZ)

| # | 기능 | 설명 |
|---|---|---|
| F14 | 역할 원장·할당 | 사용자·그룹 ↔ 서비스 할당, 앱 역할, 만료·회수. 규칙 할당 — `GROUP`(다른 서비스 역할 보유)·`ATTRIBUTE`(인증수준·제공자) 조건이 로그인 시점에 할당을 실체화(`source=RULE`), 규칙 비활성화 시 즉시 회수. SCIM 2.0 Groups 인바운드(`/scim/v2/Groups`, authz, 내부 키) |
| F15 | 정책 판정 | 프로파일 `policy.assignment`(required/selfSignup) — 미할당 거부(E-HUB-120) 또는 GUEST |
| F16 | 클레임 전달 | 역할을 OIDC 클레임(`idem_*`)·Handoff 어설션으로. 할당·역할 변경은 기관 웹훅 `ASSIGNMENT_CHANGED` 로 전파(authz 아웃박스 피드 → hub 폴러) |

### 2.4 관리·운영

| # | 기능 | 설명 |
|---|---|---|
| F17 | 관리자 인증·인가 | 자체 계정 + TOTP 2단계, 역할 3종(SYSTEM_ADMIN/POLICY_ADMIN/AUDITOR), 테넌트 범위, 잠금(5회/15분), 비밀번호 정책, CSRF 헤더 |
| F18 | 관리 콘솔 | 서비스 목록·프로파일 폼(스키마 기반)·OIDC client(issuer · client_id · secret 발급 · 회전 · 상태)·정책 시뮬레이션·테넌트·관리자·감사 검색. 기관 목록 서버 페이징(50/최대 200)·검색, 할당 관리(사용자 할당·해제, 역할 카탈로그·생성, 사용자별 역할 부여·회수 — idem-authz 위임, 감사 `ASSIGNMENT_*`·`ROLE_*`), 2단계 등록 QR(브라우저 안에서 생성), **이용자 계정**(F26) |
| F19 | 감사 | 감사 행(분류·행위·행위자·기관·결과·상관관계 ID) — API 로는 추가·검색만(수정·삭제 API 없음; 발행 표시 컬럼만 내부 갱신), 검색 API. DB 저장 실패 시 로컬 WAL 에 남겼다가 재삽입(유실 시 `audit.lost.total`). gate 의 사건(토큰 발급 · client 인증 실패 · 토큰 요청의 거절 · refresh 재사용 · 폐기 · Back-Channel 배달의 결과)도 hub 의 감사로 보내 감사 기록은 한 곳이다 |
| F20 | 보안 기본값 | 내부 API 키·**내부 서명 v2**(gate ↔ hub — 받는 쪽·메서드·경로·시각·1회용 값·본문의 해시를 묶고 같은 요청은 한 번만 받는다)·요청 한도(주소당 · 기관당 TPS·일 — 발급 엔드포인트와 로그인·로그아웃 프런트 포함)·보안 헤더·fail-secure(필수 키 없으면 기동 거부, 의존 장애 시 거부). 로그인 프런트의 요청은 그것을 시작한 브라우저에 묶는다. 기관 웹훅 서명 비밀은 KMS 봉인 저장 + 회전 API(원문 1회 노출, 지문만 조회) |
| F21 | 암호 | `CryptoProvider` SPI(교체 가능), AES-256-GCM·HMAC-SHA256·Ed25519·RS256·SHA-256, 키 버전·로테이션, KMS(`local` · Vault Transit · NHN — compose 는 로컬 마스터 키로 고정, Vault 는 Helm 에서) |
| F22 | 관측 | `/actuator/health`(liveness·readiness), Prometheus 지표(`slo.*`·`personal.data.*`·`idem.kms.healthy`·`idem.outbox.*`; 관리 포트; hub·gate·registry·authz 네 앱 모두 `/actuator/prometheus`), OTel 추적(선택) |
| F23 | AI 운영 보조 (선택) | 관리 콘솔: 자연어 → 프로파일 초안(스키마 검증 필수, 저장은 관리자), 감사 요약(집계·표본만, IP·metadata 제외·행위자 마스킹), 장애 요약(운영 스냅샷 판정). 온프레미스 LLM(OpenAI 호환 `/v1`, compose `--profile ai`/Helm `ai.*`), 기본 설치 제외, 사설망 밖 엔드포인트는 명시 허용 필요, 인증 경로 무관, 호출마다 감사 `AI_*` |
| F24 | 감사 이상 탐지 (관찰 모드) | 감사 행이 실린 뒤 비동기 점수기가 규칙 5개(관리자 로그인 실패 버스트·새 출처 IP·업무 외 시간 쓰기·기관 실패 버스트(7일 기준선 대비)·Handoff 티켓 재검증 반복)를 평가해 `audit_anomaly_flag` 에 플래그만(점수·심각도·근거). 경보·차단 없음, 인증 경로 무관, `audit_log` 불변. 관리자 검토(정탐/오탐) → 규칙별 정밀도 → 경보 승격 결정(`docs/audit-anomaly.md`). 지표 `audit.anomaly.*` |
| F25 | 동의 카탈로그 | registry 동의 버전에 범위(플랫폼 공통 / 서비스 전용)·발행(같은 유형의 이전 버전 자동 종료)·종료·미동의 조회 API, hub 관리 API(`/api/v1/admin/consents`·`/api/v1/admin/services/{code}/consents`, 테넌트 범위·감사 `CONSENT_VERSION_*`)·콘솔("동의 항목" 메뉴·기관 상세 카드·프로파일 체크박스), 프로파일 `consent {enabled, includePlatform}`. hub 의 로그인 프런트가 발급 전에 필수 미동의 항목을 묻고 registry 에 기록한다 — **Handoff 와 표준 OIDC 가 같은 화면이다**(감사 `MEMBER/CONSENT_AGREED·CONSENT_DECLINED`). 거부는 Handoff 의 콜백 `error=E-HUB-125`, 표준 OIDC 는 RP 로 `access_denied`(`E-HUB-125`). registry 장애는 발급 거부 |

### 2.5 2.0 에서 더한 기능

| # | 기능 | 설명 | 위치 |
|---|---|---|---|
| F26 | 이용자용 아이디·비밀번호(`LOCAL_PASSWORD`) | hub 의 인증 수단(코어, 플러그인이 아니다). 계정은 관리 콘솔의 "이용자 계정"에서 전역 SYSTEM_ADMIN 만 만들고 다룬다(추가 · 표시 이름 · 상태 · 임시 비밀번호 다시 내기 · 잠금 해제 · 2단계 초기화 — 계정을 지우는 길은 없고 비활성으로 둔다). 임시 비밀번호로 처음 로그인 → 비밀번호 변경 → (필요하면) 2단계(TOTP) 등록. 인증 수준은 비밀번호만 L1, TOTP 까지 L2. 비밀번호 규칙 10자 이상 · 4종 중 3종 이상 · 최근 3개 재사용 불가 · 사용자명 포함 불가(PBKDF2-HMAC-SHA256 31만 회). 잠금: 비밀번호와 2단계 코드의 실패를 함께 세어 5회 → 15분. 임시 비밀번호가 통하는 기간과 2단계를 스스로 등록할 수 있는 기간은 관리자가 연 기간(`IDEM_HUB_LOCAL_ONBOARDING_HOURS`, 기본 168시간) 안이다. 2단계는 그 로그인이 L2 이상을 청했을 때(서비스의 최소 인증 수준, 또는 요청의 `level` · `acr_values` — 둘 가운데 높은 쪽), 계정이 이미 등록했을 때, 설정(`IDEM_HUB_LOCAL_MFA_REQUIRED`)이 켜졌을 때 필요하다. compose 설치본은 켜져 있다(`IDEM_HUB_LOCAL_LOGIN_ENABLED`, 기본 true). 로그인은 그것을 시작한 브라우저에 묶는다. 감사 `LOCAL_*` | hub + 콘솔 |
| F27 | 로그인 프런트 | hub 의 `/api/v1/handoff/login` 하나가 Handoff(DIRECT)와 표준 OIDC(OIDC_RP)의 로그인을 모두 받는다 — 인증 수단 고르기 · 인증 · 동의 · 정책 판정 · 결과 전달. 이미 로그인한 세션이면 화면 없이 넘어간다(`prompt=none` 은 화면 대신 `login_required` · `consent_required` · `interaction_required`). 로그아웃 확인 화면도 hub 가 낸다. 화면은 스크립트 없는 HTML 이고 글자는 한국어다 | hub |

## 3. 구성과 인터페이스

compose 설치본(`infra/docker/compose.install.yml`)의 컨테이너는 **일곱**이다(선택 `idem-ai` 는 `--profile ai` 로만 뜬다).

| 구성요소 | 포트 | 역할 | 외부 인터페이스 |
|---|---|---|---|
| idem-gate | 8081 | 표준 OIDC 발급 엔진 | `/oauth2/*` · `/userinfo` · `/.well-known/openid-configuration` · `/connect/logout` · `/oidc/login/callback`. 내부 API(`/api/v1/internal`)는 서명 없이는 401 이다 |
| idem-hub | 8083 | 로그인 프런트·정책·관리 API | `/api/v1/handoff/**`(로그인·로그아웃 프런트 포함) · `/api/v1/agency/**` · `/api/v1/fe-session` · `/api/v1/slo` · `/api/v1/auth/providers` · `/api/v1/broker`(KR 에디션은 `/api/v1/anyid` · `/api/v1/conversion` · `/api/v1/member` 도). 관리 API `/api/v1/admin/**`(세션 + 2단계)는 관리 콘솔로만 나간다 |
| idem-registry | 8082 | 회원 원장 | `/api/v1/internal/**`(내부 API 키), 이벤트 피드 |
| idem-authz | 8086 | 인가 원장 | `/api/v1/internal/**`, SCIM Groups |
| idem-console-admin | 3001 | 관리 콘솔(정적 + `/api/v1/admin` 프록시) | 브라우저(관리자 망) |
| PostgreSQL 16 | — | 데이터 — DB `idem`, 스키마 `idem_hub` · `idem_gate` · `idem_registry` · `idem_authz` | — |
| Redis 7.2 | — | 세션·1회용 값·요청 한도·로그인 왕복(`noeviction`, 512MB) | — |
| idem-ai(선택) | — | 온프레미스 LLM(ollama) | 콘솔 안에서만 |

공개 경로(리버스 프록시·Ingress 가 밖으로 넘기는 것)는 `docs/install.md` §7 의 표와 `infra/helm/idem/README.md` 의 "Ingress — 공개 경로만" 이 같다: gate 는 `/oauth2` · `/userinfo` · `/.well-known` · `/connect/logout` · `/oidc/login/callback`, hub 는 위 표의 공개 경로, 관리 콘솔 host 는 `/` 다. 관리 API · 내부 API · `/actuator` · registry · authz · PostgreSQL 은 밖으로 내지 않는다.

Helm 차트에는 `idem-relay`(아웃박스 → Kafka)가 있으나 compose 설치본에는 없다 — Kafka 를 켠 구성은 지원 범위 밖이다(§6).

## 4. 지원 플랫폼·요구사항

| 항목 | 지원 |
|---|---|
| 서버 OS | Linux x86-64 (컨테이너) |
| 배포 | Docker Compose(≥ 2.17) 단일 설치본 · Kubernetes Helm 차트(매니페스트는 K8s 1.29 스키마로 검증, Helm 3) · 오프라인(이미지 tar) |
| 런타임(이미지 안) | Java 21(Temurin), Spring Boot 4.2.0 (Jackson 3) |
| 데이터 | PostgreSQL 16(엔진 1종, compose 는 `postgres:16-alpine`), Redis 7.2(compose 는 `redis:7.2-alpine`). Kafka 는 지원 범위 밖 |
| 브라우저(관리 콘솔·로그인 화면) | 최신 Chrome·Edge·Firefox·Safari (ES2020). 로그인 화면은 스크립트를 쓰지 않는다 |
| 기관 측 | 표준 OIDC 라이브러리(Authorization Code + PKCE, scope `openid profile`) / Java 8+ SDK / 콜백 서블릿(JDK 8+ WAS) |
| 앞단 | TLS 를 끝내는 리버스 프록시(compose 는 필수 — `IDEM_TRUSTED_PROXIES` 에 겹 수) 또는 Ingress |
| 규모 | 기관(서비스) 수 제한 없음(프로파일 단위). 한도는 프로파일 `limits.tps/daily` 로 기관별(없으면 설치본 기본 200 tps·1,000,000/일). 주소당 한도(로그인 프런트 · 발급 엔드포인트)는 기본 초당 100 · 분당 3000 이다 |

**성능**(2026-12-25, 샌드박스 — 앱 · DB · Redis · 부하 발생기가 한 호스트, loopback http, Mock 본인확인):

| 항목 | 기준 | 측정 |
|---|---|---|
| Handoff 브라우저 로그인 — 로그인 + 발급 서버 처리 p95 | < 2,000 ms | 153 ms (끝-끝 184 ms) |
| Handoff 발급 API p95 @100 rps | < 2,000 ms | 207 ms |
| Handoff 검증 API p95 @100 rps | < 2,000 ms | 173 ms |
| 표준 OIDC 토큰 교환 p95 | < 2,000 ms | 88 ms (로그인 104 ms · 끝-끝 282 ms) |
| HTTP 실패율 / 체크 통과율 | < 1 % / > 99 % | 0.00 % / 100 % |
| 기관 한도 200 tps(넘기면 429) | 429 ≥ 17 % | **이 호스트에서 확인하지 못했다** — 도착률이 138/s 에서 포화해 200 을 넘지 못했다. 한도를 130 tps 로 낮춘 보조 실행에서는 넘는 만큼 거절하고(22.5 %) 회복 뒤 0 이었다 |

- 부하 발생기가 주소 하나라 주소당 요청 한도(로그인 프런트 분당 3,000건)에 걸린다 — 그 한도를 올리고 쟀다(첫 실행은 그 때문에 무효였다).
- 발생기와 앱이 CPU 를 나눠 쓴 값이고 네트워크 RTT · TLS 가 없다. 이용자용 아이디 · 비밀번호 로그인의 PBKDF2 비용은 어느 시나리오에도 들어 있지 않다. **시험 환경(GS)의 값이 아니다.** 시나리오 · 절차는 `performance-report.md`.

## 5. 보안 기능 요약 (GS 보안성 항목 대응)

- **전송**: TLS 는 프록시/Ingress 가 끝낸다(앱은 TLS 를 끝내지 않는다). gate ↔ hub 의 내부 호출은 **내부 서명 v2** 로 지킨다(받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시를 묶고, 두 방향의 서명이 서로 통하지 않으며, 같은 요청은 한 번만 받는다). 서명 없는 내부 요청의 답은 401 이다.
- **저장**: CI·주체 키 AES-256-GCM 암호화, 이름·전화 마스킹, DI HMAC. 토큰(코드·액세스·refresh·ID)은 해시로만 저장한다. client secret 은 해시만 둔다. gate 의 서명 개인키와 웹훅 서명 비밀은 KMS 로 봉인한다. 이용자의 비밀번호는 PBKDF2(31만 회·소금 16바이트), 2단계 비밀은 AES-256-GCM 으로 봉인한다.
- **인증**: 관리자 2단계(TOTP), 이용자용 아이디·비밀번호와 2단계, 잠금(5회/15분), 비밀번호 정책. 로그인 요청은 시작한 브라우저에 묶인다(쿠키 `idemLoginBind`).
- **인가·세션**: 역할·테넌트 범위·CSRF(관리), 정책 판정이 발급 앞에 온다(거부된 요청에는 인가 코드가 없다), 세션이 끝나면 토큰도 끝난다(refresh 마다 hub 가 세션을 본다), 끝난 세션은 되살아나지 않는다, 서비스의 세션 한도는 그 서비스의 판정에만 쓴다.
- **요청 한도**: 주소당(발급 엔드포인트 · 로그인·로그아웃 프런트 · 관리자 로그인)과 기관당(TPS·일). 요청을 보낸 쪽의 주소는 앞단 프록시가 덧붙인 값에서 정한다(`IDEM_TRUSTED_PROXIES`). 인가 요청의 크기에 상한이 있다.
- **감사**: INSERT 전용(API 로는 수정·삭제 없음)·검색, gate 사건 포함, DB 저장 실패 시 WAL 폴백.
- **안전 기본값**: 필수 비밀이 없으면 기동 거부(compose 의 필수 비밀 18개는 기본값이 없다), 의존 장애 시 거부, Mock 기본 off, 시드 기관 없음, 공개 host 는 공개 경로만(Helm 의 Ingress · 프록시 표), compose 의 Redis 는 밀어내지 않는다.
- **의존성 점검**(3회차, `docs/certification/vulnerability-review-2026-12.md`): Tomcat 11.0.27 → 11.0.30(CVE-2026-118028 — 제품은 그 기능 RewriteValve 를 쓰지 않는다), 관리 콘솔의 빌드 도구 `vite` 7.3.7 → 7.3.8(개발 서버의 결함 — 배포물에는 들지 않는다). Spring Boot 는 4.2.0 그대로다(4.2.1 은 2.0.1 후보).
- **암호 모듈**: 교체 가능(`CryptoProvider` SPI — KCMVP 는 CC 단계). 검증필 모듈은 아직 없다.

## 6. 제한·알려진 것

이 절은 "무엇이 아직 안 되는가 / 무엇을 확인하지 못했는가" 만 적는다. 출처: `docs/analysis/adversarial-review-2.0.md`(4차 점검) · `CHANGELOG.md` 의 2.0 항목 · `docs/oidc-issuer-design.md` §11 · `docs/status-report.md` §5.

### 6.1 지원 범위 밖

- **KR 회원 포털과 회원 셀프서비스.** 포털(`editions/idem-kr-portal`)의 코드는 저장소에 남아 있으나 2.0.0 의 설치본 · 배포물 · 지원 범위에 없다. 가입 · 아이디와 비밀번호 찾기 · 비밀번호 재설정 · 정보 수정 · 탈퇴 화면과 회원전환의 화면은 없다(회원전환은 API 만 있다). 이용자가 스스로 비밀번호를 바꾸거나 2단계를 등록 · 해제하는 화면도 없다(임시 비밀번호로 들어올 때와 2단계가 필요해질 때만 한다). 회원 셀프서비스는 2.1 이후의 과제다.
- **외부 OIDC · 소셜 인증 수단.** 카카오 · 네이버 같은 외부 사업자를 인증 수단으로 붙이는 길이 없다(Keycloak 의 중계 로그인과 함께 없어졌다). 2.1 후보다.
- **SAML.** 2.1 이후다.
- **1.x 에서의 업그레이드 · 이관 · 구 이름 호환.** 없다. 2.0 은 새 설치만 지원한다. 옛 오류 코드 접두(`E-IDO-…` 등) · 옛 관리 API 경로 · 구 설정 이름은 읽히지 않는다(대응표 `docs/naming.md`).
- **Kafka 를 켠 구성.** 지원 범위 밖(2.0 에서 검증하지 않았다). Helm 차트의 `idem-relay` 의 webhook 잡은 낡았다. 아웃박스 · 감사는 Kafka 없이 DB 만으로 완결된다.
- **표준 OIDC 의 선택 기능.** 동적 client 등록 · PAR · device flow · `client_credentials` · token exchange · DPoP · mTLS · `response_mode=form_post` · `offline_access` · `request_uri` 는 내놓지 않는다. client 인증은 `client_secret_basic` · `client_secret_post` 뿐이다. scope 는 `openid` · `profile` 뿐이고 그 밖의 값(`email` 등)을 청하면 `invalid_scope` 로 거절한다 — 흔한 RP 설정(`openid profile email`)이 그대로는 로그인되지 않는다.
- **프로파일의 IP 허용 목록 · mTLS 필수 · 화면 꾸밈.** 프로파일에 없다(2.0 에서 뺐다). IP 제한과 mTLS 는 앞단(리버스 프록시 · Ingress)에서 건다.
- **공식 OpenID 적합성 시험(conformance suite).** 아직 돌리지 않았다 — 사용자 환경에서 한다(이 개발 환경에서는 suite 의 이미지 저장소와 공개 주소가 막혀 있다). 지금은 시험 모듈의 요청을 대조하는 프로브(`scripts/dev/oidc-conformance-probe.py`)가 CI 에서 돈다 — 2026-12-25 의 2.0.0 빌드에서 46/46 통과(참고 6). 공식 시험은 PKCE 를 보내지 않으므로 PKCE 를 끈 서비스(`protocol.oidc.requirePkce=false`)로 돌린다.
- **Any-ID 의 끝-끝.** 벤더 SDK 와 자격증명이 있어야 볼 수 있어 검증하지 않았다. 돌아오는 길(귀환 주소 · 세션 쿠키)만 코드로 확인했다. NICE 플러그인과 KR 에디션의 hub 확장도 2.0 에서 다시 검증하지 않았다.

### 6.2 알려진 동작(제한)

**표준 OIDC**
- refresh 토큰의 재사용 탐지에 봐주는 시간이 없다. 같은 refresh 토큰을 두 번 보내는 RP(응답을 못 받아 다시 보내거나, 한 세션의 요청 둘이 같은 토큰으로 갱신)는 그 로그인을 잃는다. 세션이 살아 있으면 화면 없이 다시 로그인된다.
- 같은 인가 코드를 두 번 내면 그 코드로 나간 토큰도 끝난다.
- hub 의 쿠키가 없는 브라우저에서 RP 가 보낸 로그아웃은 hub 의 세션을 끝내지 못한다(유휴 시간이 다할 때까지 남는다). RP 는 `/oauth2/revoke` 로 제 토큰을 폐기할 수 있다.
- 서명 키를 물린 뒤 24시간 지나면 지운다. 세션의 절대 수명을 24시간보다 길게 잡는 설치본은 `IDEM_GATE_ISSUER_KEY_RETIRE` 도 늘려야 한다 — 그렇지 않으면 그 키로 서명한 ID 토큰으로 하는 로그아웃이 오류 화면에서 끝난다.
- secret 을 발급하지 않은 client 의 토큰 요청은 `401 invalid_client` 다. 프로파일을 저장한 직후에는 secret 이 없고, 관리 API(콘솔)에서 발급한다.
- `profile` scope 에 표준 프로필 클레임(`name` 등)이 없다 — 기관에는 가명 식별자와 `idem_*` 클레임만 나간다. 프로파일의 속성(`identity.attributes`)을 OIDC 클레임으로 내는 방법은 정하지 않았다. userinfo 의 `idem_user_id` 를 계속 줄지도 정하지 않았다.
- userinfo 는 요청 본문에 실은 access token 을 받지 않는다. 공개 주소가 https 가 아니면 적합성 시험의 Discovery 검사가 실패한다(운영 주소는 https 여야 한다).
- 서명 알고리즘은 RS256 뿐이다. KCMVP 검증 대상 알고리즘과의 관계는 사무국 · 평가기관에 질의하지 않았다.
- 한 서비스 · 한 세션만 끝내는 통지(client 하나의 Back-Channel Logout)는 없다(2.1 이후). 서비스의 동시 세션 상한을 넘겨도 오래된 쪽의 Idem 세션은 끝나지 않고, 그때 나가던 Back-Channel Logout · 로그아웃 웹훅도 나가지 않는다 — 표준 OIDC 의 RP 는 다음 토큰 갱신(`invalid_grant`)이나 userinfo(401 `invalid_token`)에서 알게 된다.
- hub 의 "로그아웃하지 않았습니다" 화면(취소)에서 끝난다 — RP 로 돌려보내지 않는다.
- 포기한 Back-Channel 배달은 `FAILED` 로 남고 감사에 남는다. 다시 보내는 관리 기능은 없다. 세션 종료 통지가 hub 에서 gate 로 닿지 않는 경우(트랜잭션 되돌림 · 10번째 실패 · 유휴 만료)에는 토큰이 다음 재판정에서 끝난다 — 그 전에는 introspect 에서 보이고 RP 가 로그아웃 통지를 받지 못한다.
- Back-Channel Logout 송신의 주소 검사와 실제 연결이 이름을 따로 푼다(JVM 의 이름 캐시가 잇는다 — 캐시가 그 사이에 만료되면 틈이 난다).
- 인가 코드를 냈다는 사건은 감사에 없다(토큰이 나갈 때 적는다). gate 의 DB 에 닿지 않는 동안 난 사건은 잃는다.

**로그인 · 이용자 계정**
- 이름을 아는 사람이 틀린 비밀번호를 다섯 번 넣어 그 계정을 15분 잠글 수 있다(주소당 요청 한도가 늦출 뿐이다). 잠금은 이미 로그인한 세션을 끊지 않는다.
- 계정을 만들고 168시간(`IDEM_HUB_LOCAL_ONBOARDING_HOURS`) 안에 처음 로그인하지 않으면 임시 비밀번호가 통하지 않는다 — 관리자가 다시 내야 한다. 2단계를 등록하지 않은 계정이 L2 를 요구하는 서비스에 들어가려면 등록 기간 안이어야 한다 — 지났으면 관리 콘솔의 "2단계 초기화"가 기간을 다시 연다.
- 이용자의 2단계 등록 화면에는 QR 이 없다(키와 인증 앱 링크만 보인다). 관리 콘솔은 QR 을 그린다.
- 관리 콘솔의 이용자 계정 화면: 오류의 사유가 화면에 닿지 않는다 · 임시 비밀번호가 그 화면을 떠날 때까지 남는다.
- 봉인 키(`IDEM_HUB_ADMIN_SECRET_KEY`)를 바꾸면 2단계를 등록한 이용자 계정도 2단계를 다시 등록해야 한다 — 바꾸기 전에 초기화한다. 초기화 없이 바꾸면 그 계정의 2단계 걸음이 안내로 끝난다.
- 이용자 계정의 관리는 전역 SYSTEM_ADMIN 만 한다. 테넌트 범위의 관리자는 다루지 못한다.
- 로그인 화면의 요청이 주소당 한도를 넘으면 화면이 아니라 JSON 응답(429)이 보인다(한도 처리가 관리 · 인증 API 와 같은 장치다).
- 인증 수단이 수준을 알려 주지 않으면 요청이 청한 수준이 세션에 적힌다 · 선택 화면과 세션의 조건이 서비스의 허용 인증 수단을 보지 않는다(허용 밖 수단으로 만든 세션은 거부가 되풀이된다) · 로그인 요청은 저장할 때마다 수명이 10분으로 돌아간다 · `prompt=consent` 는 받기만 한다.

**서비스 프로파일 · 연동**
- 서비스의 세션 한도(`policy.session`): 절대 만료는 그 서비스가 받는 인증의 나이다(넘으면 그 서비스에는 다시 인증한다, `prompt=none` 이면 `login_required`). 유휴는 그 서비스의 활동(승인 · 토큰 갱신)에서 잰다.
- 프로파일의 `protocol.scim.credentialRef` 는 `secrets/agency/{그 서비스의 코드}/scim-token` 꼴만 받는다. 다른 꼴을 적은 프로파일은 저장 때 400 이다. 서비스 코드가 이미 있는 코드와 대소문자 · 구분 기호만 다르면 새로 만들지 않는다.
- 레거시 수정 API 로 연동 유형을 바꿨다 되돌리면 옛 secret 과 옛 `redirectUris` 가 살아난다 · localhost 가 아닌 `http://` 의 `redirectUris` 를 받는다 · 루프백 IP 로 등록한 `redirect_uri` 는 포트를 보지 않는다(프레임워크의 네이티브 앱 규칙) · 회전으로 물러난 refresh 토큰의 폐기 요청은 200 이고 아무것도 폐기하지 않는다 · 액세스 토큰과 ID 토큰의 `typ` 이 같다.
- 지운 엔드포인트의 뒤에 남은 코드(gate 의 1.x 인증 서비스 · hub 의 회원 이벤트 릴레이와 컨슈머)는 밖에서 닿는 길이 없다. 2.1 에서 정리한다.
- 직접 브로커가 만든 세션의 주체는 아직 인증 결과의 id 다(registry 의 사용자로 잇지 않는다).

**설치본**
- gate ↔ hub 구간은 평문 HTTP 다. 요청을 볼 수 있는 쪽은 다시 쓰지는 못해도 내용은 읽는다. 내부 주소는 상대 서비스를 바로 가리켜야 한다(경로를 고치는 프록시를 사이에 두지 않는다). gate 와 hub 는 같은 판으로 올린다.
- compose 의 Redis 에는 비밀번호가 없다(호스트로 열려 있지 않다). compose 의 PostgreSQL 연결은 TLS 가 없다 — 바깥 PostgreSQL 은 `DB_SSLMODE` 로 켠다.
- compose 의 KMS 는 로컬 마스터 키로 고정이다. Vault KMS 는 Helm 에서 쓴다 — Vault · NHN 구현은 2.0 에서 다시 검증하지 않았다.
- `IDEM_PUBLIC_URL_HUB` 는 브라우저가 보는 주소와 scheme · 호스트 · 포트가 같아야 한다(다르면 로그인 화면의 form 제출이 403 이다). `IDEM_TRUSTED_PROXIES` 의 기본값은 0 이다 — 프록시 뒤에서 그대로 두면 주소당 한도가 전체의 한도가 되고 감사에 남는 주소가 전부 같다.
- 주소를 바꿔 가며 보내는 요청은 앞단(Ingress · 프록시)에서 막는다. IPv6 는 주소 하나하나를 따로 센다.

### 6.3 확인하지 못한 것

- **2.0 의 성능은 조건부로만 쟀다.** 샌드박스 한 호스트의 값이다(§4) — 시험 환경(GS)에서의 재측정은 하지 않았다. 기관 한도 200 tps 의 거절은 이 호스트에서 확인하지 못했고(도착률이 138/s 에서 포화), 한도를 낮춘 보조 실행으로만 봤다. 이용자용 아이디 · 비밀번호 로그인의 PBKDF2 비용과 refresh · userinfo 의 부하는 측정에 들어 있지 않다. 토큰 엔드포인트가 요청마다 DB 에 쓰고 refresh · userinfo · 코드 교환마다 hub 를 부르는 구조는 그대로다.
- **다중 인스턴스.** Helm 의 복제로 gate · hub 를 여럿 띄운 구성과 다중 인스턴스에서의 서명 키 회전은 돌려 보지 않았다(분배기 뒤 gate 둘의 끝-끝은 샌드박스에서 봤다).
- **실제 Ingress 뒤의 요청 주소.** 인그레스가 받은 헤더에 덧붙이는 구성은 보지 않았다. CI 의 K8s 리허설(kind · ingress-nginx 기본 설정)이 스모크를 돌린다. 기관 클러스터 배포 · 폐쇄망 반입 · compose 컨테이너에서의 운영 DB 복구는 아직이다(설치 매뉴얼 §8 — CI 는 kind 리허설과 부트 jar 의 백업 · 복구를 돈다).
- **Redis 가 내려갔을 때.** 새 로그인은 시작되지 않는다(`temporarily_unavailable`). 이미 나간 토큰의 갱신 · userinfo 는 hub 의 세션이 같은 Redis 에 있어 오류(5xx)로 끝난다고 코드를 읽고 판단했을 뿐 실제로 내려 보지 않았다.
- **4차 적대적 점검 수리의 실기동 확인.** 수리(fix-8 ~ fix-16)는 회귀 테스트로 고정했다. PR-2.0-4d(2026-12-25)에서 실제 스택(boot jar 넷)으로 재확인했다 — H1 ~ H3 · M1 · M2 · M6 의 16건이 모두 막혀 있다(재현 절차는 적지 않는다). 점검이 실기동으로 보지 못한 것(SCIM 자격증명 참조 · Back-Channel 송신의 이름 풀이와 정지 · 세션 갱신의 경합 · 비밀번호 해시의 부하)은 수리 뒤에도 코드와 테스트로만 확인했다. `kubectl create secret --from-env-file` 이 줄 끝 주석을 값으로 넣는 것은 fix-15 때 kubectl 1.35 로 확인했다.
- **점검이 보지 않은 것.** KR 에디션의 hub 확장과 벤더 플러그인의 나머지 · Kafka 를 켠 구성 · KMS 의 Vault · NHN 구현 · CI 워크플로. 점검 때는 Helm 렌더를 이 환경에서 돌리지 못했다(CI 가 본다).
- **점검 §3 의 작은 항목 가운데 수리 PR 이 다루지 않은 것**(위 6.2 에 적은 것들)은 2.0 에서 다시 확인하지 않았다.
- **화면 캡처의 범위.** 관리 콘솔 20장 · 로그인 프런트 13장을 2.0.0 빌드로 다시 찍었다(`administrator-manual.md` · `user-manual.md`). 로그아웃 확인 화면과 2단계 코드 입력 화면(등록을 마친 계정)은 찍지 않았다 — 그 화면의 서술은 코드를 읽고 쓴 것이다. 캡처는 Chromium 하나로 찍었고 브라우저 · OS 조합의 호환성은 확인하지 못했다.
- **컨테이너로 올린 설치본.** `docker compose up --build` 로 컨테이너 일곱을 올려 설치 매뉴얼 §3.1 부터 사람이 따라 해 본 것과 설치 소요 시간은 없다. 재시험은 boot jar 넷이다(CI 는 compose 파일을 `config` 로 렌더하고 이미지 빌드를 따로 본다).
- **폐쇄망 반입 · 오프라인 설치.** 실제 실행과 번들의 크기 · 소요 시간을 보지 못했다(시험 항목 G-6 의 수동 부분). 2.0.0 의 번들은 태그가 생긴 뒤에 만든다.
- **공식 OpenID 적합성 시험.** 사용자 환경에서 한다. 프로브(46/46 통과 · 참고 6)는 대조일 뿐이다(§6.1).
- **브라우저 · OS 조합의 호환성**, **Any-ID 의 끝-끝 · KR 에디션의 벤더 플러그인**(벤더 SDK 가 있어야 한다), **Kafka 를 켠 구성 · 다중 인스턴스 · Redis 장애 때의 동작 · KMS 의 Vault / NHN** — 위에 적은 대로 보지 못했다.
