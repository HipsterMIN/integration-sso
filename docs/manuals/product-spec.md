# Idem 1.0 제품 설명서 (초안)

> 대상: 시험원(GS)·구매 담당. **제품이 무엇을 하고, 무엇으로 이루어졌고, 어디서 도는가.** 기능별 시험은 `test-items.md`, 설치는 `installation-manual.md`.

## 1. 제품 개요

**Idem(아이뎀)** 은 여러 기관(테넌트)의 회원을 동일인 기준으로 하나로 묶고, 기관 서비스에는 표준 OIDC 또는 1회용 암호화 티켓(Handoff)으로 로그인 결과를 전달하며, 역할·할당 기반의 연합 인가를 제공하는 **회원통합·연합인가 플랫폼**이다. 어느 운영기관이든 설치할 수 있고, 연동기관의 요구는 코드 수정 없이 **서비스 프로파일(설정)** 로, 그 밖은 플러그인으로 수용한다.

| 항목 | 값 |
|---|---|
| 제품명 / 버전 | Idem 1.2.0 (태그 `v1.2.0`, 2026-12-05 — 1.1.7 뒤 Keycloak 24.0 → 26.8.2(설치본의 Keycloak 환경변수 계약 변경·관리 API 강화 대응·이미지 태그 패치 고정)·설치 realm 정리(비밀번호가 공개된 기본 계정 제거·한국어 로그인 화면)·`snappy-java` 보안 패치, Idem 의 API·DB 스키마 변경 없음; 1.1.7 은 2026-10-27 — 1.1.6 뒤 보안 패치(프런트엔드) + CI 정의: 콘솔 `vite` 7.3.7·KR 포털 `dompurify` 3.4.17/`js-cookie` 3.0.7·KR 포털 빌더 Node 22(G2-22), CI 액션 Node 24 세대(G2-23), 제품 코드·설정·API·DB 변경 없음; 1.1.6 은 2026-10-21 — 1.1.5 뒤 보안 패치(이미지 OS 층): alpine libexpat CVE-2026-77214(앱 이미지 8종)·libx11 CVE-2026-88806(KR 포털)을 앱 이미지 런타임 단계 `apk upgrade`·CI 빌드 캐시 규칙으로 메움(G2-19), 제품 코드·설정·API·DB 변경 없음; 1.1.5 는 2026-10-17 — 1.1.4 뒤 결함 패치(LOW) + 시험 자동화 — 매핑 없는 브로커 이름에 `kc_idp_hint` 를 붙이지 않음(Keycloak 26 WARN 노이즈, G2-12), 시험 항목표 수동 항목 7건을 UT·IT·CI 리허설로(A-2·G-2·B-8·A-5·C-7·E-6·G-5, G2-13~G2-17)·D-8 SLO 프로브; 설정·API·DB 변경 없음; 1.1.4 는 2026-10-16 — 1.1.3 뒤 결함 패치: Keycloak 26 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건(hub 캐시 SpEL·완료 콜백 화이트리스트, gate 주체 키·jsonb 바인딩·`idp_provider` V6) 수정; 1.1.3 은 2026-10-15 — 1.1.2 뒤 보안·결함 패치: 성능 측정이 드러낸 감사 유실 결함 2건(`handoff_audit.auth_result_id` 36→100 V32, `X-Correlation-Id` 규격 검사) 수정; 1.1.2 는 2026-10-10 — 1.1.1 뒤 보안·결함 패치: 의존성·이미지 취약점 점검 1회차 조치(Spring Boot 3.5.16·Tomcat 10.1.60·Netty 4.1.139·Jackson 2.21.7·BouncyCastle 1.86·nginx 1.30), 동의 화면 CSP form-action 결함·변경 사유 헤더 결함 수정, 문서 정합성 검사; 1.1.1 은 G1 시험 준비 — 오프라인 설치본·백업/복구, 웹훅 서명 비밀 KMS 봉인·회전 API, 네 앱 Prometheus 지표, 할당 관리·기관 목록 페이징·TOTP QR; 1.1.0(2026-10-08) 은 1.1 기능 공백 해소 8건: 코어 로그인 프런트·SCIM 아웃바운드·감사 WAL 폴백·SLO 재시도·규칙 할당·할당 변경 전파·K8s 실배포 리허설·AI 운영 보조(선택)·감사 이상 탐지(관찰)·동의 카탈로그) |
| 라이선스 | Apache-2.0 (저장소 공개) |
| 에디션 | **core** — Idem SSO + Idem IM · **kr** — 코어 + KR 에디션(SMES 회원 개념·NICE/Any-ID 본인확인 플러그인·회원 포털) |
| 제품 구성 | 제품 1 Idem SSO(`idem-gate`·`idem-hub`) · 제품 2 Idem IM(`idem-registry`·`idem-authz`) · 관리 콘솔 · 기관 연동 도구(SDK·참조 앱) |

## 2. 기능 목록

### 2.1 인증·SSO (Idem SSO)

| # | 기능 | 설명 | 위치 |
|---|---|---|---|
| F1 | 표준 OIDC 제공(OIDC_RP) | 기관이 표준 Relying Party 로 붙는다. issuer 는 공개 gate URL, Authorization Code + PKCE S256 필수, Keycloak 은 숨김 | gate 프런트 + hub 정책 판정 |
| F2 | Handoff(1회용 암호화 티켓) | AES-256-GCM + HMAC 서명, 60초·1회 소비, 기관 서버가 `POST /api/v1/handoff/verify` 로 검증(기관 API 키). 1.1: 브라우저 진입은 코어 로그인 프런트 `GET /api/v1/handoff/login?service=&callback=&state=` — 로그인·발급 뒤 `callback?ticketId=` 로 복귀, 기관 키는 브라우저에 없음 | hub |
| F3 | 본인확인 브로커(SPI) | `IdentityVerificationProvider` 플러그인 — Mock(설치 검증), KR: NICE OACX·Any-ID | hub + plugins |
| F4 | 인증 수준 L1/L2/L3 | 서비스 프로파일 `policy.minAuthLevel`, 재인증 규칙 | hub PolicyEngine |
| F5 | 세션·단일 로그아웃 | 세션 정책(유휴·절대·동시), SLO(Keycloak 세션 종료), OIDC Back-Channel Logout 송·수신 | gate·hub |
| F6 | 기관 간 SSO(CAST) | Ed25519 서명 토큰으로 A기관 → B기관 재로그인 없이 이동, 원자 소비 | hub |
| F7 | 레거시 WAS 연동 | `idem-sdk-java`(Java 8+, 의존성 0 — 게이트웨이·상태 조회) · 콜백 서블릿 + Handoff verify. `idem-agent`(-javaagent)는 검증 API(`/api/v1/agency/token/verify`)가 1.0.x 서버에 없어 **1.0 연동 수단 아님** — 1.1 PR-4 에서 별도 저장소로 분리 | 도구 |

### 2.2 통합 회원(Idem IM)

| # | 기능 | 설명 |
|---|---|---|
| F8 | 동일인 식별·골든 레코드 | 주체 스킴(CI/EMAIL/PHONE/EXTERNAL_SUB/PLATFORM_ID)별 identifierHash 로 registerOrGet, 상태(ACTIVE/SUSPENDED/WITHDRAWAL_SCHEDULED/WITHDRAWN) |
| F9 | 기관별 가명 식별자 | `PAIRWISE_HMAC`(기본) — 기관 간 결합 불가. CI 는 registry 밖으로 나가지 않는다 |
| F10 | 속성 카탈로그·마스킹·매핑 | 프로파일 `identity.attributes/attributeMapping`, 필수 속성 없으면 거부(E-IDO-114) |
| F11 | 탈퇴·파기·보존 | 즉시/예약/기관요청/관리자 탈퇴, 개인정보 파기 스케줄, 상태 이력 |
| F12 | 상태변경 전파 | 아웃박스 → 이벤트 피드(DB 폴링, Kafka 없음) / 웹훅(서명) / Kafka(선택). 1.1: SCIM 2.0 아웃바운드(서비스별 opt-in `protocol.scim`) — 할당·역할·상태 변경을 기관 SCIM 서버의 Users·Groups 로 반영, 전체 동기화 관리 API |
| F13 | KR: 기업회원·CI 조회·회원전환 | `biz_member`, `/api/v1/internal/member/lookup-by-ci`, 회원 포털 |

### 2.3 연합 인가(Idem AuthZ)

| # | 기능 | 설명 |
|---|---|---|
| F14 | 역할 원장·할당 | 사용자·그룹 ↔ 서비스 할당, 앱 역할, 만료·회수. 1.1: 규칙 할당 — `GROUP`(다른 서비스 역할 보유)·`ATTRIBUTE`(인증수준·제공자) 조건이 로그인 시점에 할당을 실체화(`source=RULE`), 규칙 비활성화 시 즉시 회수 |
| F15 | 정책 판정 | 프로파일 `policy.assignment`(required/selfSignup) — 미할당 거부(E-IDO-120) 또는 GUEST |
| F16 | 클레임 전달 | 역할을 OIDC 클레임(`idem_*`)·Handoff 어설션으로. 1.1: 할당·역할 변경은 기관 웹훅 `ASSIGNMENT_CHANGED` 로 전파(authz 아웃박스 피드 → hub 폴러) |

### 2.4 관리·운영

| # | 기능 | 설명 |
|---|---|---|
| F17 | 관리자 인증·인가 | 자체 계정 + TOTP 2단계, 역할 3종(SYSTEM_ADMIN/POLICY_ADMIN/AUDITOR), 테넌트 범위, 잠금(5회/15분), 비밀번호 정책, CSRF 헤더 |
| F18 | 관리 콘솔 | 서비스 목록·프로파일 폼(스키마 기반)·OIDC client·secret 회전·정책 시뮬레이션·테넌트·관리자·감사 검색. 1.1.1: 기관 목록 서버 페이징(50/최대 200)·검색, 할당 관리(사용자 할당·해제, 역할 카탈로그·생성, 사용자별 역할 부여·회수 — idem-authz 위임, 감사 `ASSIGNMENT_*`·`ROLE_*`), 2단계 등록 QR(브라우저 안에서 생성) |
| F19 | 감사 | 감사 행(분류·행위·행위자·기관·결과·상관관계 ID) — API 로는 추가·검색만(수정·삭제 API 없음; 발행 표시 컬럼만 내부 갱신), 검색 API. 1.1: DB 저장 실패 시 로컬 WAL 에 남겼다가 재삽입(유실 시 `audit.lost.total`) |
| F20 | 보안 기본값 | 내부 API 키·HMAC 서명·레이트리밋(IP·기관, TPS·일)·보안 헤더·fail-secure(필수 키 없으면 기동 거부, 의존 장애 시 거부). 1.1.1: 기관 웹훅 서명 비밀은 KMS 봉인 저장 + 회전 API(원문 1회 노출, 지문만 조회) |
| F21 | 암호 | `CryptoProvider` SPI(교체 가능), AES-256-GCM·HMAC-SHA256·Ed25519·SHA-256, 키 버전·로테이션, Vault Transit(선택) |
| F22 | 관측 | `/actuator/health`(liveness·readiness), Prometheus 지표(`slo.*`·`personal.data.*`·`idem.kms.healthy`·`idem.outbox.*`; 1.0.1 부터 관리 포트; **1.1.1 부터 hub·gate·registry·authz 네 앱 모두** `/actuator/prometheus` — 1.0.x 는 레지스트리 미등록으로 404), OTel 추적(선택) |
| F23 | AI 운영 보조 (1.1, 선택) | 관리 콘솔: 자연어 → 프로파일 초안(스키마 검증 필수, 저장은 관리자), 감사 요약(집계·표본만, IP·metadata 제외·행위자 마스킹), 장애 요약(운영 스냅샷 판정). 온프레미스 LLM(OpenAI 호환 `/v1`, compose `--profile ai`/Helm `ai.*`), 기본 설치 제외, 사설망 밖 엔드포인트는 명시 허용 필요, 인증 경로 무관, 호출마다 감사 `AI_*` |
| F24 | 감사 이상 탐지 (1.1, 관찰 모드) | 감사 행이 실린 뒤 비동기 점수기가 규칙 5개(관리자 로그인 실패 버스트·새 출처 IP·업무 외 시간 쓰기·기관 실패 버스트(7일 기준선 대비)·Handoff 티켓 재검증 반복)를 평가해 `audit_anomaly_flag` 에 플래그만(점수·심각도·근거). 경보·차단 없음, 인증 경로 무관, `audit_log` 불변. 관리자 검토(정탐/오탐) → 규칙별 정밀도 → 3개월 뒤 경보 승격 결정(`docs/audit-anomaly.md`). 지표 `audit.anomaly.*` |
| F25 | 동의 카탈로그 (1.1) | registry 동의 버전에 범위(플랫폼 공통 / 서비스 전용)·발행(같은 유형의 이전 버전 자동 종료)·종료·미동의 조회 API, hub 관리 API(`/api/v1/admin/consents`·`/api/v1/admin/services/{code}/consents`, 테넌트 범위·감사 `CONSENT_VERSION_*`)·콘솔("동의 항목" 메뉴·기관 상세 카드·프로파일 체크박스), 프로파일 `consent {enabled, includePlatform}`. 코어 로그인 프런트가 발급 전에 필수 미동의 항목을 묻고 registry 에 기록(감사 `MEMBER/CONSENT_AGREED·CONSENT_DECLINED`), 거부는 콜백 `error=E-IDO-125`, registry 장애는 발급 거부. OIDC_RP 는 기관 RP 화면의 몫 |

## 3. 구성과 인터페이스

| 구성요소 | 포트 | 역할 | 외부 인터페이스 |
|---|---|---|---|
| idem-gate | 8081 | 인증 관문·OIDC 파사드 | `/realms/idem/**`(OIDC), `/api/v1/oidc/**`, `/api/v1/auth/**` |
| idem-hub | 8083 | 오케스트레이션·정책·관리 API | `/api/v1/admin/**`(관리, 세션+2단계), `/api/v1/handoff/**`, `/api/v1/broker/**`, 웹훅 아웃바운드 |
| idem-registry | 8082 | 회원 원장 | `/api/v1/internal/**`(내부 API 키), 이벤트 피드 |
| idem-authz | 8086 | 인가 원장 | `/api/v1/internal/**` |
| idem-console-admin | 3001 | 관리 콘솔(정적 + `/api/v1/admin` 프록시) | 브라우저 |
| Keycloak 26 | 내부 | 토큰 발급·세션(숨김) | gate 뒤에서만 |
| PostgreSQL 16 · Redis 7 | — | 데이터·세션 | — |
| idem-relay(선택) | 8090 | 아웃박스 → Kafka | Kafka 배포만 |

## 4. 지원 플랫폼·요구사항

| 항목 | 지원 |
|---|---|
| 서버 OS | Linux x86-64 (컨테이너) |
| 배포 | Docker Compose(≥ 2.17) 단일 설치본 · Kubernetes Helm 차트(매니페스트는 K8s 1.29 스키마로 검증, Helm 3) · 오프라인(이미지 tar) |
| 런타임(이미지 안) | Java 21(Temurin), Spring Boot 3.5, Keycloak 26.8.2 |
| 데이터 | PostgreSQL 16(엔진 1종), Redis 7. Kafka 선택 |
| 브라우저(관리 콘솔·로그인 화면) | 최신 Chrome·Edge·Firefox·Safari (ES2020) |
| 기관 측 | 표준 OIDC 라이브러리 / Java 8+ SDK / 콜백 서블릿(JDK 8+ WAS) |
| 규모 | 기관(서비스) 수 제한 없음(프로파일 단위). 한도는 프로파일 `limits.tps/daily` 로 기관별(1.0.1 부터 적용; 없으면 설치본 기본 200 tps·1,000,000/일) |

## 5. 보안 기능 요약 (GS 보안성 항목 대응)

전송(TLS 는 프록시/Ingress 종료, 내부 서명·API 키), 저장(CI·주체 키 AES-256-GCM 암호화, 이름·전화 마스킹, DI HMAC), 인증(관리자 2단계, 잠금, 정책), 인가(역할·테넌트 범위·CSRF), 감사(INSERT 전용·검색), 안전 기본값(필수 비밀 없으면 기동 거부, 의존 장애 시 거부, Mock 기본 off, 시드 기관 없음), 암호 모듈 교체 가능(`CryptoProvider` — KCMVP 는 CC 단계).

## 6. 제한·알려진 것

- SAML SP·동의 카탈로그·Audit Sink SPI 는 1.0 에 없다(`docs/requirements-checklist.md` §3). SCIM 2.0 Groups **인바운드**(`/scim/v2/Groups`, authz, 내부 키)는 1.0 에, **아웃바운드**(Idem → 기관 Users·Groups)는 1.1 에 있다.
- 오류 코드·API 경로는 1.0 에서 **동결**한다(`E-IDO-1xx`, `/api/v1/admin/agencies` 등 구 이름 포함). 개명은 2.0 에서.
- 실제 K8s 클러스터 배포·오프라인 설치·백업 복구 리허설은 아직(설치 매뉴얼 §8).
