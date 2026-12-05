# ADR-016: 자체 발급 엔진 — Keycloak 을 걷어낸다 (ADR-014 대체, 2.0)

> **상태**: ✅ 채택 (사용자 결정 2026-12-01 ~ 12-05, 구현은 2.0) — 1.x(1.2.0 까지)는 ADR-014 그대로다  
> **작성일**: 2026-12-05  
> **설계**: `docs/oidc-issuer-design.md`(2026-12-05 — 시제품 측정, 미결 항목의 결정, 구현 순서)  
> **관련**: ADR-014(대체 대상), ADR-015(관리자 인증 — 일반화할 모듈), `docs/post-1.0-plan.md` §0.2·§6, `docs/execution-plan.md` §8 D11~D15, `docs/generalization-plan.md` §0 "Keycloak 유지", `docs/analysis/keycloak-26-assessment.md`, `docs/analysis/spring-boot-4-assessment.md`, `docs/saml-sp-design.md`

---

## 배경

ADR-014(2026-09-24)는 "자체 IdP 는 만들지 않는다"(`generalization-plan.md` §0, Keycloak 유지) 위에서 Keycloak 을 설치본 안에 숨기고 gate 를 표준 OIDC 의
공개 얼굴로 세웠다. 같은 결정은 **"토큰 발급·세션 경계는 Idem 코드 뒤에 두어 CC 시점에 자체 IdP 로 바꿀 수 있게 한다"** 는 단서를 달았고, 위험 표는
"CC 착수 전 자체 IdP 전환 비용을 재산정" 을 적어 두었다. 1.2(Keycloak 24.0 → 26.8.2, #292~#296)를 하면서 그 단서를 당겨 쓸 근거가 쌓였다.

### Keycloak 이 실제로 맡은 일은 좁다 (2026-11-27 코드 확인)

- **표준 OIDC 발급 엔진** — gate 의 Discovery(`OidcDiscovery`)가 약속하는 것만 쓴다: 인가 코드 + PKCE S256, refresh, RS256 ID 토큰,
  `client_secret_basic`/`client_secret_post`, userinfo, JWKS, introspect·revoke, RP-Initiated Logout, Back-Channel Logout.
- **표준 경로의 로그인 화면·아이디/비밀번호 저장소·SSO 세션.**
- **기관 client·secret 저장, 서명 키 보관.**
- **소셜 중계** — 카카오·네이버·PASS·GPKI 자리표시자. 설치본에서는 넷 다 꺼져 있다.

공개 Discovery·인가 사전 검사·정책 판정·userinfo 보강·레이트리밋은 이미 gate·hub 코드다(ADR-014).

### 치르는 값 (1.2 작업에서 잰 것)

| 항목 | 측정값 | 출처 |
|---|---|---|
| `keycloak:24.0` 이미지 취약점 | OS 22 + jar 77(CRITICAL 7), 24 줄기에 수정판 없음 — 1.2 릴리스의 이유 | 점검 문서 2회차 §4.4 |
| `keycloak:26.8.2` 이미지 | OS 0 · jar 1(guava) — 우리가 고칠 수 없다 | 점검 문서 2회차 §8 |
| 패치 올림의 파급 | 롤링 태그 `26.8` 이 26.8.1 → 26.8.2 로 넘어가며 관리 API 조건 2건이 바뀌어 main 이 깨졌다. 고정한 `26.8.2` 의 digest 도 하루 만에 바뀌었다 | 플랜 §5.5, 평가 문서 §8 |
| 메모리 | compose 컨테이너 8개 약 3.0 GiB 중 Keycloak 26 이 0.66 GiB(24 는 3.8 GiB 중 1.35 GiB) | 평가 문서 §10 |
| 버전 올림 | 정지 68초(정지 10 + 기동 55 + realm 스크립트 2.5), Keycloak 세션 전부 유실(전원 재로그인), DB·모델 마이그레이션은 되돌릴 수 없어 롤백은 덤프 복구 | 평가 문서 §10 |
| 연동 전용 코드 | gate `gate/keycloak` 1,563줄 + hub `hub/broker/keycloak` 1,434줄 | 2026-11-27 집계 |
| 시험·문서 | 시험 항목표 76행 중 15행이 Keycloak 경로. Keycloak 을 언급하는 파일은 설치·스크립트·CI 50개, 테스트 33개, 문서 128개 | 2026-11-27 집계 |
| 설치 realm 사고 | 1.0.0 ~ 1.1.7 의 설치본이 비밀번호가 공개된 기본 계정을 실어 보냈다(#295 에서 제거) | 평가 문서 §8.6 #1 |

상류 커뮤니티판은 기능 릴리스를 해마다 네 번쯤 내고 최신 마이너만 고친다고 알려져 있다(검색 수준의 확인) — 패치를 따라가려면 분기마다 위 재검증을 되풀이한다.

### 표준 경로의 구조적 틈 (2026-11-27 코드·설정 확인)

Keycloak 안에서 메우려면 테마·이벤트 리스너·authenticator 확장·관리 API 권한 확대로 Keycloak 에 더 묶인다.

1. **두 세계다.** 표준 경로(Keycloak 화면·세션·계정)와 Handoff 경로(hub 로그인 프런트·FE 세션·registry)는 로그인 화면·세션·사용자 저장소가 따로다.
   표준 경로의 사용자는 registry 에 `(sub, providerCode)` 로 처음 등록되며(`OidcRpAccessService.findOrRegister`), 간편인증으로 가입한 회원과 잇는 고리가 없다.
2. **이용자용 아이디·비밀번호 로그인은 Keycloak 에만 있다.** 코어의 인증 수단은 `IdentityVerificationProvider`·`DirectBrokerAdapter` 구현 넷(mock·NICE
   휴대폰·OACX 간편인증·AnyID)이고 registry 는 비밀번호를 갖지 않는다. Idem 콘솔에는 Keycloak 계정을 만드는 기능이 없다(`KeycloakAdminClient` 는 client
   호출만, 서비스 계정 권한도 `manage-clients`·`view-clients`) — 숨겼다는 Keycloak 관리 콘솔을 열어야 한다.
3. **설치 realm 에 비밀번호 정책이 없고**(`passwordPolicy` 미설정) **로그인 이벤트 기록이 꺼져 있다**(`eventsEnabled` 없음). gate 프런트
   (`KeycloakProxy`·`OidcFrontController`)에도 로그인 실패를 감사로 남기는 곳이 없다.
4. **compose 설치본은 Keycloak 을 개발 모드(`start-dev`)로 띄운다.**
5. **정책이 발급 뒤에 온다.** Keycloak 이 토큰을 낸 다음 gate 가 hub 에 묻고, 거부면 회수한다(ADR-014 결정 3 — 세션 정리는 최선 노력).

### CC 쪽 사정

국가용 SSO 보호프로파일(KECS-PP-1348-2025, V3.1)은 식별·인증과 토큰 발급·검증을 TOE 의 기능으로 두고 KCMVP 검증필 암호모듈 사용을 요구한다
(**검색 발췌로만 확인 — 원문 미확인, 사무국·평가기관 질의 대상**). Keycloak 내부의 암호 연산은 Idem 의 `CryptoProvider` 밖에 있다. CC 로 가려면 어차피
발급·인증 경로에서 Keycloak 을 빼야 한다는 것이 종전 계획의 전제였다.

### 시점을 정한 것

- **GS 신청이 보류됐다**(2026-12-01). 2026-11-27 의 권고는 "1.2 로 GS 를 넣고 2.0 에서 뺀다"였고, 단서가 "GS 신청이 두 달 넘게 밀리면 GS 앞에 뺀다"였다.
- **설치한 곳이 없다**(2026-12-05 — "기획에서 개발 중간"). 지금이 바꾸는 값이 가장 싸다: 이관할 데이터도, 지킬 주소도, 공지할 연동기관도 없다.
- GS 를 받은 뒤 바꾸면 인증 핵심(접근통제·암호 기능)의 변경이라 재인증 대상일 가능성이 높고(KTL 의 변경 구분 안내 — 시험기관 확인 필요), 그 사이 Keycloak
  설치 기반이 생긴다.
- 자체 발급 엔진의 토대는 Spring Security 7 이고 그것은 Spring Boot 4 다(D10 이 2.0 으로 정한 일). Boot 3.5 와 독립판 Spring Authorization Server 1.5.x 는
  2026-06 에 OSS 지원이 끝났다 — 그 위에 새로 짓지 않는다.

## 결정

1. **2.0 에서 Keycloak 을 설치본과 코드에서 뺀다.** 1.2.0 이 Keycloak 을 쓰는 마지막 판이다(체크포인트 태그).
2. **gate 가 발급 엔진(OP) 자체가 된다.** Spring Security 의 authorization server(7.x — 독립 프로젝트였던 Spring Authorization Server 가 7.0 에서 Spring
   Security 로 들어갔다)를 gate 에 올린다. Spring Boot 4 이행 뒤에 짓는다. 프로토콜 표면은 지금 Discovery 가 약속하는 범위를 넘기지 않는다.
   **Back-Channel Logout 송신은 프레임워크에 없다**(7.2.0 jar 의 클래스 목록 확인, 2026-12-01 — RP-Initiated Logout 의 `OidcLogoutEndpointFilter` 만 있다)
   — 직접 구현한다.
3. **로그인은 hub 로그인 프런트 하나다.** 표준 경로의 인가 요청도 Handoff 와 같은 인증 수단·동의·FE 세션을 지난다. 정책(`PolicyEngine`)은 **인가 코드를
   내주기 전에** 평가한다 — "발급 후 회수"가 없어진다.
4. **client 는 서비스 프로파일 그 자체다**(`protocol.type=OIDC_RP` — 프로비저닝과 `E-IDO-122` 가 없어진다). **서명 키는 Idem KMS·`CryptoProvider` 아래**에
   둔다(회전과 KCMVP 교체 지점이 하나가 된다).
5. **이용자용 아이디·비밀번호 인증 수단을 코어에 둔다.** ADR-015 의 관리자 인증 모듈(비밀번호 정책·잠금·TOTP)을 일반화하고, 계정 관리는 콘솔에서 한다.
6. **이관·호환은 하지 않는다.** 2.0 은 새 설치만 지원한다 — Keycloak 모양의 issuer·경로(`/realms/idem/…`)를 지키지 않고, 서명 키·client secret·비밀번호
   해시를 옮기지 않으며, 1.x → 2.0 업그레이드 절차를 만들지 않는다. 1.x 의 호환 장치(`LegacyNames`·`LegacySchemaRename`·`scripts/upgrade/` 의 스크립트 둘·설치
   매뉴얼의 업그레이드 절·기관 공지 문안)는 2.0 에서 지운다.
7. **SAML 은 2.1 이후다.** `docs/saml-sp-design.md` 의 Keycloak SAML client 설계는 전제가 사라졌다. 방향이 둘이고 사정이 다르다 — **Idem 이 IdP**(기관
   시스템이 SP: 클라우드 콘솔·SaaS·상용 패키지처럼 우리가 고칠 수 없는 시스템. Spring 에 구현이 없어 OpenSAML 로 직접 만든다), **Idem 이 SP**(기관의 SAML IdP 를
   인증 수단으로 받는다. `spring-security-saml2-service-provider` 가 있다). 2.0 은 발급 엔진의 로그인·정책·세션 핵심을 프로토콜과 무관하게 짠다. 프로파일
   스키마에는 `SAML_SP` 값이 아직 없다(설명에 "설계만"으로 적혀 있을 뿐) — 2.1 설계 때 넣는다.

## 검토한 대안

- **Keycloak 유지 + 틈 보강** — 테마, 이벤트 리스너로 감사 연결, 사용자 관리 API 권한 확대, authenticator 확장으로 정책을 로그인 흐름 안에. Keycloak 판에 묶인
  확장(커스텀 이미지)이 늘고, CC 앞에서 다시 걷어낸다.
- **헤드리스 발급 서버(Ory Hydra 등)** — 로그인·동의를 hub 에 위임할 수 있어 틈 1·2 는 풀린다. 그러나 남의 런타임(별도 이미지·취약점 흐름·Go)이 토큰을 내는
  구조가 그대로라 CC 에서 다시 바꾼다.
- **GS 뒤에 교체** — GS 신청이 임박했을 때의 맞는 순서였다(2026-11-27 권고). 신청 보류와 "설치한 곳 없음"으로 뒤집혔다.

## 결과

**얻는 것**
- 로그인 화면·세션·사용자 저장소가 하나가 된다. 정책이 발급 앞으로 온다. 서명 키가 Idem 아래로 들어온다.
- 사라지는 것: 컨테이너 1개(0.66 GiB), `keycloak` 스키마(26 기준 101 테이블), realm 파일 두 벌, `KC_*` 환경변수 계약, 서비스 계정 둘과 그 비밀, 분기별
  재검증, 서드파티 이미지의 취약점 흐름, "버전 올림 = 전원 재로그인".
- gate `gate/keycloak`·hub `hub/broker/keycloak`·`KeycloakProxy`·`OidcRpClientProvisioner`·`KeycloakLogoutService`·realm 정리 스크립트·`kc-test-user.py` 와
  docs-lint 의 K·R 규칙이 없어진다.

**지는 것**
- **OIDC 발급 보안을 우리가 책임진다.** 대책: 프로토콜 처리는 프레임워크 구현을 쓰고, 직접 짜는 것을 로그인 위임·정책 연결·Back-Channel Logout 송신·클레임으로
  좁힌다. 4차 적대적 점검을 2.0 동결 전에 한다. OpenID 적합성 시험(conformance suite)을 리허설에 넣는다.
- **Spring Security 가 코어에 처음 들어온다**(지금은 0 파일 — 관리 세션·내부 API 키·HMAC 은 자체 구현, `spring-boot-4-assessment.md` §0). gate 의 발급
  엔드포인트에만 건다.

**없어지는 기능**
- Keycloak 중계 로그인(`provider=broker:keycloak`, 시험 항목 D-19 — 설치본에서는 켜는 변수가 없던 경로)과 Keycloak 의 소셜 자리표시자.
- 표준 OIDC 사업자(카카오·네이버 등)를 hub 의 인증 수단으로 직접 붙이는 일은 2.0 범위에 넣을지 설계 PR 에서 정한다(미결).

**문서·시험**: 시험 항목표의 Keycloak 경로 15행을 다시 쓰고, 매뉴얼의 Keycloak 절·업그레이드 절을 지운다. 2.0 개발 동안 GS 증적 문서는 갱신하지 않고 동결 때
한 번에 다시 만든다(D15).

## 설계 PR 에서 정한 것 (2026-12-05, PR-2.0-2a — `docs/oidc-issuer-design.md`)

아래 "미결" 가운데 넷을 시제품을 돌려 보고 정했다. 근거와 세부는 설계 문서 §6·§8 이다.

| 미결이던 것 | 결정 |
|---|---|
| 인가 상태의 저장소 | **PostgreSQL**(`idem_gate`). **토큰 값은 저장하지 않고 해시로만 찾는다.** 주체는 직렬화한 객체가 아니라 우리 필드로 둔다. 프레임워크의 JDBC 구현은 쓰지 않는다(값을 평문으로 두고, 다형 역직렬화가 필요하다). Redis 에는 인가 요청 ↔ hub 왕복의 짧은 상태만 |
| `sub` | 프로파일의 `identity.subjectScheme` 을 따르되 파생 스킴만 — 기본 `PAIRWISE_HMAC`(서비스별 가명), 명시하면 `PLATFORM_ID`. 저장 스킴(`EMAIL`·`PHONE`·`EXTERNAL_SUB`)을 고른 서비스도 `sub` 는 가명이고 고른 값은 `idem_subject` 로 나간다 |
| `sid`·세션 수명·Back-Channel Logout | 세션은 hub 의 FE 세션 하나이고 gate 는 세션을 갖지 않는다. `sid` 는 FE 세션마다의 별도 난수. refresh 는 회전하고 그때마다 hub 가 세션을 확인한다 — 세션이 끝나면 토큰도 끝난다. Back-Channel Logout 은 배달 표 + 간격을 늘리는 재시도(24시간) |
| 관리자 인증 모듈과의 공유 | 나누는 것: 비밀번호 해시·정책·잠금·TOTP·비밀 봉인. 나누지 않는 것: 계정 표·세션·역할. 이용자 계정은 hub 에 두고(`LOCAL_PASSWORD` 인증 수단) registry 는 비밀번호를 갖지 않는다 |
| 소셜·외부 OIDC 인증 수단 | **2.0 에서 하지 않는다**(2.1 후보) — AI 권고, 사용자 확인 대기 |

덧붙여 정한 것: 서명 키는 gate 의 키 레지스트리에 두고 KMS 로 봉인한다(`KmsClient` 를 idem-common 으로 옮긴다) · `client_id` 는 서비스 코드, secret 은 hub 가 해시로 보관 · issuer 는 gate 공개 주소 그대로이고 경로는 프레임워크 기본(`/oauth2/…`) · Discovery 에서 `form_post` 와 `email` 계열을 뺀다.

시제품이 찾은 함정 넷(설계 문서 §8): Spring Security 를 올리기만 하면 gate 의 모든 경로가 401 · 인가 요청 검증기 설정이 기본 검증(redirect_uri)을 대체한다 · `auth_time` 은 주체의 `FactorGrantedAuthority` 에서 온다 · 프레임워크의 기본 Discovery 가 쓰지 않는 것까지 광고한다.

## 미결·확인하지 못한 것

- **공수는 여전히 재지 못했다.** 시제품(본체 930줄)이 알려 준 것은 비율이다 — 프레임워크 연결부는 작고, 큰 것은 hub 연결·아이디/비밀번호 화면·설치본 전환·삭제다. 구현은 PR 여덟으로 나눴다(설계 문서 §9).
- CC: 보호프로파일 원문, KCMVP 검증 대상 알고리즘과 ID 토큰 서명 알고리즘(RS256)의 관계 — 사무국·평가기관 질의. 키마다 알고리즘을 적어 두어 바꿀 수 있게 한다.
- 다중 인스턴스에서의 동작, 성능, OpenID 적합성 시험 — 구현 PR 에서 본다.
