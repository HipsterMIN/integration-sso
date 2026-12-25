# Idem — 변경 이력

형식: [Keep a Changelog](https://keepachangelog.com/ko/1.1.0/). 버전은 루트 `build.gradle.kts` 와 태그(`vX.Y.Z`)를 따른다. SDK 는 `idem-sdk-java/CHANGELOG.md`.

## [Unreleased]

_(2.0.0 뒤의 변경은 여기에)_

## [2.0.0] — 2026-12-25

**Keycloak 을 뺀 첫 판이다.** gate 가 표준 OIDC 의 발급 엔진이 됐고(Spring Security authorization server) 로그인은 hub 의 로그인 프런트 하나다. 1.2.0 뒤의 PR #297 ~ #350 을 묶었다(동결 PR 은 PR-2.0-4d = #350). PR 마다의 기록은 아래 `2.0 · PR-…` 항목들이다. 태그 `v2.0.0` 은 사용자가 만든다.

> **새 설치만 지원한다 — 1.x 에서 올리는 길은 없다**(설치한 곳이 없다 — `docs/post-1.0-plan.md` §0.2). 1.x 의 설정 이름 · DB · Keycloak realm 을 읽지 않는다. 기관(RP)에는 issuer(`{gate}` — 경로 없이) · client_id(서비스 코드) · client secret · 오류 코드의 접두가 달라진다.

| 무엇 | 요지 | PR |
|---|---|---|
| 바탕 | Spring Boot 3.5 → **4.2** · Jackson 2 → **3** | 1a ~ 1b-3 |
| 발급 엔진(gate) | Authorization Code + PKCE(S256 — 기본 필수, 서비스별로 끌 수 있다) · 토큰 · JWKS · Discovery · userinfo · introspect · revoke. client 는 서비스 프로파일 그 자체다. 서명 키는 KMS 로 봉인하고 회전한다. 토큰은 해시로만 저장하고 refresh 는 회전 · 재사용을 탐지한다 | 2a ~ 2c-4 · 2j |
| 로그인 | hub 의 로그인 프런트 하나가 Handoff 와 표준 OIDC 를 받는다. 이용자용 아이디 · 비밀번호(`LOCAL_PASSWORD` — 임시 비밀번호 · 2단계 · 잠금)와 관리 콘솔의 "이용자 계정" | 2d-1 ~ 2d-3 · 2f-1 ~ 2f-3 |
| 로그아웃 | 세션이 끝나면 토큰이 끝난다 · Back-Channel Logout 송신 · RP 가 시작하는 로그아웃 | 2e-1 ~ 2e-3 |
| 감사 · 한도 | gate 의 발급 사건이 hub 의 감사에 남는다 · 요청 한도와 요청 주소의 규칙(프록시의 겹 수) | 2e-4a · 2e-4b |
| 없앤 것 | **Keycloak**(코드 · 설치본 · CI) · 외부 OIDC/소셜 중계 · 1.0 개명의 호환 계층 · KR 회원 포털(설치본과 지원 범위에서) · 프로파일의 `protocol.security` · `ui` · 부르는 곳이 없는 엔드포인트 | 2h-1 ~ 2h-3 · 3a · 4a · fix-16 |
| 이름 | 오류 코드의 접두가 모듈 이름이다(`E-HUB` · `E-GATE` · `E-REGISTRY` · `E-AUTHZ` — 번호는 1.x 와 같다). 관리 API 의 기관 경로는 `/api/v1/admin/services/**` | 3b · 3c |
| 설치본 | 발급 엔진과 아이디 · 비밀번호 로그인이 기본으로 켜진다. Helm 의 Ingress 는 host 마다 하나 · 공개 경로만. compose 의 Redis 는 밀어내지 않는다 | 2g-1 · 2g-2 · fix-15 |
| 점검 | 4차 적대적 점검(HIGH 4 · MED 14 · LOW 30 안팎)과 수리 | 4b · fix-8 ~ fix-17 |
| 동결 | 문서 재작성 · 재시험(95항목 실패 0) · 성능 측정 · 취약점 점검 3회차 | 4c · 4d |

**알려진 제한**은 제품 설명서 §6 에 모았다(`docs/manuals/product-spec.md`) — 지원 범위 밖(SAML · 외부 OIDC/소셜 인증 수단 · Kafka 를 켠 구성 · KR 회원 포털), 알려진 동작, 확인하지 못한 것(공식 OpenID 적합성 시험 · Any-ID 의 끝-끝 · 시험 환경에서의 성능).

### 2.0 · PR-2.0-4d — 재시험 · 동결: 버전 2.0.0 (2026-12-25)

동결 커밋의 코드로 재시험하고 결과를 문서에 채웠다. **제품의 동작은 달라지지 않는다** — 달라지는 것은 버전 문자열 · Tomcat 의 판 · 관리 콘솔의 글자 한 줄이다.

- **버전 2.0.0**(21곳 — 루트 빌드 · Helm 차트 · 콘솔 · SDK · 웹훅의 `platformVersion` 기본값 · 문서).
- **취약점 점검 3회차**(`docs/certification/vulnerability-review-2026-12.md`):
  - Tomcat 11.0.27 → **11.0.30**(BOM 속성 `tomcat.version`). CVE-2026-118028(RewriteValve, CRITICAL)이 앱 이미지 8종의 스캔에 걸렸다 — 제품은 그 기능을 쓰지 않는다. 2026-12-11 의 스캔에는 없던 것이다.
  - 관리 콘솔의 빌드 도구 `vite` 7.3.7 → **7.3.8** · `semver` 6.3.2(lockfile 만). 개발 서버의 결함이라 배포물(정적 번들)에는 들지 않는다.
  - Spring Boot 는 4.2.0 그대로다(4.2.1 은 2.0.1 후보 — 결정 대기).
- **재시험**(2026-12-25 — 샌드박스 한 호스트: PostgreSQL 16 · Redis 7 컨테이너 + boot jar 넷):
  - 시험 항목표 95항목 — 실패 0. 자동 93항목은 설치본 스모크(✅ 118) · 적합성 대조 프로브(46/46) · 전 모듈의 단위 · 통합 테스트(2,512건 — 단위 2,267 · 통합 245, 실패 0) · CI 로, 수동 D-8(두 RP 의 단일 로그아웃)은 프로브로 돌렸다(12/12). G-6 의 폐쇄망 반입은 하지 않았다.
  - 4차 적대적 점검의 재확인(H1 ~ H3 · M1 · M2 · M6): 16건 모두 막혀 있다.
- **성능 측정 1회**(`docs/manuals/performance-report.md` — 샌드박스, 앱 · DB · 발생기가 한 호스트): Handoff 로그인 p95 153 ms · 발급 API p95 207 ms(@100 rps) · 토큰 교환 p95 88 ms, 실패율 0 %. 감사 유실 없음(감사 행 수 = k6 의 반복 수).
  - **기관 한도 200 tps 를 넘기는 것은 이 호스트에서 확인하지 못했다**(도착률이 138/s 에서 포화). 한도를 130 tps 로 낮춘 보조 실행에서는 넘는 만큼 거절하고 회복했다.
  - 부하 발생기가 주소 하나면 주소당 요청 한도(로그인 프런트 분당 3,000건)에 걸린다 — 올리고 쟀다. 실행기의 머리말과 `k6/README.md` 가 "닿지 않는다" 고 적고 있던 것을 고쳤다.
- **화면 캡처를 2.0.0 으로 다시 찍었다**: 관리 콘솔 20장(새 그림: 표준 OIDC client · 이용자 계정) · 로그인 화면 13장(새 그림: 아이디 · 비밀번호 · 비밀번호 변경 · 2단계 등록). 캡처에 비밀을 남기지 않는다 — 2단계 등록의 비밀과 QR, 웹훅 서명 비밀을 가리고 찍는다(종전 스크립트는 그대로 찍었다). 캡처 스크립트의 낡은 관리 API 경로(`/agencies/…`)를 고쳤고, 로그인 화면의 캡처는 실행마다 다른 사람으로 돈다(이미 동의한 사람이면 동의 화면이 나오지 않는다).
- **낡은 글자**: 관리 콘솔의 서비스 전용 동의 항목 카드가 "동의 단계는 Handoff 유형 — OIDC_RP 는 기관 RP 화면의 몫" 이라고 적고 있었다(fix-17 이 고친 체크박스와 같은 말 — 한 곳이 더 있었다).
- 문서: 시험 항목표의 실행 결과 열 · 성능 보고서 · 매뉴얼 넷과 제품 설명서의 "검증한 것 / 못 한 것" 과 그림 · 형상 관리 대장(2.0.0 · 결함 밀도) · GS 착수 · 현황 점검.
- **하지 않은 것**: 공식 OpenID 적합성 시험 · Any-ID 의 끝-끝 · 폐쇄망 반입 · `docker compose up` 으로 올린 설치본에서의 1회 · 발생기를 분리한 환경에서의 성능(200 tps 한도) · OWASP Dependency-Check 수동 실행.

### 2.0 · PR-2.0-4c — 동결 문서 재작성: 매뉴얼 · 시험 항목표 · 증적을 2.0 으로 (2026-12-25)

2.0 개발 동안 손대지 않던 문서(D15)를 2.0 의 코드 상태에 맞게 다시 썼다. 문서만 바뀐다. **시험 결과 · 측정값 · 화면 캡처는 넣지 않았다** — 재시험(PR-2.0-4d)에서 채운다.

- **매뉴얼**(`docs/manuals/`): 설치 · 관리자 · 사용자 매뉴얼과 제품 설명서. Keycloak 의 절차 · 화면 · 주소를 걷어내고, 자체 발급 엔진 · 로그인 프런트 · 이용자용 아이디/비밀번호 · 로그아웃 셋 · 설치본(Ingress 의 공개 경로 · Redis · 프록시의 겹 수)을 적었다. 관리자 매뉴얼에 "이용자 계정" 절이 생겼다. 제품 설명서의 기능 번호(F1 ~ F25)는 그대로 두고 F26(이용자 계정) · F27(로그인 프런트)을 더했다.
- **제품 설명서 §6 "제한 · 알려진 것"**: 지원 범위 밖 · 알려진 동작 · 확인하지 못한 것을 한곳에 모았다(4차 점검의 수리하지 않은 항목 · 수리마다의 "하지 않은 것" · 설계 문서의 열린 질문).
- **시험 항목표**: 76 → **95항목**(1.x 에서 이어 온 69 + 2.0 추가 26). Keycloak 을 지나던 7행은 뺐다(A-5 · C-3 · D-9 · D-13 · D-14 · D-15 · D-19 — ID 는 다시 쓰지 않는다). 실행 결과 열은 모두 "재시험 전(4d)" 이다.
- **인증 문서**(`docs/certification/`): 형상 · 결함 관리 대장을 1.2.0 과 2.0 까지 이었다(PR 목록 #292 ~ · 4차 점검의 결함 표). GS 착수 문서 · CC/GS 갭 분석을 2.0 의 구조로 고쳤다. 성능 보고서는 2.0 의 양식으로 바꾸고 1.1.2 의 측정값은 "1.x 의 기록" 으로 옮겼다.
- **README**: 0.x ~ 1.x 의 진행 기록(1,500줄)을 걷어내고 2.0 의 개요로 다시 썼다. 릴리스별 요약은 남기고 나머지는 이 CHANGELOG 를 가리킨다. 현황 점검(`docs/status-report.md`)도 지금의 상태로 다시 맞췄다.
- **docs-lint**: 매뉴얼 · 인증 문서에서도 옛 오류 코드 접두와 옛 경로가 위반이다(이력 예외는 이 CHANGELOG 하나). 시험 항목표의 "자동" 열에 적은 테스트 클래스 · 메서드는 저장소에 있어야 한다(T 규칙).
- **문서와 코드의 대조에서 바로잡은 문장**:
  - 기관 개발자 가이드가 "동의 단계는 표준 OIDC 에 적용되지 않는다" 고 적고 있었다 — 적용된다(로그인 프런트가 하나다).
  - 설계 문서 §11 의 로그인 프런트 주소당 한도가 옛 수치였다(초당 20 · 분당 100 · 하루 1,000 → 초당 100 · 분당 3,000 · 하루 한도 없음). 한도를 넘은 응답은 화면이 아니라 JSON 이다.
  - 설치 문서의 낡은 문장 둘(구 이름 호환의 체크리스트 항목 · 웹훅 서명 비밀의 "2.0 에서 제거 예정").
  - fix-14 의 항목(이 파일)이 "밀려난 로그인은 다음 갱신에서 `login_required`" 라고 적었다 — 토큰 갱신은 `invalid_grant`, userinfo 는 401 `invalid_token` 이다.
  - 대조와 화면 확인에서 나온 코드의 결함 셋(Handoff 의 인증 수준 · 귀환 주소 화이트리스트 둘)은 fix-17 로 따로 올렸다.
- **하지 않은 것**(4d): 재시험과 실행 결과 · 성능 측정 · 화면 캡처 · 2.0 의 취약점 점검 문서 · 버전 2.0.0.

### 2.0 · PR-2.0-fix-17 — 동결 문서를 제품과 맞춰 보다 나온 수리: Handoff 의 인증 수준 · 귀환 주소 화이트리스트 (2026-12-25)

동결 문서(PR-2.0-4c)를 코드와 대조하고 화면을 실제 스택에서 밟다가 나온 결함 셋과 낡은 글자 셋. **Handoff 서비스의 로그인 동작이 달라진다**(최소 인증 수준이 L2 이상인 서비스만).

- **Handoff 진입이 서비스의 최소 인증 수준을 청한다.** 종전에는 요청의 `level`(없으면 L1)만 봤다 — 최소 수준이 L2 인 서비스에 `level` 없이 들어오면 인증 수단에 L1 을 청했고, 아이디 · 비밀번호(`LOCAL_PASSWORD`)는 2단계를 묻지 않고 끝났다. 그 뒤 발급의 정책이 `E-HUB-105`(인증 수준 부족)로 거절해 서비스의 콜백에 오류가 갔다 — 이용자가 그 서비스에 들어갈 길이 없었다. 표준 OIDC 의 길은 이미 서비스의 최소 수준을 본다.
  - 이 로그인이 청하는 수준 = 요청의 `level` 과 서비스의 최소 수준(`policy.minAuthLevel`) 가운데 **높은 쪽**. 서비스는 더 높게 청할 때만 `level` 을 주면 된다.
  - 세션의 수준이 거기에 못 미치면 화면 없이 넘기지 않는다 — **거절 대신 다시 인증**하고, 돌아오면 세션의 수준을 올린다(L1 로 로그인한 사람이 L2 서비스로 갈 때).
  - 수준을 말하지 않는 인증 수단의 결과는 L1 로 본다(종전에는 청한 수준을 대신 적었다 — 지금의 수단은 모두 제 수준을 말한다).
  - 최소 수준이 없거나 L1 인 서비스는 달라지지 않는다. 고정 수준의 수단(Mock L1)으로는 여전히 L2 서비스에 들어가지 못한다(`E-HUB-105`) — 선택 화면이 서비스의 수준에 맞는 수단만 보이지는 않는다.
- **`idem.hub.fe.allowed-return-urls` 의 값**: hub `application.yml` 의 값 줄 아래에 옛 YAML 목록의 줄 셋이 남아 있었다. YAML 은 그것을 같은 글자열의 이어진 줄로 읽는다 — 목록의 마지막 주소 뒤에 ` - http://…` 가 붙어 그 주소는 어떤 요청과도 맞지 않았다(주소를 하나만 적으면 전부 거절된다). 4차 점검 §3 에 있던 항목인데 fix-8 ~ fix-16 이 다루지 않았다. 지웠다.
- **그 화이트리스트의 대조**: 앞머리만 견줬다 — `https://portal.example.org` 를 허용하면 `https://portal.example.org.evil.example` 도 통과했다. 앞머리가 같고 그 바로 뒤가 주소의 경계(`/` · `?` · `#` · 끝)일 때만 통과한다. 등급은 낮다 — 이 값을 읽는 것은 FE 세션 API(`/api/v1/fe-session/**`)와 KR 에디션의 회원 전환이고 2.0.0 의 설치본에는 그것을 부르는 화면(회원 포털)이 없다. hub 는 그 주소로 브라우저를 보내지 않는다(검사만 하거나 세션에 적어 응답에 실어 줄 뿐이다).
- **낡은 글자**: 관리 콘솔의 동의 단계 체크박스가 "Handoff 유형" 이라고 적고 있었다(표준 OIDC 에도 적용된다) · `settings.gradle.kts` 의 "qim 스키마" · `ci.yml` 머리 주석의 이미지 수(6종 · 8개 → matrix 가 정본이고 9개다).
- 회귀 테스트: `HandoffLoginControllerTest`(청하는 수준 · 수준이 모자란 세션의 재인증 · 돌아온 뒤 세션의 수준 · 브로커의 경우 · 수준을 말하지 않는 수단 — 6건) · `ReturnUrlAllowListTest`(본 설정 파일의 값이 주소의 목록으로 읽힌다 · 경계의 대조).
- 실제 스택(샌드박스)에서 본 것: L2 서비스에 `level` 없이 들어온 이용자 계정이 비밀번호 뒤에 2단계 등록 화면을 본다(종전에는 콜백에 `E-HUB-105`).

### 2.0 · PR-2.0-fix-16 — 브로커에서 돌아오는 길 · 부르는 곳이 없는 API 를 지운다 (2026-12-25)

4차 적대적 점검의 M9 와 §3 의 "부르는 곳이 없는 것". **엔드포인트 넷이 없어진다.**

- **브로커에서 돌아오는 길(M9)** — 직접 브로커(KR 에디션의 Any-ID · 비표준 사업자):
  - **귀환 주소(`returnUrl`)는 hub 로그인 프런트의 주소만 받는다.** 종전에는 요청이 준 주소를 대조 없이 `Location` 에 넣었다 — 인증을 마친 브라우저를 아무 주소로나 보내는 오픈 리다이렉트였다. 남의 주소로는 시작하지 않고, 사업자를 거쳐 돌아온 값도 다시 본다.
  - **돌아갈 곳이 없으면 hub 의 안내 화면으로 보낸다**(`/api/v1/handoff/login/signed-in` · 실패는 `…/failed`). 종전의 `/conversion/complete` · `/error?…` 는 2.0.0 의 설치본에 없는 회원 포털의 경로였고, 실패의 주소에는 예외의 글이 실렸다.
  - **세션 쿠키는 코어가 짓는다.** Any-ID 플러그인이 제 이름(`fe_session`)으로, `Secure` 없이 짓던 쿠키는 로그인 프런트가 읽지 못했다 — 그 로그인은 프런트에서 끝나지 않았다. 플러그인 SPI(`BrokerAuthCompletion`)가 돌아갈 곳과 쿠키를 돌려준다(**SPI 가 바뀐다** — `Result` 에 `returnTo` · `sessionCookie`, 새 메서드 `failureUrl`).
- **지운 엔드포인트**(저장소에 부르는 곳이 없다):
  - gate `POST /api/v1/auth/broker-input`(1.x 의 인증 정규화 입력)과 **`GET /api/v1/auth/{id}`** — 뒤의 것은 인증 없이 인증 결과(식별자의 해시 · 인증 수준 · 수단)를 내줬다.
  - hub **`/api/v1/sp/**`**(SP 수신 API — 회원 조회 · 등록 · 탈퇴 통지. 설치본에서는 키를 넘기지 않아 전부 401 이었다)와 그 뒤의 수신 서비스.
  - hub **`/api/ext/**`**(회원 포털이 쓰던 프록시) — 받은 요청을 registry 의 같은 경로로 넘겼는데, 그 경로를 받는 API 가 저장소 어디에도 없었다. 인증도 요청 한도도 없이 안쪽 서비스로 요청을 넘기는 문이었다.
  - 함께 없어진 설정: `idem.hub.registry.ext-api-key`(`IDEM_HUB_REGISTRY_EXT_API_KEY`) · `idem.hub.registry.inbound-api-key-hash`(`IDEM_REGISTRY_INBOUND_API_KEY_HASH`). 설치 입력값에는 없던 것들이다.
- 지운 경로가 되살아나지 않게 지키는 테스트: gate `GateExistingPathsGuardTest`(실제 요청 — 404) · hub `RemovedEndpointsGuardTest`(컨트롤러의 매핑에 그 경로가 없다).
- **설치본 스모크**: 브로커 진입의 검사를 새 동작에 맞췄다 — 남의 `returnUrl` 로는 시작하지 않고 안내 화면으로 보낸다(그 주소가 `Location` 에 닿지 않는다) · 안내 화면은 코드만 보인다. 종전의 검사는 남의 주소를 실어 보내고 502 를 기대했다 — 그대로 두면 CI 의 스모크가 깨졌다(올리기 전에 샌드박스 스택에서 돌려 찾았다).
- **하지 않은 것**: 지운 엔드포인트 뒤에 남은 것들(gate 의 1.x 인증 서비스 · hub 의 회원 이벤트 릴레이와 컨슈머)은 그대로 둔다 — 밖에서 닿는 길은 없다. 2.1 에서 정리한다.

### 2.0 · PR-2.0-fix-15 — 설치본: 공개 host 는 공개 경로만 · 예시 환경 파일 · Redis · 요청 주소 (2026-12-25)

4차 적대적 점검의 M13 · M14 와 §3 의 설치본 · 요청 주소 항목. **Helm 의 Ingress 와 compose 의 Redis 정책이 달라진다.**

- **Helm: gate · hub 의 host 는 공개 경로만 넘긴다(M13).** 종전에는 host 마다 `/` 하나여서 관리 API(`/api/v1/admin`)와 내부 API 가 공개 host 로 닿았다 — 콘솔 host 에 IP 제한을 걸어도 관리 API 는 hub host 로 열려 있었다. 이제 host 마다 Ingress 하나(`idem-gate` · `idem-hub` · `idem-console`)이고, 넘기는 경로는 `ingress.paths` 다. 관리 API 는 콘솔 host 로만 나간다(콘솔의 nginx 가 hub 로 넘긴다). `ingress.hostAnnotations.<host>` 는 그 host 에만 붙는다. **차트의 Ingress 이름이 바뀐다**(`idem` → 셋).
  - 경로의 `pathType` 은 `Prefix` 다. 다만 영숫자 · `-` · `_` · `/` 밖의 글자가 든 경로(`/.well-known`)는 `ImplementationSpecific` 으로 낸다 — ingress-nginx 의 경로 검사가 그런 경로를 `Prefix` 로 받지 않아 Ingress 가 통째로 거절됐다(이 PR 의 K8s 리허설이 잡았다. 렌더만 봐서는 보이지 않는다).
- **예시 환경 파일의 줄 끝 주석을 값 줄 위로 올렸다(M14).** `kubectl create secret --from-env-file` 은 줄 끝 주석을 값으로 넣는다(kubectl 1.35 로 확인) — 채우지 않은 `KEY=   # 생성 …` 줄이 저장소에 공개된 글자를 비밀로 만들었다. 문서의 완료 판정식도 고쳤다(종전의 식은 빈 필수 줄 18개 가운데 2개만 잡았다). docs-lint 가 예시 파일의 줄 끝 주석을 막는다.
- **compose 의 Redis 는 밀어내지 않는다**(`allkeys-lru` → `noeviction`). Idem 은 Redis 에 상태를 둔다(세션과 그 색인 · 1회용 값). 메모리가 차면 쓰기가 실패한다 — 눈에 보인다. 바깥 Redis 가 밀어내는 정책이면 hub · gate 가 기동 때 WARN 으로 알린다.
- **요청 주소**: ① 기동 가드가 `server.tomcat.remoteip.remote-ip-header` · `protocol-header` 로 켜진 Tomcat 의 처리도 본다(그 위에 `IDEM_TRUSTED_PROXIES` 를 적으면 기동하지 않는다) ② 관리 콘솔의 nginx 가 `X-Forwarded-For` 를 그대로 넘긴다 — 겹으로 세지 않는다(종전에는 관리 API 로 가는 길만 한 겹이 더 많아 겹 수 하나로 맞출 수 없었다) ③ 공개 주소가 https 인데 `IDEM_TRUSTED_PROXIES` 가 0 이면 기동 때 WARN, 겹 수를 적었는데 헤더 없는 요청이 공개 경로로 오면 한 번 WARN. 기본값(0)은 그대로다.
- **그 밖**: `IDEM_PUBLIC_URL_GATE` 끝의 `/` 를 gate 도 뗀다(종전에는 hub 만 떼어 기관이 받은 issuer 와 토큰의 `iss` 가 달라졌다) · 봉인 키(`IDEM_HUB_ADMIN_SECRET_KEY`)가 바뀌어 이용자의 2단계 비밀을 열지 못하면 500 이 아니라 안내로 끝낸다 · Helm 의 콘솔 Pod 에 보안 컨텍스트 · 읽히지 않던 입력값 `IDEM_GATE_INTERNAL_SIG_STRICT` 를 지웠다 · compose 의 KMS 는 로컬 마스터 키로 고정이다(`IDEM_*_KMS_PROVIDER` 를 읽지 않는다 — `vault` 를 고르면 뜨지 않았다. Vault 는 Helm 에서 쓴다).
- **CI**: K8s 리허설이 호스트 포트 80/443 을 누가 쥐고 있으면 누구인지 남기고 빈 포트로 넘어간다(러너가 443 을 쥔 채 와서 세 번 실패했다). 리허설의 스모크는 관리 API 를 콘솔 host 로 부르고(`ADMIN_URL`), 공개 host 로 관리 · 내부 경로가 닿지 않는 것을 본다.

### 2.0 · PR-2.0-fix-14 — 세션: 서비스의 한도는 그 서비스의 판정에만 · 끝난 세션은 되살아나지 않는다 (2026-12-25)

4차 적대적 점검의 M7 · M8. **프로파일 `policy.session` 의 뜻이 달라진다.**

- **서비스의 세션 한도가 Idem 의 로그인 세션을 조이지도 끝내지도 않는다(M7).** 종전에는 서비스로 넘어가는 순간 그 서비스의 한도로 세션 자체를 고쳤다 — 절대 만료를 당기고, 동시 세션 상한을 넘는 같은 사람의 다른 세션을 끝냈다. 세션은 여러 서비스가 함께 쓴다: 테넌트 관리자가 가장 엄한 한도(1분 · 1분 · 1개)의 서비스를 두고 이용자를 화면 없이 보내면 그 이용자의 로그인이 끊겼다.
  - **절대 만료**: 그 서비스가 받는 인증의 나이다(인증한 때에서 잰다 — `max_age` 와 같다). 넘었으면 그 서비스에는 다시 인증하고 들어간다.
  - **유휴**: 그 서비스의 활동(승인 · 토큰 갱신)에서 잰다. 다 되면 그 서비스의 토큰 갱신 · userinfo 가 거부된다.
  - **동시 세션**: 그 서비스에 로그인한 세션끼리 센다. 넘으면 오래된 로그인이 그 서비스에서 밀려난다 — 다른 서비스에는 그대로 통한다.
  - Handoff 페이로드의 `sessionPolicy` 는 그대로 나간다(기관이 제 세션에 적용한다).
- **끝난 세션이 되살아나지 않는다(M8).** 세션의 갱신 · 재인증 · 안내 플래그는 있는 세션에만 쓴다. 종전에는 그 사이에 끝난 세션(관리자가 계정을 껐다)을 늦게 온 쓰기가 되살렸고, 색인이 없어 다시 무효화해도 잡히지 않았다.
- **연동에 달라지는 것**:
  - 동시 세션 상한을 넘겨도 오래된 쪽의 Idem 세션은 끝나지 않는다 — 그래서 그때 나가던 Back-Channel Logout · 로그아웃 webhook 도 나가지 않는다. 표준 OIDC 의 RP 는 다음 토큰 갱신(`invalid_grant`)이나 userinfo(401 `invalid_token`)에서 알게 된다. Handoff 로 붙는 기관은 페이로드의 `concurrent` 로 제 세션을 센다.
  - 절대 만료가 있는 서비스에 `prompt=none` 으로 오면, 인증이 그보다 오래됐을 때 `login_required` 다.
- **하지 않은 것**: 한 서비스 · 한 세션만 끝내는 통지(client 하나의 Back-Channel Logout). 2.1 이후다.

### 2.0 · PR-2.0-fix-13 — 이용자 계정: 세워 둔 로그인 · 해시의 상한 · 2단계 등록의 기간 (2026-12-25)

4차 적대적 점검의 M10 · M11 · M12 와 이용자 계정의 작은 항목들. DB 스키마가 바뀐다(V39 — `local_account` 에 열 둘).

- **자격 증명이 바뀌면 세워 둔 로그인은 끝난다(M10).** 비밀번호 걸음을 지난 로그인이, 그사이 관리자가 다시 낸 임시 비밀번호 · 초기화한 2단계 · 주인이 바꾼 비밀번호 뒤에도 10분 동안 끝까지 갔다 — 임시 비밀번호를 본 사람이 변경 걸음에 세워 둔 로그인으로 주인이 정한 비밀번호를 덮어쓸 수 있었다.
  - 계정에 자격 증명의 판(`credential_version`)을 두고 로그인이 본 판과 대조한다 — 뒤 걸음마다, 그리고 끝난 로그인의 결과를 내줄 때.
  - 비밀번호 바꾸기 · TOTP 등록은 그 판일 때만 쓴다.
- **2단계(TOTP)는 관리자가 연 기간 안에서만 스스로 등록한다(M12).** 종전에는 2단계가 필요해진 자리에서 등록했다 — "필요" 는 요청이 정할 수 있어, 비밀번호만 아는 사람이 남의 계정에 제 TOTP 를 등록할 수 있었다.
  - 기간은 계정을 만들 때 · 임시 비밀번호를 낼 때 · 2단계를 초기화할 때 열린다. 길이는 새 입력값 `IDEM_HUB_LOCAL_ONBOARDING_HOURS`(기본 168시간)다.
  - **임시 비밀번호도 같은 기간만 통한다**(종전에는 기한이 없었다).
- **비밀번호 해시가 DB 연결과 CPU 를 다 쓰지 못한다(M11).** 로그인하지 않은 요청이 PBKDF2(31만 회)를 트랜잭션 안에서, 주소당 초 100번까지 돌릴 수 있었다.
  - 해시는 트랜잭션 밖에서 계산한다. 동시에 도는 해시의 수에 상한이 있다(코어 수의 절반, 적어도 2).
  - 로그인 한 건으로 낼 수 있는 비밀번호 제출은 열 번이다. 한 주소의 실패는 분당 60건까지만 감사에 적는다.
  - **시도는 검증보다 먼저 센다** — 동시에 보낸 시도가 잠기기 전에 모두 검증되던 것(15분에 5번이 연결 풀의 크기만큼).
- 작은 것:
  - 비밀번호가 맞았다는 사실은 로그인을 끝내지 않아도 감사에 남는다(`LOCAL_PASSWORD_ACCEPTED`).
  - 임시 비밀번호에 고정 접두(`Tmp-`)가 없다 — 이름이 `tmp` 인 계정은 임시 비밀번호를 다시 낼 수 없었다.
  - 관리 화면의 저장이 바뀐 칸만 쓴다 — 그사이 로그인 길이 고친 칸(실패 수 · 마지막 로그인)을 옛 값으로 덮지 않는다.
  - 로그인을 브라우저에 묶는 쿠키: 공개 주소가 https 면 `__Host-idemLocalLogin`(`Secure`), http 면 접두와 `Secure` 가 없다.
  - TOTP 코드와 Base32 가 기본 로케일에 기대지 않는다(아랍 숫자 · 터키어 `i`).
- **운영에 달라지는 것**: 계정을 만들고 168시간 안에 처음 로그인하지 않으면 임시 비밀번호를 다시 내야 한다. 2단계를 등록하지 않은 계정이 L2 를 요구하는 서비스에 들어가려면 그 기간 안이어야 한다 — 지났으면 관리 콘솔의 "2단계 초기화" 가 기간을 다시 연다. 관리 API 의 계정 응답에 `mfaEnrollUntil` 이 더해졌다.
- **하지 않은 것**: 콘솔의 두 항목(오류의 사유가 화면에 닿지 않는다 · 임시 비밀번호가 화면을 떠날 때까지 남는다). 동결 문서에 적는다.

### 2.0 · PR-2.0-fix-12 — 내부 서명이 요청을 묶는다 (2026-12-25)

4차 적대적 점검의 M5. gate ↔ hub 의 내부 API 를 지키는 서명의 꼴을 바꿨다(v2).

- **서명이 받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시를 묶는다.** 종전의 서명은 `HMAC(상관관계 ID:시각)` 이었다 — 요청의 어느 것도 묶지 않았다. 서명 하나를 본 쪽은 60초 동안 그 서명으로 할 수 있었다: client 의 secret 해시 읽기 · 재판정 묻기 · 감사 행을 200개씩 꾸며 넣기 · 아는 `sid` 의 토큰 폐기.
  - 두 방향(gate → hub · hub → gate)의 서명이 서로 통하지 않는다 — 서명 안에 받는 쪽의 이름이 있다.
  - **같은 요청은 한 번만 받는다**(1회용 값 — Redis). 재사용을 막는다던 설정(`idem.hub.gate.nonce-ttl-seconds`)은 읽는 코드가 없었다 — 지웠다.
  - 확인은 컨트롤러 앞의 필터가 한다. 본문은 상한(1MB)까지만 읽는다 — 종전에는 서명을 보기 전에 본문을 객체로 읽었고 상한이 없었다.
- **서명 없는 내부 요청의 답은 401 이고 본문이 없다**(종전 422 `E-IDP-403`, gate 의 세션 종료 통지는 종전에도 401). 있는 경로와 없는 경로의 답이 같다.
- **gate 는 hub 가 한 답만 hub 의 답으로 읽는다.** hub 는 서명을 확인한 요청의 답에 제 이름을 붙인다(`X-Internal-Responder`). 종전에는 hub 의 주소에서 온 404 하나로 Back-Channel Logout 의 줄을 지우고, 400 하나로 감사 사건을 지웠다 — 그 답을 hub 가 했는지 보지 않았다.
- **설치에 달라지는 것**: 없다 — 비밀은 그대로 하나다(`IDEM_HUB_INTERNAL_SIG_SECRET`). gate 와 hub 를 같은 판으로 올린다(두 꼴은 섞이지 않는다 — 2.0 은 새 설치만 지원한다). 내부 주소는 상대 서비스를 바로 가리켜야 한다(경로를 고치는 프록시를 사이에 두지 않는다).
- **남는 것**: gate ↔ hub 구간은 평문 HTTP 다. 요청을 볼 수 있는 쪽은 다시 쓰지는 못해도 내용은 읽는다.

### 2.0 · PR-2.0-fix-11 — Back-Channel Logout 송신: 주소 검사 · 멎지 않는 송신 (2026-12-25)

4차 적대적 점검의 M3 · M4 와 송신의 작은 항목들.

- **IPv6 주소가 품은 IPv4 를 꺼내 본다(M3).** 주소 검사는 JDK 의 분류 메서드를 썼는데 그것은 16바이트 주소의 접두만 본다 — `::ffff:169.254.169.254` 로 풀리는 이름이 "언제나 거절" 이라던 링크로컬(클라우드 메타데이터)까지 통과했다. 꺼내는 꼴: IPv4-mapped · IPv4-compatible · SIIT · NAT64 · 6to4 · Teredo · ISATAP. 품은 주소가 공개 주소면 그대로 보낸다.
  - 빠져 있던 대역(`192.0.0.0/24` · `198.18.0.0/15` · `240.0.0.0/4`)을 내부로 본다. 브로드캐스트는 언제나 거절한다.
- **루프백은 `…_ALLOW_PRIVATE_HOSTS=true` 로도 열리지 않는다.** 내부망의 RP 를 쓰는 설치본이 gate 자신과 같은 파드의 사이드카(관리 포트)까지 열어 주고 있었다. 개발 · 테스트는 따로 연다(`idem.gate.issuer.backchannel-logout.allow-loopback` — 설치본은 넘기지 않는다).
- **본문을 끝내지 않는 RP 에 묶이지 않는다(M4).** 종전에는 응답의 본문이 끝나기를 기다렸고 제한 시간은 머리까지만 쟀다 — 그런 RP 하나에 보내는 스레드(하나다)가 영영 묶여 모든 RP 의 통지가 멎었다. 재기동해도 같은 줄에 다시 묶였다.
  - 머리를 받으면 상태 코드를 들고 돌아와 연결을 닫는다. 보내기 전체에 기한이 있다(연결 제한 시간 + 응답 제한 시간, 기본 8초).
  - 이름 풀이에도 기한이 있다(연결 제한 시간). 풀리지 않는 이름은 닿지 못한 RP 로 다뤄 그 RP 의 다른 줄을 30초 미룬다.
  - 줄을 집을 때 횟수를 올린다 — 결과를 적지 못하는 줄(보내는 도중에 멎거나 죽는다)도 일정이 낼 수 있는 횟수를 넘기면 포기한다. 종전에는 0 인 채로 영영 다시 집혔다.
- 보내 보지 않고 미룬 줄은 한 차례의 몫(50)을 쓰지 않는다. 죽은 RP 에 밀린 줄이 많아도 다른 RP 의 통지는 같은 차례에 간다.
- **남긴 것**: 주소 검사와 연결이 이름을 따로 푼다(JVM 의 이름 캐시가 잇는다 — 캐시가 그 사이에 만료되면 틈이 난다). 닫으려면 소켓과 TLS 를 손으로 다뤄야 하고 얻는 것은 본문이 고정된 눈먼 POST 하나다. 설계 문서 §7 에 적었다.

### 2.0 · PR-2.0-fix-10 — SCIM 의 자격증명 참조는 그 서비스의 토큰만 가리킨다 (2026-12-25)

4차 적대적 점검의 H4. 1.1.0 부터 있던 결함이다.

- **프로파일의 `protocol.scim.credentialRef` 는 `secrets/agency/{그 서비스의 code}/scim-token` 만 받는다.** 종전에는 `secrets/agency/{아무 코드}/{아무 이름}` 을 받았다. 참조는 환경변수 이름(`SECRETS_AGENCY_{CODE}_{NAME}`)으로 바뀌어 읽히고 그 값이 프로파일의 `baseUrl` 로 `Authorization: Bearer` 에 실려 나간다 — 테넌트 관리자가 제 서비스에 남의 기관을 가리키는 참조와 제 서버의 주소를 적으면 남의 기관의 SCIM 토큰(같은 접두의 게이트웨이 자격증명도)을 받을 수 있었다.
  - 이름 자리도 고정했다. 코드 `GOV` 의 서비스가 이름을 `PORTAL_scim-token` 으로 적으면 코드 `GOV_PORTAL` 의 토큰과 같은 환경변수가 된다.
  - 릴레이는 보낼 때 다시 본다 — 그 전에 저장된 프로파일이 남의 것을 가리키면 읽지도 보내지도 않는다(그 줄은 `SKIPPED` 로 남는다).
  - 꺼 둔 SCIM 블록에 적힌 참조도 본다.
- **새 서비스의 코드가 이미 있는 코드와 대소문자 · 구분 기호만 다르면 만들지 않는다**(`gov-portal` 과 `GOV_PORTAL`). 두 코드는 같은 자격증명 환경변수를 읽는다. 이미 있는 서비스에는 손대지 않는다.
- **연동에 달라지는 것**: 다른 꼴의 참조를 적어 둔 프로파일은 저장 때 400 이다. 문서와 스키마의 설명은 처음부터 이 꼴(`secrets/agency/{code}/scim-token`)이었다.

### 2.0 · PR-2.0-fix-9 — 발급 엔진: 인가 요청의 크기 · 요청 한도 밖의 경로 · 감사 상한 (2026-12-25)

4차 적대적 점검의 H3 · M1 · M2 와 발급 엔진의 작은 항목들.

- **인가 요청의 크기에 상한을 뒀다(H3).** 로그인하지 않은 인가 요청은 통째로 Redis 에 10분 놓이는데 길이를 보는 것이 `nonce` 뿐이었다 — 익명 POST 하나(1.9MB)가 약 8MB 를 올렸고, 요청 한도는 건수만 센다. 수십 건이면 설치본의 Redis(512MB)가 차 세션이 밀려났다.
  - 요청 전체(이름과 값을 퍼센트 인코딩해 이은 길이)가 6,000자를 넘으면 400 이다. hub 에도 저장소에도 가지 않는다. 흔한 요청은 1KB 안팎이다.
  - gate 의 폼 본문 상한을 32KB 로 낮췄다(종전 기본 2MB — 넘으면 413).
  - `code_challenge` 는 43~128자의 정해진 글자만(RFC 7636), `acr_values` 는 256자까지 받는다. 어긋나면 RP 로 `invalid_request`.
- **발급 체인이 잡는 경로를 내놓는 엔드포인트로 좁혔다(M1).** 켜지 않은 `POST /oauth2/par` · `/oauth2/device_authorization` 이 요청 한도 밖에서 client 인증에 닿았다(프레임워크의 매처가 켜지 않은 것까지 합친다). 이제 404 다.
- **인증을 마치지 못한 실패는 전부 감사 상한(주소당 분 30건) 안에서 적는다(M2).** 종전에는 `invalid_client` 만 세어, 깨진 Basic 헤더(인증 전의 `invalid_request`)가 한도 없이 — 그것도 요청이 댄 서비스의 "토큰 요청 거절" 로 — 적혔다. 이제 `OIDC_CLIENT_AUTH_FAILED` 로 적는다. "토큰 요청 거절"(`OIDC_TOKEN_DENIED`)로 남는 것은 secret 이 맞은 뒤의 실패뿐이다.
  - bearer 토큰은 userinfo 에서만 읽는다. 다른 엔드포인트에서는 `Authorization: Bearer` 가 인증으로 통하지 않는다.
- 작은 것:
  - 같은 매개변수를 "빈 값 + 값" 으로 두 번 보내면 500 이던 것(`code_challenge` · `code_challenge_method` · `prompt`) — RP 로 `invalid_request`. `request_uri` 는 있기만 하면 400 이다(종전에도 400 — 두 번 오면 500 이었다).
  - 로그인 콜백에 `code` 가 없으면 400 이고 진행 중인 로그인은 그대로다(종전에는 `server_error` 로 끝냈다).
  - 로그인 왕복을 비울 때 쿠키의 값이 맞는 것만 그 브라우저의 것으로 센다 · 요청 하나에서 읽는 왕복 쿠키는 10개까지.
- **RP 에 달라지는 것**: 6,000자를 넘는 인가 요청 · 꼴이 다른 `code_challenge` · 256자를 넘는 `acr_values` 가 거절된다. 토큰 · introspect · revoke 의 폼이 32KB 를 넘으면 413 이다.

### 2.0 · PR-2.0-fix-8 — 로그인 프런트: 프록시 뒤의 form 제출 · 로그인 CSRF · 동의로 재인증 건너뛰기 (2026-12-25)

4차 적대적 점검(`docs/analysis/adversarial-review-2.0.md`)의 H1 · H2 · M6 과 로그인 프런트의 작은 항목들.

- **TLS 리버스 프록시 뒤에서 로그인 화면의 form 제출이 403 이던 것을 고쳤다(H1).** hub 의 허용 출처에 hub 자신의 공개 출처(`IDEM_PUBLIC_URL_HUB`)가 언제나 들어간다. 종전에는 서블릿이 본 주소(프록시 뒤에서는 `http`)로 출처를 정해, 브라우저가 붙이는 `Origin: https://…` 가 "다른 출처" 로 읽혔다 — compose 설치본의 운영 구성에서 아이디 · 비밀번호 로그인 · 동의 · 로그아웃 확인이 되지 않았다.
  - `IDEM_PUBLIC_URL_HUB` 는 브라우저가 보는 주소와 scheme · 호스트 · 포트가 같아야 한다(설치 문서에 적었다).
  - **설치 입력값 `IDEM_PUBLIC_URL_CONSOLE` 이 compose 에서 없어졌다**(52개). hub 의 허용 출처로만 가던 값이고 읽히지 않고 있었다. Helm 의 `global.publicUrl.console` 은 인그레스의 host 로 그대로 쓴다.
  - 허용 출처의 설정(`idem.hub.cors.allowed-origins`)이 읽히지 않던 것도 고쳤다(YAML 목록을 `@Value` 로 읽어 언제나 기본값이었다). 기본값은 비웠고, 설치본(compose · Helm)은 콘솔의 주소를 허용 출처로 넘기지 않는다 — 콘솔은 제 nginx 가 같은 출처로 넘긴다.
- **로그인 요청을 그것을 시작한 브라우저에 묶었다(H2 — 로그인 CSRF).** 진입에서 브라우저에 쿠키(`idemLoginBind` — HttpOnly · SameSite=Lax, https 면 `__Host-` · `Secure`)를 두고 요청에는 그 해시를 적는다. 인증 수단의 시작 · 복귀(`…/login/continue`) · 동의는 그 브라우저에서 온 것만 받는다(다르면 410).
  - 종전에는 요청의 id 만 알면 누구의 브라우저에서든 이어 갈 수 있었다. 공격자가 제 계정으로 인증만 마치고 복귀 주소를 남에게 열게 하면 그 브라우저에 공격자 계정의 세션이 심기고, 있던 세션은 끝났다(그 세션의 토큰이 폐기되고 RP 에 로그아웃이 나갔다).
  - **연동에 달라지는 것**: 로그인 프런트를 브라우저 없이 밟는 도구(스크립트 · 부하 시험)는 진입에서 받은 쿠키를 뒤 걸음에 실어야 한다. 저장소의 스모크 · 프로브 · k6 는 이미 쿠키를 들고 다닌다.
- **동의의 답은 동의 화면을 본 세션에서 온 것만 받는다(M6).** 답을 받는 문(`POST …/login/consent`)이 재인증 조건을 보지 않아, 인증 화면에 서 있는 요청에 답만 보내면 `prompt=login` · `max_age` · `acr_values` 를 건너뛰고 토큰까지 갔다.
- 작은 것:
  - 재판정에서 의존 장애가 나면 RP 의 `error_description` 에 내부 주소와 플랫폼 ID 가 실리던 것 — 오류 코드의 기본 글만 나간다.
  - 세션 쿠키의 값이 로그에 그대로 남던 것 — 해시의 앞 12자(`session=`)로 적는다(열세 곳).
  - 아이디 · 비밀번호 로그인의 1회용 값을 꺼내는 것이 원자적이지 않던 것, 돌아갈 주소에 조각(`#`)을 받던 것.
- 테스트: 다른 브라우저의 복귀 · 시작 · 동의, 화면을 거치지 않은 동의 제출, 공개 주소의 `Origin` 으로 보낸 form 제출(소켓으로 직접 — JDK 의 HTTP 클라이언트는 `Origin` 을 뺀다. 그래서 종전의 테스트가 H1 을 보지 못했다).

### 2.0 · PR-2.0-4b — 4차 적대적 점검 (2026-12-25, 문서만)

- **점검 문서 `docs/analysis/adversarial-review-2.0.md`.** 대상은 2.0 에서 새로 쓴 코드다 — gate 의 발급 엔진, hub 의 OIDC 연결부 · 로그인/로그아웃 프런트 · 이용자 계정, 설치본. 리뷰어 넷과 실제 스택에서의 공격으로 봤다.
- **결과: HIGH 4 · MED 14 · LOW 30 안팎.** 남의 계정이나 토큰을 얻는 길은 나오지 않았다. 지금의 main 은 그대로 동결할 수 없다:
  - compose 설치본을 TLS 리버스 프록시 뒤에 두면 로그인 프런트의 form 제출이 403 이다(아이디 · 비밀번호 로그인 · 동의 · 로그아웃 확인).
  - 로그인 요청이 브라우저에 묶여 있지 않다 — 링크 하나로 남의 SSO 세션이 공격자 계정으로 바뀐다(로그인 CSRF).
  - 인가 요청의 크기에 상한이 없다 — 익명 요청 수십 건으로 세션 저장소(Redis)가 찬다.
  - SCIM 의 자격증명 참조가 다른 기관의 것을 가리킬 수 있다(1.1 부터의 코드).
- **수리는 fix-8 ~ fix-16** 으로 나눠 위험 순으로 한다(점검 문서 §5). 이 항목은 문서만이다 — 제품 코드는 바뀌지 않았다.
- **결정**(2026-12-25): 점검 문서를 수리보다 먼저 올린다(1.0 점검과 같은 순서). 수리의 방향 넷은 점검 문서 §5 에 적었다.

### 2.0 · PR-2.0-4a — 동결 범위 정리: KR 회원 포털과 선언만 있던 프로파일 항목 (2026-12-11)

- **KR 회원 포털은 2.0.0 의 설치본과 지원 범위에 없다.** 로그인 화면이 Keycloak 의 로그인 흐름에 묶여 있었고(2.0 에는 Keycloak 이 없다), 가입 · 아이디와 비밀번호 찾기 · 정보 수정 · 탈퇴 화면이 부르는 `/api/v1/ext/**` 는 백엔드가 없다. 로그인은 hub 의 로그인 프런트 하나다.
  - 설치본에서 뺀 것: compose 의 `idem-kr-portal` 서비스와 `kr` 프로파일 · 입력값 `IDEM_PORT_KR_PORTAL`, Helm 의 `krPortal` 값 · `global.publicUrl.krPortal` · 포털의 Deployment · Ingress · Service, 오프라인 번들의 포털 이미지.
  - KR 에디션은 `IDEM_EDITION=kr`(Helm 은 `values-kr.yaml`)로 고른다 — hub · registry 의 KR 확장과 본인확인 플러그인이다.
  - 코드(`editions/idem-kr-portal`)는 저장소에 남긴다. CI 는 타입 검사와 빌드만 보고 이미지는 만들지 않는다.
  - **회원전환의 화면도 포털에 있었다** — 2.0.0 에는 회원전환 API 만 있다. 회원 셀프서비스(가입 · 찾기 · 비밀번호 재설정 · 정보 수정 · 탈퇴)는 2.1 이후의 과제다.
- **프로파일 항목 다섯을 뺐다**: `protocol.security`(`ipAllowlist` · `mtlsRequired`)와 `ui`(`brandName` · `logoUrl` · `locale`). 선언만 있고 읽는 코드가 없었다 — 설정해도 아무 일이 없었다. 이제 그 키를 넣은 프로파일은 저장 때 400(스키마 검증)이다. IP 제한과 mTLS 는 앞단(리버스 프록시 · Ingress)에서 건다.
- **결정**(2026-12-10): 포털은 뺀다 · 로그인만 hub 에 연결 · 셀프서비스 백엔드를 만든다 가운데 뺀다. 프로파일 항목은 뺀다 · 둘만 구현 · 미구현으로 적는다 가운데 뺀다. 7단계(재시험 · 동결)는 플랜대로 전부 한다.

### 2.0 · PR-2.0-fix-7 — 이미지 빌드가 저장소의 일시 오류에 다시 시도한다 (2026-12-10)

- **이미지 빌드의 Gradle 호출이 일시 오류에 다시 시도한다.** 의존성을 받는 저장소(Maven Central · Gradle 플러그인 포털)가 429(요청 과다) · 5xx · 시간 초과 · 연결 끊김으로 답하면 쉬었다가 다시 한다 — 네 번까지, 20초부터 두 배씩. 받은 것은 Gradle 캐시에 남아 이어서 받는다. 컴파일 오류 같은 진짜 실패는 다시 하지 않고 바로 끝낸다.
- **어디에**: Gradle 을 부르는 Dockerfile 일곱(gate · hub · registry · authz · relay · tenant-sample · KR 포털 optionA)이 `scripts/ci/gradle-retry.sh` 로 감싸 부른다. `compose --build` 로 이미지를 빌드하는 설치에도 같은 보호가 간다.
- **왜**: CI 의 `Docker Build Check` 가 Maven Central 의 429 로 네 번 실패했다. 실패한 잡만 재실행하면 초록이었다.
- **가드**: `DockerBuildInputsGuardTest` 가 감싸지 않은 Gradle 호출과 스크립트를 복사하지 않는 Dockerfile 을 막는다.
- 제품 코드 · 설정 · API · DB 변경 없음.

### 2.0 · PR-2.0-2j — PKCE 를 서비스별로 끌 수 있다 (2026-12-10)

- **프로파일 항목 `protocol.oidc.requirePkce`**(불 값, 기본 true). PKCE(S256)는 기본으로 필수 그대로다. `false` 로 적은 서비스는 `code_challenge` 없는 인가 요청도 받는다 — PKCE 를 보내지 못하는 RP 를 위한 것이다.
- **끈 서비스에서도 낮추는 길은 없다.** RP 가 `code_challenge` 를 보냈으면 verifier 가 맞아야 토큰을 준다. challenge 없이 받은 code 에 verifier 를 붙인 교환은 `invalid_grant` 다. `plain` 은 어느 쪽에서도 받지 않는다.
- **gate 는 hub 가 끈다고 말한 것만 끈다.** hub 가 주는 client 에 `requirePkce` 가 실린다. 값이 없거나 불 값이 아니면 gate 는 요구한다.
- **콘솔**: 서비스 프로파일 폼의 OIDC 항목에 "PKCE 필수" 가 생겼다(기본 켜짐). 끈 것만 프로파일에 적힌다.
- **적합성 프로브**: PKCE 를 끈 서비스를 하나 더 주면(`OIDC_NOPKCE_CLIENT_ID` · `OIDC_NOPKCE_CLIENT_SECRET`) 공식 Basic OP 모듈이 보내는 그대로(PKCE 없이) 흐름이 도는지와 그 서비스의 PKCE 검증을 본다(검사 5개). CI 의 스모크가 그렇게 돈다.
- **결정**(2026-12-09): 서비스별 선택 · 모두 필수의 두 안 가운데 서비스별 선택, 기본은 필수. 설계 문서 §11 의 "공식 적합성 시험과 어긋나는 것" 1번이 이것으로 닫혔다 — 공식 시험은 PKCE 를 끈 서비스로 돌린다.
- **확인하지 못한 것**: 공식 conformance suite 는 여전히 돌리지 못했다(이미지 저장소가 막혀 있다). 2.0 동결에 남는다.

### 2.0 · PR-2.0-3c — 개명 ②: API 경로 (2026-12-10)

- **관리 API 의 기관 경로가 서비스 경로로 합쳐졌다.** `/api/v1/admin/agencies/**`(11개 — 등록 · 목록 · 단건 · 수정 · 활성화 · 비활성화 · API Key 회전 · 웹훅 상태 · 웹훅 서명 비밀 회전 · 변경 이력 · 통계) → `/api/v1/admin/services/**`. 하위 경로와 요청 · 응답 · 권한은 그대로다. 예: `POST /api/v1/admin/agencies/{code}/rotate-key` → `POST /api/v1/admin/services/{code}/rotate-key`.
- **SP 수신 API 를 옮겼다.** `/api/qim/sp/v1/member/{query,register,withdraw}` → `/api/v1/sp/member/{query,register,withdraw}`. 요청 · 응답과 인증(`X-API-Key`)은 그대로다.
- **호환 계층은 없다** — 옛 경로는 404 다. 2.0 은 새 설치만 지원한다.
- **바꾸지 않은 것**(범위는 2026-12-09 에 확인받았다 — 경로만): 헤더 `X-Agency-Code` · `X-Agency-Key`, JSON 필드 `agencyCode` · `qimUserId`, 기관용 경로 `/api/v1/agency/**`(이벤트 · 게이트웨이 · CAST). agency 는 서비스(Service)의 굳은 이름으로 남는다 — 대응표와 남긴 이름의 목록은 `docs/naming.md` §5.2.
- **함께 고친 것**: 콘솔(서비스 목록 · 상세 · 웹훅 · 이력의 호출), 설치본 스모크, 개발용 스크립트(`seed-dev-agencies.sh` · `run-k6.sh`), CI 의 복구 대조, 기관 가이드 둘 · 운영 매뉴얼 §10 · 관리자 인증 · 설치 입력값.
- **가드**: `NamingGuardTest` 가 코드 · 스크립트 · 콘솔의 옛 경로를, docs-lint 의 N 규칙이 운영 문서의 옛 경로를 막는다(이력 · 동결 문서는 예외).
- **순서의 6단계(개명 · 호환 제거)가 끝났다.** 동결 문서(매뉴얼 · 시험 항목표 · 인증 문서)의 옛 코드와 경로는 2.0 동결의 재작성 때 고친다.

### 2.0 · PR-2.0-3b — 개명 ①: 오류 코드의 접두 (2026-12-10)

- **오류 코드의 접두가 바뀌었다 — 번호는 그대로다.** 옛 모듈 이름의 접두를 지금의 모듈 이름으로 바꿨다: `E-IDO-nnn` → `E-HUB-nnn`(50개) · `E-QS-nnn` → `E-GATE-nnn`(3개) · `E-IM-nnn` · `E-QIM-500` → `E-REGISTRY-nnn`(17개). 예: `E-IDO-105` → `E-HUB-105`, `E-QS-001` → `E-GATE-001`, `E-IM-208` → `E-REGISTRY-208`.
- **바뀌지 않은 것**: `E-AUTHZ-…` 와 영역 접두 `E-IDP-…` · `E-AGENCY-…` · `E-SSO-CAST-…` · `E-PROV-…` · `E-CONV-…` · `E-OPS-…`(35개). HTTP 상태와 문구도 그대로다.
- **호환 계층은 없다** — 2.0 은 새 설치만 지원한다. 1.x 의 코드를 견주던 기관 코드는 접두만 바꾸면 된다. 대응표는 `docs/naming.md` §5.1.
- **규칙은 확인받았다(2026-12-09)**: 접두만 바꾸는 안 · `E-IDEM-…` 하나로 합치는 안(번호가 겹치는 코드가 22개라 번호를 다시 매겨야 한다) · 그대로 두는 안 가운데 첫째.
- **가드**: `NamingGuardTest` 가 코드 · 설정 · 스크립트 · 콘솔의 옛 접두를, docs-lint 의 E 규칙이 운영 문서의 옛 접두를 막는다. 이 이력과 동결 문서(`docs/manuals/` · `docs/certification/`)만 옛 접두로 적을 수 있다.
- **남은 것**: 동결 문서(매뉴얼 · 시험 항목표 · 인증 문서)의 코드는 2.0 동결의 재작성 때 고친다. API 경로의 개명은 같은 PR 의 3c 다(위).
- **테스트의 경합 하나**: push 훅에서 `WebhookSecretIntegrationTest` 의 주소 테스트가 한 번 떨어졌다 — 요청이 보인 직후에 아웃박스 줄의 상태를 견줬다. 줄이 `DISPATCHED` 가 되기를 기다리게 했다(테스트만).

### 2.0 · PR-2.0-3a — 호환 제거: 1.0 개명의 호환 계층과 Keycloak 의 남은 것 (2026-12-09)

- **구 이름의 설정은 읽히지 않는다.** 1.0 의 개명 때 넣은 호환 계층을 지웠다 — `LegacyNames`(구 환경변수 · 설정 키 `IDO_*` · `ido.*` 등을 새 이름으로 비춰 읽던 환경 후처리기)와 그 WARN 로그.
- **구 스키마를 옮기지 않는다.** `LegacySchemaRename`(첫 기동에 `ido` · `qsign` · `qim` · `authz` 스키마를 새 이름으로 옮기고 Flyway 체크섬을 한 번 고치던 전략), `scripts/upgrade/rename-db-1.0.sh`, `init-db.sql` 의 구 스키마 가드, 입력값 `IDEM_NAMING_LEGACY_REPAIR` 를 지웠다. Flyway 는 기본 전략으로 돈다. 2.0 은 새 설치만 지원한다.
- **Keycloak 의 남은 것**: hub 의 `idem_hub.slo_idp_logout_retry` 표를 지운다(마이그레이션 V38). registry 의 소셜 계정 내부 API(`POST /api/v1/internal/users/find-by-social-sub` · `…/register-social`)와 그 조회 · DTO 를 지웠다 — 부르던 곳이 없다. gate 의 쓰지 않는 resilience4j 의존성을 뺐다.
- **설치 입력값**: compose 가 일부러 넘기지 않는 입력값이 없어졌다(`IDEM_NAMING_LEGACY_REPAIR` 가 마지막이었다).
- **검증**: idem-common 533 · registry 237 통과(지운 테스트만큼 줄었다). gate 는 resilience4j 없이 컴파일되고 hub 의 가드 테스트(`NamingGuardTest` — 구 이름을 적어도 되는 파일이 0개다)가 통과한다. 샌드박스의 실제 스택에서 이 PR 의 jar 로 앱을 다시 띄웠다 — ERROR 0, hub 가 V38 을 적용해 표가 없어졌고, 설치본 스모크 116/116. 전체 테스트는 push 훅과 CI 가 돌린다.
- **남은 것**: 개명(오류 코드 · API 경로)은 대응표를 먼저 낸다. 동결 문서(설치 매뉴얼의 업그레이드 절 등)는 2.0 동결의 재작성 때 고친다.

### 2.0 · PR-2.0-2i — OpenID 적합성 시험 리허설과 수리 (2026-12-09)

- **공식 conformance suite 는 돌리지 못했다.** 이 환경의 네트워크 정책이 suite 의 이미지 저장소를 막고, 호스팅된 suite 는 공개 주소의 OP 가 있어야 한다. 공식 시험은 2.0 동결에 남는다.
- **적합성 대조 프로브** `scripts/dev/oidc-conformance-probe.py` 를 더했다. suite 가 Basic OP · Config OP · RP-Initiated Logout 프로필에서 돌리는 시험 모듈(`oidcc-*`)의 요청을 하나씩 보내 답을 견준다 — 검사 41개, 표준 라이브러리만. 판정은 `[OK]` · `[FAIL]` · `[참고]`(일부러 다르게 한 것 · 내놓지 않는 선택 기능). 모듈의 목록과 판정은 suite 의 소스에서 읽었다. CI 의 스모크 잡이 PR 마다 돈다.
- **고친 것**: 토큰 엔드포인트(와 introspect · revoke)에서 client 인증이 실패하면 401 에 `WWW-Authenticate: Basic realm="idem"` 을 단다 — client 가 `Authorization` 헤더(Basic)로 시도했을 때만(RFC 6749 §5.2 의 MUST. 프레임워크의 기본 처리는 달지 않는다). 폼으로 보낸 인증의 실패에는 달지 않는다.
- **어긋나는 것 여섯**(고치지 않았다 — 설계 문서 §11): PKCE 가 모든 client 에 필수다 · 내놓지 않는 scope 를 `invalid_scope` 로 거절한다 · `request_uri` 를 오류 화면으로 거절한다 · userinfo 가 본문의 access token 을 받지 않는다 · `profile` scope 에 표준 프로필 클레임이 없다 · 공개 주소가 https 여야 한다. **PKCE 필수는 공식 Basic OP 시험을 막는다** — suite 의 모듈은 PKCE 를 보내지 않는다. 서비스별로 풀 수 있게 할지는 결정이 필요하다.
- **검증**: 샌드박스 실제 스택(2h-3 의 Keycloak 없는 새 설치)에서 프로브 41/41 — Mock 본인확인과 이용자 계정(아이디 · 비밀번호) 둘 다, 참고 6건. 고치기 전에는 40/41 이었다(`WWW-Authenticate` 없음). CI 단계의 셸을 샌드박스에서 그대로 돌려 통과했다. gate 의 관련 테스트(`TokenEndpointAuditTest` · 흐름 테스트) 통과 — 전체는 push 훅과 CI 가 돌린다.
- **확인하지 못한 것**: 공식 suite 의 판정 그 자체. 프로브는 그 소스를 읽고 옮긴 것이다 — 화면 캡처, 30초 뒤의 code 재사용, 동적 등록은 보지 않는다.

### 2.0 · PR-2.0-2h-3 — Keycloak 제거 ③: 설치본 · 스크립트 · CI · 문서 (2026-12-09)

- **설치본에 Keycloak 이 없다.** compose(`compose.install.yml`)의 `keycloak` 서비스 · 볼륨 · gate 의 `depends_on`, Helm 차트의 `deployment-keycloak` · realm ConfigMap · Service · Ingress(`exposeKeycloakAdmin`) · PDB · `values.keycloak.*` 를 지웠다. 컨테이너는 7개다(postgres · redis · gate · hub · registry · authz · console).
- **설치 입력값이 여섯 줄었다**: `KEYCLOAK_ADMIN_PASSWORD` · `IDEM_GATE_KEYCLOAK_CLIENT_SECRET` · `KEYCLOAK_CLIENT_SECRET` · `KEYCLOAK_PROVISIONER_CLIENT_SECRET` · `KEYCLOAK_SESSION_MANAGER_CLIENT_SECRET` · `IDEM_PORT_KEYCLOAK`. 앱에 넘기던 `KEYCLOAK_*` 환경변수(주소 · realm · client id · redirect URI)도 없다. Helm 의 Secret 필수 키에서 다섯이 빠졌다. 비밀 생성기(`gen-install-env.sh`)가 내는 키는 25 → 20개다.
- **realm 파일 두 벌**(`infra/docker/keycloak/realm-export.json` · Helm 사본)과 DB 의 `keycloak` 스키마(`init-db.sql`)를 지웠다.
- **스크립트**: `scripts/upgrade/keycloak-realm-1.2.sh` · `scripts/dev/kc-test-user.py` 를 지웠다. 백업 · 복구의 주요 표 확인은 `keycloak.realm` · `keycloak.client` 대신 `idem_gate.signing_key` · `idem_hub.local_account` 를 본다. 오프라인 번들은 Keycloak 이미지를 담지 않는다.
- **CI**: 스모크 잡의 Keycloak 컨테이너 기동 단계, 서드파티 이미지 스캔의 Keycloak, Helm 회귀의 Keycloak 검사(이미지 태그 · UID 1000 · admin URL · replica 가드)를 지웠다. Helm 회귀에 "렌더링한 어느 변형에도 Keycloak 이 없다"를 더했다.
- **docs-lint**: K(이미지 태그 단일 출처) · R(설치 realm 의 기본 계정) 규칙을 지웠다 — 대상이 없어졌다. K 는 "설치본에 Keycloak 이 없다"가 됐다(compose 3종 · install.env 견본 · 비밀 생성기 · Helm 차트 · 기동 스크립트 — 32개 파일). 컨테이너 · 입력값 · 비밀이 다시 생기는 것을 막는다.
- **개발용 compose**(`docker-compose.yml` · `compose.sso-im.yml` · `compose.sso-im-apps.yml` · `.env.example`)에서도 Keycloak 서비스 · `--profile keycloak` · 브로커 모드를 지웠다.
- **문서**: 설치 가이드, 설치 입력값, 운영 매뉴얼(§2.4 의 1.2 보수 창 절차는 없어졌다 — 2.0 은 새 설치만 지원한다. 단일 로그아웃의 확인 방법을 2.0 의 로그로 고쳤다), 기관 운영 · 개발자 가이드, k6 README(시나리오 12 의 설명이 1.x 의 것이었다), Helm README, 루트 README(머리 부분을 지금에 맞추고 옛 본문에는 기록이라는 표시를 달았다).
- **남은 것**: DB 표 `idem_hub.slo_idp_logout_retry` · registry 의 소셜 계정 내부 API · gate 의 resilience4j 의존성 · `scripts/upgrade/rename-db-1.0.sh` 는 호환 제거 단계에서 지운다. 동결 문서(매뉴얼 · 시험 항목표 · GS 증적)와 `docs/internal` · `wiki` · README 옛 본문의 Keycloak 서술은 2.0 동결의 재작성 때 고친다. KR 포털의 로그인 화면은 결정 대기다(Keycloak 로그인 테마에 기대던 화면이다).
- **검증**: Keycloak 없는 실제 스택 리허설(샌드박스) — Keycloak 을 내리고, 빈 DB 에 이 PR 의 `init-db.sql` · 비밀 생성기(20개 키) · jar · 기동 스크립트로 새로 설치했다. 앱 넷이 30초에 떴고(ERROR 0) DB 에 `keycloak` 스키마가 없고 앱 프로세스의 환경에 `KEYCLOAK_*` 가 없다. 설치본 스모크 116/116(첫 로그인 방식), 단일 로그아웃 프로브 12/12(RP 둘 · 아이디 · 비밀번호 로그인 — SSO · Back-Channel Logout · 옛 토큰 폐기), 백업 → 새 DB 로 복구 → 표 수 대조(새 주요 표 `signing_key` 1 · `local_account` 2). compose 4종이 `docker compose config` 를 통과했다(`compose.install.yml` 은 생성기의 값으로 — 컨테이너 7개). docs-lint 통과 — 설치 입력값 54개, 설치본에 Keycloak 없음 32개 파일. 입력값 하나를 되돌려 넣어 K 규칙이 잡는 것을 봤다. 이 PR 은 앱 코드의 동작을 바꾸지 않는다(주석 · 스키마 설명 · 빌드 파일의 주석). 단위 · 통합 테스트는 push 훅과 CI 가 돌린다.
- **확인하지 못한 것**: Helm 차트를 이 환경에서 렌더링하지 못했다(helm 이 없다) — CI 의 helm-lint 와 K8s 리허설이 본다. 메모리 권장값(8 GB)은 Keycloak 이 빠진 뒤로 다시 재지 않았다.

### 2.0 · PR-2.0-2h-2 — Keycloak 제거 ②: 중계 로그인과 Keycloak 세션 (2026-12-09)

- **이 PR 뒤로 gate 와 hub 는 Keycloak 을 부르지 않는다.** Keycloak 의 주소와 client secret 없이 뜬다(기동 가드 `KeycloakProperties` 가 없어졌다). 설치본의 Keycloak 컨테이너와 그 입력값은 2h-3 이 걷는다.
- **gate 에서 없앤 것**: `keycloak` 패키지(인가 URL 발급 `/api/v1/oidc/{provider}/auth-url` · 콜백 `/api/v1/oidc/keycloak/callback` · JWKS 검증 · 세션 종료) · 내부 세션 종료 API `/api/v1/internal/session/logout` · PKCE 저장소(`PkceService`)와 그것만 쓰던 `RedisTemplate<String, Object>` · Keycloak JWKS 캐시 · 지표 `slo.keycloak.*` · 설정 `idem.gate.keycloak.*` · `idem.gate.pkce.*` · 쓰지 않던 resilience4j 인스턴스(`idp-broker`). 바깥을 부르는 HTTP 타임아웃의 설정 키는 `idem.gate.http.*` 가 됐다(값은 그대로).
- **hub 에서 없앤 것**: `broker/keycloak`(콜백 `/api/v1/broker/callback` · JWKS · 소셜 계정 연결) · gate 의 콜백이 부르던 `/api/internal/v1/oidc/complete` · OIDC state 저장소 · 바인드 코드(`/api/v1/fe-session/bind`) · 단일 로그아웃의 IdP 단계(`IdpSessionRevoker` · 재시도 큐와 릴레이) · Keycloak 이 세션 종료를 알리던 `/api/internal/v1/session/idp-logout` · FE 세션의 `idpSub` · `idpSid` 와 역인덱스 · registry 의 소셜 계정 호출 · 설정 `idem.hub.keycloak.*` · `idem.hub.broker.mode` · `idem.hub.slo.retry.*` · resilience4j 인스턴스 `keycloak-client`.
- **브로커 진입**(`/api/v1/broker/{이름}/authorize`): 직접 브로커(플러그인 어댑터 · 비표준)만 처리한다. 외부 OIDC 사업자(`provider_type` 이 표준 OIDC 이거나 이름이 `_OIDC` 로 끝나는 것)는 `502 E-IDP-401` 로 거절한다 — 직접 브로커로 흘려보내지 않는다. 그런 사업자를 hub 의 인증 수단으로 직접 붙이는 일은 넣지 않았다(2.1 후보, 설계 문서 §6.7).
- **설치 입력값**: `IDEM_HUB_BROKER_MODE`(compose · Helm `hub.brokerMode`)와 `IDEM_HUB_SLO_RETRY_*` 가 없어졌다. compose 가 일부러 넘기지 않는 것은 1개가 남는다(개명 호환).
- **스모크 ④′**: Keycloak 관리 API 왕복 대신 "1.2 의 Keycloak 길은 없다"를 본다 — gate 셋 · hub 넷이 404, 외부 OIDC 사업자의 브로커 진입은 502. K8s 리허설은 스모크에 내부 서명 비밀을 넘기지 않는다.
- **남은 것**: DB 의 `idem_hub.slo_idp_logout_retry` 표와 registry 의 소셜 계정 내부 API(`…/find-by-social-sub` · `…/register-social`)는 쓰는 곳이 없어졌다 — 호환 제거 단계에서 지운다. gate 의 resilience4j 의존성도 쓰는 곳이 없다. README 의 Keycloak 절과 나머지 문서는 2h-3.
- **검증**: gate 단위 266 · hub 단위 845 · KR 에디션 hub 35 통과(가드 테스트가 지운 경로를 404 로 고정하고, gate 가 Keycloak 설정 없이 뜨는 것을 본다). 통합 테스트는 gate 104건 전부와 hub 의 관련 여섯(로그인 프런트 · 표준 OIDC 로그인 · 로그아웃 · 세션 종료 · 기관 간 SSO · Handoff — 51건)을 먼저 돌렸고, push 훅이 전체를 돌렸다(gate 104 · hub 124 · KR 에디션 hub 7 — 실패 0). 샌드박스의 실제 스택에서 이 PR 의 jar 와 기동 스크립트로 앱을 띄워 스모크가 116/116 이었다(발급 엔진 구간과 Handoff 진입을 포함한다). docs-lint 통과 — 설치 입력값 54개.
- **확인하지 못한 것**: KR 에디션의 직접 브로커 인증 수단(Any-ID)을 끝까지 밟아 보지 않았다(벤더 SDK 가 있어야 한다) — 어댑터 선택과 주소 조립은 단위 테스트가 본다.

### 2.0 · PR-2.0-2h-1 — Keycloak 제거 ①: 표준 OIDC 의 Keycloak 길 (2026-12-09)

- **없앤 것**: gate 가 Keycloak 을 앞에서 가리던 프런트(`oidcfront` 13개 클래스 — `/realms/**` · `/resources/**` 프록시, 발급 엔진을 끈 gate 의 루트 Discovery, Back-Channel 수신 `/api/v1/oidc/backchannel-logout`, 프런트의 요청 한도) · hub 가 Keycloak 에 client 를 만들던 프로비저너와 Keycloak 관리 API 클라이언트 · 토큰 교환 때의 판정 API(`/api/internal/v1/oidc-rp/access`) · 설정 `idem.gate.oidc-front.*`(`IDEM_GATE_FRONT_RL_*`) · `idem.hub.oidc-rp.*` · 오류 코드 `E-IDO-122`.
- **관리 API · 콘솔**: `GET …/services/{code}/oidc-client` 은 프로파일에서 답한다 — `clientId` 는 서비스 코드, `issuer` 는 gate 의 공개 주소(경로 없이)다. `secretIssued` · `secretRotatedAt` 을 더했다. `POST …/oidc-client/secret` 은 hub 가 secret 을 만든다(32바이트, base64url 43자) — 응답에서 한 번 보이고 hub 에는 SHA-256 해시만 남는다. 표준 OIDC 가 아닌 서비스에는 400 `E-IDO-121` 이다. 프로파일 저장은 바깥 시스템을 부르지 않는다. 콘솔의 카드는 secret 을 발급했는지와 언제인지를 보이고, 발급 전에는 버튼이 "발급"이다.
- **운영에서 달라지는 것**: 프로파일을 저장한 뒤 secret 을 한 번 발급해야 토큰을 받는다. 1.2 는 Keycloak 이 client 를 만들면서 secret 도 만들어 두었다(아무도 본 적 없는 값이었다).
- **기관 RP 에 주는 값**: issuer `{gate}` · client_id = 서비스 코드 · secret. 1.2 의 issuer(`{gate}/realms/idem`)와 client_id(`idem-svc-{code}`)로는 아무것도 열리지 않는다(404 · 400).
- **남은 것(다음 PR)**: Keycloak 중계 로그인(gate `keycloak` · hub `broker/keycloak`)과 Keycloak 세션 종료의 코드는 그대로 있다. 중계 로그인의 브라우저 구간은 이 PR 로 끊겼다 — 브라우저가 Keycloak 의 로그인 화면에 닿던 길이 그 프런트였다. 기본 설치본은 그 길을 쓰지 않는다(브로커 제공자 기본값이 비어 있고 realm 의 외부 IdP 는 꺼져 있다). 2h-2 가 그 코드를, 2h-3 이 설치본의 Keycloak 을 걷어낸다.
- **스모크**: ② 새 Discovery + 옛 경로 셋이 404 · ③ client_id 가 서비스 코드 · hub 가 만든 secret · 상태의 발급 여부 · ④ 인가 요청의 사전 검사(PKCE 없는 요청은 RP 로 `invalid_request`, 모르는 client · 1.2 의 client_id · 등록되지 않은 redirect_uri 는 400). 설치 realm 의 기본 계정 검사(1.2 PR-1.2-3a)는 Keycloak 의 로그인 화면이 gate 뒤에서 사라져 함께 없앴다. K8s 리허설과 CI 복구 리허설의 `/realms/idem` 검사도 걷었다.
- **문서**: 온보딩 가이드 · 설치 가이드 §5.1 · 설치 입력값(프런트 한도 넷이 빠졌다 — compose 가 일부러 넘기지 않는 것은 4개가 남는다: Keycloak 세션 종료의 재시도 셋과 개명 호환 하나) · 기관 개발자 · 운영 · 연동 가이드 · 운영 매뉴얼의 표준 OIDC 대목을 새 issuer 로 고쳤다. Keycloak 컨테이너의 운영을 적은 대목은 2h-3 에서 걷는다.
- **검증**: gate 단위 323 · hub 단위 891 · idem-common 541 통과(가드 테스트가 Keycloak 프런트의 경로를 404 로 고정한다). hub 통합 테스트 가운데 다시 쓴 둘이 통과했다 — 표준 OIDC client 17건(실제 PostgreSQL: 상태 · 발급 · 겹침 · 감사)과 C-7 승인 1건. 전체 통합 테스트는 push 훅이 돈다. 콘솔은 타입 검사 · 단위 36건 · 빌드. 샌드박스의 실제 스택에서 고친 스모크가 110/110 이었고(관리자가 이미 등록된 상태로 다시 돌린 것이다), 콘솔 카드를 실제 브라우저로 봤다(발급 전 "없음" → 발급 → 회전 때만 확인을 묻는다). docs-lint 통과 — 없어진 오류 코드는 이력과 동결 문서(매뉴얼 · 시험 항목표)에서만 받는 규칙을 더했다.
- **확인하지 못한 것**: 운영 규모의 client 수에서 상태 조회의 비용(조회마다 프로파일 한 번 · secret 두 번을 읽는다 — 관리 화면이라 재지 않았다). Keycloak 을 거치는 인증 수단(`kc:` 접두)을 설정한 설치본이 이 판으로 올라오는 경우는 다루지 않았다 — 설치한 곳이 없다(D14).

### 2.0 · PR-2.0-fix-6 — 결함 수리(순서 밖): fix-5 가 잘못 가른 입력값 하나 (2026-12-09)

- **결함**(fix-5 에서 만들었다): 로그인 프런트의 브로커 제공자 설정(`IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS`)을 "Keycloak 중계 로그인 — 2h 에서 없어진다"로 보고 compose 가 넘기지 않는 목록에 뒀다. 그 설정은 Keycloak 만의 것이 아니다 — `/api/v1/broker/{이름}/authorize` 는 플러그인의 직접 브로커 인증 수단(KR 에디션의 Any-ID 등)으로도 가고, 그 수단을 로그인 프런트의 선택 화면에 올리는 길이 이 설정 하나다. compose 로 설치한 KR 에디션은 그 값을 줄 수 없었다(fix-5 앞에도 그랬다 — fix-5 는 그것을 고치지 않고 문서에 "넘기지 않는다"고 적었다).
- **수리**: compose 가 넘긴다(기본은 빈 값). docs-lint 의 "넘기지 않는 목록"에서 뺐다(8개가 남는다 — Keycloak 과 함께 없어지는 7개와 개명 호환 1개). 문서의 그 줄을 고쳤다.
- **어떻게 알았나**: 2h(Keycloak 제거)의 범위를 조사하다가 — 브로커 진입은 중계 로그인과 직접 브로커가 함께 쓴다.
- **검증**: docs-lint 통과 · `docker compose config` 가 새 줄을 그린다. 제품 코드는 바뀌지 않았다.
- **확인하지 못한 것**: KR 에디션의 직접 브로커 인증 수단을 그 설정으로 선택 화면에 올려 끝까지 밟아 보지 않았다(벤더 SDK 가 있어야 한다).

### 2.0 · PR-2.0-2g-2 — 전환 ②: k6 · 단일 로그아웃 프로브 · 기관 샘플 RP 를 새 issuer 로 (2026-12-09, 플랜 §6 #2~#4)

- **무엇**: 전환(2g)의 둘째 조각이다. 발급 엔진을 쓰는 쪽(시험 도구와 기관 샘플)을 새 issuer 로 옮겼다. 이것으로 2g 가 끝났다 — Keycloak 을 부르는 것은 제품 안의 옛 경로뿐이고 2h 가 걷어낸다.
- **k6 시나리오 12**(`k6/scripts/12-oidc-token.js` · `scripts/perf/run-k6.sh`): gate 의 인가 요청 → hub 로그인 프런트(Mock 본인확인, VU 마다 다른 사람) → 토큰 교환 → userinfo → 로그아웃. client_id 는 서비스 코드다. Keycloak 의 시험 사용자를 만들던 준비가 없어졌다. 지표 이름은 그대로다(`oidc_token_duration` …).
- **단일 로그아웃 프로브**(`scripts/dev/slo-probe.py` — 다시 썼다): RP 둘로 로그인 · SSO · RP 가 시작하는 로그아웃 · 다른 RP 의 Back-Channel 수신 · 옛 토큰의 무효를 판정한다. ID 토큰과 logout token 의 RS256 서명을 표준 라이브러리만으로 확인한다. 인증 수단은 Mock 이 기본이고 이용자 계정(`LOGIN_PROVIDER=LOCAL_PASSWORD`)으로도 돈다.
- **기관 샘플 RP**(`idem-tenant-sample`): issuer 의 기본값이 gate 의 공개 주소(경로 없이)가 됐다. scope 의 기본값에서 `email` 을 뺐다 — 발급 엔진은 `openid` 와 `profile` 만 받고 그 밖은 `invalid_scope` 로 돌려보낸다.
- **리허설 · 복구 뒤의 검사**: K8s 리허설의 운영 전환 단계가 새 엔진의 Discovery 와 JWKS 를 본다. CI 의 DB 복구 리허설이 복구 뒤의 서명 키(`kid`)가 복구 전과 같은지 본다 — 봉인된 키가 덤프에 실려 돌아오는가.
- **리허설**(샌드박스의 실제 스택):
  - k6 시나리오 12 를 실행기로 1회(DRY RUN) — 통과. 부하를 건 측정은 하지 않았다.
  - 프로브: Mock 으로 12/12, 이용자 계정으로도 통과.
  - 기관 샘플 RP 를 새 issuer 에 붙여 실제 브라우저로: 로그인(RP 가 ID 토큰의 서명을 JWKS 로 확인) → 다른 RP 로 SSO → 그 RP 의 로그아웃 → 기관 샘플 RP 가 Back-Channel Logout 을 받아 세션을 끝냈다.
- **테스트**: 기관 샘플 91건(실패 0, 건너뜀 10 — 종전과 같다). hub · gate 는 바뀌지 않았다.
- **확인하지 못한 것**:
  - **부하 측정**(시나리오 12 의 문턱 — 토큰 교환 p95)은 하지 않았다. 2.0 의 재시험 때 한다.
  - K8s 리허설과 CI 복구 리허설에 더한 검사는 로컬에서 돌리지 못했다 — 이 PR 의 CI 가 돌린다.
  - 캡처 스크립트 둘은 주석만 고쳤다. 새 화면(이용자 계정 · 아이디 비밀번호)의 캡처는 2.0 동결 때 매뉴얼과 함께 다시 만든다.

### 2.0 · PR-2.0-fix-5 — 결함 수리(순서 밖): compose 설치본이 선택 입력값을 넘기지 않았다 (2026-12-09)

- **결함**(1.0.1 · 1.1 부터): `docs/install-inputs.md` §4 는 선택 입력값을 compose 는 `install.env` 에 적는다고 안내한다. 그런데 compose 는 `environment` 에 적힌 것만 컨테이너에 넘긴다 — 거기 없는 이름은 `install.env` 에 적어도 닿지 않았다. 오류도 경고도 없다. compose 로 설치한 곳에서는 hub 인증 엔드포인트의 한도 · SCIM · 감사 이상 탐지 같은 값을 바꿀 수 없었다(Helm 은 `config` 맵이 통째로 가므로 해당하지 않는다). 2g-1 의 리허설에서 봤다.
- **수리**: hub 의 18개를 compose 가 넘긴다 — `IDEM_HUB_AUTH_RL_*`(4) · `IDEM_HUB_AUTHZ_EVENTS_POLL_*`(2) · `IDEM_HUB_SCIM_*`(4) · `IDEM_HUB_AUDIT_ANOMALY_*`(6) · `IDEM_HUB_AUDIT_WAL_ENABLED` · `_REPLAY_INTERVAL_MS`. 기본값은 앱과 같다. 넘기지 않는 9개는 문서의 그 줄에 그렇다고 적었다 — Keycloak 과 함께 없어지는 8개(gate 프런트 한도 · 세션 종료 재시도 · 중계 로그인)와 개명 호환 1개.
- **다시 생기지 않게**: `scripts/ci/docs-lint.py` 에 I 규칙을 더했다(pre-commit 과 CI 의 "문서 정합성"이 돌린다). §4 에 적힌 이름은 앱이나 compose 가 아는 이름이어야 하고, compose 가 `${이름}` 으로 읽어야 하며, compose 의 기본값은 앱의 기본값과 같아야 한다. 일부러 다른 것(넘기지 않는 9개 · 설치본이 켜는 3개)은 규칙 안의 목록에 까닭과 함께 있다. 수리 전의 compose 에 돌리면 위반 18건이 나오고, 기본값 하나를 바꾸면 그 줄을 짚는다.
- **2g-1 의 문서 고침**: "30개 가운데 나머지 26개"라고 적었는데 정확히는 31개 가운데 27개였다 — compose 의 주석에만 나온 이름 하나(`IDEM_HUB_AUDIT_WAL_ENABLED`)를 넘기는 것으로 잘못 세었다.
- **검증**: docs-lint 통과(설치 입력값 62개 · compose 전달 일치) · `docker compose config` 가 새 줄 18개를 그린다. 제품 코드(Java)는 바뀌지 않았다.
- **확인하지 못한 것**: compose 로 컨테이너를 올려 값이 실제로 닿는지는 보지 않았다 — 그려 본 것까지다. 변이 점검은 위의 두 가지(수리 전 · 기본값 하나)만 했다.

### 2.0 · PR-2.0-2g-1 — 전환 ①: 설치본에서 발급 엔진과 아이디 · 비밀번호 로그인을 켠다 (2026-12-09, 플랜 §6 #2~#4)

- **무엇**: 전환(2g)의 첫 조각이다. 설치본(compose · Helm)이 자체 발급 엔진(gate)과 이용자용 아이디 · 비밀번호 로그인(hub)을 켜고 올라오고, 설치본 스모크가 새 엔진으로 끝-끝을 돈다. 제품 코드(Java)는 바뀌지 않았다 — 앱의 기본값은 그대로(끔)이고 설치본이 켠다. Keycloak 은 아직 함께 뜬다(2h 에서 걷어낸다) — 그동안 두 issuer 가 모두 통한다.
- **새 설치 입력값**(`docs/install-inputs.md`):
  - 비밀 `IDEM_GATE_KMS_MASTER_KEY`(base64 32바이트) — 발급 엔진 서명 키의 봉인. 없으면 compose 가 올라오지 않는다. 바꾸면 gate 가 기동을 거부한다(리허설에서 봤다 — "로컬 마스터 키 복호화 실패").
  - 선택: `IDEM_GATE_ISSUER_ENABLED`(true) · `IDEM_GATE_KMS_PROVIDER`(local) · `IDEM_HUB_LOCAL_LOGIN_ENABLED`(true) · `IDEM_HUB_LOCAL_MFA_REQUIRED`(false) · `IDEM_HUB_LOCAL_MFA_ISSUER`(Idem) · 서명 키의 회전(`IDEM_GATE_ISSUER_KEY_*`) · 내부망 RP 로 가는 로그아웃 통지(`IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS`).
- **설치본**: compose(gate · hub 의 환경 — 발급 엔진의 선택 입력값 8개도 컨테이너에 넘긴다) · Helm(`gate.issuer.enabled` · `gate.kms.*` · Secret 의 새 키 · `hub.config.IDEM_HUB_LOCAL_LOGIN_ENABLED`) · 비밀 생성기와 예시 파일 · CI 의 부트 jar 기동(`scripts/ci/start-apps.sh`).
- **스모크 ⑨**(`scripts/ci/install-smoke.sh` — 검사가 76건에서 109건이 됐다): Discovery · JWKS → 인가 코드(Mock 본인확인) → 토큰 · userinfo · introspect → refresh 회전과 재사용 탐지(그 로그인의 토큰이 모두 끝난다) → SSO(화면 없이) → RP 가 시작하는 로그아웃(세션의 토큰 폐기 · 다시 로그인 화면) → 이용자 계정으로 로그인(임시 비밀번호 → 틀린 비밀번호 → 첫 로그인 변경 → `amr` 에 `LOCAL_PASSWORD`) → 계정을 끄면 세션과 토큰이 끝난다 → 발급 엔진의 사건이 hub 의 감사에 남는다(발급 · 재사용 · 폐기 · client 인증 실패) → 지어낸 `X-Forwarded-For` 가 감사의 주소가 되지 않는다. 새 엔진의 client_id 는 서비스 코드이고 secret 은 ③ 에서 회전한 것 그대로다.
- **리허설**(샌드박스의 실제 스택 — PostgreSQL 16 · Redis · Keycloak 26.8.2 · 부트 jar 넷): 고친 생성기로 만든 `install.env` 와 고친 기동 스크립트로 빈 DB 에서 올리고, 고친 스모크를 첫 로그인 조건으로 돌렸다 — 통과. 실제 브라우저(Chromium)로 콘솔의 "이용자 계정" 화면과 로그인 프런트의 화면(선택 → 비밀번호 → 틀린 비밀번호 → 첫 로그인 변경 → 2단계 등록 → 콜백)을 한 번 밟았다 — 2f-2 · 2f-3 에서 미룬 확인이다.
- **알게 된 것**(`docs/oidc-issuer-design.md` §11):
  - 관리 콘솔은 아직 Keycloak 의 issuer 와 client_id(`idem-svc-{코드}`)를 보인다 — 새 엔진의 값(issuer = gate 의 공개 URL · client_id = 서비스 코드)으로는 2h 에서 바뀐다.
  - **compose 설치본이 넘기지 않는 선택 입력값이 있다**(1.0.1 · 1.1 부터): 문서가 `install.env` 의 입력값으로 적은 이름 가운데 30개가 compose 에 없어 컨테이너에 닿지 않았다. 이 PR 은 발급 엔진의 것만 넘기게 했다. 나머지 26개는 순서 밖의 수리 PR 로 고친다.
  - 이용자의 2단계 등록 화면에 QR 이 없다(키와 링크만).
- **확인하지 못한 것**:
  - **Helm 차트를 로컬에서 그려 보지 못했다**(helm 을 받을 수 없었다). CI 의 helm lint · template · kubeconform 과 K8s 리허설(이 PR 은 차트와 스모크를 고쳐 리허설이 돈다)이 본다.
  - compose 로 컨테이너를 올려 보지 않았다 — 리허설은 부트 jar 다. CI 는 `docker compose config` 로 그려 보기만 한다.
  - 마스터 키를 잃은 뒤의 복구(서명 키 표를 비우고 새로 시작)는 돌려 보지 않았다. Vault 로 봉인하는 구성도 돌려 보지 않았다.
  - 변이 점검은 하지 않았다(`CLAUDE.md` 의 검증 지시).

### 2.0 · PR-2.0-2f-3 — 콘솔의 이용자 계정 화면 (2026-12-09, 플랜 §6 #3)

- **무엇**: 2f 의 셋째 조각이다. 관리 콘솔에 "이용자 계정" 화면을 더했다 — 2f-1 의 관리 API 를 쓴다. 이것으로 2f(이용자용 아이디 · 비밀번호)가 끝났다. 제품 코드(Java)는 바뀌지 않았다.
- **화면**(`idem-console-admin`): 추가(임시 비밀번호 1회 표시) · 표시 이름과 상태 바꾸기 · 임시 비밀번호 다시 내기 · 잠금 해제 · 2단계 초기화. 관리자 계정 화면과 같은 모양이고 전역 SYSTEM_ADMIN 에게만 보인다.
  - 상태는 ACTIVE 와 DISABLED 만 고른다 — 잠금은 실패 횟수가 건다(hub 가 LOCKED 를 받지 않는다). 잠긴 계정은 "잠김" 으로 보이고 잠금 해제로 푼다.
  - 세션이 끝나는 작업(끄기 · 임시 비밀번호 다시 내기 · 2단계 초기화)은 그렇다고 묻고 한다.
  - 아이디의 규칙(소문자 · 숫자 · `._-` 3~64자)은 화면에서 먼저 본다 — hub 와 같은 규칙이다.
- **테스트**: 콘솔 단위 6건(`test/localAccounts.test.ts`) — 아이디 규칙 · 표시 이름 길이 · 경로 · 만들기 본문 · 잠김 판정 · 바꾸기 본문(바뀐 것만 · LOCKED 는 보내지 않는다).
- **검증**: 콘솔 typecheck · 단위 테스트 36건(30 + 6) · 빌드 — 실패 0. Java 모듈은 바뀌지 않았다(hub 단위 908 · 통합 127 그대로).
- **확인하지 못한 것**:
  - **실제 브라우저에서 화면을 보지 않았다.** 타입 검사와 단위 테스트, 빌드만 했다 — 화면의 모양과 버튼의 동작은 2g 의 리허설에서 본다.
  - 변이 점검과 실제 스택 리허설은 하지 않았다(`CLAUDE.md` 의 검증 지시).

### 2.0 · PR-2.0-2f-2 — 아이디 · 비밀번호 인증 수단과 로그인 화면 (2026-12-09, 플랜 §6 #3)

- **무엇**: 2f 의 둘째 조각이다. 2f-1 의 이용자 계정으로 로그인하는 길을 열었다 — 인증 수단 `LOCAL_PASSWORD` 와 hub 로그인 프런트의 화면이다. **기본은 꺼져 있다**(`IDEM_HUB_LOCAL_LOGIN_ENABLED`, 기본 false) — 설치본에서 켜는 것은 2g 다. 콘솔 화면은 2f-3 이다(`docs/oidc-issuer-design.md` §6.6).
- **걸음**: 비밀번호 → (임시 비밀번호면 바꾸기) → (2단계가 필요하면 TOTP 등록 · 검증) → 로그인 프런트로 복귀. 화면은 `/api/v1/handoff/login/local` 이다 — 로그인 프런트의 아래라 같은 CSP 와 같은 주소당 요청 한도가 걸린다. 스크립트 없는 HTML 이다.
- **인증 수준**: 비밀번호만이면 L1, TOTP 까지 지나면 L2 다. 2단계는 서비스가 L2 이상을 청했을 때, 계정이 이미 등록했을 때, 설정(`mfa.required`)으로 모든 계정에 요구할 때 한다. 로그인 프런트가 청한 수준을 인증 수단에 넘긴다.
- **브라우저에 묶는다**: 화면을 처음 연 브라우저에 쿠키를 심고(HttpOnly · Secure · SameSite=Lax) 그 해시를 로그인 상태에 둔다. 다른 브라우저, 쿠키 없는 요청, 화면을 열지 않고 보낸 요청은 이어 가지 못한다.
- **끝나면 1회용 값을 준다**: 인증 결과는 그 값을 댄 요청에만 한 번 나간다. 로그인 프런트의 요청(`req`)은 브라우저에 묶여 있지 않다 — 값이 없으면 로그인을 시작한 쪽이 이용자가 인증을 마친 틈에 결과를 가져갈 수 있다.
- **돌아갈 주소**: 인증 수단은 hub 로그인 프런트의 `continue` 로만 돌아간다. 인증 수단의 API 로 시작하면서 남의 주소를 주면 거절한다 — 받으면 hub 의 화면에서 인증한 이용자를 1회용 값과 함께 밖으로 보내게 된다.
- **실패와 잠금**: 비밀번호와 2단계 코드의 실패를 계정마다 함께 센다. 5회에 15분 잠근다. 실패 수는 한 문장으로 올린다(동시에 온 시도가 하나로 세어지지 않는다). 잠금은 이미 로그인한 세션을 끊지 않는다.
- **같은 말, 같은 시간**: 없는 이름 · 틀린 비밀번호 · 꺼진 계정은 같은 말로 답하고, 없는 이름에도 해시를 한 번 계산한다. 잠긴 계정은 잠겼다고 알린다.
- **registry 와 세션**: 계정 ID 로 registry 에 등록한다(`EXTERNAL_SUB`). 로그인이 끝나면 registry 의 사용자 ID 를 계정에 적는다(Flyway V37 `local_account.member_id`). 관리자가 계정을 끄거나 임시 비밀번호 · 2단계를 다시 내면 그 사람의 세션을 끝낸다 — 표준 OIDC 로그인이 나간 세션이면 gate 의 토큰도 폐기된다.
- **TOTP 비밀**: 관리자와 같은 키, 다른 쓰임새 이름으로 봉인한다 — 설치 입력값이 늘지 않고 서로 열리지 않는다. 쓴 코드는 같은 스텝에서 다시 쓰지 못한다.
- **감사**(분류 AUTH): `LOCAL_LOGIN_FAILED` · `LOCAL_ACCOUNT_LOCKED` · `LOCAL_PASSWORD_CHANGED` · `LOCAL_MFA_ENROLLED` · `LOCAL_MFA_FAILED`. 없는 이름으로 온 시도에는 넣은 이름을 적지 않는다.
- **설정**(`idem.hub.local-account.*`): `login.enabled`(`IDEM_HUB_LOCAL_LOGIN_ENABLED`, 기본 false) · `login.tx-seconds`(600) · `lock.max-attempts`(5) · `lock.duration-minutes`(15) · `mfa.required`(`IDEM_HUB_LOCAL_MFA_REQUIRED`, 기본 false) · `mfa.issuer` · `mfa.window`. 설치본(compose · Helm)에는 아직 넣지 않았다 — 2g 에서 넣는다.
- **코어의 변화**: 인증 수단의 로그인이 registry 등록까지 끝나면 사건(`IdentityLoginCompleted`)을 낸다. 로그인 프런트가 청한 인증 수준을 인증 수단에 넘긴다(종전에는 빈 값). 인증 수단을 고르는 화면에서 이 수단은 "아이디 · 비밀번호" 로 보인다. 다른 인증 수단의 동작은 그대로다.
- **테스트**: hub 단위 14건 — 로그인 9(비밀번호만 · 같은 말로 답하기 · 잠금 · 임시 비밀번호 · 2단계 등록과 검증 · 모든 계정에 2단계 · 브라우저 묶기 · 걸음 건너뛰기 · 도중에 꺼진 계정), 인증 수단 4(시작 · 돌아갈 주소 없음 · 남의 주소 · 완료), 계정 관리 1(세션 끝내기). hub 통합 2건 — hub 전체와 실제 PostgreSQL · Redis 에서 한 홉씩: 임시 비밀번호로 처음 로그인해 기관 콜백까지(쿠키 · CSP · 1회용 값 없이는 결과가 나가지 않는다 · registry 등록 · 표의 값 · 계정을 끄면 세션이 끝난다), 2단계 등록으로 L2 세션 · 쓴 코드 다시 쓰기 · 잠금과 해제.
- **검증**: hub 단위 908(894 + 14) · hub 통합 127(125 + 2) · gate 단위 350 · 통합 104 · authz 72 · KR 에디션 hub 단위 35 · 통합 7 · idem-common 541 — 실패 0. 바뀐 모듈은 hub 다.
- **확인하지 못한 것**:
  - 변이 점검과 실제 스택 리허설은 하지 않았다(`CLAUDE.md` 의 검증 지시).
  - **실제 브라우저에서 화면을 보지 않았다.** 통합 테스트는 HTTP 로 한 홉씩 간다 — 쿠키 속성과 CSP 헤더는 값으로 확인했고, 브라우저가 그것을 어떻게 다루는지(자동 완성 · 중간 화면의 넘어가기)는 보지 않았다. 2g 의 리허설에서 본다.
  - 표준 OIDC 로그인(gate 를 거치는 길)에서의 끝-끝. 통합 테스트는 Handoff 진입으로 돌았다 — 두 길은 같은 로그인 프런트를 쓴다.
- **하지 않은 것**: 로그인한 이용자가 스스로 비밀번호를 바꾸거나 2단계를 등록 · 해제하는 화면 · 콘솔 화면(2f-3) · 설치본에서 켜기(2g) · 로그인 프런트의 요청을 브라우저에 묶기(다른 인증 수단에도 걸리는 일 — 설계 문서 §11 에 적었다).

### 2.0 · PR-2.0-2f-1 — 이용자 계정: 공통부 추출과 계정 저장소 · 관리 API (2026-12-09, 플랜 §6 #3)

- **무엇**: 2f(이용자용 아이디 · 비밀번호)의 첫 조각이다. 관리자 인증 모듈에서 둘이 같이 쓸 것을 뽑고, 이용자 계정의 표와 관리 API 를 더했다. **이 계정으로 로그인하는 길은 아직 없다** — 인증 수단 `LOCAL_PASSWORD` 와 로그인 화면은 2f-2, 콘솔 화면은 2f-3 이다(2f 를 셋으로 나눴다 — `docs/oidc-issuer-design.md` §6.6 · §9).
- **공통부**(`hub.credential`): 비밀번호 규칙과 해시(`PasswordRules`), TOTP(`TotpCodes`), 비밀의 봉인(`SecretSealer`), 잠금 규칙(`Lockout`), `Base32`. 관리자 쪽 클래스(`PasswordPolicy` · `TotpService` · `AdminSecretCipher`)는 이름과 동작을 그대로 두고 여기에 맡긴다 — 관리자 인증의 동작 · 설정 · 저장된 값(봉인의 형식과 덧붙이는 값)은 바뀌지 않았다. 관리자 테스트는 import 한 줄만 바뀌었고 그대로 통과한다.
- **이용자 계정**(`hub.localaccount`):
  - 표 `idem_hub.local_account` · `local_account_password_history`(Flyway V36). 비밀번호는 PBKDF2 해시로, TOTP 비밀은 봉인해 둔다. `account_id` 가 registry 와 잇는 열쇠다(2f-2 의 subjectKey).
  - 관리 API `/api/v1/admin/local-accounts` — 목록 · 조회 · 만들기 · 표시 이름과 상태 바꾸기 · 임시 비밀번호 다시 내기 · 잠금 해제 · 2단계 초기화. **전역 SYSTEM_ADMIN 만** 쓴다(읽기도) — 이용자 계정은 플랫폼 전체의 것이라 테넌트 범위의 관리자가 다루지 못한다.
  - 임시 비밀번호는 만든 응답과 다시 낸 응답에서 한 번만 보인다. 표에는 해시만 있다. 첫 로그인에서 바꾸게 하는 표시를 둔다(지키는 것은 2f-2 다).
  - 상태는 ACTIVE · LOCKED · DISABLED 다. 잠금은 실패 횟수가 건다 — 관리자는 비활성 · 되살리기 · 잠금 해제를 한다.
  - 관리 행위가 모두 감사에 남는다(`LOCAL_ACCOUNT_CREATED` · `_UPDATED` · `_PASSWORD_RESET` · `_UNLOCKED` · `_MFA_RESET`, 분류 ADMIN).
- **설정**: `idem.hub.local-account.password.*`(길이 10 · 3종류 · 최근 3개 — 관리자와 같은 기본값). 설치 입력값은 늘지 않았다.
- **오류 코드**: `E-IDO-150`(계정 없음 404) · `151`(이름 중복 409) · `152`(요청이 틀렸다 400) · `153`(비밀번호 정책 400). `docs/admin-auth.md` 의 API · 인가 매트릭스 · 오류 코드 표에 적었다.
- **테스트**: hub 단위 12건 — 봉인 3(열고 닫기 · 다른 쓰임새와 다른 키로는 열리지 않는다 · 틀린 입력), 잠금 규칙 1, 계정 관리 7(만들기 · 거절 · 임시 비밀번호 다시 내기 · 새 비밀번호의 규칙 · 상태 · 잠금 해제와 2단계 초기화 · 없는 계정과 목록), 인가 매트릭스 1. hub 통합 2건 — hub 전체와 실제 PostgreSQL 에서: 세션 없이는 401, 만들면 표에 해시만 있고, 같은 이름은 409, 임시 비밀번호를 다시 내면 쓰던 해시가 이력으로 가고, 상태 · 잠금 해제 · 2단계 초기화가 표에 반영되고 감사에 남는다.
- **검증**: hub 단위 894(882 + 12) · hub 통합 125(123 + 2) · gate 단위 350 · 통합 104 · authz 72 · KR 에디션 hub 단위 35 · 통합 7 · idem-common 541 — 실패 0. 바뀐 모듈은 idem-common(오류 코드) · hub 다.
- **확인하지 못한 것**: 변이 점검과 실제 스택 리허설은 하지 않았다(`CLAUDE.md` 의 검증 지시).
- **하지 않은 것**: 로그인 · 잠금 걸기 · TOTP 등록과 검증 · 이용자의 비밀번호 변경 · 계정을 끄거나 비밀번호를 다시 낼 때 그 계정의 세션 끝내기(모두 2f-2), 콘솔 화면(2f-3), 계정 지우기(감사와 registry 의 연결이 남는다 — 비활성으로 둔다).

### 2.0 · PR-2.0-2e-4b — 요청 한도와 요청 주소 (2026-12-09, 플랜 §6 #2)

- **무엇**: 2e-4 의 나머지다. 요청을 보낸 쪽의 주소를 한 규칙으로 정하고, gate 발급 엔드포인트에 요청 한도를 걸고, hub 의 인증 엔드포인트 한도의 기본값을 넉넉하게 했다. 발급 엔진은 여전히 기본으로 꺼져 있다. DB · 의존성은 바뀌지 않았다(`docs/oidc-issuer-design.md` §7.2).
- **요청 주소 — `X-Forwarded-For` 의 첫 값을 믿던 일곱 곳을 고쳤다.**
  - 그 값은 요청이 적어 보낼 수 있다. hub 의 인증 한도(`AuthRateLimitInterceptor`)는 그 값을 열쇠로 썼다 — 헤더 하나로 IP 당 한도를 피해 가고, 남의 주소의 한도를 대신 써 버릴 수도 있었다. 관리자 인증 필터와 authz 의 감사는 그 값을 요청 주소로 남겼다.
  - 정하는 것은 필터 하나다(`ClientAddressFilter` — idem-common 의 자동 구성으로 모든 웹 앱에). 쓰는 쪽은 `ClientAddress.of(request)` 만 부른다. 요청 한도의 열쇠와 감사에 남는 주소가 같은 값이다. gate 발급 사건의 감사 주소도 이 값이다.
  - **compose 설치본**: 앞단 프록시의 겹 수(`IDEM_TRUSTED_PROXIES`, 기본 0)로 정한다. 0 이면 소켓의 주소다(헤더를 보지 않는다). 한 겹이면 프록시가 붙인 마지막 값이다. 헤더의 값이 모자라거나 주소의 꼴이 아니면 소켓의 주소다.
  - **Kubernetes**: Spring Boot 가 Tomcat 의 전달 헤더 처리를 기본으로 켠다 — Tomcat 이 인그레스가 붙인 값에서 주소를 고르고, 필터는 그 값을 쓴다. Helm 차트에는 적을 것이 없다(차트는 바뀌지 않았다).
  - **Tomcat 의 처리와 겹 수를 함께 켜면 기동하지 않는다.** Tomcat 은 고른 값의 앞에 있던 값(요청이 적어 보낸 값)만 헤더에 남긴다 — 그 위에 겹 수를 적용하면 요청이 지어낸 주소를 고르게 된다. 첫 값을 믿는 전략(`server.forward-headers-strategy=framework`)으로도 기동하지 않는다.
  - 고친 곳: hub 의 인증 한도 · 관리자 인증 필터 · Keycloak 콜백 · 기관 간 SSO, authz 의 SCIM · 내부 API · 할당 규칙. gate 의 Keycloak 파사드 한도는 이미 마지막 값을 쓰고 있었고 2h 에서 없어지므로 그대로 뒀다.
- **gate 발급 엔드포인트의 한도**(신규 — 발급 엔진을 켰을 때만 있다):
  - 주소마다 초당 100 · 분당 3000(기본). 넘기면 429 와 `Retry-After` 다. 대상은 인가 · 토큰 · introspect · revoke · JWKS · userinfo · Discovery · `/connect/logout` · 로그인에서 돌아오는 경로다. 보안 필터 체인보다 먼저 돈다.
  - 세는 곳(Redis)에 닿지 않으면 503 이다 — 세지 못하는 채로 열어 두지 않는다.
  - **client 인증 실패로는 막지 않는다.** 플랜에는 "client 인증 실패는 client 별로도" 라고 적었지만 그렇게 하지 않았다. client 로 막으면 아무나 틀린 secret 을 보내 그 기관의 토큰 발급을 막을 수 있다(client 의 이름은 요청이 적어 보내는 값이다). 주소로 막으면 같은 주소(NAT)를 쓰는 다른 기관이 함께 막힌다 — 한 기관이 secret 을 잘못 넣은 것만으로. 처음에는 주소로 막게 만들었다가 커밋 전 점검에서 바꿨다.
  - **감사에 적는 실패의 수는 묶는다.** 한 주소의 client 인증 실패는 분당 30건(기본)까지만 감사에 적는다. 넘긴 실패에도 답은 같다(401). 2e-4a 가 남긴 "인증 없이 만들 수 있는 감사 행" 이 주소 하나에 분당 30건으로 묶인다.
- **hub 의 인증 엔드포인트 한도 — 기본값을 넉넉하게 했다**: 초당 20 → 100, 분당 100 → 3000, 일별 1000 → 세지 않음(0). 로그인 · 로그아웃 프런트와 인증 API 가 대상이다. 열쇠가 주소인데 한 기관의 이용자는 같은 주소(NAT)로 온다 — 종전 값은 직원 수백 명인 기관의 아침 로그인을 막는다. 계정을 두드리는 것은 계정 쪽 장치가 막는다(관리자 계정의 잠금 · 본인확인 제공자). 조이려면 `IDEM_HUB_AUTH_RL_TPS` · `_PER_MIN` · `_DAILY`. AI 의 제안이다(2026-12-08 중간 점검 §5 #2). 사용자는 다른 지시 없이 진행을 지시했다(2026-12-09).
- **설치 입력값**(`docs/install-inputs.md`): `IDEM_TRUSTED_PROXIES`(compose, 기본 0) 신규. `IDEM_GATE_ISSUER_RL_*` 신규. `IDEM_HUB_AUTH_RL_*` 는 있던 것인데 표에 없어 적었다.
- **운영에서 볼 것**: compose 설치본을 리버스 프록시 뒤에 두고 `IDEM_TRUSTED_PROXIES` 를 0 으로 두면 모든 요청이 프록시의 주소로 세어진다 — 주소당 한도가 전체의 한도가 된다. 그런 요청(`X-Forwarded-For` 가 달렸다)이 처음 오면 경고를 한 번 남긴다. 겹 수를 적으면 앱의 포트는 프록시에서만 닿게 한다.
- **테스트**: idem-common 15건 — 주소 정하기 8, 필터 3(겹 수 · 한 번만 정한다 · 경고), 자동 구성 4(전달 헤더를 누가 처리하는가 · 기동하지 않는 구성 · 필터의 순서 · Spring 의 `ForwardedHeaderFilter` 가 첫 값을 준다). gate 단위 9건 — 한도 필터 6(한도 안 · 초당 · 분당 · 세는 곳 장애 · 발급 엔진의 경로만 · 소켓의 주소), 인증 실패 3(막지 않는다 · 감사에 적는 수 · 세지 못하면 적는다). gate 통합 1건 — gate 전체와 실제 Redis 에서: 한 주소의 인증 실패 35건이 모두 401 이고, 그 주소의 맞는 secret 은 인증을 지나고, 감사에는 30건만 남고, 앞에 적어 보낸 값을 바꿔도 같은 주소로 센다. hub 단위 2건 — 열쇠가 정해 둔 주소다 · 일별 한도 0.
- **검증**: gate 단위 350(341 + 9) · gate 통합 104(103 + 1) · hub 단위 882(880 + 2) · hub 통합 123 · authz 72 · KR 에디션 hub 단위 35 · 통합 7 · idem-common 541(526 + 15, 가드 포함) — 실패 0. 바뀐 모듈은 idem-common · gate · hub · authz 와 compose 설치본이다.
- **확인하지 못한 것**:
  - 변이 점검과 실제 스택 리허설은 하지 않았다(`CLAUDE.md` 의 검증 지시).
  - **Kubernetes 에서의 동작.** Spring Boot 가 Kubernetes 에서 웹 서버 전략을 고른다는 것은 Spring Boot 4.2 의 코드에서 확인했다. 실제 인그레스 뒤에서 돌려 보지는 않았다. 2g 의 K8s 리허설에서 본다.
  - **Tomcat 이 헤더를 고쳐 쓴다는 것**(함께 켜면 기동하지 않게 한 까닭)은 이 PR 에서 재현하지 않았다. 틀렸다면 기동 검사가 필요 이상으로 엄격한 것이다.
  - 실제 리버스 프록시 뒤의 compose 설치본.
  - 기본 한도(초당 100 · 분당 3000)가 실제 규모에 맞는지. 재지 않았다.
- **하지 않은 것**: 계정 단위의 한도(2f 의 아이디/비밀번호에서 잠금과 함께) · 프로파일의 IP 허용 목록(`ipAllowlist` — 선언만 있다, 결정 대기) · gate 의 Keycloak 파사드 한도(2h 에서 없어진다) · tenant-sample 의 주소 읽기(참조 앱이다).

### 문서 · 중간 점검 (2026-12-08)

- **무엇**: 사용자 지시로 중간 점검을 했다. 코드는 바뀌지 않았다.
- **새 문서** `docs/status-report.md`: 개발된 목록(출시된 판 1.0.0~1.2.0 · 2.0 개발분 #299~#319), SSO 와 IM 의 기능별 상태(출시 · 개발분 · 남음 — SSO 30줄 · IM 23줄), 2.0 의 남은 단계, 결정이 필요한 것 아홉, 검증 현황.
- **맞춘 문서**: README 의 버전 히스토리(1.0.1 ~ 2.0 개발분을 더했다)와 진행률(2026-05 의 것이었다 — 옛 모듈 이름과 백분율을 지우고 모듈별 표로), 문서 색인, 요구사항 체크리스트(SAML 은 2.1 이후 · Keycloak 은 2.0 에서 없어진다), 플랜 §6 · §9, `CLAUDE.md` 의 현재 방향.
- **알게 된 것**: 요구사항 체크리스트가 프로파일로 된다고 적어 온 항목 둘은 선언만 있다. `protocol.security` 의 `ipAllowlist` · `mtlsRequired`(IP 제한 · mTLS)와 `ui.brandName` · `logoUrl` · `locale`(로그인 화면의 기관 표시)은 스키마와 레코드에만 있고 본 코드에서 쓰이지 않는다. 체크리스트에 주의를 달았다. 구현하거나 스키마에서 뺀다 — 결정 대기.
- **손대지 않은 것**(D15): 시험 항목표의 실행 결과 열 · 형상 관리 대장 · 월간 취약점 점검 문서 · 매뉴얼 4종. 2.0 동결 때 한 번에 다시 만든다.

### 2.0 · PR-2.0-fix-4 — 밖에서 온 글의 제어 문자, 정리의 묶음 상한 (2026-12-08)

- **무엇**: 2e-4a 의 마지막 검토에서 찾은 결함을 머지된 코드에서 고쳤다. 순서 밖의 수리다. 둘 다 2e-4a 의 새 코드에서는 이미 고친 것이다. 설치 입력값 · DB · 의존성은 바뀌지 않았다.
- **밖에서 온 글의 제어 문자 — 0 바이트가 든 글은 PostgreSQL 이 받지 않는다.** 기관 서버가 깨진 응답을 보내면 그 바이트가 HTTP 클라이언트의 예외 글과 응답 본문에 그대로 들어오고, 우리는 그 글을 줄과 감사에 적는다. 적는 문장이 실패하면 이렇게 된다.
  - **gate 의 Back-Channel 배달(2e-2)**: 시도 횟수도 포기도 적히지 않는다. 줄이 그대로 남아 임대가 끝날 때마다 그 RP 에 영영 다시 보낸다. RP 가 상태 줄에 0 바이트를 보내면 JDK HttpClient 의 예외 글이 `Invalid status line: "H\u0000…"` 이고, PostgreSQL 은 그 글을 `invalid byte sequence for encoding "UTF8": 0x00`(22021)으로 거절한다 — 둘 다 따로 재현했다.
  - **hub 의 SCIM 릴레이(1.1)**: SCIM 클라이언트는 4xx · 5xx 의 응답 본문을 예외 글에 싣는다. 종결(400 같은 것)이면 상태를 적는 문장이 실패해 삼켜지고 줄이 `PENDING` 으로 남는다 — 주기마다 그 기관에 다시 보낸다. 다시 하기(5xx)이면 그 문장의 실패가 주기 전체를 끊는다 — 뒤의 줄이 굶는다.
  - **hub 의 감사(전 분류)**: 그 항목은 WAL 로 갔다가 되살릴 때 제약 위반으로 버려진다. 감사의 글에는 밖에서 온 글이 실린다(기관 서버의 응답 · 요청이 준 값).
  - **hub 의 webhook 릴레이**: 줄에 적는 글은 괜찮았다(Spring 이 4xx · 5xx 예외 글의 제어 문자를 바꾼다). 다만 4xx 의 응답 본문을 로그에 그대로 찍었다 — 줄바꿈과 ESC 로 로그를 꾸밀 수 있다.
- **고친 것**: 제어 문자를 빈칸으로 바꾸는 도구를 한 곳에 뒀다(`PlainText` — idem-common). 쓰는 곳은 다섯이다.
  - gate 의 Back-Channel 배달 — 줄 · 로그 · 감사 사건에 적는 오류 글.
  - gate 의 감사 줄 — 2e-4a 에서 넣은 정리를 이 도구로 바꿨다(동작은 같다).
  - hub 의 SCIM — 예외 글(만드는 자리에서)과 줄에 적는 글.
  - hub 의 webhook — 로그와 줄에 적는 글.
  - hub 의 감사 발행 — 적기 전에 한 곳에서. 글 칸과 metadata 의 글자 값을 본다. 분류 · 사건 이름 · 주체 유형 · 결과는 코드가 정한 값이라 그대로 둔다. gate 의 사건을 받는 내부 API(2e-4a)는 그대로다 — gate 가 정리해 보내고, hub 는 받지 않는 글에 400 으로 답한다.
- **정리의 묶음 상한(2c-3)**: 만료된 인가 상태를 지우는 SQL 이 `WHERE id IN (SELECT … LIMIT n FOR UPDATE SKIP LOCKED)` 였다. 표가 비어 있을 때 선 실행 계획으로 돌면 `LIMIT` 이 듣지 않는다(2e-4a 의 감사 줄과 같다 — `docs/oidc-issuer-design.md` §7.1). 만료된 줄만 지우므로 틀린 줄을 지운 적은 없다. 한 문장이 만료된 줄을 전부 지웠을 뿐이다. 고르는 SELECT 를 CTE 로 옮겼다.
- **테스트**: idem-common 4건 — 제어 문자 · 그대로인 글 · 자르기 · 맵. gate 단위 1건 · 통합 2건 — 배달 줄의 약속(오류 글에 0 바이트가 있어도 횟수와 포기가 적힌다)을 메모리 대역과 실제 PostgreSQL 에서, 그리고 정리의 묶음 상한(빈 표에서 선 계획을 만들어 놓고). hub 단위 2건 — SCIM 예외 글, 감사 발행의 INSERT 인자. hub 통합은 기존 SCIM 흐름에 한 단계를 더했다 — 실제 hub · 릴레이 · PostgreSQL 에서, 기관 서버가 400 본문에 0 바이트를 실어도 줄이 `FAILED` 로 적히고 다시 보내지 않는다.
- **테스트가 잡는지 봤다**: 고친 본 코드 다섯 파일을 고치기 전으로 되돌리고 새 테스트를 돌렸다. 새 테스트 여섯이 모두 실패했다(관련 테스트 54건 가운데 그 여섯만). Back-Channel 배달 줄은 실제 PostgreSQL 에서 `DataIntegrityViolationException` 으로, 만료 정리는 "3개를 지워야 하는데 10개를 지웠다" 로, SCIM 흐름은 "줄이 `FAILED` 여야 하는데 `PENDING` 이다" 로 실패한다 — 결함 그대로다. SCIM 예외 글과 감사 발행의 INSERT 인자, 메모리 대역의 배달 줄도 실패한다.
- **검증**: gate 단위 341(340 + 1) · gate 통합 103(101 + 2) · hub 단위 880(878 + 2) · hub 통합 123 · KR 에디션 hub 단위 35 · 통합 7 · idem-common 526(522 + 4, 가드 포함) — 실패 0. 바뀐 모듈은 idem-common · gate · hub 다.
- **확인하지 못한 것**:
  - 변이 점검과 실제 스택 리허설은 하지 않았다(2026-12-08 사용자 지시 — 중요한 실행이 아니면 넘긴다 · 리허설은 건너뛴다).
  - 고치기 전의 hub 감사 발행이 0 바이트가 든 항목을 실제 PostgreSQL 에서 WAL 로 보냈다가 버리는지는 돌려 보지 않았다 — 코드를 읽은 것이다.
  - webhook 릴레이가 쓰는 HTTP 클라이언트(`HttpURLConnection`)의 예외 글에 응답의 바이트가 실리는지. 실리더라도 이제 줄에 적는 글은 정리된다.
- **하지 않은 것**: registry · authz 와 hub 의 다른 릴레이(세션 종료 통지 — 상대가 gate 다)에서의 같은 점검.

### 2.0 · PR-2.0-2e-4a — gate 의 사건을 hub 의 감사로 (2026-12-06, 플랜 §6 #2)

- **무엇**: 2e-4 의 첫 조각이다. 발급 엔진(gate)에서 난 사건이 hub 의 감사(`idem_hub.audit_log`)에 남는다 — 토큰 발급, client 인증 실패, 토큰 요청의 거절, refresh 재사용, 폐기, Back-Channel Logout 의 결과. 지금까지 이 사건들은 gate 의 로그에만 있었다. 감사 기록은 한 곳이다(`docs/oidc-issuer-design.md` §7.1). 2e-4 의 나머지(요청 한도와 클라이언트 IP)는 2e-4b 로 나눴다.
- **기본은 여전히 꺼져 있다**(`IDEM_GATE_ISSUER_ENABLED=false`). 꺼져 있으면 gate 에는 감사 줄도 보내는 스레드도 없다. hub 의 내부 API 는 늘 있지만 내부 서명이 맞아야 답한다. 설치 입력값은 바뀌지 않았다. DB 는 표 하나(gate V10 `idem_gate.issuer_audit_outbox`)가 늘고 CHECK 하나(hub V35 — 감사 분류에 `OIDC`)가 넓어졌다.
- **남는 사건** — 분류 `OIDC`, 출처 `idem-gate`:

  | 사건 | 언제 | 주체 |
  |---|---|---|
  | `OIDC_TOKEN_ISSUED` | 인가 코드를 토큰으로 바꿨다 | 이용자 |
  | `OIDC_CLIENT_AUTH_FAILED` | client 인증에 실패했다(토큰 · introspect · revoke) | client |
  | `OIDC_TOKEN_DENIED` | 토큰 요청을 거절했다 | 이용자 또는 client |
  | `OIDC_REFRESH_TOKEN_REUSED` | 회전으로 물러난 refresh 토큰이 다시 왔다 | 이용자 |
  | `OIDC_TOKEN_REVOKED` | RP 가 토큰의 폐기를 청했다 | 이용자 |
  | `OIDC_SESSION_TOKENS_REVOKED` | 세션이 끝나 그 세션의 인가 상태를 폐기했다 | gate |
  | `OIDC_BACKCHANNEL_LOGOUT` | 세션이 끝난 것을 RP 에 알렸다 / 알리지 못하고 포기했다 | gate |

  - 이용자를 아는 사건은 그 이용자(플랫폼 ID)로 적는다 — 이용자로 찾으면 다 나온다. 요청을 보낸 서비스는 기관 코드 칸에 있다. 함께 남는 것은 `sid` · 인가 상태의 id · 요청 주소 · 오류 코드 · 요청 종류다.
  - 토큰 요청의 거절에서 이용자를 아는 경우는 둘이다. hub 의 재판정이 거부했을 때(hub 의 오류 코드가 남는다), 그리고 그 client 에 내준 코드에 관한 거절일 때다. 쓴 코드가 다시 오면 그 코드로 나간 토큰이 폐기되고, verifier 가 틀린 것은 코드가 새어 나갔다는 신호다 — 누구의 로그인인지 남아야 한다. 다른 client 가 들고 온 코드는 그 client 의 이름으로만 적는다.
  - client 인증 실패는 요청이 댄 이름으로 적되 서비스 코드의 꼴일 때만 적는다. 요청이 준 아무 글자가 감사에 들어가지 않는다.
- **적지 않는 것**: refresh 로 다시 받은 토큰(양이 많고 새 사실이 아니다) · introspect · userinfo · 인가 요청과 로그인 왕복(hub 가 적는다) · hub 에 닿지 못해 503 으로 끝난 요청(거절이 아니다) · 모르는 토큰의 폐기 요청 · 두 번째부터의 세션 종료 통지 · Back-Channel 배달을 다시 해 보는 동안의 실패.
- **싣지 않는 것**: 토큰 · 코드 · client secret · 그 해시, 서비스별 가명(`sub`). 사건의 칸과 줄의 칸을 테스트가 고정한다.
- **전달 — 적어도 한 번, 그리고 한 번만**:
  - 사건이 난 자리에서 gate 의 DB 줄에 한 줄을 적는다. 전용 스레드 하나가 5초마다 줄을 묶어(기본 100개, 상한 200개) hub 로 넘기고(`POST /api/internal/v1/oidc/audit-events` — 신규), hub 가 받았다고 답한 줄만 지운다.
  - 보낸 뒤 지우기 전에 죽으면 같은 줄이 다시 간다. hub 는 사건의 id 를 감사 행의 id 로 쓰고 이미 있는 id 는 건너뛴다. 집은 줄은 1분 동안 임대한다 — 여러 인스턴스가 같이 돌아도 한 줄은 한 곳만 집는다(`SKIP LOCKED`).
  - **포기하지 않는다.** hub 에 닿지 않으면 5초 → 15초 → 1분 → 5분 간격으로 끝까지 다시 한다. 15분 넘게 못 간 줄이 있으면 ERROR 로 알린다(10분에 한 번). 세션 종료 통지 · Back-Channel 배달과 다른 점이다 — 그 둘은 늦으면 뜻이 없어지지만 감사는 늦어도 있어야 한다.
  - hub 가 묶음을 읽지 못하면(400) 하나씩 보내 그 줄만 버리고(ERROR) 나머지는 보낸다. 한 줄이 나머지를 막지 않는다.
  - **요청을 막지 않는다.** 줄에 적지 못해도(gate 의 DB 장애) 토큰 발급은 그대로 간다. 그 사건은 잃는다 — ERROR 와 건수가 남는다.
  - **줄에 적는 글의 제어 문자는 빈칸으로 바꾼다.** 0 바이트가 든 글은 PostgreSQL 이 받지 않는다 — 그대로 두면 줄에 적지 못해 그 사건을 잃는다. 까닭 글에는 밖에서 온 글이 실린다. RP 가 상태 줄에 0 바이트를 보내면 HTTP 클라이언트의 예외 글에 그 바이트가 그대로 들어간다(재현했다).
- **hub 가 받는 것**: 내부 서명이 맞아야 한다. 사건 이름은 `OIDC_` 로 시작해야 하고 주체 유형은 이용자 · client · gate 뿐이다 — 이 길로 다른 분류의 감사나 관리자의 행위를 꾸며 넣지 못한다. 분류와 출처는 요청이 고르지 못한다. 한 번에 200개까지. 묶음에 읽지 못하는 사건이 하나라도 있으면 400 이고 아무것도 적지 않는다. DB 에 적지 못하면 503 이다(gate 가 다시 보낸다). DB 가 그 사건의 값을 받지 않는 것이면 400 이다 — 다시 보내도 같은 답이라 503 이면 gate 의 전달이 그 사건에서 멈춘다. 시각은 사건이 난 때로 적는다 — 받은 때가 아니다.
- **사건의 id 는 난 시각으로 만든 UUID v7 이다 — 처음 만든 것은 hub 의 이상 탐지를 멈추게 할 뻔했다.**
  - hub 의 감사 행은 id 가 시간 순서이고(UUID v7), 이상 탐지(`AuditAnomalyScorer`)는 그 순서로 커서를 옮기며 읽는다. 처음에 gate 는 사건의 id 를 무작위(v4)로 만들었다. 무작위 id 는 거의 전부(지금의 시각으로 99%)가 hub 의 v7 id 보다 뒤에 놓인다 — 그런 id 하나가 들어가면 커서가 그 뒤로 넘어가고, 그 뒤에 적히는 hub 의 행을 영영 읽지 않는다. 이상 탐지가 조용히 멈춘다.
  - 테스트를 쓰기 전에 hub 의 이상 탐지를 읽다가 찾았다. gate 는 난 시각으로 v7 을 만들고(`UuidV7.generateAt` — idem-common 에 더했다), hub 는 id 가 v7 의 꼴(소문자)인지와 id 의 시각이 난 시각과 1초 안에서 같은지 본다. 앞날의 사건은 5분까지만 받는다. 시각과 무관한 id 는 400 이다.
  - 늦게 닿은 사건(gate 가 hub 에 닿지 못하다가 보낸 것)은 id 가 커서보다 앞이라 이상 탐지의 방아쇠가 되지 못한다. 감사 조회에는 보이고, 다른 행이 규칙을 건드릴 때 창 안의 건수에는 든다. hub 가 제 사건을 WAL 에서 되살릴 때와 같다.
- **줄을 집는 SQL 을 `WHERE id IN (SELECT … LIMIT n FOR UPDATE SKIP LOCKED)` 로 썼다가 고쳤다 — `LIMIT` 이 듣지 않았다.**
  - 실행 계획이 그 SELECT 를 바깥 줄마다 다시 돌리는 것이면, 다시 돌 때 같은 문장이 방금 고친 줄은 건너뛰고 다음 줄을 내놓는다. 때가 된 줄이 전부 집힌다. 표가 비어 있을 때 선 계획이 그렇다 — 줄은 대개 비어 있고, 같은 문장을 되풀이한 연결에는 그때 선 계획이 남는다.
  - 샌드박스 DB 에서 `LIMIT 10` 으로 30줄이 집혔다. 잃는 것은 없었다 — hub 는 200개를 넘는 묶음을 받지 않고 gate 는 하나씩 보낸다. 다만 쌓였을 때(hub 가 멈췄다 돌아온 뒤) 가장 느린 길로 간다.
  - 커밋 전의 마지막 검토에서 찾았다. 처음의 테스트는 통과했다 — 테스트의 표는 통계가 없어 다른 계획이 선다. 고르는 SELECT 를 CTE(`WITH … AS MATERIALIZED`)에 뒀다(문장마다 한 번만 돈다). 통합 테스트가 같은 조건(빈 표의 통계, 서버에 준비된 문장, 값과 무관한 계획)을 만들어 놓고 돈다 — 고치기 전의 SQL 은 이 테스트 하나에서만 실패한다(정한 수보다 많이 집는다).
- **gate 의 실패 사건도 이상 탐지에 든다**: client 는 기관 코드 칸에 들어가므로 기관 실패 버스트 규칙(`AGENCY_FAILURE_BURST`)이 센다. client secret 을 맞혀 보는 시도가 이 규칙에 걸린다.
- **RP 가 받는 답은 그대로다.** 토큰 · 폐기 엔드포인트의 처리기를 감싸 먼저 적고 넘긴다. client 인증의 실패 처리기만은 우리 것으로 바꿨다(프레임워크의 기본 처리는 필터 안에 있어 감쌀 수 없다) — 답이 기본 처리와 글자까지 같은지를 테스트가 프레임워크의 필터를 그대로 돌려 견준다.
- **관리 콘솔의 감사 조회 — 분류 목록이 DB 와 달랐다(1.1 부터). 맞췄다.** 목록에는 DB 에 없는 분류 넷(`AGENCY` · `PROFILE` · `TENANT` · `PROVISION`)이 있었고 — 고르면 언제나 0건이다 — 있는 분류 넷(`AUTHZ` · `MEMBER` · `SCIM` · `WEBHOOK`)이 없었다. `OIDC` 를 더하면서 DB 의 CHECK 와 같게 했다. 둘이 다시 어긋나면 hub 의 가드 테스트(`AuditCategoryGuardTest`)가 실패한다.
- **설정**(gate, 환경변수는 두지 않았다): `idem.gate.issuer.audit.interval`(5s) · `batch-size`(100) · `alarm-after`(15m).
- **idem-common**: `UuidV7.generateAt(Instant)`(그 시각의 v7) · `UuidV7.epochMillisOf(String)`(v7 에 담긴 시각. v7 의 꼴이 아니면 -1).
- **테스트**: gate 단위 50건 — 사건 7(id 는 난 시각의 UUID v7 · 주체 셋 · 싣는 칸), 줄의 약속 7(메모리 대역: 집기와 임대 · 지우기와 미루기 · 칸에 맞춰 자르기 · 제어 문자 · 같은 id), 적기 3(적지 못해도 던지지 않는다), 보내기 13(묶음 · 간격을 늘려 끝까지 · hub 가 멈추면 그 차례는 그만 · 400 은 하나씩 · 죽었다 살아나면 다시 간다 · 묶음과 차례의 상한 · 쌓이면 ERROR), 토큰 엔드포인트 12(발급 · 거절 넷 · client 인증 실패 · 폐기 · 답이 프레임워크의 기본 처리와 글자까지 같은지 둘), 흐름 4(실제 HTTP: 토큰 요청의 사건 · hub 의 거부와 장애 · refresh 재사용 · 폐기와 세션 종료), hub 연결 2, Back-Channel 배달 2(알렸다 · 포기했다). gate 통합 16건 — 줄의 약속 7을 실제 PostgreSQL 에서, 그리고 4(여섯이 같이 집기 · 빈 줄에서 선 실행 계획 · 표의 제약 · 표의 칸), 흐름 5(gate 전체에서 같은 넷, 그리고 hub 에 닿지 않는 동안 줄에 남았다가 간다). hub 단위 9건 — 받기 8(내부 서명 · 감사 행이 되는 것 · 사건의 꼴 · id 의 시각 · 묶음은 다 받거나 다 받지 않는다 · 503 · DB 가 받지 않는 사건은 400 · 큰 metadata), 분류 목록 가드 1. hub 통합 4건 — 실제 hub(PostgreSQL)에 HTTP 로: 감사 행과 관리 콘솔의 조회 · 거절 · DB 가 받지 않는 글 · 이상 탐지의 순서. idem-common 5건 — 그 시각의 UUID v7 과 시각 읽기.
- **테스트가 잡는지 봤다**: 본 코드를 86군데 망가뜨렸다. 전부 테스트가 실패했다(컴파일 실패 없음). 단위와 통합을 다 돌린 25가지 가운데 15가지는 양쪽이 다 잡는다. 10가지는 통합 테스트만 잡는다 — 전부 SQL 이다(gate 의 줄 7 · hub 의 감사 INSERT 3). 단위 테스트는 메모리 대역과 대역 객체로 돌기 때문이다. 줄의 약속은 대역과 실제 PostgreSQL 에 같은 테스트가 돈다. 변이 목록을 쓰다가 테스트 하나를 더했다(hub 에 닿지 않으면 그 차례는 거기서 그만둔다). 마지막 검토의 수리 셋에도 변이를 뒀다 — 고치기 전의 SQL(`IN` 하위 질의)로 되돌리면 빈 줄에서 선 계획의 통합 테스트만 실패한다.

  | 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 사건의 id 를 무작위(v4)로 만든다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 난 시각을 밀리초로 맞추지 않는다(id 의 시각과 어긋난다) | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 서비스별 가명(sub)을 싣는다 | gate 단위 | 8 (단위 8 · 통합 0) |
  | 줄에 적지 못하면 요청을 실패시킨다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 칸보다 긴 값을 자르지 않는다(INSERT 가 실패해 사건을 잃는다) | gate 둘 다 | 2 (단위 0 · 통합 2) |
  | 집은 줄을 임대하지 않는다(여럿이 같은 줄을 보낸다) | gate 둘 다 | 4 (단위 0 · 통합 4) |
  | SKIP LOCKED 없이 집는다 | gate 둘 다 | 2 (단위 0 · 통합 2) |
  | 난 순서가 아니라 거꾸로 집는다 | gate 둘 다 | 2 (단위 0 · 통합 2) |
  | 집을 줄을 IN (SELECT … LIMIT n FOR UPDATE) 로 고른다(빈 줄에서 선 계획이면 전부 집는다) | gate 둘 다 | 1 (단위 0 · 통합 1) |
  | 글의 제어 문자를 그대로 적는다(0 바이트가 든 사건을 잃는다) | gate 둘 다 | 2 (단위 1 · 통합 1) |
  | metadata 의 제어 문자를 그대로 적는다(hub 의 JSONB 가 받지 않는다) | gate 둘 다 | 2 (단위 1 · 통합 1) |
  | 다시 할 때 횟수를 올리지 않는다(간격이 늘지 않는다) | gate 둘 다 | 3 (단위 0 · 통합 3) |
  | 줄의 결과 칸에 CHECK 가 없다 | gate 둘 다 | 1 (단위 0 · 통합 1) |
  | hub 에 닿지 않으면 줄을 지운다(사건을 잃는다) | gate 단위(감사) | 5 (단위 5 · 통합 0) |
  | 읽지 못하는 묶음을 통째로 버린다 | gate 단위(감사) | 2 (단위 2 · 통합 0) |
  | 읽지 못하는 줄을 남긴다(끝없이 다시 보낸다) | gate 단위(감사) | 2 (단위 2 · 통합 0) |
  | 보내기 전에 지운다 | gate 단위(감사) | 6 (단위 6 · 통합 0) |
  | hub 가 받은 줄을 지우지 않는다(같은 사건을 끝없이 보낸다) | gate 단위(감사) | 10 (단위 10 · 통합 0) |
  | 다시 하는 간격을 늘리지 않는다 | gate 단위(감사) | 2 (단위 2 · 통합 0) |
  | 열 번 실패하면 포기한다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 묶음의 상한(200)을 두지 않는다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 한 차례의 묶음 수를 묶지 않는다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | hub 가 받지 않는데도 다음 묶음을 계속 보낸다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 하나씩 보내다 hub 가 내려가도 멈추지 않는다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 오래 쌓여도 알리지 않는다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 쌓여 있는 동안 차례마다 ERROR 를 낸다 | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | 깨운 쪽 스레드에서 보낸다(스케줄러 · 요청 스레드가 hub 를 기다린다) | gate 단위(감사) | 1 (단위 1 · 통합 0) |
  | refresh 로 다시 받은 것도 발급으로 적는다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | 발급을 적을 때 인가 상태를 찾지 못한다(누구인지 빠진다) | gate 단위 | 4 (단위 4 · 통합 0) |
  | hub 에 닿지 못한 것(503)도 거절로 적는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | refresh 토큰으로도 찾는다(재사용 탐지가 두 번 돈다) | gate 단위 | 2 (단위 2 · 통합 0) |
  | 다른 client 가 들고 온 코드에도 그 로그인의 이용자를 적는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 거절에 누구의 로그인인지 적지 않는다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | 쓴 코드가 다시 온 것을 가려 적지 않는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | hub 의 거부를 client 의 사건으로 적는다(누구의 세션인지 빠진다) | gate 단위 | 2 (단위 2 · 통합 0) |
  | client 인증 실패를 토큰 요청의 거절로 적는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | client 인증 단계의 거절을 모두 401 로 답한다(프레임워크의 답과 다르다) | gate 단위 | 4 (단위 4 · 통합 0) |
  | 오류의 설명을 본문에 내보낸다(프레임워크의 답과 다르다) | gate 단위 | 3 (단위 3 · 통합 0) |
  | client 인증 실패 뒤 보안 컨텍스트를 비우지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 요청이 댄 이름을 꼴을 보지 않고 감사에 적는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 폼의 client_id 를 헤더보다 먼저 믿는다(프레임워크와 순서가 다르다) | gate 단위 | 1 (단위 1 · 통합 0) |
  | RP 가 청한 폐기를 적지 않는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 폐기에 204 로 답한다(프레임워크의 답과 다르다) | gate 단위 | 4 (단위 4 · 통합 0) |
  | client 인증의 실패 처리기를 달지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 토큰 엔드포인트의 실패를 적지 않는다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | 토큰 발급을 적지 않는다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | 폐기 엔드포인트에 처리기를 달지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | hub 의 거부가 누구의 세션인지 싣지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 폐기할 것이 없던 종료 통지도 적는다(hub 가 다시 알릴 때마다 한 줄) | gate 단위 | 1 (단위 1 · 통합 0) |
  | 세션 종료의 폐기를 적지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | refresh 재사용을 적지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | RP 에 알린 것을 적지 않는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | RP 에 알리지 못하고 포기한 것을 적지 않는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 다시 해 보는 동안의 실패도 적는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | hub 의 400 을 닿지 않은 것으로 읽는다(읽지 못하는 줄이 끝없이 다시 간다) | gate 단위 | 1 (단위 1 · 통합 0) |
  | 200 이 아닌 답(204 · 302)도 받은 것으로 읽는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 실패한 사건도 SUCCESS 로 보낸다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 없는 칸을 null 로 싣는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 시각을 숫자로 보낸다(hub 가 읽지 못한다) | gate 단위 | 1 (단위 1 · 통합 0) |
  | 빈 묶음도 보낸다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | DB 가 받지 않는 사건을 503 으로 답한다(gate 의 전달이 그 사건에서 멈춘다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 내부 서명을 보지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 사건 이름을 보지 않는다(다른 분류의 감사를 꾸며 넣을 수 있다) | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | id 의 시각을 난 시각과 견주지 않는다(앞날의 id 가 이상 탐지의 커서를 넘긴다) | hub 둘 다 | 3 (단위 1 · 통합 2) |
  | id 의 꼴(v7 · 소문자)을 보지 않는다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 읽지 못하는 사건이 첫 번째가 아니면 묶음을 받는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 앞날의 사건을 받는다 | hub 둘 다 | 3 (단위 1 · 통합 2) |
  | 한 요청의 사건 수를 묶지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 출처를 idem-hub 로 적는다 | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 주체 유형 ADMIN 을 받는다(관리자의 행위를 꾸며 넣을 수 있다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 적지 못한 것을 500 으로 답한다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | metadata 의 크기를 묶지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 긴 까닭을 자르지 않는다(INSERT 가 실패한다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | client 의 길이를 보지 않는다(INSERT 가 실패한다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 같은 사건이 다시 오면 실패한다(gate 가 끝없이 다시 보낸다) | hub 둘 다 | 1 (단위 0 · 통합 1) |
  | 난 시각이 아니라 받은 시각으로 적는다 | hub 둘 다 | 1 (단위 0 · 통합 1) |
  | 이미 있던 사건도 새로 적었다고 답한다 | hub 둘 다 | 1 (단위 0 · 통합 1) |
  | 분류의 CHECK 에 OIDC 가 없다(INSERT 가 실패한다) | hub 둘 다 | 4 (단위 1 · 통합 3) |
  | 콘솔의 분류 목록에 OIDC 가 없다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 콘솔의 분류 목록에 DB 에 없는 분류가 있다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | generateAt 이 version 을 7 로 두지 않는다 | common 단위 | 3 (단위 3 · 통합 0) |
  | generateAt 이 준 시각이 아니라 지금으로 만든다 | common 단위 | 4 (단위 4 · 통합 0) |
  | generateAt 이 variant 를 두지 않는다 | common 단위 | 2 (단위 2 · 통합 0) |
  | 담을 수 없는 시각도 만든다 | common 단위 | 1 (단위 1 · 통합 0) |
  | epochMillisOf 가 대문자도 v7 로 읽는다 | common 단위 | 1 (단위 1 · 통합 0) |
  | epochMillisOf 가 v4 도 읽는다 | common 단위 | 1 (단위 1 · 통합 0) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일, Keycloak 26.8.2. gate 인스턴스 둘 + hub + 실제 Chromium 으로 2e-3 의 로그아웃 리허설을 돌린 뒤 감사를 봤다 — 마지막 검토의 수리 셋을 넣기 전의 jar): 로그아웃 리허설의 확인 20/20 이 통과한 뒤 감사 확인 36/36 이 통과했다. 리허설이 남긴 사건이 hub 의 감사에 있다 — 발급 9 · 세션 종료의 폐기 7 · RP 에 알림 8 · 토큰 요청의 거절 4(hub 의 거부 1). gate 의 줄은 비어 있다. 출처는 전부 `idem-gate`, id 는 전부 난 시각의 UUID v7, 어느 행에도 토큰처럼 생긴 글자가 없다. 틀린 secret · 모르는 refresh 토큰 · 모르는 client · 꼴이 이상한 이름으로 요청하면 답은 종전과 같고(401 · 400, 본문은 오류 코드뿐) 네 사건이 0.4초 뒤 감사에 닿는다. 꼴이 이상한 이름은 적히지 않고 틀린 secret 은 어디에도 없다. 관리 콘솔의 감사 조회가 분류 `OIDC` 로 걸러 보인다. **hub 를 13초 멈췄다**(SIGSTOP) — gate 는 기억해 둔 client 로 답하고(401), 두 사건은 줄에 남는다(시도 1, 까닭이 적힌다). hub 가 돌아오고 2초 뒤 줄이 비고, 두 사건이 한 번씩만 들어간다. 시각은 사건이 난 때다(hub 가 멈춰 있던 동안). **한 client 의 인증 실패 25건**은 29초 뒤 기관 실패 버스트 플래그가 된다(운영 기본값 — 30초 주기 · 5초보다 오래된 행). gate 로그에 잃은 사건 · 버린 사건이 없고, hub 로그에 400 · 503 이 없다.
- **기존 흐름**(같은 스택, 발급 엔진을 켠 채 — 최종 jar): 설치본 스모크 통과 · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다(Keycloak 26.8.2). 수리 전의 jar 로 돌린 리허설에서 hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이었고(종전과 같다) gate 로그에 ERROR 는 없었다.
- **검증**: gate 단위 340(290 + 50) · gate 통합 101(85 + 16) · hub 단위 878(869 + 9) · hub 통합 123(119 + 4) · KR 에디션 hub 단위 35 · 통합 7 · idem-common 522(517 + 5, 가드 포함) — 실패 0. 관리 콘솔은 타입 검사와 단위 테스트가 통과한다. 바뀐 모듈은 idem-common · gate · hub 와 관리 콘솔이다. 의존성은 바뀌지 않았다. **idem-common 의 가드가 하나를 잡았다** — UUID v7 의 난수를 `SecureRandom` 으로 직접 뽑았더니 암호 경계 가드(`CryptoBoundaryGuardTest`)가 실패했다. 난수는 암호 경계(`CryptoProvider`)를 거치게 고쳤다.
- **알게 된 것**:
  - **토큰 엔드포인트의 실패 처리기가 불릴 때 보안 컨텍스트는 이미 비어 있다.** 프레임워크가 처리기를 부르기 전에 비운다. 인증을 마친 client 를 컨텍스트에서 읽게 짰더니 거절 사건에 client 가 빠졌다 — 단위 테스트는 컨텍스트를 채워 놓고 불러서 통과했고, 실제 HTTP 로 도는 흐름 테스트가 잡았다. 요청이 댄 이름에서 읽는다(client 인증이 끝난 요청이므로 그 이름이 곧 인증을 마친 client 다). 단위 테스트도 컨텍스트 없이 부르게 고쳤다.
  - **코드 교환의 PKCE 검사는 client 인증 단계에서 난다**(프레임워크). 모르는 코드 · 틀린 verifier 의 `invalid_grant` 는 토큰 엔드포인트가 아니라 client 인증의 실패 처리기로 온다. 오류 코드로 가른다 — `invalid_client` 는 인증 실패, 그 밖은 토큰 요청의 거절.
  - **"쓴 코드" 는 무효 표시로 가릴 수 없다.** 세션이 끝나 폐기된 코드도 같은 표시가 붙는다. 그 코드로 이미 토큰이 나갔는가로 본다 — 리허설을 준비하다 알았다.
  - 감사 행의 id 순서에 기대는 것은 이상 탐지 하나다(이번에 확인했다). 감사 조회는 난 시각으로 줄 세운다.
  - **머지된 코드에 같은 결함이 둘 있다 — 다음 수리 PR(fix-4)에서 고친다.** ① 2c-3 의 만료 정리(`AuthorizationStore.deleteExpired`)가 같은 `IN` 의 꼴이다. 만료된 줄만 지우므로 틀린 줄을 지우지는 않지만 묶음 상한이 듣지 않는다. ② 2e-2 의 Back-Channel 배달은 RP 의 깨진 응답(0 바이트)이 든 오류 글을 줄에 적지 못한다 — 시도 횟수도 포기도 적히지 않고 임대가 끝날 때마다 다시 보낸다. 그 경우의 포기 사건은 이번 PR 의 감사에도 닿지 않는다(줄에 적는 데서 먼저 실패한다). hub 의 webhook · SCIM 릴레이에 같은 문제가 있는지도 그때 본다.
  - `WHERE id = (SELECT … LIMIT 1 FOR UPDATE SKIP LOCKED)` 는 괜찮다(하위 질의가 문장마다 한 번 돈다) — Back-Channel 배달의 줄이 이 꼴이다.
  - gate 의 사건에 남는 요청 주소는 소켓의 주소다. 프록시 뒤에서는 프록시의 주소가 남는다 — 요청 한도와 같은 규칙으로 2e-4b 에서 고친다.
  - client 인증 실패는 인증 없이 일으킬 수 있고 요청 하나가 감사 행 하나가 된다. 한도(2e-4b)가 들어오기 전에는 감사 표를 불릴 수 있다. 발급 엔진은 아직 기본으로 꺼져 있다.
- **확인하지 못한 것**:
  - **마지막 검토의 수리 셋(줄을 집는 SQL · 제어 문자 · hub 의 400)을 넣은 jar 로는 로그아웃 리허설과 감사 확인을 돌리지 않았다.** 그 둘은 수리 전의 jar 로 통과했다. 수리 셋은 실제 PostgreSQL 통합 테스트로 확인했다. 최종 jar 로는 기존 흐름(설치본 스모크 · 단일 로그아웃 · 중계 로그인)까지 돌렸다.
  - Kafka 로도 감사를 내는 구성. hub 가 받은 gate 의 사건은 발행 전 상태로 들어가 기존 재발행 스케줄러(10분)가 낸다 — 실제 Kafka 에서 돌려 보지 않았다.
  - hub 의 감사 저장을 끈 구성(`IDEM_HUB_AUDIT_DB_ENABLED=false` — 운영에서는 금지). 그 구성에서 hub 는 gate 의 사건을 받았다고 답하고 적지 않는다.
  - 사건이 많을 때의 속도. 코드 교환마다 gate 의 DB 에 INSERT 하나가 는다 — 성능 측정(2g 의 k6)에서 함께 잰다.
  - 운영 기본값에서 gate 의 사건이 이상 탐지보다 늦게 닿는 비율. 리허설의 25건은 모두 제때 닿았다. 따로 재지 않았다.
- **하지 않은 것**: 요청 한도와 클라이언트 IP(2e-4b) · 인가 코드를 냈다는 사건(로그인의 승인은 hub 의 감사에 있다) · 포기한 Back-Channel 배달을 다시 보내는 관리 기능 · 관리 콘솔의 OIDC 사건 전용 화면(감사 조회에서 분류로 걸러 본다).

### 2.0 · PR-2.0-fix-3 — hub 의 webhook: 본문에 한글이 있으면 요청이 나가지 못했다 (2026-12-06)

- **무엇**: fix-2 를 검증하다 찾았다. 순서 밖의 수리다. hub 는 webhook 을 보낼 때 `Content-Length` 를 손으로 적는데, 본문의 **글자 수**(`String.length()`)를 적었다. 본문에 한글(비 ASCII)이 있으면 바이트 수가 더 많다. 요청 공장(`SimpleClientHttpRequestFactory`)은 적힌 길이보다 많이 쓰는 것을 막는다 — 요청이 끊긴다(`too many bytes written`). 재시도해도 같아서 발송 줄은 `FAILED` 로 끝난다. 기관에는 본문 없는 요청만 닿는다(처음 한 번과 재시도 세 번).
- **언제 그런가**: 본문에 비 ASCII 가 들 때다.
  - 관리자가 Handoff 티켓을 **한글 사유로 회수**하면 그 회수 통지(`HANDOFF_REVOKED` 의 `revokeReason`)가 기관에 가지 않는다.
  - 기관 회원 ID(`instMbrId`)가 한글인 이용자의 로그아웃 · 탈퇴 통지.
  - 할당 · 역할 사건의 본문은 영문 · 숫자뿐이라 해당이 없다(역할 코드는 hub 가 영문만 받는다 — 한글 코드는 400).
- **고친 것**: 본문을 UTF-8 바이트로 만들어 그 바이트를 보낸다. `Content-Length` 는 그 길이다. 서명한 글과 보내는 바이트가 같다. 설치 입력값 · DB · 의존성은 바뀌지 않았다.
- **언제부터인지는 확인하지 않았다.** Spring Framework 7.1.0(지금의 판)에서 재현했다. 요청 공장이 헤더에 적힌 길이로 고정 길이 전송을 하는 판에서만 난다.
- **테스트**: hub 단위 2건 — 운영과 같은 요청 공장 · 실제 소켓으로 한글이 든 본문(받은 바이트와 `Content-Length`), 서명한 글과 보내는 바이트가 같은지. hub 통합 1건 — 실제 hub · 릴레이 · HTTP: 한글이 든 본문이 가고, 받은 본문 그대로 서명이 맞고, 줄이 `DISPATCHED` 다.
- **테스트가 잡는지 봤다**: 고친 곳을 한 군데씩 되돌리거나 망가뜨렸다. 4가지다. 전부 테스트가 실패했다(컴파일 실패 없음). 단위와 통합을 다 돌린 3가지 가운데 2가지는 양쪽이 다 잡는다. 단위 테스트만 잡는 것이 1가지다 — 본문을 문자열로 넘기는 변이는 길이를 바이트 수로 적는 한 그대로 나간다(막는 것은 "보내는 것은 서명한 바이트다" 를 보는 단위 테스트다).

  | 되돌리거나 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | Content-Length 를 글자 수로 적는다(종전) | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 본문을 문자열로 넘긴다(길이는 바이트 수) | hub 둘 다 | 1 (단위 1 · 통합 0) |
  | 본문을 UTF-8 이 아닌 글자 집합으로 바꾼다 | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | Content-Length 를 적지 않는다 | hub 단위 | 1 (단위 1 · 통합 0) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일): 점검 21개 — **고치기 전(fix-2 의 jar) 15/21, 고친 뒤 21/21.** 기관에 webhook 주소를 등록하고 수신기를 열어 뒀다. MOCK 로그인으로 티켓을 받고 관리자 API 로 회수했다(사유 "관리자 회수 — 분실 신고"). 고치기 전에는 발급 통지는 오고 회수 통지는 오지 않았다 — 줄은 `FAILED`(`too many bytes written`)이고 수신기에는 본문 없는 요청이 닿았다. 한글이 든 줄을 발송 줄에 직접 넣은 것(기관 회원 ID 가 한글인 로그아웃 통지의 꼴)도 같았다. 고친 뒤에는 모두 오고, 받은 본문 그대로 서명이 맞고, 줄이 전부 `DISPATCHED` 다. 영문뿐인 본문(할당 · 역할 · 발급 통지)은 전후가 같다. 같은 스택에서 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7.
- **검증**: hub 단위 869(867 + 2) · hub 통합 119(118 + 1) · KR 에디션 hub 단위 35 · 통합 7 · idem-common 517(가드 포함) — 실패 0. 바뀐 모듈은 hub 하나다.
- **알게 된 것**:
  - **relay 모듈의 webhook 발송은 낡았다.** relay 는 Kafka 를 쓰는 배포에서만 뜬다(Helm `relay.enabled`, 기본은 끔 — compose 설치본에는 없다). 뜨면 hub 의 발송과 같은 줄을 나눠 집는다(둘 다 기본으로 켜져 있다). 그쪽 코드는 1.1.1 의 서명 비밀 봉인을 따라오지 않았다.
    - 서명 키가 틀리다 — 봉인 이전의 열(`signing_secret_hash`, 지금은 지문이 들어 있다)을 키로 쓴다. 기관은 서명을 맞춰 볼 수 없다. 서명 비밀이 없으면 서명 없이 보낸다(hub 는 보내지 않고 실패로 적는다).
    - 같은 `Content-Length` 를 적는다. 그쪽 클라이언트(Apache HttpClient)에서는 요청이 끊기지 않고 **본문이 그 길이로 잘려 나간다**(실험: 29바이트 가운데 19바이트가 도착하고 200 이면 성공으로 적는다).
    - 등록된 주소를 문자열로 넘긴다(fix-1 이 hub 에서 고친 것과 같은 함정). 받는 쪽이 준 쿠키를 기억한다. 리다이렉트를 따라간다 — 307 · 308 은 본문과 서명 헤더째 다른 주소로 다시 보낸다(실험으로 봤다. hub 의 클라이언트는 POST 의 리다이렉트를 따라가지 않는다).
    - 고치지 않았다. Kafka 를 쓰는 배포를 남길지의 결정과 함께 정리한다 — 권고는 relay 의 webhook 발송을 지우는 것이다(hub 가 이미 보낸다).
  - **회수 사유는 로그에 그대로 찍힌다**(`Ticket Revoke … reason=`). 관리자가 적는 글이다. 줄바꿈으로 로그 줄을 꾸밀 수 있다 — 관리자 세션이 있어야 한다. 고치지 않았다.
  - **단위 테스트 하나가 256번에 한 번 실패했다.** `InternalSigVerifierTest` 의 "변조된 서명" 은 서명의 끝 두 글자를 `ff` 로 덮었다. 서명이 원래 `ff` 로 끝나면 변조가 되지 않는다. #316 을 머지한 뒤의 main 실행이 여기서 실패했다(같은 커밋의 PR 실행은 통과했다 — 서명에 시각이 들어가 실행마다 다르다). 끝 글자를 다른 글자로 바꾸게 고쳐 이 PR 에 넣었다. registry 의 `CiCryptoServiceImplTest` 에 같은 꼴이 하나 있다(끝 세 글자를 `XXX` 로 — 26만 번에 한 번이라 두었다).
- **하지 않은 것**: relay(위). `Content-Length` 를 적지 않고 프레임워크에 맡기는 것 — 일부 기관의 방화벽이 길이를 요구한다는 종전의 주석을 따라 그대로 적는다(이제 바이트 수다).

### 2.0 · PR-2.0-fix-2 — 주소 검증 조이기: 와일드카드 콜백의 스킴 · 경로의 점 구간 · 등록하는 주소의 형식 (2026-12-06)

- **무엇**: fix-1 을 하면서 읽다가 찾은 것 셋이다. 순서 밖의 수리다. 설치한 곳이 없어 고칠 데이터는 없다. 설치 입력값 · DB · 의존성은 바뀌지 않았다.
- **(가) 콜백 화이트리스트의 와일드카드 규칙(`*.domain.com`)이 스킴을 보지 않았다.** 호스트만 맞으면 `http://` 로 내려간 콜백도, 다른 스킴(`myapp://x.domain.com/…`)도 지났다.
  - `https` 로 쓰는 기관에 `callback=http://app.domain.com/cb` 를 실은 로그인 주소를 만들 수 있었다 — 티켓이 평문으로 나간다.
  - `javascript:` 는 302 의 `Location` 이라 브라우저가 따라가지 않는다(스크립트 실행으로 이어지지는 않았다). 앱 스킴은 브라우저가 앱을 띄울 수 있다.
  - 이제 와일드카드 규칙은 **`https` 만** 맞는다. `http` 콜백은 주소를 그대로 적거나 접두사로 적는다(개발 환경이 그렇게 쓴다 — 종전대로 된다).
- **(나) 접두사 · 와일드카드 규칙이 경로의 점 구간을 막지 않았다.** `https://domain.com/app` 로 적어도 `https://domain.com/app/../admin` 이 지났다. 브라우저는 구간을 접어 `/admin` 으로 간다(같은 호스트 안이다).
  - 경로에 `.` · `..` 구간이 있으면 받지 않는다. 인코딩된 점(`%2e`)과 역슬래시도 브라우저가 읽는 대로 본다. 쿼리 안의 것과 이름에 든 점(`v1.2` · `.well-known`)은 그대로 지난다.
  - 경로 매개변수가 붙은 점 구간(`..;x`)도 받지 않는다. 브라우저는 이것을 접지 않지만 받는 서버가 접는다 — 서블릿 컨테이너(Tomcat)는 `;` 뒤를 떼고 구간을 접는다. 이름에 붙은 매개변수(`cb;jsessionid=…`)는 그대로 지난다.
  - 받는 서버가 읽는 것은 Tomcat 11.0.27(앱들이 싣는 판)에 날 요청을 보내서 봤다: `/app/../admin` · `/app/%2e%2e/admin` · `/app/..;x/admin` 은 모두 `/admin` 의 서블릿에 닿는다. 인코딩된 세미콜론(`..%3Bx`)과 두 번 인코딩된 점(`%252e%252e`)은 닿지 않는다 — 이 둘은 막지 않는다.
  - 정확히 적은 주소는 적은 그대로 맞는다.
- **(다) 등록하는 주소는 앞머리(`http(s)://`)만 봤다.** 스키마의 `format: uri` 는 검사가 아니라 설명이다(JSON Schema 2020-12 의 기본). 빈칸 · 줄바꿈 · 중괄호가 든 값이 그대로 들어갔다.
  - OIDC 의 `redirectUris` 는 지금은 Keycloak 의 client 등록이 걸러 준다 — 프로파일 검증을 지난 값이 거기서 거절돼 503 이 나고 저장이 되돌려진다(오류의 까닭이 관리자에게 보이지 않는다). Keycloak 을 빼면(2h) 걸러 줄 곳이 없다: gate 가 그 서비스의 client 를 만들다 실패하고(프레임워크가 주소를 읽지 못한다) 그 서비스는 로그인할 수 없게 된다. `postLogoutRedirectUris` 는 2e-3 이 요청 때 따로 막았다.
  - **프로파일**: `redirectUris` · `postLogoutRedirectUris` 는 주소로 읽혀야 한다. `endpoints.callbackWhitelist` 는 절대 http(s) URL 이거나 `*.domain.tld` 꼴이어야 한다(도메인은 두 마디 이상 — `*.com` 은 모든 .com 이다). `bridge` · `apacheGate` · `ssoEntry` 는 절대 http(s) URL 이어야 한다. 위반은 종전처럼 400 `E-IDO-113` 이다.
  - **기관 등록 API**(1.0 호환, `POST|PUT /api/v1/admin/agencies`)는 주소를 아무 검사 없이 저장했다. 같은 규칙을 건다 — `callbackWhitelist` · `bridgeEndpoint` · `apacheGateEndpoint` · `webhookEndpoint`. 위반은 400 이다.
- **요청 때의 콜백은 더 조이지 않았다.** 주소로 읽히지 않는 콜백(쿼리에 빈칸이 든 것 등)은 종전대로 접두사 규칙이 글자로 보고, 보낼 때 인코딩된다(fix-1). 요청 때 "주소여야 한다" 를 걸면 지금 되는 연동이 깨질 수 있다 — 조인 것은 등록 때다.
- **로그**: 콜백 검증이 막은 주소를 로그에 그대로 찍었다. 요청이 준 값이라 줄바꿈을 넣어 로그 줄을 꾸밀 수 있었다. 제어 문자를 물음표로 바꿔 찍는다(500자에서 자른다).
- **테스트**: hub 단위 13건 — 콜백 검증 8(와일드카드는 https 만 · http 는 정확한 주소나 접두사로 · 접두사의 점 구간 8가지 · 경로 매개변수가 붙은 점 구간 4가지 · 이름에 든 점과 쿼리는 통과 · 와일드카드의 점 구간 · 주소로 읽히지 않는 값은 종전대로 · 로그에 찍는 꼴), 프로파일 검증 2(redirect URI 7가지 · endpoints 의 맞는 값 7가지와 틀린 값 14가지), 기관 등록 API 3(틀린 주소 7가지는 400 · 맞는 주소는 저장 · 수정도 같다). hub 통합 3건 — 실제 hub(PostgreSQL · Redis)에 HTTP 로: 로그인 진입의 와일드카드 스킴과 점 구간(403 이고 콜백으로 되돌리지 않는다), 프로파일 PUT 의 주소 형식(400 `E-IDO-113` 이고 저장하지 않는다), 기관 등록 API 의 주소 형식(400 이고 기관이 생기지 않는다).
- **테스트가 잡는지 봤다**: 새 검사를 한 군데씩 되돌리거나 망가뜨렸다. 17가지다. 전부 테스트가 실패했다(컴파일 실패 없음). 단위와 통합을 다 돌린 8가지는 양쪽이 다 잡는다.

  | 되돌리거나 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 와일드카드 규칙이 스킴을 보지 않는다(종전) | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 와일드카드 규칙이 http 도 받는다 | hub 단위 | 2 (단위 2 · 통합 0) |
  | 와일드카드 규칙이 점 구간을 보지 않는다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 접두사 규칙이 점 구간을 보지 않는다(종전) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 인코딩된 점(%2e)을 점으로 보지 않는다 | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 경로 매개변수가 붙은 점 구간(..;x)을 점 구간으로 보지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 역슬래시를 빗금으로 보지 않는다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 쿼리 · 조각 안의 점 구간까지 막는다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 로그에 제어 문자를 그대로 찍는다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | redirect URI 의 앞머리만 본다(종전) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 프로파일이 endpoints 의 주소를 보지 않는다(종전) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 한 마디 와일드카드(*.com)를 받는다 | hub 단위 | 2 (단위 2 · 통합 0) |
  | 호스트 자리가 없는 주소를 받는다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | http(s) 가 아닌 스킴을 받는다 | hub 단위 | 2 (단위 2 · 통합 0) |
  | 기관 등록이 주소를 보지 않는다(종전) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 기관 수정이 주소를 보지 않는다(종전) | hub 단위 | 1 (단위 1 · 통합 0) |
  | 기관 등록이 webhook 주소를 보지 않는다 | hub 둘 다 | 3 (단위 2 · 통합 1) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일 — 고친 hub jar): 점검 17개 — **고치기 전(fix-1 의 jar) 5/17, 고친 뒤 17/17.** 고치기 전에는 `http://` 로 내려간 콜백 · 앱 스킴 · `javascript:` 가 와일드카드 규칙을 지나 로그인으로 넘어갔고(302), 점 구간(`/idem/../admin` · `%2e%2e`)이 접두사 규칙을 지났고, 스킴 없는 콜백 · `*.com` · 스킴 없는 webhook 주소가 저장됐다. 빈칸이나 중괄호가 든 OIDC 주소는 프로파일 검증을 지나 Keycloak 의 client 등록에서 거절돼 503 이었다(저장은 되돌려졌다) — Keycloak 을 빼면(2h) 걸러 줄 곳이 없다. 고친 뒤에는 모두 hub 의 검증에서 막힌다(403 · 400). 맞는 주소(https · http · 와일드카드 · 인코딩된 쿼리)는 종전대로 저장되고 로그인으로 넘어간다. 같은 스택에서 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 설치 스크립트가 등록하는 주소는 모두 새 규칙에 맞다.
- **검증**: hub 단위 867(854 + 13) · hub 통합 118(115 + 3) · KR 에디션 hub 단위 35 · 통합 7 · idem-common 517(가드 포함) — 실패 0. 바뀐 모듈은 hub 하나다. 의존성은 바뀌지 않았다.
- **알게 된 것**:
  - **webhook · Bridge · Apache 게이트 주소에는 내부 주소 차단이 없다.** Back-Channel Logout 주소와 SCIM 주소에는 있다(루프백 · 사설망 · 이름만인 호스트를 거절하고, 설정으로 푼다). 서비스 관리자가 내부 주소를 적으면 hub 가 그리로 서명된 요청을 보낸다. 기관 시스템이 내부망에 있는 설치가 흔해 기본값은 정해야 하는 일이다 — 2g(설치 입력값)에서 정한다. 이 PR 은 형식만 본다.
  - **와일드카드는 공개 접미사를 모른다.** 두 마디 규칙은 `*.com` 을 막지만 `*.co.kr` 은 막지 못한다. 와일드카드를 적는 것은 관리자다 — 연동 가이드(2g)에 적는다.
  - **콜백에 이미 `ticketId` · `state` 가 있어도 받는다.** 같은 이름이 두 번 붙는다. 첫 값을 읽는 기관은 요청이 준 값을 읽는다. 기관이 `state` 를 제 브라우저 세션과 대조하면 얻을 것이 없다(콜백을 직접 여는 것과 같다). 고치지 않았다.
  - **관리 콘솔의 폼 탭은 와일드카드 규칙을 받지 않는다.** 콜백 허용 목록의 줄이 `http(s)://` 로 시작하지 않으면 보내기 전에 막는다(`profile.ts` 의 `validate`). 와일드카드는 JSON 탭이나 API 로만 넣을 수 있다. 일부러 그런 것인지 빠진 것인지는 정해야 한다 — 고치지 않았다.
  - **통합 테스트의 HTTP 클라이언트가 쿠키를 기억하고 있었다(Spring Boot 4 부터).** `TestRestTemplate` 의 기본이 "쿠키를 기억한다" 가 됐다(Apache HttpClient). 한 클래스가 로그인하면 같은 컨텍스트를 쓰는 다음 클래스의 요청에 그 세션 쿠키가 실린다 — 쿠키 헤더 없이 보낸 "무인증" 요청이 200 을 받는다. 제품은 쿠키 없는 요청에 401 을 준다(같은 자리에서 날 소켓으로 봤다). Gradle 은 지난번에 실패한 클래스를 먼저 돌린다. 변이 점검 뒤의 전체 실행에서 `WebhookSecretIntegrationTest` 가 `AdminAuthIntegrationTest` 앞에 오자 드러났다(기본 순서에서는 가려져 있었다). 통합 테스트의 기반 클래스가 쿠키 기억을 끈다(`spring.http.clients.cookie-handling=disable`) — 쿠키는 테스트가 헤더로 직접 싣는다. 끄고 전체를 돌렸다 — hub 통합 118건과 KR 에디션 통합 7건이 그대로 통과했다(쿠키 기억에 기대던 테스트는 없었다).
  - **relay 의 배치 호출 클라이언트는 쿠키를 기억한다.** Apache HttpClient 를 직접 만들면서 쿠키 관리를 끄지 않았다(`BatchRestTemplateConfig`). 받는 기관이 `Set-Cookie` 를 주면 그 뒤의 요청에 실린다 — 같은 꼴의 클라이언트로 실험해서 봤다(httpclient5 5.6.5: 두 번째 요청에 첫 응답의 `JSESSIONID` 가 실린다). 제품의 다른 호출(hub · gate · KMS · 플러그인)은 쿠키를 다루지 않는 클라이언트다. 서버 간 호출이라 끌 대상이다 — 따로 고친다.
  - **통합 테스트가 인증 경로의 IP 한도(초 20)에 닿았다.** 이 PR 의 새 통합 테스트로 한 클래스(`HandoffLoginIntegrationTest`)의 한도를 받는 요청이 19개에서 26개가 됐다(잰 뒤에 한 건을 더해 지금은 27개다). 그 가운데 25개가 이어진 2초에 들어 있었다(실측 8 + 17). 초의 경계가 어긋난 실행에서 21번째 요청이 429 를 받는다 — 변이 점검의 한 실행에서 무관한 테스트(한 번 쓴 바인드 코드의 "두 번째는 401")가 같이 실패해서 알았다. 통합 테스트의 기반 클래스(`IntegrationTestBase`)가 이 한도를 올려 둔다(한도 자체는 단위 테스트가 본다). 운영에서는 같은 일이 한 IP 뒤의 여러 이용자에게 난다 — 2e-4 에서 본다.
- **문서**: `README.md` 와 `wiki/design/01-ido-service-design.md` 의 Open Redirect 방어 표에서 콜백 검증 한 줄씩(와일드카드는 https 만 · 점 구간).
- **하지 않은 것**: 내부 주소 차단의 기본값(위). 요청 때 콜백의 형식 검사(위). 콘솔의 폼(위). 설치 스모크 · 문서의 예시는 모두 새 규칙에 맞아 바꾸지 않았다.

### 2.0 · PR-2.0-fix-1 — hub 가 주소를 조립하는 세 곳의 결함 (2026-12-06)

- **무엇**: 2e-3 을 만들다 찾은 결함(Handoff 콜백의 `state`)을 고치면서 같은 원인을 hub 전체에서 찾았다. 세 곳이다. 모두 1.1 부터 있었다. 설치한 곳이 없어 고칠 데이터는 없다. 설치 입력값 · DB · 의존성 · API 는 바뀌지 않았다.
- **원인은 둘이다.**
  - Spring 의 `UriComponentsBuilder#encode()` 는 값의 더하기(`+`)를 그대로 두고, `{…}` 를 URI 변수로 남기고, 주소에 이미 있던 `%` 를 한 번 더 인코딩한다.
  - `RestTemplate` 에 주소를 **문자열**로 넘기면 그 문자열은 URI 템플릿이다. 같은 일이 한 번 더 일어난다.
- **(가) Handoff 콜백의 `state`**(`HandoffLoginController`) — 기관이 준 값을 콜백에 그대로 되돌리는 것이 계약이다.
  - `state` 에 더하기가 있으면 그대로 붙었다. 받는 쪽(서블릿 컨테이너)은 쿼리의 더하기를 빈칸으로 읽는다 — `state` 를 표준 Base64 로 만드는 기관은 제 값과 대조가 어긋난다.
  - `state` 에 중괄호가 있으면(JSON 을 그대로 넣는 기관) 주소가 되지 않아 예외가 났다. 티켓은 이미 발급됐는데 브라우저는 오류 화면을 본다 — 그 기관은 로그인을 끝낼 수 없었다.
  - 콜백 주소에 이미 인코딩된 값이 있으면(`?next=%2Fhome`) `%252Fhome` 이 됐다.
- **(나) 할당 해제 · 역할 회수의 사유**(`QAuthzClient`) — 관리 콘솔이 묻는 사유는 authz 의 감사 기록(`authz_grant_audit.reason`)과 기관으로 가는 해제 사건에 실린다.
  - 인코딩한 문자열을 `RestTemplate` 에 문자열로 넘겨 **두 번 인코딩됐다.** 한글 사유 "퇴사 처리" 가 authz 에 `%ED%87%B4%EC%82%AC%20%EC%B2%98%EB%A6%AC` 로 남았다. 영문 사유도 빈칸 하나면 `%20` 이 남는다. 더하기는 빈칸이 됐다.
  - hub 의 감사(`ADMIN/ASSIGNMENT_REVOKED` · `ROLE_REVOKED` 의 `reason`)는 종전에도 맞았다. 틀린 것은 authz 쪽 기록이다.
- **(다) 기관이 등록한 주소로 보내는 요청** — webhook(`WebhookDispatchOutboxRelay`) · 게이트웨이(`AgencyGatewayServiceImpl`) · Handoff 전략 셋(Bridge · Apache 게이트 · 내부 SSO).
  - 등록한 주소를 `RestTemplate` 에 문자열로 넘겼다. 주소에 `%XX` 가 있으면(`?key=abc%3D%3D`) `%253D` 로 나갔다 — 기관은 다른 값을 받는다.
  - 주소에 중괄호가 있으면 URI 변수로 읽혀 예외다. Handoff 전략은 예외를 삼키므로 푸시가 조용히 빠졌다.
- **수리**: 도우미 하나(`hub.infrastructure.RegisteredUrl`)로 모았다.
  - **붙이는 값은 엄격히 인코딩한다** — 영숫자와 `- . _ ~` 밖은 전부 `%XX`. 더하기는 `%2B`, 빈칸은 `%20`.
  - **등록된 주소는 다시 인코딩하지 않는다.** 주소로 쓸 수 있으면 글자 하나 바꾸지 않는다(쿼리의 순서도 그대로다). 쓸 수 없는 글자(빈칸 · 한글 · 중괄호 · 짝 없는 `%` · 줄바꿈)가 있을 때만 인코딩한다.
  - `RestTemplate` 에는 문자열이 아니라 `URI` 를 넘긴다.
  - gate 의 인가 오류 응답(`AuthorizeErrorRedirect`)과 2e-3 의 로그아웃 `state` 는 처음부터 이렇게 했다. 바꾸지 않았다.
- **달라지는 것**: 더하기 · 중괄호 · `%` 가 없는 값과 주소는 종전과 같은 주소가 된다(기존 테스트의 기대값은 하나도 바꾸지 않았다). 콜백에 붙는 `error_description` 의 괄호 · 쉼표 같은 글자는 이제 `%28` 꼴로 적힌다 — 받는 쪽이 읽는 값은 같다.
- **살펴보고 그대로 둔 곳**: hub 의 나머지 `UriComponentsBuilder` 호출(authz · registry 의 내부 조회, 동의 카탈로그, 표준 OIDC 로그인의 gate 콜백)은 값이 서비스 코드 · UUID · 시각 · 우리가 만든 난수(base64url)뿐이다 — 더하기도 중괄호도 들 수 없다. 식별자 조회(`by-hash`)의 값은 SHA-256 16진수다. SCIM · KMS · gate 의 내부 호출은 이미 `URI` 로 넘긴다.
- **테스트**: hub 단위 20건 — 도우미 7(붙인 값이 그대로 읽히는가 16가지 · 더하기와 빈칸 · 쿼리 뒤 조각 앞 · 등록된 주소 10가지를 글자 그대로 · 쓸 수 없는 글자만 인코딩 · 읽히지 않는 주소는 예외 · `RestTemplate` 이 문자열과 `URI` 를 다르게 다루는 것), Handoff 콜백 4(더하기와 중괄호 · 인코딩된 콜백 · `state` 10가지로 발급 · 정책 거부의 콜백), authz 사유 2(한 번만 인코딩 · 16가지가 그대로), webhook 2(실제 `RestTemplate` 으로 · 중괄호), 게이트웨이 1, Handoff 전략 4(Bridge · Apache 게이트 · 내부 SSO · 중괄호). hub 통합 3건 — 실제 hub(PostgreSQL · Redis)에 HTTP 로: Handoff 로그인의 `state` 와 인코딩된 콜백 → 기관이 verify, 관리 API 의 회수 · 해제 사유 → authz(WireMock)가 받은 주소, 등록한 webhook 주소(`?key=abc%3D%3D&next=%2Fa`) → 릴레이 → WireMock 이 받은 주소.
- **테스트가 잡는지 봤다**: 수리를 한 군데씩 되돌리거나 망가뜨렸다. 17가지다. 전부 테스트가 실패했다(컴파일 실패 없음). 단위와 통합을 다 돌린 7가지는 양쪽이 다 잡는다.

  | 되돌리거나 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 붙이는 값의 더하기를 그대로 둔다(종전의 인코딩) | hub 둘 다 | 8 (단위 6 · 통합 2) |
  | 붙이는 값을 form 방식으로 인코딩한다(빈칸이 더하기가 된다) | hub 단위 | 5 (단위 5 · 통합 0) |
  | null 값을 건너뛰지 않는다(사유가 없으면 reason=null 이 간다) | hub 단위 | 2 (단위 2 · 통합 0) |
  | 조각(#) 뒤에 붙인다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | ? 나 & 로 끝나는 주소 뒤에 & 를 한 번 더 붙인다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 등록된 주소를 늘 다시 인코딩한다(%2F 가 %252F 가 된다) | hub 둘 다 | 9 (단위 8 · 통합 1) |
  | 쓸 수 없는 글자가 든 주소를 그대로 둔다(빈칸 · 중괄호) | hub 단위 | 3 (단위 3 · 통합 0) |
  | Handoff 콜백을 종전대로 조립한다(Spring 의 encode) | hub 둘 다 | 5 (단위 4 · 통합 1) |
  | 빈 state 도 붙인다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | authz 관리 호출을 문자열로 넘긴다(사유가 두 번 인코딩된다) | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 할당 해제의 사유를 종전대로 조립한다(더하기가 남는다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 역할 회수의 사유를 종전대로 조립한다(더하기가 남는다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | webhook 주소를 문자열로 넘긴다 | hub 둘 다 | 7 (단위 6 · 통합 1) |
  | 게이트웨이 주소를 문자열로 넘긴다 | hub 단위 | 2 (단위 2 · 통합 0) |
  | Bridge 주소를 문자열로 넘긴다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | Apache 게이트 주소를 문자열로 넘긴다 | hub 단위 | 2 (단위 2 · 통합 0) |
  | 내부 SSO 주소를 문자열로 넘긴다 | hub 단위 | 1 (단위 1 · 통합 0) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일 — hub · authz · PostgreSQL. 고치기 전의 jar 와 고친 jar 로 같은 점검을 돌렸다): 점검 17개 — **고치기 전 10/17, 고친 뒤 17/17.** 고치기 전: `state` 의 더하기가 빈칸으로 읽혔고(`a+b` → `a b`, 표준 Base64 `YWJj+/8=` → `YWJj /8=`), 중괄호가 든 `state` 둘은 HTTP 500 이었고(티켓은 발급됐다 — hub 로그에 `Illegal character in query`), 콜백의 `%2Fhome` 은 `%252Fhome` 으로 돌아왔고, authz 의 감사 기록에 사유가 `%ED%87%B4%EC%82%AC%20…` 로 남았다. 고친 뒤: `state` 아홉 가지(더하기 · 빈칸 · 표준 Base64 · JSON · 중괄호 · 한글 · `&=#` · `%`)가 기관이 읽는 값으로 그대로 돌아오고, 콜백의 `%2F` 가 그대로이고, authz 의 감사 기록에 `퇴사 처리 (C+ → 이관 100%)` · `권한 조정 a+b & c=d` 가 그대로 남는다(DB 를 읽었다). 점검은 브라우저처럼 홉을 하나씩 따라가고, 사유는 콘솔이 보내는 꼴(`encodeURIComponent`)로 보냈다.
- **기존 흐름**(고친 jar, 같은 스택): 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다(Keycloak 26.8.2, 발급 엔진을 켠 채). hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다). registry · authz · gate 둘의 ERROR 는 0 이다.
- **검증**: hub 단위 854(834 + 20) · hub 통합 115(112 + 3) · KR 에디션 hub 단위 35 · 통합 7 · idem-common 517(가드 포함) — 실패 0. 바뀐 모듈은 hub 하나다. 의존성은 바뀌지 않았다.
- **알게 된 것**:
  - **테스트는 이 함정을 알고 있었다.** `HandoffLoginIntegrationTest` 에 "RestTemplate 의 문자열 URL 은 템플릿으로 다시 인코딩된다 — 완성된 URI 로 보낸다" 는 주석이 있다. 테스트 쪽에서만 피했고 본 코드에 같은 것이 남아 있었다.
  - **기존 테스트가 보지 못한 까닭**: 사유는 `bye` · `offboard`, `state` 는 `s1`, 등록 주소는 `%` 없는 것만 썼다. `RestTemplate` 을 대역으로 둔 테스트(`exchange(anyString(), …)`)는 주소가 어떻게 나가는지 보지 않는다. 이번에 더한 테스트는 실제 `RestTemplate` 으로 나가는 주소를 본다.
  - **"부르지 않는다" 를 확인하던 검사 넷이 문자열 오버로드만 보고 있었다.** 본 코드가 `URI` 로 부르게 되면 늘 통과하는 검사가 된다. 어느 오버로드로도 부르지 않는 것을 보게 바꿨다.
  - **실제 스택의 점검이 로그인 프런트의 IP 당 한도(429)에 한 번 걸렸다** — 한 주소에서 로그인 열 번을 이어 했을 때다. 점검이 기다렸다 다시 하게 고쳤다. 한 주소(NAT) 뒤에 이용자가 많은 기관에는 이 한도가 낮다 — 2e-4 에서 본다.
  - **콜백 화이트리스트의 와일드카드 규칙(`*.domain.com`)은 스킴을 보지 않는다** — `http://` 로 내려가거나 다른 스킴이 통과한다. 302 의 `Location` 이라 `javascript:` 는 브라우저가 따라가지 않는다. 이 PR 에서 고치지 않았다(다음 수리).
  - **프로파일의 주소 필드는 앞머리(`http(s)://`)만 본다** — 빈칸 · 중괄호가 든 주소가 등록된다. 이제 그런 주소로도 요청은 나가지만(인코딩해서), 등록 때 주소로 읽히는지 보는 편이 맞다(다음 수리).
- **하지 않은 것**: 주소 검증 조이기(위의 둘). Keycloak 중계 경로의 주소 조립(2h 에서 지운다). authz 에 이미 남은 사유를 고치는 일(설치한 곳이 없다).

### 2.0 · PR-2.0-2e-3 — RP 가 시작하는 로그아웃 (2026-12-06, 플랜 §6 #2)

- **무엇**: 로그아웃(2e)의 셋째 조각이다. RP 가 브라우저를 gate 의 `/connect/logout` 으로 보내 로그아웃을 청한다(OpenID Connect RP-Initiated Logout 1.0 — `docs/oidc-issuer-design.md` §3.5). 2e-1 은 세션이 끝나면 gate 의 토큰을 끊었고 2e-2 는 RP 들에 알렸다. 이제 RP 쪽에서 세션을 끝낼 수 있다.
- **기본은 여전히 꺼져 있다**(`IDEM_GATE_ISSUER_ENABLED=false`). 꺼져 있으면 `/connect/logout` 은 없다(404). hub 의 로그아웃 프런트(`/api/v1/handoff/logout`)와 내부 API 는 늘 있지만 gate 가 내부 서명으로 등록한 요청으로만 열린다. 설치 입력값도 DB 도 바뀌지 않았다.
- **gate 는 검증하고 넘긴다. 세션을 끝내는 것은 hub 다.**
  - 세션도 그 쿠키도 hub 의 것이다 — gate 는 이 브라우저가 어느 세션인지 모른다. gate 는 요청을 검증해 hub 에 등록하고(`POST /api/internal/v1/oidc/logout-requests` — 신규) 브라우저를 hub 의 로그아웃 프런트로 보낸다. 주소에는 요청의 id 뿐이다.
  - hub 가 그 브라우저의 세션을 끝내면 2e-1 의 통지가 gate 로 돌아와 그 세션의 토큰을 폐기하고 RP 들에 알린다(2e-2). 로그아웃을 청한 RP 도 Back-Channel Logout 을 받는다.
  - **설계 초안과 순서가 다르다.** 초안은 gate 가 먼저 폐기하고 hub 에 알렸다. 그러면 hub 에 닿지 못했을 때 토큰은 끊기고 세션은 살아 있는, 반쯤 끝난 로그아웃이 남는다. 지금은 hub 에 닿지 않으면 503 이고 아무것도 끝나지 않는다.
- **끝나는 것은 그 브라우저의 세션뿐이다.** ID 토큰(`id_token_hint`)은 "이 세션을 끝내려는 것이 맞다" 는 표시다 — 묻는 화면을 건너뛰게 할 뿐이다.
  - 세션이 있고 ID 토큰이 그 세션의 것이다 → 묻지 않고 끝낸다.
  - 세션이 있는데 ID 토큰이 없거나 다른 세션의 것이다 → "로그아웃하시겠습니까?" 를 먼저 묻는다(명세가 그렇게 하라고 한다). "취소" 하면 그대로 두고 RP 로 돌려보내지 않는다.
  - 확인 화면의 답은 **그 화면을 본 세션의 브라우저에서 온 것만** 받는다. 요청의 id 는 gate 의 `/connect/logout` 을 부르면 누구나 하나 얻는다 — id 를 아는 것만으로는 답할 수 없어야 한다. 쿠키의 `SameSite` 에만 기대지 않는다.
  - 세션이 없다(쿠키 없는 브라우저 · 브라우저 아닌 호출) → 아무것도 끝나지 않는다. **새어 나간 ID 토큰으로 남을 로그아웃시킬 수 없다.** 초안이 쓰려던 `…/session/idp-logout`(`sid` 만으로 세션을 끝낸다)을 쓰지 않은 까닭이다.
- **gate 의 검증** — 틀리면 gate 의 오류 화면(400)에서 끝나고 어디로도 보내지 않는다:
  - `id_token_hint`: 우리 키의 서명과 `iss`. **만료된 것도 받는다**(RP 는 오래전에 받은 것을 낸다). ID 토큰만 받는다 — 같은 키로 서명하는 액세스 토큰과 로그아웃 토큰은 거절한다.
  - 프레임워크(Spring Security)의 로그아웃은 쓰지 않았다. 저장된 마지막 ID 토큰과 글자가 같아야 받으므로 refresh 로 ID 토큰이 바뀐 뒤 처음 것을 내는 RP 가 거절되고, gate 에 세션이 있다고 본다.
  - `client_id`: 등록된(켜진) client. ID 토큰과 같이 오면 그 `aud` 와 같아야 한다.
  - `post_logout_redirect_uri`: 그 서비스의 프로파일(`postLogoutRedirectUris`)에 글자까지 같은 값. hub 가 등록을 받을 때 다시 대조한다. 서비스를 모르면(ID 토큰도 `client_id` 도 없다) 대조할 것이 없어 돌려보내지 않는다 — hub 의 "로그아웃되었습니다" 화면에서 끝난다.
  - `state` 는 돌아갈 때 그대로 붙인다(512자까지). 같은 매개변수가 두 번 오면 거절한다. GET 과 POST 를 받는다(POST 에는 303).
- **코드를 토큰으로 바꿀 때도 hub 에 다시 묻는다** — 2e-2 에서 적은 틈을 닫았다. hub 가 로그인을 승인한 뒤 gate 가 인가 상태를 적기 전에 세션이 끝나면, 폐기는 아직 없는 줄을 지나친다. 그 코드를 교환할 때 다시 물으면 끝난 세션으로는 토큰이 나가지 않는다(`invalid_grant`). hub 에 닿지 않으면 503 이고 코드는 쓰이지 않은 채 남는다. **로그인 한 번에 hub 의 정책 판정이 두 번이 된다**(승인 · 코드 교환) — 성능은 2g 의 k6 에서 본다.
- **Discovery**: `end_session_endpoint`(`{issuer}/connect/logout`)를 알린다.
- **감사**: `SESSION/OIDC_RP_LOGOUT` — 누가, 어느 서비스의 요청으로, 물은 뒤에 끝냈는가. 포털의 로그아웃과 같은 `SLO_LOGOUT` 과 기관 로그아웃 webhook 도 종전대로 남는다.
- **로그**: ID 토큰 · `sid` · `state` · 돌아갈 주소 · 요청의 id 를 찍지 않는다. 흐름은 상관관계 ID 로 잇는다.
- **화면**: hub 의 로그아웃 프런트는 로그인 프런트와 같은 최소 HTML 이다(확인 · 끝남 · 취소 · 오류). 확인 화면의 form 제출 뒤에는 302 가 아니라 중간 화면으로 넘긴다(동의 화면과 같은 까닭 — Chromium 의 `form-action`). IP 당 한도와 CSP(`form-action 'self'`)도 로그인 프런트와 같다.
- **테스트**: gate 단위 23건 — 로그아웃 엔드포인트 14(넘기는 것 · 만료된 ID 토큰 · ID 토큰 없이 · 서비스를 모를 때 · 꺼진 서비스 · 우리 ID 토큰이 아닌 것 13가지 · `client_id` · 돌아갈 곳 · 두 번 온 매개변수와 길이 · 오류 화면 · hub 장애 · hub 의 거절), 흐름 5(실제 HTTP: 넘기기와 refresh 전의 ID 토큰 · ID 토큰 없이 · 틀린 요청 8가지 · hub 장애 · 코드 교환의 재판정), hub 연결 4(돌아갈 주소 읽기 · 등록 · 400 은 거절 · 다른 API 의 400 은 종전대로). gate 통합 5건 — 같은 흐름을 gate 전체(실제 PostgreSQL · Redis)에서. hub 단위 26건 — 등록 9(돌아갈 곳의 대조 · 주소로 읽히지 않는 값 · `state` 붙이기 · 한 번만 꺼내기 · 확인 화면을 본 세션 적기), 로그아웃 프런트 14(같은 세션 · 묻기 · 다른 세션의 ID 토큰 · 확인 · 취소 · 한 번만 · 화면을 본 세션의 답만 · 쿠키 없음 · 끝난 세션의 쿠키 · 쿠키 없이 온 답 · 모르는 요청 · 감사 실패), CSP 1, 인터셉터 배치 2(IP 당 한도 · 기관 키). hub 통합 9건 — 실제 hub(PostgreSQL · Redis)에 HTTP 로: 등록 → 프런트 → 세션 종료 → gate 통지(WireMock) · 감사, 확인 화면과 form 제출, 다른 세션의 ID 토큰, 꾸민 답, 취소, 쿠키 없는 요청, 등록의 검증, 모르는 요청.
- **테스트가 잡는지 봤다**: 본 코드를 65군데 망가뜨렸다. 전부 테스트가 실패했다(컴파일 실패 없음). 하나(내부 API 가 서명 없이 등록을 받는다)는 통합 테스트만 잡는다 — 내부 API 의 컨트롤러에는 단위 테스트가 없다. 단위와 통합을 다 돌린 36가지 가운데 35가지는 양쪽이 다 잡는다. 변이 하나는 지우고 바꿨다 — "hub 의 400 을 빈 답으로 읽는다" 는 부르는 쪽 넷이 모두 답의 내용을 따로 보고 닫힌 쪽으로 실패하므로 겉으로 달라지는 것이 없었다(테스트가 잡을 수 없는 변이). 같은 자리의 "400 을 404 로 읽는다" 로 바꿨다.

  | 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 만료된 ID 토큰을 받지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | ID 토큰의 iss 를 보지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 우리 키로 서명한 것이면 무엇이든 ID 토큰으로 받는다(액세스 토큰 · 로그아웃 토큰) | gate 단위 | 2 (단위 2 · 통합 0) |
  | azp 가 없어도 ID 토큰으로 받는다(액세스 토큰이 지난다) | gate 단위 | 2 (단위 2 · 통합 0) |
  | events 가 있어도 ID 토큰으로 받는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | typ 이 logout+jwt 여도 ID 토큰으로 받는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | aud 가 여럿인 토큰을 받는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | sid 없는 ID 토큰을 받는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | client_id 가 ID 토큰의 aud 와 달라도 받는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 모르는 client_id 를 받는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 꺼진 서비스를 켜진 것으로 다룬다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | post_logout_redirect_uri 를 대조하지 않는다(gate) | gate 둘 다 | 3 (단위 2 · 통합 1) |
  | 등록된 주소로 시작하기만 하면 받는다(매개변수를 더할 수 있다) | gate 둘 다 | 3 (단위 2 · 통합 1) |
  | 서비스를 모르는데도 돌아갈 곳을 넘긴다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 돌아갈 곳이 없어도 state 를 넘긴다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | 두 번 온 매개변수의 첫 값을 쓴다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | 길이를 보지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | 오류 화면에 요청의 값을 그린다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | POST 에도 302 로 답한다 | gate 둘 다 | 3 (단위 2 · 통합 1) |
  | hub 에 닿지 않은 것을 틀린 요청(400)으로 답한다 | gate 둘 다 | 3 (단위 2 · 통합 1) |
  | hub 의 거절을 503 으로 답한다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | hub 의 400(거절)을 닿지 않은 것으로 읽는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | hub 의 400 을 404(없다)로 읽는다 — 없는 client · 모르는 코드로 답하게 된다 | gate 단위 | 3 (단위 3 · 통합 0) |
  | state 를 hub 에 넘기지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | sid 를 hub 에 넘기지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | hub 가 준 주소가 http(s) 인지 보지 않는다 | gate 단위 | 1 (단위 1 · 통합 0) |
  | hub 가 준 돌아갈 주소를 읽지 않는다 | gate 단위 | 2 (단위 2 · 통합 0) |
  | Discovery 에 end_session_endpoint 를 알리지 않는다 | gate 둘 다 | 2 (단위 1 · 통합 1) |
  | 코드 교환 때 hub 에 다시 묻지 않는다 | gate 둘 다 | 2 (단위 1 · 통합 1) |
  | 코드 교환이 세션의 유휴 시간을 미룬다 | gate 둘 다 | 2 (단위 1 · 통합 1) |
  | refresh 가 세션의 유휴 시간을 미루지 않는다 | gate 둘 다 | 2 (단위 1 · 통합 1) |
  | hub 가 돌아갈 곳을 프로파일과 대조하지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 서비스를 몰라도 돌아갈 곳을 받는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 꺼진 서비스의 주소로도 보낸다 | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | sid 의 꼴을 보지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | state 의 길이를 보지 않는다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 주소로 읽히지 않는 돌아갈 곳도 등록한다(세션을 끝낸 뒤 500) | hub 단위 | 1 (단위 1 · 통합 0) |
  | state 의 빈칸을 더하기로 적는다 | hub 둘 다 | 4 (단위 3 · 통합 1) |
  | state 를 인코딩하지 않고 붙인다 | hub 둘 다 | 4 (단위 3 · 통합 1) |
  | 매개변수가 있는 주소에도 ? 로 붙인다 | hub 단위 | 5 (단위 5 · 통합 0) |
  | 로그아웃 프런트의 주소에 sid 를 싣는다 | hub 단위 | 10 (단위 10 · 통합 0) |
  | 요청을 꺼내도 지우지 않는다(같은 요청으로 다시 답한다) | hub 둘 다 | 10 (단위 7 · 통합 3) |
  | 확인 화면을 그리면서 요청을 지운다(답할 수 없게 된다) | hub 둘 다 | 18 (단위 12 · 통합 6) |
  | 요청이 열흘 동안 산다 | hub 단위 | 1 (단위 1 · 통합 0) |
  | 묻지 않고 끝낸다(ID 토큰이 없어도) | hub 둘 다 | 12 (단위 8 · 통합 4) |
  | ID 토큰이 있기만 하면 묻지 않는다(다른 세션의 것이어도) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 같은 세션의 ID 토큰이어도 묻는다 | hub 둘 다 | 5 (단위 3 · 통합 2) |
  | 쿠키가 없어도 ID 토큰의 세션을 끝낸다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | "취소" 를 눌러도 끝낸다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | "취소" 한 뒤 RP 로 돌려보낸다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 확인 화면을 보지 않은 세션의 답도 받는다(남이 얻은 요청으로 꾸민 답) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 확인 화면을 누가 봤는지 적지 않는다(아무도 답하지 못한다) | hub 둘 다 | 4 (단위 2 · 통합 2) |
  | 꺼내 간 요청을 뒤늦은 기록이 되살린다 | hub 단위 | 3 (단위 3 · 통합 0) |
  | 쿠키 없이 온 요청에도 쿠키를 지우는 헤더를 낸다(다른 사이트의 form 제출로 로그인을 풀 수 있다) | hub 둘 다 | 4 (단위 2 · 통합 2) |
  | 세션을 끝내지 않는다 | hub 둘 다 | 9 (단위 5 · 통합 4) |
  | 기관 로그아웃 webhook · 감사(SLO)를 건너뛴다 | hub 둘 다 | 5 (단위 4 · 통합 1) |
  | 로그아웃하고도 쿠키를 지우지 않는다 | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 감사(OIDC_RP_LOGOUT)를 남기지 않는다 | hub 둘 다 | 5 (단위 3 · 통합 2) |
  | 감사에 물었는지를 거꾸로 적는다 | hub 둘 다 | 4 (단위 2 · 통합 2) |
  | form 제출 뒤에 302 로 다른 출처에 보낸다 | hub 둘 다 | 5 (단위 3 · 통합 2) |
  | 바로 끝낸 요청을 지우지 않는다(같은 주소를 다시 쓴다) | hub 둘 다 | 3 (단위 2 · 통합 1) |
  | 확인 화면에 서비스 이름을 이스케이프하지 않고 그린다 | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 내부 서명 없이 로그아웃 요청을 등록한다 | hub 둘 다 | 1 (단위 0 · 통합 1) |
  | 로그아웃 프런트의 CSP 에 form-action 'self' 를 주지 않는다(확인 화면의 제출이 막힌다) | hub 둘 다 | 2 (단위 1 · 통합 1) |
  | 로그아웃 프런트에 IP 당 한도를 걸지 않는다 | hub 단위 | 1 (단위 1 · 통합 0) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일. gate 인스턴스 둘 + hub + 실제 Chromium. 기관 RP 와 gate 앞의 분배기만 스크립트다): 확인 20개가 모두 통과했다(최종 jar). RP 가 `id_token_hint` · `post_logout_redirect_uri` · `state` 로 로그아웃을 보내면 gate(302) → hub(302) → RP 로 묻는 화면 없이 돌아오고 `state` 가 그대로 온다(빈칸 · `&` · `+` 가 든 값). hub 의 쿠키가 지워지고, 353 ms 뒤 그 세션으로 토큰을 받아 간 RP 둘(청한 RP 포함)이 로그아웃 토큰을 받는다. 세 서비스의 토큰이 모두 끊기고(introspect · refresh) `prompt=none` 은 `login_required` 다. refresh 로 ID 토큰이 바뀐 뒤에도 처음 받은 ID 토큰으로 된다. ID 토큰 없이 오면 hub 가 묻는다("로그아웃" → 중간 화면 → RP, CSP 위반 없음 / "취소" → 그대로). 매개변수 없이 와도 묻고 hub 의 화면에서 끝난다. **쿠키 없는 브라우저와 브라우저 아닌 호출은 남의 ID 토큰으로 아무 세션도 끝내지 못했다**(그 세션의 refresh 200 · 통지 0건). 다른 세션의 ID 토큰을 들고 온 브라우저는 묻는 화면을 보고, 끝난 것은 그 브라우저의 세션이다. 틀린 요청 여섯 가지(고친 ID 토큰 · 액세스 토큰 · 등록되지 않은 돌아갈 곳 · 매개변수를 더한 돌아갈 곳 · 다른 `client_id` · 없는 `client_id`)는 gate 의 오류 화면(400)에서 끝났다. 다른 사이트의 form 이 POST 로 로그아웃을 보내도 된다(gate 303 → hub — 세션 쿠키(`SameSite=Lax`)가 실린다). **로그인 승인과 세션 종료를 겹쳐 봤다**(분배기가 gate 콜백을 붙잡고 그사이 세션을 끝낸다): 코드는 나오지만 교환은 `invalid_grant`(`E-IDO-107`)다. **꾸민 답도 넣어 봤다**: 남이 gate 를 불러 얻은 요청으로 다른 사이트가 form 을 내면 hub 가 403 으로 받지 않고(쿠키는 그대로다), 쿠키가 실린 채 와도 확인 화면을 본 적 없는 세션의 답은 410 이다. 끝난 뒤 보내는 중인 줄 0 · hub 의 큐 0. gate 와 hub 의 로그 7개에 `sid` 도 ID 토큰도 없고, 다시 띄운 gate 둘의 ERROR 는 0 이다.
- **기존 흐름**(같은 스택, 발급 엔진을 켠 채): 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다(Keycloak 26.8.2). hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다).
- **검증**: gate 단위 290(267 + 23) · gate 통합 85(80 + 5) · hub 단위 834(808 + 26) · hub 통합 112(103 + 9) · KR 에디션 hub 단위 35 · 통합 7 · idem-common 517(가드 포함) — 실패 0. 바뀐 모듈은 hub 와 gate 다. 의존성은 바뀌지 않았다.
- **알게 된 것**:
  - **세션을 못 본 요청에도 쿠키를 지우고 있었다 — 고쳤다.** 다른 사이트가 낸 form 제출에는 브라우저가 세션 쿠키를 싣지 않는다. 그 답이 쿠키를 지우는 헤더를 내면, 세션을 끝내지 못하는 요청으로 그 브라우저의 로그인을 풀 수 있다. 이제 쿠키를 내민 요청에만 지운다. 리허설에 "꾸민 답" 을 넣으려고 흐름을 따라가다 찾았다 — 단위 · 통합 테스트는 처음의 동작(늘 지운다)을 맞는 것으로 적고 있었다.
  - 실제 스택에서 다른 사이트의 form 제출은 hub 가 403 으로 받지 않았다 — `/api/v1/handoff/**` 에 걸린 출처 검사(`idem.hub.cors.*`)다. 출처 검사를 끈 설치본이나 허용한 출처에서 온 요청은 위의 둘(답을 세션에 묶기 · 쿠키를 지우지 않기)이 막는다.
  - **프로파일 검증은 `postLogoutRedirectUris` 의 앞머리(`http(s)://`)만 본다.** 빈칸이나 줄바꿈이 든 값이 프로파일에 들어갈 수 있다. 그런 주소는 세션을 끝낸 뒤에야 "보낼 수 없다" 가 드러난다(500). 등록을 받을 때 주소로 읽히는지 보고 거절하게 했다 — 로그아웃 전에 400 이다. 프로파일 검증을 조이는 것은 이 PR 에서 하지 않았다(`redirectUris` 도 같은 검사를 쓴다).
  - **Handoff 콜백의 `state`(1.1)에 결함이 있다 — 이 PR 에서 고치지 않았다.** 로그인 프런트는 기관 콜백에 `state` 를 붙일 때 더하기(`+`)를 그대로 둔다(Spring 의 `UriComponentsBuilder`). 받는 쪽은 대개 더하기를 빈칸으로 읽는다 — `state` 에 `+` 가 든 RP(표준 Base64)는 제 값과 대조가 어긋난다. 같은 조립이 콜백 주소에 이미 있던 `%` 를 한 번 더 인코딩한다(`%2F` → `%252F`). 작은 스크립트로 확인했다(Spring 7.1). 표준 OIDC 의 인가 응답은 프레임워크가 `state` 를 엄격히 인코딩하므로 해당하지 않는다. 로그아웃의 `state` 는 처음부터 `%2B` · `%20` 으로 적고, 등록된 주소는 다시 조립하지 않는다. Handoff 쪽은 다음 PR 에서 따로 고친다.
  - 로그아웃 프런트는 로그인 프런트와 IP 당 한도를 같이 쓴다. 한 주소(NAT) 뒤에 이용자가 많은 기관은 로그아웃도 그 한도에 든다 — 2e-4 에서 함께 본다. gate 의 `/connect/logout` 에는 아직 한도가 없다(요청 하나가 hub 호출 하나와 Redis 줄 하나(10분)를 만든다 — 2e-4).
  - 물린 서명 키는 24시간 뒤 지운다(`idem.gate.issuer.keys.retire`). 그 뒤에는 그 키로 서명한 ID 토큰을 확인할 수 없어 로그아웃이 오류 화면에서 끝난다. 세션의 절대 수명(기본 8시간)이 더 짧아 기본값에서는 닿지 않는다(설계 §11).
- **하지 않은 것**: 감사 전달과 레이트리밋(2e-4) · 설치 입력값과 연동 가이드(2g) · 적합성 시험(2i). 쿠키 없는 브라우저에서 온 로그아웃은 hub 의 세션을 끝내지 않는다(설계 §11 — ID 토큰만으로 끝내게 하지 않았다). front-channel logout 은 없다. 화면의 다국어(`ui_locales`)는 없다.

### 2.0 · PR-2.0-2e-2 — 세션이 끝나면 RP 에 알린다: Back-Channel Logout 송신 (2026-12-06, 플랜 §6 #2)

- **무엇**: 로그아웃(2e)의 둘째 조각이다. 세션이 끝나면 gate 가 그 세션으로 토큰을 받아 간 RP 마다 로그아웃 토큰을 보낸다(OpenID Connect Back-Channel Logout 1.0 — `docs/oidc-issuer-design.md` §3.5 의 ②). 2e-1 은 gate 의 토큰을 끊었다(①). 이제 RP 가 제 세션을 끝낼 수 있다.
- **기본은 여전히 꺼져 있다**(`IDEM_GATE_ISSUER_ENABLED=false`). 꺼져 있으면 달라지는 것이 없다. hub 는 바뀌지 않았다 — client 조회 API 는 2d-1 부터 `backchannelLogoutUri` 를 준다. 설치 입력값도 바뀌지 않았다.
- **언제 · 누구에게**: hub 가 세션 종료를 알려 오면(2e-1 의 `POST /api/v1/internal/oidc/session-end`) gate 는 한 트랜잭션에서 그 `sid` 의 인가 상태를 폐기하고, 그 세션으로 **토큰을 받아 간** client 마다 배달 줄을 만든다(`idem_gate.backchannel_logout_delivery`, Flyway V9).
  - 코드만 받고 교환하지 않은 client 는 넣지 않는다(RP 에는 아직 그 세션이 없다). 토큰이 이미 끊긴 client(재사용 탐지로)는 넣는다 — RP 의 세션은 남아 있을 수 있다.
  - 폐기를 먼저 하고 알릴 곳을 읽는다. 폐기는 그 세션의 줄을 잠근다 — 폐기 직전에 토큰을 받아 간 client 가 빠지지 않고, 폐기와 겹친 코드 교환은 버전이 맞지 않아 실패한다.
  - **세션 · client 마다 한 번이다.** hub 는 세션 종료를 적어도 한 번 알린다. 같은 세션이 다시 와도 줄은 다시 생기지 않는다(유일 제약). 그래서 보낸 줄을 바로 지우지 않고 7일 뒤에 지운다.
  - 줄을 만들지 못하면 폐기도 되돌려진다 — 토큰만 끊기고 RP 는 듣지 못하는 일이 없다. hub 가 다시 알린다.
- **로그아웃 토큰**: ID 토큰과 같은 키로 서명한다(RS256 — RP 는 같은 JWKS 로 검증한다). `typ` 은 `logout+jwt` 다. `iss` · `aud`(그 client) · `sub`(그 client 에 내준 값) · `sid` · `iat` · `exp`(2분 뒤) · `jti` · `events` 가 들어가고 `nonce` 는 없다. 저장하지 않고 보낼 때마다 만든다. `jti` 는 배달 줄의 id 라 다시 보낼 때도 같다.
- **보내기**(`BackchannelLogoutSender`):
  - **전용 스레드 하나가 보낸다.** 세션 종료를 받은 요청도 주기(스케줄러 스레드)도 깨우기만 한다 — 느린 RP 를 기다리지 않는다(2e-1 에서 알게 된 것을 처음부터 넣었다).
  - **RP 를 부르는 동안 DB 트랜잭션을 잡지 않는다.** 줄을 집으면 2분 임대한다(`UPDATE … WHERE id = (SELECT … FOR UPDATE SKIP LOCKED) RETURNING` — 여러 인스턴스가 같이 집어도 한 줄은 한 곳만). 보내다 죽으면 임대가 끝난 뒤 다시 집힌다. 배달은 적어도 한 번이다.
  - RP 가 2xx 로 답하면 끝이다. 아니면 30초 → 2분 → 10분 → 그 뒤 1시간마다 다시 한다. 줄이 생긴 지 24시간이 지나면 포기한다(`FAILED`, ERROR 로그 — 감사로 보내는 것은 2e-4).
  - **연결조차 안 되는 RP 에는 30초 동안 다른 줄도 보내지 않는다.** 죽은 RP 하나의 줄이 쌓여 있어도 다른 RP 의 통지가 그 뒤에서 기다리지 않는다. RP 가 답은 하는데 거절(5xx)하면 멈추지 않는다.
  - 받을 주소(`backchannelLogoutUri`)는 보낼 때 hub 에 묻는다(5초 기억). 주소가 없는 client · 꺼진 client 의 줄은 지운다. hub 에 닿지 않으면 횟수를 세지 않고 30초 뒤 다시 한다.
  - 리다이렉트를 따라가지 않는다. 연결 3초 · 응답 5초에서 끊는다. 로그에는 `sid` 도 토큰도 찍지 않는다 — 줄의 id(`jti`)와 client 만 찍는다.
- **보낼 주소의 검사**(SSRF — `OutboundTargetGuard`): gate 가 테넌트 관리자가 적은 주소로 요청을 보내는 자리다. hub 는 프로파일을 저장할 때 주소의 글자를 본다(1.0.1 — 루프백 · 사설망 · 이름만인 호스트 거부). gate 는 보내기 직전에 **이름을 풀어 나온 주소**를 본다 — 공개 이름이 내부 주소로 풀리는 경우는 글자로 걸러지지 않는다.
  - 링크로컬(클라우드 메타데이터 `169.254.169.254` 포함) · 멀티캐스트 · 와일드카드 주소는 언제나 거절한다.
  - 루프백 · 사설망(10/8 · 172.16/12 · 192.168/16 · 100.64/10 · fc00::/7)은 기본으로 거절한다. **기관의 RP 가 내부망에 있는 설치본은 `idem.gate.issuer.backchannel-logout.allow-private-hosts=true`(`IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS`)로 연다.** 설치 입력값에는 2g 에서 넣는다.
  - **1.x 와 달라지는 점**: 1.x 는 Keycloak 이 보냈고 보낼 때의 검사가 없었다. 이름이 내부 주소로 풀리는 RP 는 이 설정을 켜야 통지를 받는다. 거절된 줄은 까닭과 함께 남아 다시 해 본다 — 설정이나 이름이 고쳐지면 간다.
- **Discovery**: `backchannel_logout_supported` · `backchannel_logout_session_supported` 를 알린다.
- **설정**(`idem.gate.issuer.backchannel-logout.*`): `interval`(5s) · `give-up-after`(24h) · `retention`(7d) · `cleanup-interval`(1h) · `connect-timeout`(3s) · `read-timeout`(5s) · `token-ttl`(2m) · `batch-size`(50) · `allow-private-hosts`(false).
- **테스트**: gate 단위 37건 — 배달 표의 약속 7(메모리 대역: 세션 · client 마다 하나 · 집기와 임대 · 다시 하기 · 끝난 줄 · 지우기 · 정리 · 오류 자르기), 로그아웃 토큰 2, 보낼 주소의 검사 4, 보내는 쪽 13(RP 마다 그 RP 의 토큰 · 2xx 만 · 간격 · 포기 · 보낼 곳 없음 · hub 장애 · 죽은 RP · 거절된 주소 · 한 차례의 상한 · 정리 · 깨우는 쪽은 기다리지 않음), HTTP 송신 4(WireMock 이 RP 노릇: 폼 본문 · 리다이렉트를 따라가지 않음 · 제한 시간 · 닫힌 포트), 세션 종료 4(폐기 먼저 · 한 트랜잭션 · 두 번 · 실패), 흐름 1(세션 종료 통지 → 루프백의 실제 HTTP 서버가 로그아웃 토큰을 받는다 — JWKS 서명 검증 · claim · 한 번만), 저장소 약속 1(세션의 client), hub 의 답 읽기 1. gate 통합 12건 — 배달 표 9(실제 PostgreSQL: 같은 약속 7 + 여섯이 같이 집어도 줄 200개가 한 번씩 + 표의 제약), 같은 흐름 1(gate 전체 + 실제 표), 저장소 약속 1, 스프링 연결 1(V9 · 기본값 · 기본 구성은 루프백을 거절 · 줄을 만들지 못하면 폐기가 되돌려진다).
- **테스트가 잡는지 봤다**: 본 코드를 53군데 망가뜨렸다. 전부 테스트가 실패했다(컴파일 실패 없음). 열세 가지(배달 표의 SQL · 세션의 client 를 읽는 SQL · 스프링 조립)는 통합 테스트만 잡는다 — 단위 테스트는 메모리 대역으로 돈다. 그래서 약속 테스트 한 벌을 대역과 실제 표에 같이 돌린다.

  | 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 같은 세션 · client 의 줄을 또 만든다 | 둘 다 | 5 (단위 0 · 통합 5) |
  | 집은 줄을 임대하지 않는다(바로 다시 집힌다) | 둘 다 | 3 (단위 0 · 통합 3) |
  | 줄을 잠그지 않고 집는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 끝난 줄도 집는다 | 둘 다 | 2 (단위 0 · 통합 2) |
  | 때가 되지 않은 줄도 집는다 | 둘 다 | 3 (단위 0 · 통합 3) |
  | 뒤늦은 "보냈다" 가 끝난 줄을 덮어쓴다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 뒤늦은 "다시" 가 끝난 줄을 덮어쓴다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 끝난 줄도 지운다(보낼 곳이 없다며) | 둘 다 | 1 (단위 0 · 통합 1) |
  | 정리가 보내는 중인 줄도 지운다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 오류 글자를 자르지 않는다 | 둘 다 | 2 (단위 0 · 통합 2) |
  | 코드만 받은 client 도 알릴 곳으로 센다 | 둘 다 | 2 (단위 0 · 통합 2) |
  | typ 을 JWT 로 쓴다(ID 토큰과 구별되지 않는다) | 단위 | 2 (단위 2 · 통합 0) |
  | nonce 를 넣는다 | 단위 | 2 (단위 2 · 통합 0) |
  | sid 를 넣지 않는다 | 단위 | 3 (단위 3 · 통합 0) |
  | 다시 보낼 때 jti 가 바뀐다 | 단위 | 4 (단위 4 · 통합 0) |
  | aud 가 그 client 가 아니다 | 단위 | 3 (단위 3 · 통합 0) |
  | sub 가 그 client 에 내준 값이 아니다 | 단위 | 3 (단위 3 · 통합 0) |
  | events 의 이름이 다르다 | 단위 | 2 (단위 2 · 통합 0) |
  | 수명이 설정보다 길다 | 단위 | 4 (단위 4 · 통합 0) |
  | 루프백 주소를 내부로 보지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 사설망 주소를 내부로 보지 않는다 | 단위 | 2 (단위 2 · 통합 0) |
  | 링크로컬(클라우드 메타데이터)을 막지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 통신사 NAT 대역(100.64/10)을 내부로 보지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | IPv6 사설 주소를 내부로 보지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 풀린 주소 가운데 첫째만 본다 | 단위 | 1 (단위 1 · 통합 0) |
  | 허용 설정을 켜도 내부 주소를 막는다 | 단위 | 2 (단위 2 · 통합 0) |
  | 설정과 상관없이 내부 주소를 허용한다 | 단위 | 2 (단위 2 · 통합 0) |
  | http(s) 가 아닌 주소를 받는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 사용자 정보가 든 주소를 받는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 풀리지 않는 이름을 통과시킨다 | 단위 | 1 (단위 1 · 통합 0) |
  | 리다이렉트를 따라간다 | 단위 | 1 (단위 1 · 통합 0) |
  | RP 의 답을 끝없이 기다린다 | 단위 | 1 (단위 1 · 통합 0) |
  | 폼의 이름이 logout_token 이 아니다 | 단위 | 2 (단위 2 · 통합 0) |
  | 2xx 가 아닌 답도 받은 것으로 친다 | 단위 | 4 (단위 4 · 통합 0) |
  | 간격을 늘리지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 24시간이 지나도 포기하지 않는다 | 단위 | 2 (단위 2 · 통합 0) |
  | 받을 주소가 없는 줄을 지우지 않고 계속 다시 한다 | 단위 | 2 (단위 2 · 통합 0) |
  | 꺼진 서비스에도 보낸다 | 단위 | 1 (단위 1 · 통합 0) |
  | hub 에 닿지 않은 것을 RP 의 실패로 센다 | 단위 | 2 (단위 2 · 통합 0) |
  | 주소 검사의 거절을 무시하고 보낸다 | 단위 | 1 (단위 1 · 통합 0) |
  | 연결이 안 되는 RP 의 다른 줄도 하나씩 다 보내 본다 | 단위 | 1 (단위 1 · 통합 0) |
  | RP 가 거절(5xx)해도 그 RP 를 멈춘다 | 단위 | 1 (단위 1 · 통합 0) |
  | 깨운 쪽의 스레드에서 RP 를 부른다 | 단위 | 1 (단위 1 · 통합 0) |
  | 한 차례의 상한을 보지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 보관 기간을 기다리지 않고 끝난 줄을 지운다 | 단위 | 1 (단위 1 · 통합 0) |
  | 받은 시도를 횟수에 넣지 않는다 | 단위 | 3 (단위 3 · 통합 0) |
  | 세션이 끝나도 알릴 줄을 만들지 않는다 | 둘 다 | 5 (단위 3 · 통합 2) |
  | 알릴 곳을 읽은 뒤에 폐기한다 | 단위 | 1 (단위 1 · 통합 0) |
  | 폐기와 줄 만들기를 한 트랜잭션으로 묶지 않는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 줄을 만들고 보내는 쪽을 깨우지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | hub 가 준 받을 주소를 읽지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | Discovery 에 알리지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 설정과 상관없이 내부 주소를 허용하게 조립한다 | 둘 다 | 2 (단위 0 · 통합 2) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일. gate 인스턴스 둘 + hub + 실제 Chromium. 기관 RP 와 gate 앞의 분배기만 스크립트다 — RP 는 명세의 검증 절차대로 토큰을 본다): 확인 14개가 모두 통과했다(최종 jar). **기본값으로는 보내지 않는다**: RP 의 이름이 루프백으로 풀리자 줄은 `PENDING`(1번)으로 남고 까닭이 적혔다. 설정(`allow-private-hosts`)을 켜고 gate 둘을 다시 띄우니 그 줄이 다음 시도에 갔다(2번째, 띄운 뒤 7초). Discovery 가 두 인스턴스에서 Back-Channel Logout 을 알린다. 한 세션으로 서비스 셋에 로그인한 뒤(`sid` 는 같고 `sub` 는 서비스마다 다르다) hub 에서 로그아웃하면, 받을 주소가 있는 RP 둘이 164 ms 뒤 로그아웃 토큰을 받는다 — JWKS 로 서명이 검증되고, `typ=logout+jwt`, `aud` · `sub` 는 그 서비스의 것, `sid` 는 그 세션의 것, `nonce` 는 없고, 수명은 2분이다. 둘의 `jti` 는 다르다. 받을 주소가 없는 서비스에는 아무것도 가지 않고 줄도 남지 않는다. 같은 세션 종료를 한 번 더 알려도(`{"revoked":0}`) RP 에는 다시 가지 않는다. RP 가 503 으로 답하면 줄은 `PENDING`(1번)으로 남고, 30초 뒤 같은 `jti` · 새 시각의 토큰이 다시 가서 `DELIVERED`(2번째)가 된다. 끝난 뒤 보내는 중인 줄은 없고 hub 의 큐도 비어 있다. gate 네 프로세스의 로그에 ERROR 는 없고, 토큰도 `sid` 도 찍히지 않았다. 보내는 일의 로그는 전부 전용 스레드(`backchannel-logout-sender`)에서 났다. hub 가 루프백 주소 글자를 저장에서 거절하는 것(400)도 같은 스택에서 봤다.
- **기존 흐름**(같은 스택, 발급 엔진을 켠 채): 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다(Keycloak 26.8.2). hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다).
- **검증**: gate 단위 267(230 + 37) · gate 통합 80(68 + 12) · idem-common 517(가드 포함) — 실패 0. 바뀐 모듈은 gate 하나다. 의존성은 바뀌지 않았다.
- **알게 된 것**:
  - **로그인 승인과 세션 종료가 겹치는 틈**: hub 가 로그인을 승인한 뒤 gate 가 그 결과를 받아 코드를 내기 전에(보통 0.1초쯤) 세션이 끝나면, gate 의 폐기는 아직 없는 줄을 지나친다. 그 코드로 나간 토큰은 폐기되지 않고 RP 도 듣지 못한다. 다음 재판정(refresh · userinfo)에서 끝나므로 길어야 액세스 토큰의 수명(5분)이다. hub 가 로그인 결과를 내줄 때 세션이 살아 있는지 다시 보게 하면 닫힌다 — 2e-3 에서 한다(설계 §11).
  - **hub 의 글자 검사와 gate 의 설정이 어긋난다**: 내부망 설치본에서 `allow-private-hosts` 를 켜도, 받을 주소를 IP 글자(`10.x`)로 적으면 hub 가 저장에서 거절한다(1.0.1 의 규칙에는 끄는 설정이 없다 — SCIM 에만 있다). 이름으로 적으면 된다. hub 쪽에도 같은 설정을 둘지는 설치본을 넘길 때(2g) 정한다.
  - 리허설에서 hub 가 루프백 주소 글자를 400 으로 거절하는 것을 다시 봤다. RP 의 주소는 이름으로 적고 그 이름을 `/etc/hosts` 에서 루프백으로 풀었다 — "공개 이름이 내부 주소로 풀린다" 가 바로 그 경우다.
  - **동시 refresh 통합 테스트가 스레드가 도는 순서에 기대고 있었다**(2e-1 부터): push 전 훅에서 `concurrentRefreshIssuesOneSuccessor` 가 한 번 실패했다(행 버전 3 을 기대했는데 4). 스레드 여섯을 같이 풀어 줘도 하나가 이긴 쪽의 저장 뒤에 읽으면, 그 요청은 줄을 찾지 못해 재사용으로 읽히고 인가 상태가 폐기된다 — 실패한 실행의 로그에 그 경고가 있다. 2e-1 에 적은 동작 그대로다(아래 "봐주는 시간은 두지 않았다"). 테스트가 그 경우를 셈하지 않았을 뿐이라 **제품 코드는 바꾸지 않았다.** 테스트는 여섯 요청이 모두 줄을 읽은 뒤에 저장을 겨루게 고쳤다(늦게 읽은 요청은 약속 테스트가 따로 본다). CPU 넷을 다 쓰게 한 채 400판을 돌리면 옛 테스트는 20판째에 같은 실패를 내고, 고친 테스트는 400판을 다 지난다 — 진 요청 2000건이 모두 행 버전에서 졌고 재사용은 0건이다. 행 버전 조건을 느슨하게 하면 첫 판에서 여섯이 다 이겨 실패한다. 같이 풀어 준 스레드도 이만큼 어긋난다. 망을 건너오는 두 요청이 "같은 순간" 으로 처리되기는 더 어렵다 — **같은 refresh 토큰을 두 번 보내는 RP 는 재로그인을 겪는다**고 연동 가이드에 적는다(2g).
- **하지 않은 것**: RP 가 시작하는 로그아웃(2e-3) · 감사 전달과 레이트리밋(2e-4) · 설치 입력값(2g). 포기한 배달을 다시 보내는 관리 기능은 없다. 쌓인 줄 수를 보는 지표는 없다.

### 2.0 · PR-2.0-2e-1 — 세션이 끝나면 gate 가 그 세션의 토큰을 끊는다 · 물러난 refresh 토큰의 재사용 (2026-12-05, 플랜 §6 #2)

- **무엇**: 로그아웃(2e)의 첫 조각이다. hub 의 세션이 끝나면 gate 가 그 `sid` 로 나간 코드 · 액세스 토큰 · refresh 토큰을 폐기한다. 회전으로 물러난 refresh 토큰이 다시 오면 그 로그인의 토큰을 전부 끝낸다(`docs/oidc-issuer-design.md` §3.5 · §6.1). 2e 는 넷으로 나눴다 — RP 에 로그아웃을 알리는 것(Back-Channel Logout)은 2e-2, RP 가 시작하는 로그아웃은 2e-3, 감사 전달과 레이트리밋은 2e-4 다.
- **기본은 여전히 꺼져 있다**(`IDEM_GATE_ISSUER_ENABLED=false`). 꺼져 있으면 표준 OIDC 로그인이 없으므로 hub 의 큐에 들어가는 것이 없고, gate 의 새 API 도 없다. 설치 입력값은 바뀌지 않았다.
- **왜 폐기하는가**: 2d 까지는 세션이 끝난 것이 refresh · userinfo 의 재판정에서만 보였다. hub 에 묻지 않는 introspect 는 액세스 토큰이 만료(5분)될 때까지 `active` 라고 답했고, 교환하지 않은 코드도 살아 있었다. 이제 통지가 닿으면 바로 끝난다. JWT 를 스스로 검증하는 리소스 서버에서는 만료까지 유효한 것이 그대로다(설계 §3.4).
- **hub — 끝난 세션을 알린다**:
  - 세션을 끝내는 자리는 전부 `FeSessionService` 를 지난다 — 로그아웃 · 단일 로그아웃 · 다른 사람의 재인증 · 동시 세션 상한 · 일괄 무효화(정지 · 탈퇴 · 보안 권고) · IdP 의 종료 통지. 거기서 사건(`FeSessionEnded` — `sid` · 사람 · 까닭)이 난다. 듣는 쪽이 실패해도 세션은 끝난다.
  - **알리는 것은 표준 OIDC 로그인이 나간 세션뿐이다.** Handoff 로만 쓴 세션의 `sid` 는 gate 가 모른다. 로그인을 승인할 때 표시를 적고(`idem:fe:oidc:{세션}` — 세션이 살 수 있는 가장 긴 시간만큼), 세션이 끝날 때 지우면서 읽는다. 표시는 세션 값 안에 두지 않는다 — 세션 값은 여러 요청이 읽고 고쳐 통째로 다시 쓴다(유휴 시간 갱신 · 재인증 · 정책). 안에 두면 동시에 온 요청이 표시를 지우거나, 표시를 적는 쪽이 남의 변경을 덮어쓴다. 처음에는 세션의 필드로 만들었다가 바꿨다.
  - **수명이 다한 세션은 알리지 않는다**: 유휴로 Redis 에서 사라진 세션에는 사건이 없고, 절대 만료를 읽다가 치운 세션(`EXPIRED`)은 알리지 않는다. 그 세션의 토큰은 다음 갱신의 재판정에서 끝난다.
  - **세션이 끝나는 자리에서 gate 를 부르지 않는다.** 큐(`idem_hub.oidc_session_end`, Flyway V34)에 줄 하나를 넣고 릴레이가 보낸다. 넣자마자 릴레이를 깨우므로 평소에는 바로 간다. gate 가 느리거나 내려가 있어도 로그아웃은 바로 끝난다.
  - 릴레이: 줄마다 트랜잭션 하나다(`FOR UPDATE SKIP LOCKED` — 인스턴스가 여럿이어도 한 줄은 한 곳만 집고, gate 를 부르는 동안 잠그는 것은 그 줄뿐이다). 성공하면 줄을 지운다. 실패하면 20초 · 40초 · 80초 … 로 간격을 늘려 다시 하고, 10번째(처음에서 세 시간쯤)에도 안 되면 포기하고(`FAILED`) 감사에 남긴다(`SESSION` / `OIDC_SESSION_END_FAILED`). 포기해도 토큰은 다음 재판정에서 끝난다.
  - **gate 를 부르는 일은 전용 스레드 하나가 한다.** hub 의 다른 주기 작업 11개(웹훅 · 아웃박스 · 감사 재생 …)는 스케줄러 스레드 하나를 같이 쓴다(Spring 의 기본값 — 실제 스택의 로그에서도 `scheduling-1` 하나뿐이다). 거기서 gate 를 기다리면 gate 가 멈춘 동안 그 작업들이 전부 밀린다. 처음에는 그 스레드에서 보냈다가 바꿨다 — 주기도 전용 스레드를 깨우기만 한다. 도는 차례 하나와 기다리는 차례 하나만 두므로 로그아웃이 몰려도 쌓이지 않는다.
  - 통지는 **적어도 한 번**이다. gate 는 몇 번을 받아도 같다.
  - 설정(`idem.hub.oidc.session-end.*`): `enabled`(true) · `interval-ms`(5000) · `max-attempts`(10) · `batch-size`(50) · `backoff-base-seconds`(10). 설치 입력값에는 넣지 않았다.
- **gate — 세션 종료 통지를 받는다**: `POST /api/v1/internal/oidc/session-end`(내부 서명) `{sid, reason}` → `{revoked}`. 그 `sid` 의 인가 상태를 전부 폐기한다 — 서비스가 달라도, 교환 전의 코드도. 서명이 없거나 틀리면 401, `sid` 가 없거나 꼴이 다르면 400 이다. `sid` 는 로그에 찍지 않는다. 받은 까닭은 이름 꼴일 때만 찍는다(내부 서명은 본문을 묶지 않는다 — 줄바꿈이 든 글자를 그대로 찍지 않는다).
  - **설계와 다른 점**: 설계 문서는 종전의 `POST /api/v1/internal/session/logout` 을 다시 쓰기로 했다. 그 API 의 `sub` · `sid` 는 Keycloak 의 것이고 hub 의 재시도 큐(`slo_idp_logout_retry`)도 그 값으로 돈다. 뜻이 다른 값을 같은 API 에 싣지 않고 새 API 와 새 큐를 뒀다. 종전 것은 Keycloak 과 함께 없어진다(2h).
- **물러난 refresh 토큰이 다시 오면**(gate): 토큰 요청은 종전대로 `invalid_grant` 이고, 그 로그인(인가 상태)의 지금 refresh 토큰과 액세스 토큰도 끝난다. 누가 진짜인지 알 수 없기 때문이다(RFC 9700 §4.14.2). 같은 세션의 다른 로그인은 그대로다 — 세션을 끝내는 것은 아니다. 이용자는 그 서비스에 다시 들어가면 되고, 세션이 살아 있으면 화면 없이 된다.
  - 봐주는 시간은 두지 않았다(설계 §6.1). **같은 refresh 토큰을 두 번 보내는 RP 는 그 로그인을 잃는다** — 응답을 받지 못해 다시 보내거나, 한 세션의 요청 둘이 같은 토큰으로 갱신할 때다. 둘이 같은 순간에 처리되면 진 쪽만 `invalid_grant` 이고(2c-3 의 행 버전), 이긴 쪽이 끝난 뒤에 온 것은 재사용으로 읽힌다. 연동 가이드에 적을 내용이다(2g).
  - introspect · revoke 에 물러난 토큰을 넣는 것은 재사용으로 보지 않는다(쓰려는 것이 아니다).
  - 지금은 WARN 로그만 남는다. 감사로 보내는 것은 2e-4 다.
- **테스트**: hub 단위 16건 — `FeSessionEndedTest` 8(사건 · 표시가 세션 값을 건드리지 않음 · 표시의 수명 · 없는 세션 · 한 번만 읽힘 · 일괄 무효화 · `EXPIRED` · 듣는 쪽의 실패), `OidcSessionEndNotifierTest` 3, `GateSessionEndClientTest` 3(WireMock 이 gate 노릇: 서명 · 본문 · 거절 · 비밀 없음), `OidcSessionEndQueueTest` 2. hub 통합 10건(`OidcSessionEndIntegrationTest` — 실제 Redis · PostgreSQL, gate 는 WireMock): 서명 · 본문 · 까닭과 줄 삭제 / 알리지 않는 세션 / 20초 → 40초 → 포기와 감사 / gate 가 돌아오면 전달 / 사유 없는 종료와 열보다 긴 값 / 한 줄의 실패가 다른 줄을 막지 않음 / 아무도 gate 를 기다리지 않음(1.5초 걸리는 gate) / 부른 쪽의 트랜잭션을 따름(커밋 · 롤백) / 한 주기의 상한 / 릴레이 넷이 같이 돌아도 한 줄은 한 번. `OidcLoginIntegrationTest` 는 승인 뒤 표시가 생기는 것을 본다. gate 단위 4건 — 저장소 약속 1(재사용이면 그 인가 상태 전체 폐기), 흐름 2(재사용 · 세션 종료 통지 — 서명 · `sid` 의 꼴 · 서비스가 다른 토큰 · 교환 전의 코드 · 다른 세션은 그대로 · 다시 알려도 같음), 까닭 찍기 1. gate 통합 3건 — 같은 약속과 흐름을 실제 PostgreSQL · Redis 에서.
- **테스트가 잡는지 봤다**: 본 코드를 40군데 망가뜨렸다. 전부 테스트가 실패했다(컴파일 실패 없음). 릴레이를 전용 스레드로 옮긴 뒤의 최종 코드에서 처음부터 다시 돌린 결과다.

  | 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 로그인을 승인하고도 표시를 적지 않는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 없는 세션 · 끝난 세션에도 표시를 적는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 표시의 수명을 유휴 시간(30분)으로 둔다 — 세션보다 먼저 사라진다 | 단위 | 1 (단위 1 · 통합 0) |
  | 표시의 수명에서 세션의 절대 만료를 보지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 세션이 끝날 때 표시를 읽기만 하고 지우지 않는다 | 단위 | 2 (단위 2 · 통합 0) |
  | 세션이 끝날 때 표시를 보지 않는다(언제나 "나가지 않았다") | 둘 다 | 9 (단위 4 · 통합 5) |
  | 세션을 끝내고도 사건을 내지 않는다 | 둘 다 | 8 (단위 4 · 통합 4) |
  | 일괄 무효화에서 사건을 내지 않는다 | 둘 다 | 3 (단위 1 · 통합 2) |
  | 듣는 쪽의 실패를 세션 종료 밖으로 던진다 | 단위 | 1 (단위 1 · 통합 0) |
  | 수명이 다해 치운 세션을 "로그아웃" 으로 알린다 | 단위 | 1 (단위 1 · 통합 0) |
  | 다른 사람의 재인증으로 끝낸 세션의 까닭을 잃는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 표시가 없는 세션(Handoff 로만 쓴 세션)도 gate 에 알린다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 수명이 다해 치운 세션도 gate 에 알린다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 큐에 넣고 릴레이를 깨우지 않는다 | 둘 다 | 6 (단위 1 · 통합 5) |
  | 사유가 없는 종료를 그대로 넣는다(열이 받지 않는다) | 둘 다 | 1 (단위 0 · 통합 1) |
  | 열보다 긴 값을 자르지 않는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 큐에 넣지 못한 것을 세션 종료 쪽으로 던진다 | 단위 | 1 (단위 1 · 통합 0) |
  | 실패한 줄을 간격 없이 다시 보낸다 | 둘 다 | 3 (단위 0 · 통합 3) |
  | 정한 횟수를 넘겨도 포기하지 않는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 보낸 줄을 지우지 않는다 | 둘 다 | 7 (단위 0 · 통합 7) |
  | 줄을 잠그지 않고 집는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 포기한 줄(FAILED)도 다시 집는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 때가 되지 않은 줄도 집는다 | 둘 다 | 3 (단위 0 · 통합 3) |
  | 포기를 감사에 다른 이름으로 남긴다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 한 주기에 한 줄만 보낸다 | 둘 다 | 3 (단위 0 · 통합 3) |
  | 한 주기의 상한(batch-size)을 보지 않는다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 깨운 쪽의 스레드에서 gate 를 부른다(세션 종료가 gate 를 기다린다) | 둘 다 | 1 (단위 0 · 통합 1) |
  | 주기가 스케줄러 스레드에서 gate 를 부른다 | 둘 다 | 1 (단위 0 · 통합 1) |
  | 주기가 아무것도 하지 않는다(깨우지 못한 줄이 남는다) | 둘 다 | 1 (단위 0 · 통합 1) |
  | 통지에 내부 서명을 달지 않는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | gate 의 거절(4xx · 5xx)을 성공으로 읽는다 | 둘 다 | 4 (단위 1 · 통합 3) |
  | 서명 비밀이 비어 있어도 gate 를 부른다 | 단위 | 1 (단위 1 · 통합 0) |
  | 통지에 까닭을 싣지 않는다 | 둘 다 | 4 (단위 1 · 통합 3) |
  | gate 가 서명 없는 통지를 받는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | gate 가 sid 의 꼴을 보지 않는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | gate 가 통지를 받고도 아무것도 폐기하지 않는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | gate 가 받은 까닭을 그대로 로그에 찍는다 | 둘 다 | 1 (단위 1 · 통합 0) |
  | 물러난 refresh 토큰이 다시 와도 아무것도 하지 않는다 | 둘 다 | 4 (단위 2 · 통합 2) |
  | introspect · revoke 에 온 물러난 토큰으로도 폐기한다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 재사용을 알아채고도 폐기하지 않는다 | 둘 다 | 4 (단위 2 · 통합 2) |

- **실제 스택에서**(샌드박스, 새 설치, prod 프로파일. gate 인스턴스 둘 + hub + 실제 Chromium. 기관 RP 와 gate 앞의 분배기만 스크립트다): 확인 16개가 모두 통과했다(최종 jar). hub 에서 로그아웃하면 gate 의 introspect(hub 에 묻지 않는 길)가 197 ms 뒤 `active=false` 가 되고, 같은 세션의 다른 로그인도 끊긴다. refresh 는 `invalid_grant`, userinfo 는 401, gate 의 인가 상태는 그 `sid` 의 줄 전부가 폐기돼 있고, hub 의 큐에는 줄이 남지 않는다. 단일 로그아웃(`POST /api/v1/slo/initiate`)으로 끝내도 같다(181 ms). **hub 가 부르는 gate 를 내린 채 로그아웃하면**: 로그아웃은 204 로 바로 끝나고 줄이 큐에 남는다(`PENDING`, 1번 시도 — 66 ms 뒤). 남은 gate 의 introspect 는 아직 `active` 이고, refresh 는 재판정에서 `invalid_grant`(E-IDO-107)다. gate 를 다시 올리면 다음 시도에 전해져 끊기고 큐가 빈다(올린 뒤 4초). 물러난 refresh 토큰을 다시 내면 `invalid_grant` 이고 새 refresh 토큰 · 액세스 토큰도 끝난다(introspect `active=false`, userinfo 401). 같은 세션의 다른 로그인은 그대로 갱신된다. 서명 없는 통지는 401 이다. 끝난 세션의 표시는 Redis 에 남지 않았고, 살아 있는 세션의 표시는 절대 만료(8시간)까지의 수명으로 남아 있다. hub 의 릴레이 로그는 전부 전용 스레드(`oidc-session-end-relay`)에서 났다. gate 세 프로세스의 로그에 ERROR 는 없다. 재작업 전의 jar(표시가 세션의 필드, 릴레이가 스케줄러 스레드)와 중간 jar 로도 같은 16개가 통과했었다.
- **기존 흐름**(같은 스택, 발급 엔진을 켠 채): 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다(Keycloak 26.8.2). hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다).
- **검증**: hub 단위 808(792 + 16) · hub 통합 103(93 + 10) · gate 단위 230(226 + 4) · gate 통합 68(65 + 3) · idem-common 517 · KR hub 단위 35 · 통합 7 — 실패 0. 바뀐 모듈은 hub 와 gate 이고, hub 를 의존하는 KR 에디션을 함께 돌렸다. 의존성은 바뀌지 않았다.
- **알게 된 것**:
  - 종전의 재시도 릴레이(`SloIdpLogoutRetryRelay`)는 `@Transactional` 이 붙은 메서드를 같은 객체 안에서 부른다. 프록시를 지나지 않아 트랜잭션이 열리지 않고, `FOR UPDATE SKIP LOCKED` 의 잠금은 조회가 끝나면 풀린다 — 인스턴스가 여럿이면 같은 줄을 둘이 보낼 수 있다(받는 쪽은 몇 번을 받아도 같아서 결과는 같다). Keycloak 과 함께 지울 코드라 고치지 않았다(2h). 새 릴레이는 `TransactionTemplate` 으로 열고, 여럿을 같이 돌려 한 줄이 한 번만 가는 것을 통합 테스트로 본다.
  - hub 의 주기 작업은 전부 스케줄러 스레드 하나에서 돈다. 느린 상대를 부르는 릴레이(기관 웹훅 — 읽기 8초, SCIM, 종전의 단일 로그아웃 재시도)가 도는 동안 다른 주기 작업은 기다린다. 새 릴레이만 전용 스레드로 뺐고 나머지는 건드리지 않았다 — 4차 점검(플랜 §6 #6)에서 본다.
  - **hub 통합 테스트의 PostgreSQL 접속 한도**: 캐시된 Spring 컨텍스트마다 접속 풀(최대 20)이 남는다. 통합 테스트 클래스가 하나 늘어 컨텍스트가 11개가 되자 테스트용 PostgreSQL 의 기본 한도(100)를 넘어, 상관없는 클래스(`ServiceApprovalIntegrationTest`)의 기동이 `too many clients already` 로 실패했다. 테스트 컨테이너의 `max_connections` 를 400 으로 올렸다(`IntegrationTestBase`). 제품의 설정은 바뀌지 않았다.
  - 큐의 줄은 세션을 끝낸 쪽의 트랜잭션 안에서 들어간다(있으면 — 탈퇴 처리가 그렇다). 그 트랜잭션이 끝나야 릴레이에 보이고(다음 주기, 5초 안), 되돌려지면 줄도 없다. 세션은 이미 끝났으므로 그때는 gate 가 듣지 못하고 토큰은 다음 재판정에서 끝난다.
  - 탈퇴 처리(`QimSpReceiverService`)는 일괄 무효화의 사유 자리에 상관관계 ID 를 넣는다(종전부터). 그 값이 그대로 까닭으로 간다. 그 경로에는 테스트가 없어 이 PR 에서 고치지 않았다.
  - 리허설의 "gate 가 멈춘 동안" 을 처음에 SIGSTOP 으로 만들었는데 틀렸다 — 멈춘 프로세스의 소켓이 요청을 받아 두었다가 깨어나서 처리한다. gate 를 내렸다 올리는 것으로 바꿨다.
- **하지 않은 것**: RP 에 로그아웃 알리기(2e-2) · RP 가 시작하는 로그아웃(2e-3) · 감사 전달 · 레이트리밋(2e-4). 포기한 줄(`FAILED`)을 다시 보내는 관리 기능은 없다(감사에 남는다). 큐에 쌓인 줄 수를 보는 지표는 없다. Helm 의 복제로는 돌리지 않았다(샌드박스의 분배기 뒤 gate 두 대, hub 는 한 대다).

### 2.0 · PR-2.0-2d-3 — gate 와 hub 를 잇는다: 실제 hub 호출 · 로그인 왕복의 Redis 저장소 · 실제 스택에서 끝-끝 (2026-12-05, 플랜 §6 #2)

- **무엇**: 발급 엔진(gate)이 hub 를 실제로 부른다. 2c-4 가 비워 둔 자리 둘(client 가 하나도 없는 hub 연결, 메모리에 두던 로그인 왕복)을 실제 구현으로 채웠다. 발급 엔진을 켜면 서비스 프로파일의 client 로 로그인 → 토큰 → userinfo → refresh 가 끝까지 된다(`docs/oidc-issuer-design.md` §3 · §4).
- **기본은 여전히 꺼져 있다**(`IDEM_GATE_ISSUER_ENABLED=false`). 설치본은 2g 에서 넘어간다. 꺼져 있으면 이 PR 로 달라지는 것이 없다. 켜려면 hub 와 나누는 내부 서명 비밀(`IDEM_HUB_INTERNAL_SIG_SECRET` — 이미 있는 입력값)이 있어야 뜬다. 비어 있으면 hub 가 모든 요청을 거절하므로 기동에서 멈춘다.
- **hub 호출**(`HubHttpGateway`): client 조회 · 로그인 요청 등록 · 로그인 결과 수령 · 재판정. 종전의 내부 서명을 달고, 상관관계 ID 는 호출마다 새 UUID 다(hub 가 받는 꼴 — 벗어나면 hub 가 값을 바꿔 서명이 깨진다).
  - **hub 가 말한 것만 그렇게 읽는다**: client 없음은 404, 모르는 코드는 404, 재판정의 거부는 `allowed=false` 이고 `temporary` 가 아닌 것. 그 밖의 전부(연결 실패 · 시간 초과 · 서명 거절 · 4xx · 5xx · 빈 답 · JSON 이 아닌 답 · 빠진 항목)는 "hub 에 닿지 않음" 이다 — 코드도 토큰도 내주지 않고 `temporarily_unavailable`(503)로 답한다.
  - 반쪽짜리 로그인 결과(로그인 사실과 오류가 같이 오거나, 항목이 빠졌거나, 시각을 읽을 수 없음)로 토큰을 만들지 않는다. 로그인 프런트의 주소가 http(s) 가 아니면 브라우저를 보내지 않는다.
  - "지금은 판정하지 못한다"(`temporary`)는 거부가 아니다 — `invalid_grant` 로 답하면 RP 가 세션을 버린다. 503 으로 답하고 토큰은 그대로 둔다.
- **client 를 잠깐 기억한다**(5초, `idem.gate.issuer.hub.client-cache-ttl`): 인가 요청 하나, 토큰 요청 하나가 client 를 여러 번 묻는다. 없는 client 도 기억한다(없는 `client_id` 를 쏟아 붓는 요청이 그대로 hub 로 가지 않게). 1,000개를 넘지 않고, 실패는 기억하지 않는다.
  - 설계 문서의 30초를 5초로 줄였다. secret 을 회전한 뒤 이 시간만큼은 옛 해시로 대조한다 — 겹침이 0 인 지금은 그동안 새 secret 이 거절된다. 실제 스택에서 회전 6초 뒤에 옛 secret 이 두 인스턴스 모두에서 거절되고 새 secret 이 통하는 것을 봤다.
- **로그인 왕복은 Redis 에 둔다**(`RedisLoginTxStore`): 왕복을 시작한 인스턴스와 콜백을 받는 인스턴스가 달라도 로그인이 이어진다. 열쇠는 둘이다(왕복 · 그 결과 — 같은 해시 태그). 결과는 `SET NX` 로 한 번만 붙고 왕복의 남은 수명만큼만 산다. 꺼낼 때는 `GETDEL` 이라 둘이 같이 꺼내도 한쪽만 받는다. 값에는 쿠키의 값이 아니라 해시가 들어간다.
  - 메모리 구현은 테스트의 대역으로 옮겼다. 대역으로 돌린 흐름 테스트가 실제 구현의 동작을 말하려면 둘이 같아야 하므로, 약속 테스트 한 벌을 둘에 똑같이 돌린다(동시에 붙이기 · 동시에 꺼내기 포함).
- **Redis 에 닿지 않을 때**: "그런 왕복은 없다" 로 읽지 않는다. 인가 요청은 `temporarily_unavailable` 로 RP 에 돌아가고(쿠키도, hub 의 로그인 요청도 만들지 않는다), 콜백은 503(`Retry-After`)이다. 이미 나간 토큰의 갱신과 userinfo 는 Redis 를 쓰지 않아 그대로 된다.
- **모르는 코드의 콜백은 400 이고 왕복을 건드리지 않는다**: 2c-4 의 대역은 모르는 코드를 "거절" 로 왕복에 붙였다. 그대로 두면 주소의 `code` 만 바꾼 요청 하나로 진행 중인 로그인이 끝난다. hub 가 모르는 코드(없는 것 · 쓴 것 · 다른 왕복의 것)는 400 으로 답하고, 진짜 코드를 든 콜백은 그 뒤에도 된다.
- **쿠키 이름에서 읽는 왕복 id 는 꼴을 본다**(영숫자 · `-` · `_`, 20~64자): 쿠키의 이름은 브라우저가 보낸 대로다. 그 값이 Redis 의 열쇠와 응답 머리(만료 쿠키)에 들어가므로 꼴이 다른 것은 읽지 않는다.
- **`acr_values` 는 앞의 16개만 hub 로 넘긴다**: 선호 순으로 온 값이다. hub 가 받는 수를 넘기면 등록이 거절되고, RP 에는 "잠시 뒤 다시" 로 보인다(다시 해도 같으니 틀린 답이다).
- **테스트**: 단위 — hub 호출 16건(`HubHttpGatewayTest`, WireMock 이 hub 노릇: 서명 · 답의 해석 · 닫힌 쪽 실패 · 기억), 메모리 대역 8건, 흐름 2건(모르는 코드의 콜백 · 저장소 장애). 종전의 저장소 테스트 3건은 약속 테스트 7건으로 바꿔 대역과 Redis 구현에 같이 돌린다. 통합 — Redis 구현 13건(실제 Redis: 약속 7건 + 열쇠 둘과 남은 수명 · Redis 가 지운 뒤 · 10분 · id 의 꼴 · 읽을 수 없는 값 · 닿지 않는 Redis), gate 전체의 흐름 2건(흐름 테스트 전부가 이제 실제 Redis 저장소로 돈다), 배선 1건(설정의 주소로 간 호출의 서명을 설정의 비밀로 다시 계산해 맞춰 본다).
- **테스트가 잡는지 봤다**: 본 코드를 43군데 망가뜨렸다. 마흔두 군데는 테스트가 실패했다. 하나(200 이 아닌 2xx 의 본문을 받아들이는 것)는 처음에 잡지 못했다 — 테스트를 더하고 다시 돌려 잡는 것을 봤다.

  | 망가뜨린 것 | 돌린 테스트 | 실패한 테스트 |
  |---|---|---|
  | 내부 서명을 달지 않는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 서명의 시각을 초가 아니라 밀리초로 넣는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 서명에서 상관관계 ID 를 뺀다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 상관관계 ID 를 hub 가 받는 꼴 밖으로 만든다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 4xx 를 전부 "없다"(404)로 읽는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 200 이 아닌 2xx 의 본문을 받아들인다 | 단위 | 1 (단위 1 · 통합 0) — 처음에는 잡지 못했다. 테스트를 더했다 |
  | 물은 것과 다른 client 를 받아들인다 | 단위 | 1 (단위 1 · 통합 0) |
  | 꼴이 다른 `client_id` 도 hub 에 묻는다 | 단위 | 1 (단위 1 · 통합 0) |
  | client 를 끝없이 기억한다 | 단위 | 1 (단위 1 · 통합 0) |
  | 기억의 수를 제한하지 않는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 기억을 껐는데도 기억한다 | 단위 | 1 (단위 1 · 통합 0) |
  | http(s) 가 아닌 로그인 주소로 보낸다 | 단위 | 1 (단위 1 · 통합 0) |
  | 모르는 코드(404)를 장애로 읽는다 | 단위 | 2 (단위 2 · 통합 0) |
  | 로그인 사실과 오류가 같이 와도 받는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 일시 장애(`temporary`)를 거부로 읽는다 | 단위 | 1 (단위 1 · 통합 0) |
  | 읽을 수 없는 재판정을 거부로 읽는다 | 단위 | 1 (단위 1 · 통합 0) |
  | `touch` 를 늘 켜서 보낸다 | 단위 | 1 (단위 1 · 통합 0) |
  | `max_age` 가 없어도 싣는다 | 단위 | 1 (단위 1 · 통합 0) |
  | userinfo 도 세션을 미룬다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | refresh 가 세션을 미루지 않는다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 모르는 코드를 왕복에 거절로 붙인다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 쿠키 이름의 왕복 id 를 꼴을 보지 않고 읽는다 | 단위 | 1 (단위 1 · 통합 0) |
  | `acr_values` 를 다 넘긴다 | 둘 다 | 2 (단위 1 · 통합 1) |
  | 결과를 덮어쓴다(`NX` 없음) | 통합 | 2 (단위 0 · 통합 2) |
  | 없는 왕복에도 결과를 붙인다 | 통합 | 3 (단위 0 · 통합 3) |
  | 결과가 왕복보다 오래 산다 | 통합 | 1 (단위 0 · 통합 1) |
  | 꺼내기를 읽기와 지우기로 나눈다 | 통합 | 1 (단위 0 · 통합 1) |
  | 꺼낸 뒤 결과를 남긴다 | 통합 | 2 (단위 0 · 통합 2) |
  | 열쇠에 해시 태그를 쓰지 않는다 | 통합 | 2 (단위 0 · 통합 2) |
  | 저장소가 왕복 id 의 꼴을 보지 않는다 | 통합 | 2 (단위 0 · 통합 2) |
  | 왕복에 수명을 주지 않는다 | 통합 | 19 (단위 0 · 통합 19) |
  | 만든 지 10분이 지났는지 보지 않는다 | 통합 | 1 (단위 0 · 통합 1) |
  | 읽을 수 없는 값을 남겨 둔다 | 통합 | 1 (단위 0 · 통합 1) |
  | 쿠키 값을 해시하지 않고 넣는다 | 통합 | 26 (단위 13 · 통합 13) |
  | Redis 장애를 알리지 않고 그대로 던진다 | 통합 | 2 (단위 0 · 통합 2) |
  | Redis 장애 때 인가 요청이 500 으로 끝난다 | 단위 | 1 (단위 1 · 통합 0) |
  | Redis 장애 때도 쿠키를 심는다 | 단위 | 1 (단위 1 · 통합 0) |
  | Redis 장애 때 돌아온 인가 요청이 500 으로 끝난다 | 단위 | 1 (단위 1 · 통합 0) |
  | Redis 장애 때 콜백이 500 으로 끝난다 | 단위 | 1 (단위 1 · 통합 0) |
  | Redis 에 닿지 못한 요청으로 hub 에 로그인을 등록한다 | 단위 | 1 (단위 1 · 통합 0) |
  | 서명 비밀의 설정 키를 틀리게 읽는다 | 통합 | 1 (단위 0 · 통합 1) |
  | hub 주소의 설정 키를 틀리게 읽는다 | 통합 | 1 (단위 0 · 통합 1) |
  | 설정의 기억 시간을 쓰지 않는다 | 통합 | 1 (단위 0 · 통합 1) |

- **실제 스택에서 끝-끝**(샌드박스, 새 설치, prod 프로파일. gate 인스턴스 둘 + hub + 실제 Chromium 153. 기관 RP 와 gate 앞의 분배기만 스크립트다 — gate · hub · RP · 앱이 서로 다른 출처이고 gate 와 hub 는 다른 사이트다): 확인 40개가 모두 통과했다. 요청 73건이 두 인스턴스에 37건 · 36건으로 갈렸고, 한 로그인의 인가 요청 · 콜백 · 돌아온 인가 요청을 서로 다른 인스턴스가 받았다. Discovery 와 JWKS 가 두 인스턴스에서 같다. 동의 화면을 지나 RP 까지 CSP 위반 없이 간다. ID 토큰의 RS256 서명이 JWKS 로 검증되고(`iss` · `aud` · `nonce` · `sid` · `acr` · `amr` · `auth_time`), userinfo 의 `sub` 가 ID 토큰의 것이다. code 는 한 번만 쓰인다(다시 내면 그 code 로 나간 토큰도 끝난다). SSO 는 화면 없이 같은 `sid` · 같은 `auth_time` 이고, `prompt=login` 과 `max_age` 는 `sid` 를 두고 `auth_time` 만 새로 한다. `prompt=none` 은 세션이 없으면 `login_required` 다. 지어낸 code 와 다른 브라우저의 콜백은 400 이고 진짜 콜백은 그 뒤에도 된다. 최소 수준 L3 인 서비스는 `access_denied`(`E-IDO-105`)다. 틀린 secret 은 401, 다른 client 가 낸 code 와 다른 PKCE verifier 는 `invalid_grant` 다. secret 회전 6초 뒤 옛 secret 은 두 인스턴스 모두 401, 새 secret 은 200 이다. hub 를 멈추면 refresh · userinfo · 인가 요청이 503 이고, 돌아오면 같은 refresh 토큰이 된다. hub 에서 로그아웃하면 refresh 는 `invalid_grant`(`E-IDO-107`), userinfo 는 401 이다. 끝난 뒤 Redis 에 남은 왕복은 0, gate 두 대의 로그에 ERROR 는 0 이다.
- **Redis 를 실제로 내려 봤다**(gate 한 대에 따로 띄운 Redis): 인가 요청은 2.0초 뒤(Redis 명령의 시간 제한) `temporarily_unavailable` 로 RP 에 돌아가고, 왕복 쿠키를 든 인가 요청도 2.0초다(처음 구현은 4.0초였다 — 같은 시간 초과를 두 번 기다리고 hub 에 쓰이지 않을 로그인 요청을 등록했다). 콜백은 503(`Retry-After: 5`), JWKS 는 200 이다. Redis 가 돌아오면 gate 를 다시 띄우지 않아도 로그인이 다시 시작된다(한 번은 1초 뒤, 한 번은 25초쯤 뒤 — Lettuce 의 재연결 간격).
- **기존 흐름**(같은 스택, 발급 엔진을 켠 채): 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다(Keycloak 26.8.2). hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다).
- **검증**: gate 단위 226(203 + 23) · gate 통합 65(49 + 16) — 실패 0. 바뀐 모듈은 gate 하나다. 의존성은 바뀌지 않았다.
- **CI 가 잡은 것**: 첫 push 가 JSON 사용 가드(`JsonUsageGuardTest` — 트리의 값은 `JsonNodes` 를 거쳐 읽는다)에 걸렸다. hub 의 답을 읽는 자리 다섯 곳을 고쳤다. 읽는 값은 같고, 켜진 서비스인지는 참이라고 말한 것만 받는다(글자 `"true"` 는 아니다). 가드는 idem-common 의 테스트인데 push 전 훅은 바뀐 모듈(gate)의 테스트만 돌려 로컬에서 보지 못했다 — **훅이 저장소 전체를 훑는 가드(idem-common 의 `*GuardTest`, idem-hub 의 개명 · 범용화 가드)를 함께 돌리게 했다**(`docs/local-dev-workflow.md` §3). 고친 뒤 gate 단위 · 통합 테스트와 실제 스택 리허설(40/40, 스모크 76 · 단일 로그아웃 13/13 · 중계 로그인 7/7)을 다시 돌렸다.
- **하지 않은 것**: 로그아웃 세 경로 · Back-Channel Logout 발신 · refresh 재사용 처리 · 감사 전달 · gate 의 레이트리밋(2e) · 아이디/비밀번호 인증 수단(2f) · 설치본 전환과 k6(2g). Helm 의 복제로는 돌리지 않았다(샌드박스의 분배기 뒤 두 대다).

### 2.0 · PR-2.0-2d-2 — 표준 OIDC 로그인의 hub 쪽: 로그인 요청과 결과 API · 로그인 프런트의 OIDC 갈래 · 세션에 `sid` (2026-12-05, 플랜 §6 #2)

- **무엇**: 자체 발급 엔진(gate)이 로그인을 맡길 곳이 hub 에 생겼다(`docs/oidc-issuer-design.md` §3 · §4). gate 가 로그인 요청을 등록하면 브라우저는 **Handoff 와 같은 로그인 프런트**를 지나고(인증 · 동의 · 세션이 같은 것이다), 결과는 1회용 코드에 묶여 gate 콜백으로 돌아간다. 한 번 로그인하면 두 방식의 서비스를 다 쓴다.
- **gate 는 아직 부르지 않는다**: gate 쪽 호출부는 2d-3 이다. 발급 엔진은 그대로 꺼져 있다. Handoff 와 Keycloak 길의 동작은 바뀌지 않았다(아래 리허설).
- **내부 API 셋**(전부 내부 서명):
  - `POST /api/internal/v1/oidc/login-requests` — `{tx, clientId, prompt, maxAge, acrValues}` → 브라우저를 보낼 로그인 프런트의 주소. 주소에는 요청의 id 뿐이다.
  - `POST /api/internal/v1/oidc/login-results` — `{tx, code}` → 로그인 사실 또는 오류. **한 번만.** 모르는 코드 · 쓴 코드 · 다른 왕복의 코드는 404 이고, 끼워 넣어 본 코드는 그 자리에서 버려진다.
  - `POST /api/internal/v1/oidc/access` — refresh · userinfo 때의 재판정. 플랫폼 ID 와 `sid` 로 묻는다(1.2 의 `…/oidc-rp/access` 는 Keycloak 의 `sub` 로 묻는다 — Keycloak 길이 쓰므로 그대로 뒀다).
- **gate 콜백의 주소는 hub 의 설정에서 온다**(`idem.hub.oidc.issuer` — `IDEM_PUBLIC_URL_GATE` 에서. 새 입력값 없음). gate 가 요청에 실어 보내지 않는다 — 내부 서명은 본문을 묶지 않으므로(2d-1 에서 적은 것), 로그인 결과가 갈 곳을 요청 본문이 정하게 두지 않았다.
- **세션에 `sid` · 인증 수단 · 인증 시각**: 토큰의 `sid` · `amr` · `auth_time` 이 여기서 온다. `sid` 는 쿠키 값과 다른 난수다(토큰에 실려 나가는 값으로 세션을 쓸 수 없다). 로그인 프런트가 만드는 세션은 Handoff 진입이든 OIDC 진입이든 인증 수단을 남긴다.
  - 세션을 다시 조립하는 곳 넷(Redis 에서 읽기 · 갱신 · 정책 적용 · 플래그)이 필드를 손으로 베끼고 있었다 — 하나라도 빠뜨리면 새 필드가 **조용히** 사라진다. 사본을 만드는 방식으로 바꾸고, 클래스의 필드 전부를 돌며 보는 테스트를 뒀다(필드를 더하면 테스트가 알아챈다).
- **세션으로 답할 수 있는가**(SSO): 조건에 맞는 세션이 있으면 화면 없이 넘어간다. 조건은 셋이다.
  - `prompt=login` · `select_account` → 요청 뒤에 인증한 세션만. `max_age` → 그만큼 안에 인증한 세션만.
  - 인증 수준 — `acr_values` 의 첫 아는 값과 **서비스의 최소 수준** 가운데 높은 쪽. 낮은 수준으로 로그인한 사람이 높은 수준을 요구하는 서비스로 오면 거부 대신 더 강한 인증을 받는다.
  - 인증 수단을 모르는 세션(브로커나 종전 API 로 만든 것)은 쓰지 않는다 — 다시 인증한다. 표준 OIDC 로그인에는 브로커 인증 수단도 내놓지 않는다(설계 문서 §6.7).
- **다시 인증했을 때**: 같은 사람이면 세션을 잇는다(`sid` 그대로, 인증 시각만 새것). 다른 사람이 인증했으면 앞 사람의 세션을 끝내고 새로 만든다.
- **`prompt=none`**: 화면을 보이지 않는다. 화면이 필요하면 그 까닭을 돌려준다 — 세션 없음 `login_required`, 수준 부족 `interaction_required`, 필수 미동의 `consent_required`.
- **거절도 코드로 돌려준다**: 정책 거부 `access_denied`(설명의 첫 낱말이 Idem 오류 코드 — 1.2 와 같은 규칙), 동의 거부 `access_denied`(`E-IDO-125`), 의존 시스템 장애와 요청 한도 `temporarily_unavailable`. 인증 자체의 실패는 종전처럼 hub 의 오류 화면이다.
- **정책**: Handoff 발급과 같은 엔진을 같은 순서로 부른다. `sub` 는 여기서 정한다 — 서비스별 가명이 기본이고, 프로파일이 저장 스킴(이메일 …)을 골랐어도 `sub` 는 가명이다(고른 값은 `idem_subject` 로). 서비스의 요청 한도는 **로그인만** 센다(재판정은 세지 않는다 — 한도는 "로그인 몇 번" 이다).
- **재판정**: 세션이 끝났으면 거부(`E-IDO-107`) — 세션이 끝나면 토큰도 끝난다. 다른 사람의 `sid` 로 물어도 거부. refresh 는 활동이라 세션의 유휴 시간을 미루고, userinfo 는 미루지 않는다. 다시 해 보면 될 수 있는 거부(의존 장애)는 `temporary` 로 표시한다 — gate 가 이것을 "로그인이 끝났다" 로 답하지 않게.
- **동의 화면 뒤는 302 가 아니라 중간 화면이다**: Chromium 은 form 제출 뒤의 리다이렉트 사슬 **전체**에 그 화면의 CSP `form-action` 을 적용한다. 표준 OIDC 에서는 사슬이 hub → gate → 기관 RP(그리고 RP 가 더 보내는 곳)로 이어져 허용할 출처를 다 알 수 없다. form 제출에는 작은 화면(200)으로 답하고 그 화면이 새 탐색으로 넘긴다(스크립트 없이 `meta refresh` + 링크). 동의 화면의 `form-action` 은 `'self'` 뿐이다.
  - 실제 Chromium 153 으로 먼저 봤다: `'self'` + 302 는 막힘, gate 출처를 더한 302 도 **막힘**(gate → RP 에서), 중간 화면은 통과.
  - Handoff 의 동의 뒤 콜백에도 같은 한계가 있다(기관 콜백이 다른 출처로 다시 보내면 막힌다). 이번에는 건드리지 않았다 — 설계 문서 §11 에 적었다.
- **감사**: 로그인 결과마다 `AUTH / OIDC_LOGIN_APPROVED` · `OIDC_LOGIN_DENIED`(거부 코드와 규칙). 동의는 종전의 `CONSENT_AGREED` · `CONSENT_DECLINED`.
- **테스트**: 새 단위 테스트 78건(로그인 서비스 31 · 로그인 프런트의 OIDC 갈래 18 · 정책 평가 11 · 세션의 `sid` 8 · 1회용 코드 저장소 6 · 세션 필드 3 · 로그인 요청의 고정된 JSON 1)과 실제 PostgreSQL · Redis 통합 테스트 13건(`OidcLoginIntegrationTest` — 로그인과 SSO, 재인증(`prompt=login` · `max_age` · `select_account`), 다른 사람의 인증, `prompt=none`, 정책 거부, 동의와 중간 화면 · CSP, 재판정, 유휴 시간, 코드와 왕복의 결합, 서명, 등록 거절, 두 문이 섞이지 않는 것, 한 세션으로 두 방식). 로그인 프런트의 기존 테스트 22건은 그대로 통과한다.
- **테스트가 잡는지 봤다**: 본 코드를 21군데 망가뜨렸다. 스물한 군데 모두 테스트가 실패했다. 단위와 통합이 함께 잡은 것이 14, 단위만 잡은 것이 6, 통합만 잡은 것이 1(내부 서명 — 컨트롤러의 것이라 실제 HTTP 로 본다).

  | 망가뜨린 것 | 실패한 테스트 |
  |---|---|
  | 코드와 왕복(tx)의 대조를 뺀다 | 2 (단위 1 · 통합 1) |
  | 코드를 꺼내고도 지우지 않는다 | 4 (단위 2 · 통합 2) |
  | 오래된 세션으로 답한다(prompt=login · max_age 무시) | 3 (단위 1 · 통합 2) |
  | 인증 수준을 보지 않는다 | 2 (단위 1 · 통합 1) |
  | 인증 수단을 모르는 세션을 쓴다 | 1 (단위 1 · 통합 0) |
  | 정책의 거부를 무시한다 | 2 (단위 1 · 통합 1) |
  | 재판정에서 사람을 대조하지 않는다 | 2 (단위 1 · 통합 1) |
  | sid 인덱스만 믿는다 | 1 (단위 1 · 통합 0) |
  | 저장 스킴의 값을 sub 로 쓴다 | 2 (단위 2 · 통합 0) |
  | 내부 서명 검사를 뺀다 | 1 (단위 0 · 통합 1) |
  | 동의 제출에 302 로 답한다 | 2 (단위 1 · 통합 1) |
  | Handoff 요청으로 OIDC 문을 연다 | 2 (단위 1 · 통합 1) |
  | OIDC 요청에 브로커를 허용한다 | 1 (단위 1 · 통합 0) |
  | 다른 사람이 인증해도 세션을 잇는다 | 2 (단위 1 · 통합 1) |
  | 세션을 읽을 때 sid 를 빠뜨린다 | 13 (단위 5 · 통합 8) |
  | 재판정도 요청 한도에 넣는다 | 1 (단위 1 · 통합 0) |
  | 일시 장애를 access_denied 로 답한다 | 1 (단위 1 · 통합 0) |
  | userinfo 도 세션을 미룬다 | 2 (단위 1 · 통합 1) |
  | 동의 화면의 form-action 을 넓힌다 | 2 (단위 1 · 통합 1) |
  | prompt=none 에 동의 화면을 보인다 | 2 (단위 1 · 통합 1) |
  | 콜백 주소를 설정이 아닌 곳에서 가져온다 | 11 (단위 1 · 통합 10) |

- **실제 스택 + 실제 Chromium**(샌드박스, 새 설치, Keycloak 26.8.2, prod 프로파일. gate 와 기관 RP 는 스크립트가 흉내 냈다 — 서로 다른 출처 넷): 확인 14개가 모두 통과했다 — 동의 제출 → 중간 화면(200) → gate → RP → 앱까지 CSP 위반 없이 넘어가고, 코드는 한 번만 쓰이고, 두 번째 요청은 화면 없이 같은 `sid` · 같은 인증 시각으로 답하고, `prompt=login` 은 `sid` 를 그대로 두고 인증 시각만 새로 하고, 재판정은 세션이 살아 있으면 허용 · 끝나면 거부, `prompt=none` 은 세션이 없으면 `login_required`. 동의를 거부하는 길의 확인 4개도 통과했다(`access_denied` + `E-IDO-125`, `prompt=none` 은 `consent_required`).
- **기존 흐름**(같은 스택): 설치본 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다. hub 로그의 ERROR 는 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다).
- **검증**: hub 단위 792(714 + 78) · hub 통합 93(80 + 13) · KR hub 단위 35 · 통합 7 — 실패 0. 바뀐 모듈은 hub 하나이고, hub 를 의존하는 KR 에디션을 함께 돌렸다. 의존성은 바뀌지 않았다.
- **알게 된 것**: hub 의 로그인 프런트에 걸린 IP 당 한도(초당 20 · 분당 100 · 하루 1,000 — 1.1 부터)가 표준 OIDC 의 진입에도 걸린다. 통합 테스트가 빠르게 돌 때 이 한도에 닿아(429) 테스트에서는 한도를 올려 뒀다. 한 주소 뒤에 이용자가 많은 기관에서 이 기본값이 맞는지는 2e 에서 정한다(설계 문서 §11).
- **하지 않은 것**: gate 의 호출부 · Redis 왕복 저장소 · gate 와 붙인 끝-끝(2d-3) · 로그인 요청 등록의 빈도 제한(gate 의 레이트리밋과 함께 2e) · 세션 종료를 gate 에 알리는 것(2e) · 설치본.

### 2.0 · PR-2.0-2d-1 — 표준 OIDC client 의 hub 쪽: gate 가 묻는 client API · secret 은 해시로 (2026-12-05, 플랜 §6 #2)

- **무엇**: 자체 발급 엔진(gate)이 client 를 물을 곳이 hub 에 생겼다 — `GET /api/internal/v1/oidc/clients/{clientId}`(내부 서명). **client 는 서비스 프로파일 그 자체다**(`docs/oidc-issuer-design.md` §6.5): `client_id` 는 서비스 코드이고, 등록 주소 · 인증 방식 · 세션 정책은 프로파일의 값이 그대로 나간다. 따로 프로비저닝하는 것이 없어 프로파일과 어긋날 수 없다. 표준 OIDC 유형(`OIDC_RP`)이 아닌 서비스는 client 가 아니다(404) — Handoff 로 붙는 서비스가 표준 OIDC 로도 열리는 일은 없다.
- **gate 는 아직 부르지 않는다**: gate 쪽 호출부는 2d-3 이다. 지금 이 API 를 부르는 것은 테스트뿐이고, 발급 엔진은 그대로 꺼져 있다. 기존 동작은 바뀌지 않았다.
- **secret 은 해시만 둔다**: Flyway V33 `idem_hub.oidc_client_secret`. SHA-256(hex) — 무작위 고엔트로피 값이라 느린 해시가 필요 없다. gate 는 해시만 받아 상수 시간으로 대조한다(2c-4 의 `ClientSecretHashes`). 원문은 회전 응답에서 한 번 보이고 어디에도 남지 않는다.
- **회전과 겹침**: 회전할 때 바로 앞의 secret 을 정한 시간만큼 함께 받을 수 있다(`POST …/oidc-client/secret?overlapHours=0~168`). 겹치는 옛 secret 은 **하나뿐**이다 — 한 client 가 받는 secret 은 많아야 둘이고, 그보다 오래된 것은 회전하는 순간 끝난다. 0 이면 옛 것이 전부 그 자리에서 끝난다. 같은 서비스의 회전은 서비스 행을 잠가 한 줄로 세운다(동시에 둘이 회전해도 "지금의 secret 은 하나" 가 깨지지 않는다).
- **전환기의 연결**: secret 은 아직 Keycloak 이 만든다. 회전할 때 그 secret 의 해시를 hub 에도 둔다 — secret 하나가 두 길(Keycloak · 자체 발급 엔진)에서 통한다. Keycloak 을 부르는 방식은 그대로다 — 새 호출도 설정도 없다(1.2.0 뒤로 Keycloak 에 새 투자를 하지 않는다). Keycloak 을 걷어내면(2h) secret 을 만드는 일이 hub 로 온다.
- **설계와 달라진 것 — 겹침의 기본값은 0 이다**(설계 문서는 24시간). Keycloak 에는 겹침이 없어 옛 secret 이 그 자리에서 끝난다. 전환기에 두 길의 기본 동작을 같게 뒀다 — 콘솔의 안내("기존 secret 은 즉시 무효")도 그대로 참이다. 24시간으로 올리는 것과 콘솔의 선택지는 전환(2g) 때 한다.
- 표준 OIDC 를 그만 쓰는 서비스의 secret 은 지운다 — 유형을 되돌렸을 때 옛 secret 이 되살아나지 않는다. 서비스를 지우면 FK 가 함께 지운다.
- **내부 API 의 답**: 404 는 "없는 client" 뿐이다(없는 서비스 · 표준 OIDC 가 아닌 서비스 · 서비스 코드 꼴이 아닌 값). 꺼진 서비스는 `active=false` 로 답한다. 서명이 없거나 틀리면 client 가 있는지도 알려 주지 않는다(다른 내부 API 와 같은 422). gate 는 404 만 "없는 client" 로 읽고 그 밖의 실패는 "hub 에 닿지 않음" 으로 읽는다(닫힌 쪽).
- **알게 된 것**:
  - hub 는 규격 밖의 `X-Correlation-Id`(36자 초과 등)를 새 값으로 바꾼다(1.1.2). 내부 서명은 그 값 위에 계산하므로 규격 밖의 값을 보내면 서명이 맞지 않는다 — gate 의 호출부(2d-3)는 UUID 를 쓴다.
  - 내부 서명은 `HMAC(상관관계 ID:시각)` 이다 — 경로도 본문도 묶지 않는다. 종전 방식 그대로 썼고 이 PR 에서 바꾸지 않았다. 설계 문서 §11 에 적었다(4차 점검에서 다룬다).
  - hub 통합 테스트는 메서드마다 관리자로 다시 로그인한다. TOTP 는 한 구간(30초)에 한 번만 통하므로 한 클래스의 네 번째 로그인부터 다음 구간을 기다린다 — 새 테스트 클래스가 처음에 4분 38초 걸렸다. 클래스에 한 번만 로그인하게 해서 31초가 됐다(이 클래스만. 다른 클래스는 건드리지 않았다).
- **테스트**: 단위 20건(client 목록 16 · 해시와 겹침 범위 3 · 프로파일 저장 1, 그리고 회전 테스트 보강) · 통합 13건(실제 PostgreSQL · Keycloak 은 WireMock) — 저장소(겹침이 끝나는 순간 · 하나만 겹침 · 겹침 0 · 없는 서비스 · **동시 회전 8개 × 5회** · FK), 내부 API(서명 4가지 × client 2 · 404 5가지 · 응답의 모양 · 꺼진 서비스), 관리 API 로 회전 → 해시(DB 에 원문 없음), 범위 밖 `overlapHours` 는 400 이고 Keycloak 의 secret 도 그대로, 유형을 바꾸면 secret 삭제.
- **테스트가 잡는지 봤다**: 본 코드를 한 군데씩 망가뜨렸다. 일곱 가지 모두 잡는다.

  | 망가뜨린 것 | 실패한 테스트 |
  |---|---|
  | 서비스 행 잠금을 뺀다 | 1건(동시 회전에서 유일 인덱스 위반) |
  | 해시 대신 원문을 둔다 | 4건 |
  | 내부 서명 검사를 뺀다 | 1건 |
  | 유형을 보지 않는다(아무 서비스나 client) | 3건 |
  | 유형을 바꿔도 secret 을 남긴다 | 2건 |
  | 오래된 secret 을 계속 겹친다 | 2건 |
  | 만료를 보지 않는다 | 1건 |

- **실제 기동**(샌드박스 새 설치 리허설 — 빈 DB · Keycloak 26.8.2 새 import · prod 프로파일): hub 가 V33 까지 마이그레이션 33개를 적용했다. 스모크 76 ✅ · 단일 로그아웃 13/13 · 중계 로그인 7/7 — 종전과 같다. 스모크와 프로브가 회전한 secret 셋의 해시가 hub 에 남았다(서비스마다 지금의 것 하나, 64자). 서명한 호출로 client 를 물었다: 해시가 회전 응답으로 받은 secret 의 SHA-256 과 같고, 응답 본문에 secret 은 없다. 서명 없는 호출과 다른 키의 서명은 422, 모르는 client 와 Handoff 서비스는 404. hub 로그의 ERROR 7줄은 전부 OTLP 수집기가 없어 나는 것이다(종전과 같다).
- **검증**: hub 단위 714(694 + 20) · hub 통합 80(67 + 13) · KR hub 단위 35 · 통합 7 — 실패 0. 바뀐 모듈은 hub 하나이고, hub 를 의존하는 KR 에디션을 함께 돌렸다. 의존성은 바뀌지 않았다.
- **하지 않은 것**: gate 의 호출부와 client 캐시(2d-3) · 로그인 요청과 결과 API(2d-2) · 콘솔(겹침 선택지 — 2g) · 설치본.

### 2.0 · PR-2.0-2c-4 — 발급 체인: 인가 · 토큰 · JWKS · Discovery · userinfo · introspect · revoke (기본은 끔) (2026-12-05, 플랜 §6 #2)

- **무엇**: gate 에 발급 엔드포인트가 생겼다(`docs/oidc-issuer-design.md` §5 · §7). 프로토콜 처리는 Spring Security 의 authorization server 가 하고, 이 PR 은 그것을 우리 것에 잇는다 — client 는 서비스 프로파일, 인가 상태는 2c-3 의 저장소, 서명과 검증은 2c-2 의 키, 로그인은 hub. 전부 `idem.gate.issuer.enabled`(기본 false) 뒤에 있고, 켜지 않은 gate 에는 새 경로가 없다(404).
- **hub 연결은 아직 없다**: gate 가 hub 에 묻는 것 넷(client 조회 · 로그인 시작 · 로그인 결과 수령 · 재판정)을 `HubGateway` 로 정했고, 실제 구현(내부 API 호출)은 2d 다. 지금의 기본 구현은 닫힌 쪽이다 — client 가 하나도 없어, 발급 엔진을 켜도 Discovery 와 JWKS 만 답하고 인가 요청은 전부 400 이다. 흐름 테스트는 hub 대역으로 돈다.
- **로그인 위임**: gate 는 브라우저 세션을 갖지 않는다. 로그인하지 않은 인가 요청을 hub 로그인 프런트로 보내고, 돌아온 **그 한 번**에만 주체를 붙인다. 로그인 결과는 그 브라우저의(쿠키) · 떠날 때의 그 요청에 · 그 서비스에만 · 한 번만 쓰인다.
  - 왕복마다 쿠키가 따로다(이름에 왕복의 id, 값은 그 브라우저만 아는 무작위 값. https 면 `__Host-`). 쿠키 하나를 돌려 쓰면 한 브라우저의 로그인 둘(탭 둘 · 창 복원)이 서로를 덮어쓴다. 한 브라우저에 다섯까지이고 넘으면 오래된 것부터 버린다.
  - 콜백의 주소로는 왕복의 id 와 1회용 코드만 받는다. **결과도 오류도 주소로 받지 않는다** — 코드를 hub 에 내고 받은 것만 믿는다(주소는 브라우저를 쥔 사람이 고칠 수 있다). 설계 문서의 "또는 `&error`" 를 좁혔다.
  - 로그인 왕복의 저장소는 지금 메모리다 — **인스턴스가 하나일 때만 맞다.** Redis 구현은 2d 다.
- **프레임워크의 기본값에서 뺀 것**:
  - **HTTP 세션**: OIDC 를 켜면 프레임워크는 인가 요청마다 HTTP 세션을 만들어(`JSESSIONID`) 메모리 세션 목록에 올리고, 토큰의 `sid` · `auth_time` 을 거기서 얻는다(세션 정책이 STATELESS 여도). 시제품은 이것을 보지 못했다. 뗐다 — gate 는 세션을 만들지 않고, 그 값은 hub 의 로그인 사실에서 온다.
  - **사람 없이 토큰이 나가는 길**: `client_credentials` · 기기 흐름 · token exchange 의 처리기를 뺐다. client 인증은 secret 뿐이다(`private_key_jwt` · mTLS · 공개 client 없음).
  - **로그아웃과 RFC 8414 메타데이터**: 이 체인에 넣지 않았다(404). 프레임워크의 기본 로그아웃은 아무것도 끝내지 않고 "로그아웃됐다" 고 돌려보낸다 — 세션 종료와 함께 2e 에서 연다.
- **인가 요청의 규칙**(프레임워크의 기본 검증 **뒤에** 붙인다 — 이것만 넣으면 등록되지 않은 `redirect_uri` 가 통과한다): `openid` 없는 요청 · `request` 객체 · `query` 가 아닌 `response_mode` 는 받지 않는다. `nonce`(하나 · 제어 글자 없음 · 512자 이하) · `max_age`(숫자) · `prompt`(표준 값). hub 가 거절하면 그 오류를 RP 에 그대로 돌려보낸다(코드는 나가지 않는다). 로그인 결과가 다른 서비스의 것이면 거절한다.
- **토큰**: `sid` · `idem_service`(액세스 토큰 · ID 토큰), `acr` · `amr` · `auth_time`(ID 토큰). 플랫폼 ID 는 싣지 않는다. **refresh 와 userinfo 는 hub 에 다시 묻는다** — 그사이 막힌 사용자는 `invalid_grant` · 401 이다.
- **hub 에 닿지 않으면 닫힌 쪽으로**: 로그인 시작 · 결과 수령은 RP 에 `temporarily_unavailable`, refresh · userinfo · client 조회는 **503**(`Retry-After`). 400 이나 401 로 답하지 않는다 — hub 가 잠깐 끊긴 사이의 refresh 를 `invalid_grant` 로 답하면 RP 들이 세션을 버린다. 503 을 받은 refresh 토큰은 그대로 살아 있다.
- **introspect 는 호출한 client 의 토큰에만 답한다**(프레임워크는 가리지 않는다 — 2c-3 에서 적어 둔 것).
- **검증도 `CryptoProvider` 로**: userinfo 가 받는 액세스 토큰의 서명 검증을 프레임워크의 기본 디코더(Nimbus) 대신 `IdemJwtDecoder` 가 한다. 머리의 `alg` 가 그 키의 알고리즘이 아니면 거절한다(`none` · 대칭 알고리즘 바꿔치기).
- **Discovery**: 남길 것만 남긴다(지우는 목록을 두지 않는다 — 프레임워크가 판을 올리며 무엇을 더 광고해도 들어오지 않는다). 문서 전체를 테스트가 고정하고, 문서에 없는 것이 실제로도 안 되는지 본다. `end_session_endpoint` 와 Back-Channel 항목은 2e 에서 더한다.
- **테스트는 실제 HTTP 로 한 걸음씩 간다**(리다이렉트를 따라가지 않는다). 같은 15건을 DB 없는 작은 구성(PR 게이트)과 **gate 전체 + 실제 PostgreSQL**(통합 테스트)에 돌린다 — Discovery · 문서에 없는 것의 거절 · 잘못된 요청 12가지 · 모르는 client 와 `redirect_uri` · 코드 + PKCE 끝-끝(JWKS 로 서명 검증 · userinfo · refresh 회전 · introspect · revoke · **저장된 것에 토큰 글자 없음 · HTTP 세션 0개**) · POST 인가 요청 · 코드의 1회용 · hub 의 거절 · `prompt=none` · 로그인 결과의 결합 · 한 브라우저의 로그인 둘 · 재판정 · hub 장애 · introspect 범위 · client 인증과 secret 회전.
- **테스트가 잡는지 봤다**: 체인의 장치를 하나씩 뺐다.

  | 뺀 것 | 실패한 테스트 |
  |---|---|
  | HTTP 세션 추적 떼기 | 2건(세션이 실제로 생긴다) |
  | 우리 규칙 | 4건 |
  | 프레임워크의 기본 검증(우리 규칙만 둠) | 2건(등록되지 않은 `redirect_uri` 가 통과) |
  | introspect 범위 | 1건 |
  | 다른 흐름의 처리기 빼기 | 1건 |
  | client 인증 수단 줄이기 | 1건 |
  | Discovery 줄이기 | 1건 |
  | 로그아웃 · 메타데이터 주소 빼기 | 1건 |

- **실제 기동**(샌드박스, prod 프로파일, PostgreSQL 16): 끈 gate 는 새 경로가 전부 404 이고 루트의 Discovery 는 종전대로 Keycloak 프런트의 것이다. 켠 gate 는 Discovery(21개 항목 · issuer 는 gate 의 공개 주소) · JWKS(공개키만)가 답하고, 모르는 client 의 인가 요청은 400, 인증 없는 토큰 요청은 401, 로그아웃은 404 다. 기존 경로(`/realms/…` · 내부 API)는 그대로다.
- **검증**: gate 단위 203(175 + 흐름 15 + 부품 12 + 가드 1) · gate 통합 49(32 + gate 전체 흐름 17 — 같은 15건에 기존 경로와 보안 헤더 2건). 바뀐 모듈은 gate 하나다 — 다른 모듈은 다시 돌리지 않았다. 의존성은 바뀌지 않았다.
- **하지 않은 것**: hub 쪽 전부와 실제 `HubGateway` · Redis 왕복 저장소 · client 조회의 캐시(2d) · 로그아웃 · Back-Channel Logout · refresh 재사용 처리 · 감사 · 레이트리밋(2e) · 설치본(2g) · 성능.

### 2.0 · PR-2.0-2c-3 — 발급 엔진의 인가 상태 저장소: PostgreSQL, 토큰은 해시만 · 행 버전으로 동시 사용을 막는다 (2026-12-05, 플랜 §6 #2)

- **무엇**: gate 가 인가 코드와 토큰의 상태를 두는 곳(`docs/oidc-issuer-design.md` §6.1). **발급 엔드포인트는 아직 없다** — 2c-4 의 발급 체인이 이것을 `OAuth2AuthorizationService` 로 받아 쓴다. 전부 `idem.gate.issuer.enabled`(기본 false) 뒤에 있다.
- **표**(`idem_gate.oidc_authorization`, Flyway V8): **토큰 값이 없다.** 코드 · 액세스 토큰 · refresh 토큰 · ID 토큰 모두 SHA-256 해시(43자)로만 찾는다 — DB 나 백업이 새도 쓸 수 있는 토큰이 나오지 않는다. 주체는 직렬화한 객체가 아니라 열이다(로그인 사실 `UserLogin`: 플랫폼 ID · `sub` · 서비스 · 인증 수준 · 인증 수단 · 인증 시각 · `sid`). 인가 요청에서는 뒤에 쓰는 것만 남긴다(`redirect_uri` · scope · `nonce` · PKCE) — `state` 와 그 밖의 매개변수는 저장하지 않는다.
- **값을 모르는 토큰**: 줄에서 되살린 인가 상태의 토큰에는 값 대신 자리표시를 넣고, 찾을 때 낸 그 토큰만 진짜 값을 갖는다. 프레임워크는 그것 말고는 값을 요구하지 않는다. claim 은 JSON 으로 두되 프레임워크가 타입으로 꺼내는 것은 되돌린다(`iat` · `exp` · `nbf` 는 `Instant`, `auth_time` 은 `Date` — 되돌리지 않으면 refresh 와 introspect 가 깨진다).
- **행 버전(낙관적 잠금)**: 프레임워크는 읽고 → 고치고 → 저장하며 잠그지 않는다. 그래서 같은 코드가 동시에 두 번 오면 둘 다 "아직 안 쓴 코드" 를 보고 둘 다 토큰을 만들어 저장한다(프레임워크의 JDBC 구현이 그렇다). 여기서는 읽을 때의 버전을 저장할 때 대조한다 — **코드 하나에서 토큰 묶음은 하나, refresh 토큰 하나에서 다음 토큰은 하나, 폐기는 그 전에 읽어 간 요청이 덮어쓰지 못한다.** 진 쪽이 받는 것은 `invalid_grant` 다. 설계 초안에는 없던 것이다.
- **물러난 refresh 토큰**(`oidc_refresh_consumed`): 회전할 때마다 물러난 토큰의 해시를 같은 트랜잭션에서 적는다. 물러난 토큰이 다시 오면 탈취 신호다. 설계 초안은 "직전 것 하나" 였는데 **전부 두는 것으로 바꿨다** — 직전 것만 두면 한쪽(공격자든 정당한 client 든)이 두 번 앞서간 뒤에는 알아채지 못한다. 알아챈 뒤의 처리(전체 폐기 · 감사)는 2e 다.
- **폐기**: 세션(`sid`)의 인가 상태를 한 번에 폐기하는 길과 하나를 폐기하는 길을 두었다(코드 · 액세스 토큰 · refresh 토큰. ID 토큰은 자격이 아니라 그대로 둔다 — 끝난 세션의 RP 가 `id_token_hint` 로 로그아웃을 불러도 받는다). 로그아웃 경로에 잇는 것은 2e 다.
- **정리**: 가장 늦게 끝나는 토큰까지 만료된 줄을 지운다(5분마다 · 1,000줄씩 · `SKIP LOCKED`, `IDEM_GATE_ISSUER_AUTHORIZATION_CLEANUP`). 설계 문서는 ShedLock 을 쓴다고 했는데 쓰지 않았다 — 삭제는 몇 번을 해도 같고, 여러 인스턴스가 서로의 줄을 건너뛰면 충분하다.
- **테스트는 실제 프레임워크 코드로 돈다**: Spring Security 의 처리기(인가 · client 인증과 PKCE · 코드 교환 · refresh · revoke · introspect · userinfo · logout)를 저장소 위에서 그대로 돌린다 — HTTP 와 필터만 없다. 같은 14건을 메모리 대역(PR 게이트)과 실제 PostgreSQL(통합 테스트)에 돌린다.
- **경합**(실제 PostgreSQL, 스레드 — 메모리로는 볼 수 없는 것):

  | 경우 | 결과 |
  |---|---|
  | 같은 코드를 6곳에서 동시에 교환, 15회 | 매번 토큰 묶음은 하나 |
  | 같은 refresh 토큰을 6곳에서 동시에, 15회 | 매번 다음 토큰은 하나, 물러난 해시는 한 번 기록 |
  | 세션 종료와 refresh 가 겹침, 25회 | 어느 쪽이 먼저든 줄은 폐기된 채로 남는다 |
  | 정리 4곳 동시, 만료 120줄 | 정확히 한 번씩 지운다 |

- **테스트가 잡는지 봤다**: 제품 코드를 일부러 망가뜨렸다 — claim 의 타입을 되돌리지 않으면 9건, 토큰을 해시하지 않으면 5건, 버전 대조를 빼면 5건이 실패한다.
- **실제 기동**(샌드박스, prod 프로파일, PostgreSQL 16): 끈 gate 는 V8 을 적용하고 뜬다(줄 0). 켠 gate 는 정리 작업이 만료된 줄과 그 줄의 물러난 해시를 지운다(주기를 5초로 줄여 확인).
- **읽으면서 알게 된 프레임워크의 성질**(설계 문서 §11 에 적었다 — 뒤의 PR 에서 다룬다): introspect 는 호출한 client 의 토큰인지 보지 않는다 · 인가 요청에 `nonce` 가 두 번 오면 토큰을 만들 때 500 이 난다(저장소는 그런 값을 버린다) · 로그아웃의 `id_token_hint` 는 저장된 마지막 ID 토큰과 글자가 같아야 받는다.
- **검증**: gate 단위 175(152 + 흐름 14 + 매핑 9) · gate 통합 32(11 + PostgreSQL 20 + 스프링 연결 1). 바뀐 모듈은 gate 하나다 — 다른 모듈은 다시 돌리지 않았다.
- **하지 않은 것**: 발급 체인에 잇기(2c-4) · 물러난 refresh 토큰이 다시 왔을 때의 처리와 감사(2e) · 로그아웃 경로에 잇기(2e) · 성능 — 토큰 엔드포인트가 요청마다 한 줄을 쓴다(k6 는 2g 에서 다시 잰다).

### 2.0 · PR-2.0-2c-2 — 발급 엔진의 서명 키: KMS 로 봉인한 키 레지스트리 · 회전 · JWT 인코더 (2026-12-05, 플랜 §6 #2)

- **무엇**: gate 가 토큰을 서명할 키를 갖는다. **발급 엔드포인트는 아직 없다** — 이 PR 은 키와 서명기까지다. 전부 `idem.gate.issuer.enabled`(기본 false) 뒤에 있어, 켜지 않은 gate 는 종전과 같다(표 하나가 생길 뿐이다).
- **키 레지스트리**(`idem_gate.signing_key`, Flyway V7): 개인키는 KMS 로 봉인한 값만 둔다(2c-1 의 `KmsClient`). 공개키는 X.509 DER. kid 는 공개키의 JWK thumbprint(RFC 7638)라 인스턴스마다 같다. 상태는 셋 — `PENDING`(예고: JWKS 에만) · `ACTIVE`(서명) · `RETIRED`(검증용으로 JWKS 에 남음).
- **회전**: 서명 키를 90일 쓴 뒤 다음 키를 예고(24시간) → 전환 → 물린 키는 24시간 더 JWKS 에 → 삭제. 값은 `idem.gate.issuer.keys.{rotation,announce,retire,refresh}`. 첫 기동에서는 키가 없으므로 하나를 만든다.
- **여러 인스턴스**: "ACTIVE 하나 · PENDING 하나" 는 부분 유일 인덱스가, 전환은 예고 키의 행 잠금이 지킨다. 동시에 뜬 인스턴스가 저마다 키를 만들어 넣지 못하고, 늦게 온 쪽이 방금 올라간 키를 물리지 못한다. **실제 PostgreSQL 에서 스레드 둘로 확인했다**(동시 전환 20회 · 동시 첫 기동 5회 — 메모리 대역으로는 볼 수 없는 것). 다른 인스턴스의 전환은 다음 주기(60초)에 보이고, 그 사이 종전 키로 한 서명도 JWKS 로 검증된다.
- **JWT 인코더**(`IdemJwtEncoder`): JWT 를 직접 조립하고 서명만 `CryptoProvider` 에 맡긴다. 프레임워크의 기본 인코더(Nimbus)는 개인키를 JWK 로 받아 제 손으로 서명한다 — 여기서는 암호 연산이 지나는 곳이 `CryptoProvider` 하나다. 머리의 `alg` · `kid` 는 호출자가 바꿀 수 없다. 시각은 초 단위 숫자로 쓴다(프레임워크가 `auth_time` 을 `Date` 로 넣는 것 포함).
- **JWKS**: 표에 있는 키의 공개키만 낸다. 요청마다 지금 목록에서 고르므로 회전이 재기동 없이 보인다.
- **기동에서 실패한다**: 발급 엔진을 켰는데 KMS 가 없으면 무엇을 넣어야 하는지 말하고 뜨지 않는다. 서명 키는 기동할 때 풀어 본다 — 마스터 키가 틀리면 첫 토큰이 아니라 기동에서 드러난다.
- **의존성**: `spring-boot-starter-security-oauth2-authorization-server`. 지금 쓰는 것은 `JwtEncoder` 계약과 Nimbus JOSE 의 JWK 뿐이고 엔드포인트는 켜지 않는다. **Spring Boot 의 자동 구성 둘은 뺐다**(`QSignApplication` 의 `exclude`). 두면 **발급 엔진을 끈 gate 에도** 기동할 때마다 임의 RSA 키의 `JWKSource` 와 `JwtDecoder`, issuer 가 빈 `AuthorizationServerSettings`(issuer 를 요청의 `Host` 머리에서 짐작한다)가 생긴다 — 엔드포인트는 열리지 않지만 "켜지 않은 gate 는 종전과 같다" 가 아니었다. 머지 전에 찾아 고쳤다. 발급 엔진의 구성은 전부 `gate.issuer` 의 구성 클래스에 두고, 가드 테스트가 그 빈들과 자동 구성 패키지의 빈 정의가 없음을 지킨다(제외를 빼면 실패하는 것을 확인했다).
- **쓰지 않은 길**: starter 대신 라이브러리(`spring-security-oauth2-authorization-server`)만 넣는 것. 그 POM 이 `spring-core` 의 `commons-logging` 을 제외하고, 첫 단계 의존성이 되면 dependency-management 플러그인이 그 제외를 gate 전체에 적용한다. **테스트 163건은 전부 통과하고 bootJar 만 뜨지 않았다**(`NoClassDefFoundError: org/apache/commons/logging/LogFactory` — 테스트 클래스패스에는 다른 길로 들어온다). 실제 jar 를 띄워 보고 알았다. `build.gradle.kts` 에 적어 두었다.
- **설정**: `IDEM_GATE_ISSUER_ENABLED` · `IDEM_GATE_KMS_ENABLED` · `IDEM_GATE_KMS_PROVIDER` · `IDEM_GATE_KMS_MASTER_KEY` · `IDEM_GATE_ISSUER_KEY_*`. **설치본(compose · Helm)에는 넣지 않았다** — 발급 엔진을 켜는 PR(2g)에서 넣는다.
- **실제 기동**(샌드박스, prod 프로파일, PostgreSQL 16):

  | 경우 | 결과 |
  |---|---|
  | 기본(끔) | V7 적용, 키 0줄, KMS 설정 없이 뜬다 |
  | 켬 + KMS 없음 | 기동 거부 — 넣어야 할 환경변수를 말한다 |
  | 켬 + 로컬 마스터 키 | 키 생성, 봉인값은 `local:v1:…` |
  | 다시 기동 | 같은 kid, 새로 만들지 않는다 |
  | 틀린 마스터 키 | 기동 실패(AES-GCM 태그 불일치) |

- **검증**: gate 단위 152(138 + 인코더 4 + 레지스트리 8 + 가드 2) · gate 통합 11(3 + 표 6 + 스프링 연결 2). 로컬 전체 **2,016건 실패 0** — 단위 1,931 + 통합 85, 건너뜀 10(전체 실행 2,015건 뒤에 가드 1건을 더했고, 그 뒤로는 gate 만 다시 돌렸다). 자동 구성을 뺀 jar 로 실제 기동을 다시 봤다 — 끔(기동, 새 엔드포인트 없음) · 켬(같은 kid 로 기동).
- **하지 않은 것**: PS256 · ES256(키마다 알고리즘 열은 두었다) · 수동 회전과 폐기(콘솔에서 — 뒤의 PR) · Vault · NHN 으로의 봉인은 실제 서버에 붙여 보지 않았다.

### 2.0 · PR-2.0-2c-1 — KMS 클라이언트를 idem-common 으로: gate 도 쓸 수 있게 (2026-12-05, 플랜 §6 #2)

- **무엇**: hub 의 `hub.crypto.kms` — `KmsClient` 와 구현 다섯(로컬 마스터 키 · Vault · NHN · NoOp · 개발용 Local, 1,464줄) — 를 idem-common 의 `common.crypto.kms` 로 옮겼다. **동작은 그대로다.** gate 가 서명 키를 봉인할 때 같은 것을 쓴다(`docs/oidc-issuer-design.md` §6.4). gate 쪽 연결은 2c-2 다.
- **설정 키**: `idem.hub.kms.*` → `idem.kms.*`. **환경변수는 그대로다**(`IDEM_HUB_KMS_*` · `VAULT_*`) — 설치본(compose · Helm) · `install.env` · 스크립트는 바뀌지 않는다. 키 이름은 앱과 무관하게 두고, 어느 환경변수에서 값을 받을지는 앱의 `application.yml` 이 정한다.
- **등록 방식**: hub 의 컴포넌트 스캔 대신 `@Import(KmsClientConfiguration.class)`(`HubKmsConfig`). 자동 구성으로 만들지 않았다 — idem-common 을 쓰는 다른 앱(registry · authz · relay · tenant-sample)에는 KMS 빈이 생기지 않는다.
- **함께 옮긴 것**: 테스트 3종 41건(hub → idem-common), 운영 가드가 보는 우회 스위치의 키 이름(`FailSecureBootGuard`), hub 테스트 설정 두 벌, 운영 매뉴얼과 Helm 주석의 키 이름.
- **건드리지 않은 것**: Flyway V31 의 주석(적용된 마이그레이션은 체크섬 때문에 손대지 않는다), 과거 분석 문서의 인용.
- **구 이름**: 1.0 이전 접두로 쓴 KMS 키는 호환 계층(`LegacyNames`)이 `idem.kms.*` 로 옮긴다(별칭 한 줄, 테스트로 고정). 1.x 의 `idem.hub.kms.*` 를 **속성으로 직접** 준 설정(`-D` · 외부 yml)은 더는 읽지 않는다 — 환경변수로 받는 설치본은 영향이 없고, 2.0 은 새 설치만 지원한다(D14).
- **실스택 리허설**(샌드박스, 새 설치 — 설치본 기본값인 `IDEM_HUB_KMS_PROVIDER=local`): hub 로그에 `common.crypto.kms.LocalMasterKeyKmsClient` 활성. 스모크 **76 ✅**(웹훅 서명 비밀 회전 — KMS 봉인 저장 · 지문 일치 포함), 단일 로그아웃 13/13, 중계 로그인 7/7.
- **검증**: idem-common 517(476 + 41) · hub 단위 694(735 − 41) · hub 통합 67 · KR hub 35 + 7 — 실패 0. 전체 건수는 2b 와 같은 1,994 다(옮기기만 했다).
- **확인하지 못한 것**: Vault · NHN 구현은 실제 서버에 붙여 보지 않았다(전에도 단위 테스트뿐이다 — `VaultKmsClientTest` 는 그대로 통과).

### 2.0 · PR-2.0-2b — 발급 엔진의 기반: gate 의 무인증 경로 제거 · Spring Security 와 "나머지는 통과" 체인 (2026-12-05, 플랜 §6 #2)

- **보안 — gate `POST /api/v1/auth/oidc` 제거**: 내부 서명(`X-Internal-Sig`)도 ID 토큰 서명 검증도 없이, 요청 본문의 `sub` 만 읽어 "인증 성공" 기록(`auth_result`)과 인증 완료 이벤트를 만들던 경로다. 부르는 곳이 없었다(제품·스크립트·k6 모두). 2026-05 의 준비 분석(`docs/analysis/sso-im-readiness/02_authentication_flow.md` F2.3)이 지적한 뒤 남아 있던 것이다. 컨트롤러 메서드·요청 DTO·서비스 메서드와 그 테스트 11건을 지웠다. 같은 자리의 `broker-input`(내부 서명 필수)과 조회는 그대로다.
- **Spring Security 를 gate 에 올린다**(`spring-boot-starter-security`) — 자체 발급 엔진(ADR-016)의 토대다. 이 PR 에서 새로 지키는 것은 **없다**: 보안 체인은 "전부 통과" 하나(`GateSecurityConfig`)뿐이고, 발급 엔드포인트만 잡는 체인은 2c 에서 올린다.
- **왜 체인부터인가**: Spring Security 는 의존성만 넣어도 gate 의 모든 경로를 401 로 만든다(설계 시제품에서 확인). gate 의 기존 경로는 제 필터와 내부 서명 검증이 지킨다 — 그 경로는 Spring Security 를 넣기 전과 같아야 한다.
- **가드 — `GateExistingPathsGuardTest`**: gate 를 통째로 띄운다(H2 빈 스키마 · Kafka 끔 · Redis 닫힌 포트 · 관리 포트는 Helm 처럼 따로). 요청 18개의 **상태 코드와 응답 헤더 이름**을 Spring Security 를 넣기 전에 같은 테스트로 잰 값과 맞춘다. 어느 응답에도 `WWW-Authenticate`·`Set-Cookie`·`X-XSS-Protection`·`Expires` 가 붙지 않는다. gate 의 첫 전체 컨텍스트 테스트다 — 종전의 슬라이스·단위 테스트 142건은 "전 경로 401"을 잡지 못했다. `GateSecurityConfig` 를 빼고 돌리면 전부 실패하는 것을 확인했다.
- **기본 사용자를 만들지 않는다**: Spring Security 가 오르면 Spring Boot 가 `user` 계정을 만들고 **무작위 비밀번호를 로그에 찍는다**(실스택 리허설의 gate 로그에서 발견). gate 에는 Spring Security 로 인증하는 사용자가 없다 — `UserDetailsServiceAutoConfiguration` 을 제외했고 가드가 지킨다.
- **달라지는 것 — 비정상 경로**: 경로에 `;` 나 `//` 가 든 요청은 Spring Security 의 방화벽이 400 으로 막는다. 전에는 `;` 뒤를 떼어 내고 컨트롤러까지 갔고, `//` 는 404 였다. 그 400 에도 보안 헤더가 붙도록 `SecurityHeadersFilter` 의 순서를 Spring Security 앞으로 옮겼다(1 → −200).
- **실스택 리허설**(샌드박스, 새 설치 — Keycloak 26.8.2 · PostgreSQL 16 · Redis): 설치본 스모크 **76 ✅**, 단일 로그아웃 프로브 13/13, 중계 로그인 프로브 7/7 — gate 가 Keycloak 으로 프록시하는 경로(로그인 화면·리다이렉트·쿠키)가 Spring Security 를 지나도 그대로다. 방화벽이 거부한 요청은 0건이었다. 기본 사용자 제외는 리허설 뒤에 넣었고, 그 뒤로는 gate 단독 기동(헬스·Discovery·prometheus 200, 지운 경로 405, 경고 없음)과 가드로 확인했다.
- **검증**: 로컬 전체 **1,994건 실패 0** — 단위 1,917 + 통합 77, 건너뜀 10. 2a 까지의 1,998 에서 −11(지운 경로의 테스트) +1(인증 방식 분류 규칙을 직접 보는 테스트) +6(가드).
- **미룬 것**: `KmsClient` 를 idem-common 으로 옮기는 일은 2c 로 넘겼다. 구현 여섯(1,464줄)이 `idem.hub.kms.*` 설정 키와 `@ConditionalOnExpression` 에 직접 묶여 있어, 접두를 매개변수로 바꾸는 리팩터링이 된다 — 그것을 쓰는 키 레지스트리와 함께 검증한다.
- **확인하지 못한 것**: OWASP — 새로 들어온 `spring-security-*` 로는 아직 돌리지 않았다(수동 실행 잡, 결과는 다음 PR 의 플랜 §9).

### 2.0 · PR-2.0-2a — 자체 발급 엔진 설계 (2026-12-05, 플랜 §6 #2 — 문서만)

- **무엇**: gate 를 OIDC Provider 로 만드는 설계(`docs/oidc-issuer-design.md`). 제품 코드는 바뀌지 않는다.
- **시제품으로 쟀다**(저장소에는 넣지 않았다): gate 에 Spring Security 7.2 의 authorization server 를 올리고 hub 는 대역으로 두었다. 본체 930줄, 끝-끝 흐름 9개 통과 — 코드 + PKCE, ID 토큰 서명(`CryptoProvider`)과 JWKS 검증, userinfo, refresh 회전과 재판정, introspect·revoke, 정책 거부(코드가 나가지 않는다), `prompt=none`, 잘못된 요청, 로그인 결과의 1회용·브라우저 결합, RP-Initiated Logout 과 Back-Channel Logout 송신. PostgreSQL·Redis 에 붙인 실제 gate 를 띄워 기존 경로가 그대로임을 확인했다.
- **시제품이 찾은 함정**: ① Spring Security 를 클래스패스에 올리기만 하면 gate 의 **모든 경로가 401** — "나머지는 통과" 체인이 항상 있어야 한다. ② 인가 요청 검증기 설정은 기본 검증기를 **대체**한다 — 첫 판에서 **등록되지 않은 `redirect_uri` 가 로그인까지 통과**했고 흐름 테스트가 잡았다. ③ ID 토큰의 `auth_time` 은 주체의 `FactorGrantedAuthority` 에서 온다(없으면 토큰 엔드포인트 500). ④ 프레임워크의 기본 Discovery 가 지원하지 않을 것까지 광고한다.
- **정한 것**(ADR-016 의 미결): 인가 상태는 PostgreSQL 에 두고 **토큰 값은 저장하지 않는다**(해시로만 찾는다 — 프레임워크의 흐름이 그 저장소로 도는 것을 시제품으로 확인) · `sub` 는 서비스별 가명이 기본 · 세션은 hub 의 FE 세션 하나, gate 는 세션이 없다 · 서명 키는 KMS 로 봉인한 gate 의 키 레지스트리 · 이용자용 아이디·비밀번호는 hub 의 인증 수단(`LOCAL_PASSWORD`)이고 관리자 인증 모듈과 해시·정책·잠금·TOTP 를 나눈다.
- **사용자 확인 대기**: 외부 OIDC·소셜 인증 수단을 2.0 에서 빼는 것, `sub` 의 기본값(둘 다 AI 권고).
- **조사에서 나온 기존 결함**: gate `POST /api/v1/auth/oidc` 가 내부 서명도 ID 토큰 서명 검증도 없이 "인증 성공" 기록을 만든다. 부르는 곳이 없는 경로다. 다음 PR(2b)에서 지운다.
- **구현 순서**: PR 여덟 — 기반 → 발급 엔진(끈 채로) → 로그인 위임 → 로그아웃 → 아이디·비밀번호 → 전환 → Keycloak 제거 → 적합성 시험(플랜 §6 분할표).
- **확인하지 못한 것**: hub 쪽은 대역이었다. PostgreSQL 저장소·KMS 봉인·다중 인스턴스·성능·OpenID 적합성 시험은 구현 PR 의 몫이다. 공수는 주 단위로 재지 못했다.

### 2.0 · PR-2.0-1b-3 — Jackson 3 전환: `com.fasterxml.jackson` → `tools.jackson`, 공존 장치 제거 (2026-12-05, 플랜 §6 #1)

- **무엇**: 제품과 테스트의 JSON 라이브러리를 **Jackson 3.1.8** 로 옮겼다. 1a 에서 세운 Jackson 2 공존 장치를 걷어냈다. 이로써 플랜 §6 #1(Spring Boot 4 + Jackson 3)이 끝났다. 192 파일 — 제품 Java 98 · 테스트 Java 81 · yml 6 · 빌드 파일 5 · `lombok.config` · `spring.factories`.
- **동작은 그대로다**: 1b-1·1b-2 가 고정한 계약 테스트(매퍼 탐침 쓰기 17·읽기 62 표본, 값의 정확한 JSON, 트리 읽기 32가지 × 9, 외부 호출 변환기, hub 전체 컨텍스트의 MVC 변환기)가 **기대값을 한 글자도 고치지 않고** 통과한다. 고친 것은 테스트가 매퍼를 얻는 방법뿐이다(Jackson 2 의 클래스 이름 → Jackson 3).
- **중심 셋의 안쪽**(호출부는 그대로): `JsonMappers` 는 `JsonMapper.builderWithJackson2Defaults()` 를 바탕으로 한다 — 속성은 선언 순서, enum 은 이름, 원시 타입의 null 은 0·false, 문서 뒤의 토큰은 무시. `JsonNodes` 는 노드 종류로 갈라 1.x 의 뜻을 Jackson 3 API 로 다시 썼다. `HttpClientJson` 은 같은 바탕의 매퍼로 만든 Jackson 3 변환기·코덱을 끼운다. 프레임워크 기본 변환기로 두었다면 요청 본문 표본 17개 중 13개가 달라졌다.
- **기계적 이행**: import(`ObjectMapper`·`JsonNode`·`TypeReference` …). 예외는 `JsonProcessingException` → `JacksonException` — **검사 예외가 비검사 예외가 됐다**. `IOException` 으로 잡던 Jackson 전용 `try` 7곳(AI 초안·LLM 응답·아웃박스 프로세스 내 배달·동의 클라이언트)을 `JacksonException` 으로 바꿨다. 파일 입출력과 섞인 곳(감사 WAL)은 `Exception` 으로 잡고 있어 그대로다.
- **Spring 쪽**: Kafka `JsonSerializer`·`JsonDeserializer` → `JacksonJsonSerializer`·`JacksonJsonDeserializer`(yml 5개 파일의 클래스 이름 포함 — 설정 키 `spring.json.*` 는 같다). Redis `GenericJackson2JsonRedisSerializer`·`Jackson2JsonRedisSerializer` → `GenericJacksonJsonRedisSerializer`·`JacksonJsonRedisSerializer`. gate 의 타입 정보(`@class`)를 넣는 직렬화기는 빌더로 같은 모양을 만든다(`GateRedisConfig.typedJson()`). 앱의 매퍼 빈(hub·gate·tenant-sample)은 반환 타입을 `JsonMapper` 로 — Spring Boot 의 자동 구성이 물러나는 조건이다(hub 통합 테스트가 MVC 변환기까지 확인한다).
- **설정 — registry·authz**: `spring.jackson2.*` → `spring.jackson.*`, 그리고 `spring.jackson.use-jackson2-defaults: true`(Spring Boot 가 Jackson 2 때 쓰던 기본값을 잇는다). 시각 설정 키는 `spring.jackson.datatype.datetime.write-dates-as-timestamps` 로 옮겨졌다. 설치본(compose·Helm)은 이 키를 직접 넘기지 않는다.
- **전용 직렬화기**: `ServiceProfile.AttributeSelection` 한 쌍을 `ValueSerializer`·`ValueDeserializer` 로 옮겼다(프로파일 정규 JSON 의 골든 테스트가 지킨다).
- **스키마 검증기는 올리지 않았다**: json-schema-validator 1.5.9 는 Jackson 2 의 트리를 받는다. 프로파일을 JSON 글자로 넘겨 그쪽이 읽게 했다(`validate(String, InputFormat.JSON)`). 3.x 로 올리면 위반 메시지의 문구가 달라진다 — 콘솔에 그대로 나가는 글자라 전환과 섞지 않는다.
- **걷어낸 것**: `spring-boot-jackson2`, `Jackson2CoexistenceEnvironmentPostProcessor`(`spring.factories` 항목과 테스트), `jackson-datatype-jsr310`(Jackson 3 은 java.time 을 내장한다), Lombok `jacksonVersion` 2 → 3.
- **부트 jar 의 구성**: registry · authz · gate 에는 Jackson 2 `databind` 가 **없다**(애너테이션 jar 2.21 + Jackson 3 core·databind). hub 에는 남는다 — `jjwt-jackson` 과 json-schema-validator 가 끌고 오고, 우리 코드는 쓰지 않는다.
- **가드 추가**: `JsonUsageGuardTest` 가 제품과 테스트의 모든 소스에서 Jackson 2 의 구현 패키지(`com.fasterxml.jackson.databind`·`core`·`datatype` …)를 막는다. hub 에서는 위의 두 라이브러리 때문에 Jackson 2 의 `ObjectMapper` 가 여전히 컴파일된다 — 실수로 쓰면 그 곳만 다른 JSON 을 낸다. 애너테이션(`com.fasterxml.jackson.annotation`)은 Jackson 3 도 같은 것을 쓰므로 그대로다.
- **이미지 빌드 — `lombok.config` 를 빌드 단계로 복사한다**: 이 PR 의 첫 CI 에서 앱 이미지 7종의 빌드가 깨졌다(`package com.fasterxml.jackson.databind.annotation does not exist`). Dockerfile 은 저장소 루트에서 `gradlew` · `gradle/` · `settings.gradle.kts` · `build.gradle.kts` 만 복사하고 `lombok.config` 는 빼놓고 있었다 — 이미지 빌드의 Lombok 은 줄곧 설정 없이 돌았다. 지금까지는 `@Jacksonized` 가 Jackson 2 애너테이션을 만들어도 Jackson 2 가 클래스패스에 있어 드러나지 않았다. Dockerfile 6개(와 CI 가 빌드하지 않는 KR 포털의 옵션 A)에 `COPY lombok.config .` 를 넣었다. `DockerBuildInputsGuardTest` 가 Gradle 을 돌리는 Dockerfile 전부에서 루트의 빌드 입력 다섯을 확인하고, 루트에 새 빌드 설정 파일이 생기면 실패한다. **로컬 검증이 놓친 것이다** — 리허설은 Gradle 로 만든 jar 를 썼고 이미지 빌드는 push 전 훅에 없다. 수정 뒤에는 Dockerfile 이 복사하는 파일만 모은 폴더에서 빌더 단계의 명령을 그대로 돌려 여덟 가지(hub·registry 의 두 에디션 포함)를 확인했다.
- **바뀐 것 — actuator 응답의 속성 순서**: `/actuator/health` 가 `{"status":"UP","groups":[…]}` 에서 `{"groups":[…],"status":"UP"}` 로 나온다. actuator 는 Spring Boot 가 따로 만드는 매퍼(Jackson 3 기본값 — 알파벳 순)를 쓴다. 값은 같다. 이미지의 HEALTHCHECK(`grep '"status":"UP"'`)·스모크(`jq .status`)·k6(`JSON.parse`)는 순서에 기대지 않는다.
- **실스택 앞뒤 대조**(샌드박스, 같은 DB·Redis·Keycloak 위에서 앱 jar 만 바꿔 읽기 전용 API 응답 본문을 그대로 비교): 1회차 104건 — **89건이 바이트 단위로 같고**, 10건은 요청 시각·추적 ID 같은 가변 값만(표기 모양은 같다), 4건은 actuator 헬스의 순서, 1건은 그 사이에 늘어난 집계 값. 2회차(콘솔 시드로 데이터를 늘린 뒤 138건, 본문 87 KB) — **123건이 같고**, 10건 가변 값, 4건 actuator, 1건은 아래 발견. 감사 로그 조회(38 KB)·프로파일 스키마·이벤트 피드·Discovery 가 모두 같다.
- **발견 — `Map.of` 로 만든 응답의 속성 순서**: 이상 징후 통계의 `byDay` 항목이 두 실행에서 순서가 달랐다. Jackson 과 무관하다 — `Map.of` 는 실행(JVM)마다 순회 순서가 다르다. 이 한 곳은 `LinkedHashMap` 으로 고정했다. 제품 코드에 `Map.of(` 가 224곳 있고 키가 둘 이상인 응답은 같은 성질을 갖는다(JSON 으로는 같은 값이다) — 따로 본다.
- **실스택 리허설**(전환한 jar, 새 설치 — Keycloak 26.8.2 · PostgreSQL 16 · Redis): 설치본 스모크 **76 ✅**, 단일 로그아웃 프로브 13/13, 중계 로그인 프로브 7/7. 앱 로그의 ERROR 는 수신기가 없는 샌드박스의 추적 내보내기 실패뿐이다(전환 전 jar 도 같다). 1a 에서 미뤄 둔 **콘솔 캡처 스크립트 2종**을 전환한 스택에 돌렸다: 관리 콘솔 16개 화면(로그인 · 데모 데이터 시드 · 기관·프로파일·할당·감사·이상 징후·동의·관리자)과 이용자 로그인 프런트 9개 화면(인증 방법 선택 → 동의 → 티켓 발급 → 오류 화면 3종)이 끝까지 나온다. 그림은 저장소에 넣지 않았다(D15).
- **검증**: 로컬 전체 **1,998건 실패 0** — 단위 1,921 + 통합 77(hub 67 · KR hub 7 · gate 3), 건너뜀 10. 1b-2 의 1,996 에서 −2(공존 장치의 테스트) +4(가드 둘).
- **하지 않은 것**: json-schema-validator 3.x(위) · jjwt 의 Jackson 2 의존(자체 발급 엔진 §6 #2 에서 jjwt 자체를 다시 본다) · `RestTemplate` → `RestClient` · JSON null 이 `"null"` 문자열이 되는 트리 읽기(1.x 의 동작 그대로 — 호출부별로 따로 본다) · Kafka 를 켠 구성의 기존 결함(플랜 §8 — 결정 대기. 직렬화기 클래스는 바꿨고 단위 수준의 골든 테스트만 통과한다, 브로커를 붙여 보지 않았다).

### 2.0 · PR-2.0-1b-2 — 준비 리팩터링: 매퍼 공장 `JsonMappers` · 트리 읽기 `JsonNodes` (2026-12-05, 플랜 §6 #1)

- **무엇**: Jackson 판에 따라 동작이 달라지는 두 지점을 **Jackson 2 위에서, 동작을 바꾸지 않고** 한곳으로 모았다. 매퍼를 만드는 18곳은 `JsonMappers`(idem-common)에서 받고, 트리에서 값을 꺼내는 110곳은 `JsonNodes` 를 거친다. 전환 PR(1b-3)이 바꿀 곳을 import 와 이 두 클래스의 안쪽으로 줄이는 것이 목적이다.
- **`JsonMappers`** — 구성은 셋뿐이다: `lenient()`(시각 ISO · 모르는 속성 버림 — 앱의 `ObjectMapper` 빈 3, Handoff 로그인 요청 저장, Kafka 소비 3, authz 이벤트 피드 읽기) · `strict()`(시각 ISO · 모르는 속성에서 실패 — Redis 직렬화기 3, Kafka 발행 3) · `plain()`(기본값 — OIDC state 2, id_token 본문 읽기, KR 간편인증 결과 변환). 종전 18곳의 설정을 그대로 옮겼다(1b-1 이 센 16곳에 더해, 패키지 이름을 풀어 써서 조사에 걸리지 않던 둘 — 가드의 정규식도 처음에는 놓쳤다가 고쳤다). Kafka 소비 쪽 셋은 쓰기 설정이 없던 것을 `lenient()` 로 받는다 — 역직렬화기는 읽기만 해서 차이가 없다.
- **`JsonNodes`** — `asText(node)` · `asText(node, 대체값)` · `asInt` · `asLong` · `asBoolean` · `isTextual` · `fieldNames`. 지금은 Jackson 2 의 같은 이름 메서드를 그대로 부른다. `JsonNodesContractTest` 가 노드 종류 32가지(문자열 14 · 숫자 10 · 불리언 · null · 객체·배열 · 없는 값) × 접근자 9가지의 답을 글자 단위로 고정한다. **Jackson 3 의 같은 이름 메서드는 그 32가지 중 26가지에서 다르게 답하거나 예외를 던진다**(실측 — 숫자가 아닌 문자열의 `asBoolean()`, 불리언·넘치는 수·소수 문자열의 `asInt(대체값)`, 객체·배열의 `asText()`, null 의 `asText()`). 호출부는 IdP 토큰·KMS·SCIM·LLM·AnyID 응답을 읽는 곳이라, 그대로 두면 "값 없음" 이던 경로가 예외로 바뀐다.
- **JSON null 이 `"null"` 문자열이 되는 것**(Jackson 2 의 `asText()`)도 그대로 옮겼다. 호출부가 바라는 동작이 아닐 수 있지만 이 PR 은 동작을 바꾸지 않는다 — 고칠 곳은 호출부에서 대체값을 주는 쪽으로 따로 본다.
- **`HttpClientJson`** — 외부 호출의 JSON 변환기도 한곳으로 모았다. 1a 의 `Jackson2Http`(RestTemplate 19곳)와 WebClient 코덱 2곳(KR 통합인증 클라이언트 · NICE 본인확인)을 합쳐 이름을 판과 무관하게 바꿨다 — 호출부는 `HttpClientJson.pin(new RestTemplate(...))` · `.codecs(HttpClientJson::pin)`. 1b-1 의 골든 테스트가 보지 않던 곳이라 `HttpClientJsonContractTest` 로 고정했다. **재 보니 외부 호출의 요청 본문은 시각을 숫자로 쓴다**(`Instant` → `1796450400.123456789`, `LocalDateTime` → `[2026,12,5,15,0]` — 1.x 가 쓰던 Spring 기본 변환기의 동작이고 앱의 매퍼(ISO 문자열)와 다르다). RestTemplate 변환기와 WebClient 코덱은 같은 계약이다(쓰기 17·읽기 62 표본 모두).
- **가드** `JsonUsageGuardTest`: 모든 모듈의 `src/main/java` 에서 매퍼를 직접 만들거나(`new ObjectMapper(` …) 트리 접근자를 직접 부르면(`.asText(` …) 실패한다. 테스트 코드는 대상이 아니다.
- **테스트 쪽**: 모듈을 등록해 매퍼를 만들던 18곳(`findAndRegisterModules()` · `registerModule(new JavaTimeModule())` …)을 공장으로 바꿨다 — Jackson 3 에 없는 API 이고, 테스트 대상이 실제로 받는 매퍼(앱의 빈)와 같은 구성으로 시험하게 된다. `JsonContractReferenceTest` 는 `JsonMappersContractTest` 가 됐다(공장의 세 구성 · `readTree` 의 뒤따르는 토큰·빈 입력).
- **플러그인**: AnyID 플러그인의 트리 읽기 15곳도 옮겼다(1b-1 의 조사는 `plugins/` 를 빠뜨렸다 — 가드는 저장소의 모든 `src/main/java` 를 스스로 찾는다).
- **CI — OWASP 결과 요약**: `Found 0 vulnerabilities` 한 줄로는 무엇을 검사했는지 알 수 없다(예전 run 34049253507 의 0건은 무검사였다). 리포트에서 분석한 의존성 수 · 모듈별 분포 · CPE 가 식별된 수 · 탐지·억제 내역을 로그에 남기는 단계를 넣었다.
- **OWASP 가 통과했다**(Spring Boot 4.2 의 첫 결과): 잠금 수리를 담은 run 47500081470 이 `Found 0 vulnerabilities` 로 끝났다. 되살린 캐시에는 잠금 파일이 없었다 — run 47491977280 의 40분 대기가 캐시의 잠금 때문이었는지는 확정하지 못했다. 0건이 실제 검사인지는 요약 단계를 넣어 다시 돌린 run 47503239419 로 확인했다: **분석한 의존성 264개(15개 프로젝트 전부) · CPE 가 식별된 것 158개 · 탐지 0 · 억제 15**(전부 `opentelemetry-*` 1.68.0 의 CVE-2026-54285 — npm 패키지의 CVE 가 Java SDK 에 잡히는 CPE 오탐). NVD 자료는 2026-12-05 07:08 UTC 에 받은 것이다.
- **억제 정리**: `infra/owasp/suppressions.xml` 에서 kotlin-stdlib 1.9.x 의 CPE 오탐 억제(CVE-2026-53914 · CVE-2020-29582)를 지웠다 — kotlin-stdlib 가 2.4.21 이 되어 정규식이 더는 걸리지 않고 두 CVE 도 잡히지 않는다. 남은 억제는 OpenTelemetry 오탐 하나다.
- **검증**: 새 테스트 — idem-common `JsonNodesContractTest` 2 · `JsonMappersContractTest` 6(`JsonContractReferenceTest` 4 를 대신한다) · `JsonUsageGuardTest` 3 · `HttpClientJsonContractTest` 3(`Jackson2CoexistenceTest` 의 1건을 옮겼다), tenant-sample +1. 1b-1 의 골든 테스트 31건은 손대지 않고 통과한다. pre-push 훅(전 모듈 `test` + `integrationTest`, Docker)으로 로컬 전체 **1,996건 실패 0** — 단위 1,919 + 통합 77, 건너뜀 10(종전과 같다).

### 2.0 · PR-2.0-1b-1 — 직렬화 계약 골든 테스트: Jackson 3 이행 전에 지금 동작을 고정 (2026-12-05, 플랜 §6 #1)

- **무엇**: Jackson 3 으로 옮기기 전에, 제품이 쓰는 JSON 매퍼 전부의 **지금 동작(Jackson 2.21.8)** 을 테스트로 고정했다. 제품 코드는 건드리지 않았다 — 테스트·테스트 픽스처·CI 정의뿐이다. PR-2.0-1b 는 셋으로 나눈다: 골든 테스트(이 PR) → 준비 리팩터링(Jackson 2 위에서 매퍼 생성과 트리 읽기를 한곳으로 모은다, 동작 보존) → 전환.
- **왜**: Jackson 3 은 기본값이 다르다. 두 판의 jar 로 재 본 것(2.21.8 ↔ 3.1.8, `analysis/spring-boot-4-assessment.md` §9): 객체 속성을 알파벳 순으로 쓴다(2 는 선언 순서) · `Duration` 을 `"PT1M30S"` 로 쓴다(2 는 초 단위 숫자) · 모르는 속성을 버린다(2 는 실패) · 원시 타입에 null 이 오면 실패한다(2 는 0) · 문서 뒤에 토큰이 더 있으면 실패한다(2 는 앞의 것만 읽는다) · 트리에서 null 노드의 `asText()` 가 `""` 다(2 는 `"null"`). 어느 것이든 조용히 바뀌면 기관이 받는 응답·웹훅, Redis 와 아웃박스에 저장된 값, 서명 대상 문자열이 달라진다. 매퍼를 만드는 곳이 16곳(14 파일), `writeValueAsString` 이 41곳이라 눈으로 다 볼 수 없다.
- **탐침**: `JsonContractProbe`(idem-common 의 테스트 픽스처 — `java-test-fixtures`). Jackson 의 매퍼 타입을 모른다(애너테이션만 쓴다 — Jackson 3 도 같은 패키지다). "값 → JSON"·"JSON → 타입" 함수 둘만 받아 표본을 돌린다. 쓰기 17가지(record · 세터 빈과 파생 getter · `@Builder @Jacksonized` · `NON_NULL` · `@JsonProperty` · `@JsonRawValue` · `@JsonFormat` · 시각 타입들과 `Duration` · 숫자 · Map · 목록 · 문자열 이스케이프), 읽기 62가지(모르는 속성 · 자기가 쓴 것 다시 읽기 · 빠진 값과 null → 원시 타입 · enum · 스칼라 강제 변환 · 시각 표기 · 문서 모양(뒤따르는 토큰·빈 문서·중복 속성) · 문법 완화 · UUID · base64). 기대값 `JsonContractExpectations` 는 사람이 쓴 것이 아니라 제품의 매퍼 구성으로 탐침을 돌린 출력이다 — `WRITE_ISO` · `READ_LENIENT` · `READ_STRICT`(느슨한 쪽과 6가지가 다르다, 전부 모르는 속성) · `WRITE_BOOT`(Spring Boot 자동 구성 — `Duration` 을 ISO 로) · 바이트를 직접 다루는 직렬화기의 차이 둘.
- **무엇을 거는가**(제품 코드와 같은 방법으로 만든 매퍼): 웹 매퍼 셋(hub `IdoWebConfig` · gate `QSignWebConfig` · tenant-sample `AgencyWebConfig`), Spring Boot 자동 구성 둘(registry · authz — 각 앱의 `application.yml` 을 읽혀서), Redis 직렬화기(hub `redisTemplate` 과 캐시 4종 · registry `qimRedisTemplate` · gate `redisTemplate` — gate 만 매퍼를 넘기지 않는 Spring 기본이라 값에 타입 정보 `@class` 가 붙는다), Kafka 생산자·소비자 직렬화기(hub · gate · registry · tenant-sample), 상태 저장용 매퍼(`HandoffLoginRequestStore` · `KeycloakStateEntry` · `IdoOidcStateEntry` · `AdminSessionStore` 의 세션·2단계 대기 · `AccessDecisionCache`). 값 자체를 고정한 것: 도메인 이벤트 7종 표본 9개와 `HandoffTicket` 2개의 정확한 JSON(idem-common), 서비스 프로파일 정규 JSON(가림 수준 대문자화 · 속성 선택의 짧은 표기 · 모르는 필드 버림 · 멱등), 이벤트 피드 응답(registry `OutboxEventResponse` · authz `AuthzEventResponse` — `@JsonRawValue`), 탈퇴 요청(`@JsonFormat`).
- **HTTP 결선**(hub 통합 테스트 `HttpJsonContractIntegrationTest`): 전체 컨텍스트의 `RequestMappingHandlerAdapter` 에서 JSON 변환기를 꺼내 같은 탐침에 건다. 단위 테스트는 "`IdoWebConfig.objectMapper()` 가 만드는 매퍼" 를 재므로, Spring Boot 가 자기 매퍼를 따로 만들어 MVC 에 꽂으면 단위 테스트는 통과하고 API 응답만 달라진다 — 그 결선을 본다. 전체 컨텍스트 테스트가 있는 앱이 hub 뿐이라 나머지(gate · registry · authz · tenant-sample)의 결선은 전환 PR 에서 실스택 응답을 앞뒤로 대조해 본다.
- **발견 — 고치지 않고 지금 모양대로 고정**: hub `IdoOidcStateEntry.fromJson` 은 **항상 실패한다**(`@Builder` 에 `@Jacksonized` 가 없어 Jackson 이 만들 방법이 없다 — gate 의 같은 모양 `KeycloakStateEntry` 는 1.1 D3 에서 고쳤다). hub 가 Keycloak 을 직접 부르는 방식(`IDEM_HUB_BROKER_MODE=keycloak`)에서만 쓰이고 설치본 기본값은 gate 경유(`qsign`)라 드러나지 않았다. 2.0 에서 Keycloak 과 함께 지워질 코드라 고치지 않는다(플랜 §0.2).
- **CI — OWASP 잡**: 수동 실행 run 47491977280 이 45분 만에 실패했다. NVD 동기화는 5분에 끝났고, 그 뒤 RetireJS 저장소 잠금을 **정확히 40분** 기다리다 `Unable to obtain the update lock` 으로 끝났다 — dependency-check `WriteLock` 의 15초 × 160회다(30분이 지난 잠금만 스스로 지운다). 호스트 러너는 매번 새 머신이라 되살린 데이터 디렉터리의 잠금에 주인이 있을 수 없다: 캐시를 되살린 직후 남은 `*.lock` 을 목록으로 남기고 지우는 단계, 캐시에 담기 전에 지우는 한 줄을 넣었다. 잠금 파일이 캐시에서 왔다는 것은 추정이다(캐시 내용은 직접 볼 수 없다) — 다음 실행의 목록이 답한다.
- **검증**: 새 테스트 31건 — 단위 29(hub 8 · common 7 · gate 5 · registry 5 · authz 2 · tenant-sample 2) + hub 통합 2. pre-push 훅(전 모듈 `test` + `integrationTest`, Docker)으로 로컬 전체 **1,986건 실패 0** — 단위 1,909 + 통합 77(hub 67 · KR hub 7 · gate 3), 건너뜀 10(tenant-sample E2E — 종전과 같다). 1a 의 1,955 에서 +31.
- **하지 않은 것**: 트리 읽기(`JsonNode.asText()`·`asInt()` …)의 계약 테스트 — 준비 리팩터링 PR 에서 도우미와 함께 넣는다. Kafka 를 켠 구성의 기존 결함(플랜 §8)은 결정 대기라 손대지 않았다 — 직렬화기는 브로커 없이 단위 수준으로만 건다.

### 2.0 · PR-2.0-1a — Spring Boot 3.5.16 → 4.2.0, 1단계: Jackson 2 공존 (2026-12-05, 플랜 §6 #1)

- **무엇**: 2.0 의 첫 일(D10, 플랜 §0.2 순서 4) — 플랫폼을 Spring Boot **4.2.0** 으로 올렸다. BOM 이 정하는 것: Spring Framework 7.1.0 · Spring Data 2026.1(JPA 4.2.0·Redis 4.2.0) · Hibernate 7.4.15 · Tomcat 11.0.27 · Netty 4.2.20 · Reactor Netty 1.4.0 · Flyway 12.11.0 · spring-kafka 4.2.0(kafka-clients 4.4.0) · Micrometer 1.18.0 · OpenTelemetry 1.68.0 · Jackson 3.1.8 과 Jackson 2 2.21.8 · JUnit 6.1.3 · Testcontainers 2.0.5. **두 단계 중 1단계다** — 코드는 아직 Jackson 2(`com.fasterxml`)로 직렬화하고, Jackson 3 패키지 이행은 PR-2.0-1b 다. 제품 API·DB 스키마·설치본의 환경변수 계약 변경 없음.
- **왜**: Spring Boot 3.5 의 OSS 지원이 2026-06-30 에 끝났고(3.5.16 이 마지막 OSS 패치), 그 뒤의 Spring Framework 6.2.x·Spring Data JPA 3.5·Reactor Netty 1.2 권고 19건은 OSS 수정판이 없어 억제와 가드 테스트로 버텨 왔다. 2.0 의 자체 발급 엔진(ADR-016)은 Spring Security 7 위에 선다.
- **빌드**: 스타터 이름(`-web` → `-webmvc`, `-aop` → `-aspectj`, `flyway-core` → `spring-boot-starter-flyway`, `spring-kafka` → `spring-boot-starter-kafka`), 테스트 모듈(`spring-boot-starter-webmvc-test`·`-data-jpa-test`·`spring-boot-resttestclient`), 생태계(`resilience4j-spring-boot4` 2.4.0 · springdoc 3.2.1 · Redisson 4.8.0 · Testcontainers 2 의 아티팩트 이름). 1.1.x 의 BOM 속성 덮어쓰기 8종(tomcat·netty·jackson-bom·postgresql·httpclient5·httpcore5·log4j2·commons-lang3)은 4.2.0 BOM 값이 전부 그 이상이라 지웠다(부트 jar 안의 실제 판으로 확인). `lz4-java` 1.11.4·`snappy-java` 1.1.10.12 고정은 남긴다 — kafka-clients 4.4.0 이 전이하는 값(1.11.2·1.1.10.7)이 아직 수정판 아래다. SDK 는 Java 8 대상이라 JUnit 5.11.4 에 남는다(런타임 의존성이 없어 발행물은 그대로).
- **Jackson 2 공존 장치**(PR-2.0-1b 에서 걷어낸다): `spring-boot-jackson2`(Jackson 2 `ObjectMapper` 자동 구성 — authz·registry 의 `spring.jackson.*` 는 `spring.jackson2.*` 로) · `Jackson2CoexistenceEnvironmentPostProcessor`(idem-common — MVC 변환기가 Jackson 2 를 쓰도록 `spring.http.converters.preferred-json-mapper=jackson2` 를 가장 낮은 우선순위 기본값으로 넣는다. yml 로는 닿지 않았다 — 테스트의 `application.yml` 이 main 의 것을 가린다) · `Jackson2Http.pin(...)`(`new RestTemplate()` 를 직접 만드는 20곳 — Framework 7 의 `RestTemplate` 은 두 Jackson 이 다 있으면 Jackson 3 변환기를 고른다) · WebClient 두 곳의 Jackson 2 코덱.
- **코드**: Boot 4 모듈화로 옮겨진 패키지(`EnvironmentPostProcessor`·flyway/kafka 자동 구성·헬스 API·`RestTemplateBuilder`·테스트 슬라이스·`TestRestTemplate`), Framework 7 에서 없어진 API(`UriComponentsBuilder.fromHttpUrl` → `fromUriString`, `HttpHeaders.containsKey` → `containsHeader`, `NoResourceFoundException` 생성자), 테스트 쪽의 kafka-clients 4.4 `record.internal` 패키지·Spring Data Redis 4 오버로드. 동작을 바꾸는 코드 변경은 없다.
- **운영에 닿는 것**: ① hub 의 추적 속성 키가 `management.otlp.tracing.{endpoint,timeout}` 에서 `management.opentelemetry.tracing.export.otlp.{endpoint,timeout}` 로 바뀌었다(옛 키는 Boot 4 에서 묶이지 않는다). 환경변수 `OTLP_ENDPOINT`·`TRACING_SAMPLING_PROBABILITY` 는 그대로고 설치본(compose·Helm)은 Spring 속성 키를 직접 넘기지 않는다. ② 이미지의 jar 추출이 `-Djarmode=layertools` 에서 `-Djarmode=tools … extract --layers --launcher` 로(Boot 4.1 이 layertools 를 뺐다) — 층 네 개의 구조와 진입점(`JarLauncher`)은 같다. ③ `/actuator/health`·프로브 경로·Flyway 가 내는 기동 경고는 1.2.0 과 같다(실스택에서 로그 대조).
- **넣었다가 뺀 것 — `spring-boot-starter-opentelemetry`**: 추적 자동 구성이 기술별 모듈로 가서 처음에는 이 스타터를 넣었다. 실스택 리허설의 hub 로그에서 **지표를 1분마다 OTLP 로 밀어내는 것**(`micrometer-registry-otlp` — 종전에 없던 발신)을 보고 `spring-boot-micrometer-tracing-opentelemetry` 하나로 좁혔다. OTLP 수신 대역으로 확인: `/v1/traces` 16건, `/v1/metrics`·`/v1/logs` 0건.
- **보안 — 억제 제거**: OWASP 억제 여섯 묶음 19건(Spring Framework 6.2.x 17 · Spring Data JPA 3.5.x 1 · Reactor Netty 1.2.x 1)과 `.trivyignore` 3건, 그 전제 조건을 막던 `SpringAdvisoryGuardTest` 를 지웠다 — 수정판을 쓰게 됐다. 남는 억제는 CPE 오탐 둘뿐이다. 로컬 Trivy 0.76.1(DB 2026-12-05, 억제 파일 없이, 전 등급)로 부트 jar 8종(패키지 1,195개)을 긁어 **0건**.
- **CI**: 변경 경로 필터 `k8s` 에 루트 `build.gradle.kts` 와 `**/Dockerfile*` 를 더했다 — 이미지 내용이 통째로 달라지는 변경이 main 에 들어간 뒤에야 처음 K8s 에 뜨는 일이 없게, PR 에서 리허설한다.
- **테스트 수리(기존 경합)**: hub `AuditAnomalyIntegrationTest` 가 "정확히 11행" 을 기대했는데, 같은 컨텍스트의 아웃박스 릴레이(500ms 주기)가 앞선 테스트 클래스의 PENDING 이벤트를 그 40ms 사이에 배달하면 비동기 감사 행 2건이 섞여 13 이 된다. Boot 3.5 의 실행 기록에서도 릴레이가 170ms 뒤에 돌았다 — 이행이 만든 것이 아니라 운이었다. 내 11건을 다 읽었는지·돌려준 건수가 커서에 더한 건수와 같은지·커서가 내 마지막 행을 지났는지를 보도록 바꿨다.
- **검증**: 로컬 전체 테스트(2026-12-05, Docker — `test` + `integrationTest`): **1,955건 실패 0** — 단위 1,880(hub 727·common 458·registry 232·gate 137·tenant-sample 88·authz 70·SDK 40·KR hub 35·nice-oacx 30·KR registry 29·anyid 18·relay 10·mock-auth 6) + 통합 75(hub 65·KR hub 7·gate 3), 건너뜀 10(tenant-sample E2E — 종전과 같다). 1.2.0 의 1,954 에서 +3(공존 장치 테스트)·−2(지운 가드) · **실스택 리허설**(호스트 프로세스 — Keycloak 26.8.2 배포본 + 이 PR 의 부트 jar 넷, prod 프로파일, 빈 DB 새 설치): 기동 30~33초, 설치본 스모크 **76 ✅**(1.2 와 같은 수)·SLO 프로브 **13/13**·Keycloak 중계 로그인 프로브 7/7, 앱 로그 ERROR 0 · **이미지 구조**: 새 추출 명령으로 푼 gate 를 `JarLauncher` 로 띄워 DB 접속 단계까지 확인(이미지 빌드 자체는 CI 의 Docker Build Check·K8s 리허설) · **Kafka**(설치본 기본값은 끔): 브로커 `cp-kafka:7.6.1`(Kafka 3.6)에 kafka-clients 4.4.0 으로 gate 의 발행이 닿는 것(토픽 오프셋 증가)과 hub 의 소비·오프셋 커밋(1건)까지만 확인했다 — 그 이상은 아래 기존 결함에 막힌다.
- **발견 — 이 PR 에서 고치지 않은 기존 결함**(플랜 §8): Kafka 를 켠 구성이 1.x 에서 동작하지 않는다. ① registry — `KafkaProducerConfig` 의 `KafkaTransactionManager` 빈 때문에 Boot 가 JPA `transactionManager` 를 만들지 않는다. 사용자 조회가 500(`No bean named 'transactionManager'`)이고 아웃박스 릴레이는 트랜잭션 없이 갱신 쿼리를 불러 500ms 마다 실패한다. Kafka 를 켠 스모크는 Boot 3.5 로 만든 jar 와 이 PR 의 jar 가 **같은 자리에서 같게**(36 ✅ 1 ❌) 멈춘다. ② relay — 기동하지 못한다. 설정 키는 `idem.relay.datasource.hub/registry/gate` 로 개명됐는데 코드는 `…ido/qim/qsign` 을 읽는다(Boot 3.5 jar 도 같은 오류). 값을 맞춰 주면 Boot 4 에서는 뜨지만 ShedLock `LockProvider` 빈이 둘이라 릴레이 작업이 전부 실패하고, Boot 3.5 jar 는 `entityManagerFactory` 가 없어 그 전에 멈춘다. ③ gate — 아웃박스 행 1건이 PENDING 에 머문 채 `idem.gate.auth.events` 의 오프셋이 초당 2쯤씩 늘었다(두 jar 모두) — 같은 행을 되풀이해 보내는 것으로 보인다(원인은 보지 않았다). 셋 다 컨텍스트를 띄우는 테스트·브로커를 쓰는 테스트가 없어 드러나지 않았다. 설치본(compose)과 차트 기본값은 Kafka 없이 돌아 영향이 없다.
- **하지 않은 것**: Jackson 3 패키지 이행(PR-2.0-1b) · `RestTemplate` 사용 중단 경고 정리(Framework 7 이 제거 예정으로 표시했다 — `RestClient` 이행은 따로) · ShedLock 7·networknt 3·jjwt 0.13 올림 · Redisson `redisson-spring-data-42`(아직 없다 — 4.8.0 이 `-41` 을 가져오고 IT 는 통과) · MariaDB 에서의 Flyway 12·Hibernate 7(테스트가 PostgreSQL 뿐이다) · 매뉴얼의 플랫폼 표기(1.2.0 을 설명하는 문서라 2.0 동결 때 고친다 — D15) · OWASP Dependency-Check 는 NVD API 키가 CI 에만 있어 PR 에서 수동 실행한다.
- **CI**: PR #299 run 47490454109(커밋 `501916a`) — **잡 18개 성공**(Build & Unit Test · 문서 정합성 · 프런트엔드 두 벌 · Helm Lint · `k6 Smoke Test`(설치본 스모크·hub prod 프로파일·복구 리허설) · Docker Build Check 9종 · **K8s 실배포 리허설** · 오프라인 설치본), 3개 건너뜀. 새 경로 필터로 K8s 리허설이 PR 에서 돌았다. **OWASP 수동 실행 run 47490458000 은 끝내지 못했다** — NVD 캐시가 없어(7일 안 쓰면 지워진다) 첫 전체 동기화를 하다가 Gradle JVM 의 기본 힙 512 MiB 가 바닥나 5분 만에 멈췄다("JVM garbage collector is thrashing", 그 사이 NVD API 재시도 200회). 워크플로의 그 단계에만 힙 3g 를 주고 다시 돌린다 — 결과는 플랜 §9.

## [1.2.0] — 2026-12-05

1.1.7 뒤의 **Keycloak 24.0 → 26.8.2** 와 그 리허설이 드러낸 후속을 묶은 릴리스다(플랜 §5.5 — 설치본의 Keycloak 환경변수 계약이 바뀌므로 마이너): PR-1.2-1 #292 설치본 계약(hostname v2·`KC_PROXY_HEADERS`·`KC_BOOTSTRAP_ADMIN_*`·프로브 9000) · PR-1.2-2 #293 26.8.2 의 관리 API 강화 2건 대응과 이미지 태그 패치 고정 · PR-1.2-3b #294 `snappy-java` 1.1.10.12(앱 이미지 8종의 HIGH 2건) · PR-1.2-3a #295 설치 realm 정리 — **비밀번호가 공개된 기본 계정 제거**(1.0.0 ~ 1.1.7 의 설치본에 들어 있었다)·표시 이름 Idem·한국어 로그인 화면·`sslRequired=external` · PR-1.2-3 #296 보수 창·연동기관 공지와 compose 컨테이너 리허설. Idem 의 API·DB 스키마 변경은 없다(Keycloak 스키마는 Keycloak 이 첫 기동에서 올린다). **이 판은 Keycloak 을 쓰는 마지막 판이고 체크포인트다** — GS 신청은 보류됐고(2026-12-01) 2.0 에서 Keycloak 을 뺀다(아래 "방향", `wiki/adr/ADR-016-own-oidc-provider.md`). 시험 대상으로 낸 판이 아니다.

### 1.2.0 업그레이드 메모 (1.1.x → 1.2)

> **이 절차를 쓸 설치본은 없다**(2026-12-05 확인 — 설치한 곳이 없다, `docs/execution-plan.md` §8 D14). 절차와 측정값은 기록으로 남긴다. 2.0 은 새 설치만 지원하고 이 절차·스크립트는 2.0 에서 지운다.

0. **보수 창 전에** — 연동기관 공지(3영업일 전·당일, 문안은 `docs/sso-agency-operations-guide.md` §6.2), 1.2 이미지 미리 준비(창 안에서 빌드하지 않는다), 백업 유효성 검증. 창은 30분을 권한다(컨테이너 리허설: 정지부터 스크립트까지 68초, 되돌리기 71초 — PR-1.2-3). 1. **백업**(`scripts/ops/backup.sh`) — Keycloak 26 의 스키마·모델 마이그레이션은 되돌릴 수 없다. 2. 앱·Keycloak 정지 → 1.2 설치본(compose·`install.env.example` 의 Keycloak 변수 계약, PR-1.2-1) 으로 교체 → 기동(Keycloak 첫 기동에서 자동 마이그레이션, 샌드박스 12초). 3. **`scripts/upgrade/keycloak-realm-1.2.sh`** 를 한 번 실행 — Keycloak 26.8.2 의 관리 API 조건을 맞추고, **1.1.x 까지의 realm import 가 넣은 기본 시험 계정 `poc-testuser`(비밀번호가 저장소에 공개돼 있다)를 비활성화**하고, 표시 이름·한국어 로그인 화면·자리표시자 인증 제공자를 정리한다(PR-1.2-3a; 삭제는 `TEST_USER_ACTION=delete`, `sslRequired` 는 `SSL_REQUIRED=external` 을 줄 때만 바꾼다). 4. 설치본 스모크(④ 가 그 계정으로 로그인되지 않는지도 본다). Keycloak 세션은 전부 사라진다(기관 RP 사용자 재로그인, `refresh_token` 은 `invalid_grant`, Back-Channel Logout 은 오지 않는다; hub 의 FE 세션·관리자 세션은 남고, 창 직전의 Handoff 티켓은 60초 수명이라 만료). 기관 설정(issuer·client·JWKS)은 그대로다. 새 로그인부터 `sid` 는 24자 문자열(UUID 아님), client secret 은 다음 회전부터 86자. 되돌리기 = 백업 복구 + 이전 이미지·설치본(이미지 태그만 되돌리지 않는다). 절차 전문은 설치 매뉴얼 §5.

- **SDK**: `idem-sdk-java 1.2.0` — 코드 변경 없음.
- **검증**: 1.2.0 코드 상태의 CI — #296 머지 뒤 main run 47471526933(잡 21개 성공, 앱 이미지 10종 Trivy 0건)과 이 버전 커밋 PR 의 CI(차트·스크립트 경로가 바뀌어 K8s 리허설·오프라인 설치본까지 전체). 로컬 전체 테스트(2026-12-05, Docker — `test` + `integrationTest`): **1,954건 실패 0** — 단위 1,879(hub 727·common 457·registry 232·gate 137·tenant-sample 88·authz 70·SDK 40·KR hub 35·nice-oacx 30·KR registry 29·anyid 18·relay 10·mock-auth 6) + Testcontainers `integrationTest` 75(hub 65·gate 3·KR hub 7). tenant-sample 의 E2E 10건은 건너뜀으로 집계된다.
- **하지 않은 것**: 사용자 환경 리허설(제품 Dockerfile 의 빌더 단계로 만든 이미지 그대로의 1회 — 샌드박스 컨테이너 리허설은 호스트에서 만든 jar 를 얹은 대역 이미지였다) — D14 로 하지 않는다 · 시험 항목표의 실행 결과 열과 형상 관리 대장의 1.2.0 재인용 — D15 로 하지 않는다(그 문서들의 수치는 1.1.7 과 1.2 의 PR 별 기록에 머문다) · OWASP Dependency-Check — 2026-11 에 NVD API 장애로 네 번 실패해 1.2 기간의 결과가 없다.

### 방향 — 1.2 는 Keycloak 을 쓰는 마지막 판 (2026-12-05 결정, 문서만)

- **무엇**: Keycloak 을 2.0 에서 빼고 gate 를 발급 엔진으로 만든다(`wiki/adr/ADR-016-own-oidc-provider.md` — ADR-014 대체). GS 신청은 보류, SAML 은 2.1 이후, 2.0 은 새 설치만 지원한다(이관·호환 없음 — 설치한 곳이 없다). 결정 표 `docs/execution-plan.md` §8 D11~D15, 순서 `docs/post-1.0-plan.md` §0.2·§6.
- **1.2 에 닿는 것**: 1.2.0 은 체크포인트다. 사용자 환경 리허설은 하지 않는다. Keycloak 중계 로그인(`provider=broker:keycloak`, 시험 항목 D-19)은 1.2 설치본에서 **제공하지 않는다** — 켜는 변수가 설치본에 없고 덧파일로 켜도 브라우저가 Keycloak 내부 주소로 보내진다(`docs/analysis/keycloak-26-assessment.md` §10.5). 고치지 않는다 — 2.0 에서 Keycloak 과 함께 없어진다. Keycloak 태그 digest 고정·`sslRequired`·업그레이드 스크립트 기본값은 지금 상태로 둔다.
- **작업 방식**: 2.0 개발 동안 GS 증적 문서(시험 항목표의 실행 결과 열·형상 관리 대장·월간 취약점 점검 문서)는 갱신하지 않고 2.0 동결 때 한 번에 다시 만든다. CI·테스트·이 CHANGELOG·ADR 은 그대로.
- 제품 코드·설정·API·DB 변경 없음.

### 1.2 · PR-1.2-3 — 업그레이드 절차의 남은 몫: 보수 창·연동기관 공지 + compose 컨테이너 리허설 (2026-11-14, 플랜 §5.5 #3)

- **무엇**: 플랜 §5.5 #3 의 남은 몫(운영 가이드의 보수 창 공지 문안·기관 RP 재로그인 안내, 결정 사항 3 "공지 방식")을 채웠다. 근거로 삼을 수치를 얻으려고, 지금까지 "사용자 환경 몫" 으로 남겨 둔 **compose 컨테이너 리허설**을 작업 환경의 Docker 로 돌렸다. 제품 코드·설정·API·DB 변경 없음 — 문서와 프로브 하나.
- **compose 컨테이너 리허설**(2026-11-14, `compose.install.yml` 을 고치지 않고 컨테이너 8개 — `docs/analysis/keycloak-26-assessment.md` §10): 1.1.7 새 설치(기동 55초, 스모크 72 ✅) → 설치 매뉴얼 §5 의 업그레이드(정지 10~11초 · 기동 55~60초 · 스크립트 1~3초, 3회 — 스모크 **76 ✅**·SLO 13/13, 앱 재기동 없음) → 되돌리기(정지 13초 · 복구 3초 · 기동 55초 — 스모크 72 ✅) → 1.2 새 설치(기동 62초, 스모크 76 ✅·SLO 13/13). Keycloak(24.0.5·26.8.2)·PostgreSQL·Redis 는 공식 이미지다(26.8.2 의 digest 는 CI 가 받은 것과 같다). **앱 이미지는 제품 Dockerfile 의 런타임 단계에 호스트에서 만든 jar 를 넣은 것**이다 — 이미지 안의 Gradle·npm 빌드와 `apk upgrade` 는 이 환경에서 돌릴 수 없었다(Alpine 패키지 저장소가 망 정책에 막혀 있다; CI 의 Docker Build Check 가 본다).
- **리허설이 확인한 것**: compose 의 헬스체크·기동 순서가 Keycloak 26 의 첫 기동(augmentation 17.7초 + DB·모델 마이그레이션)을 기다려 준다 · `keycloak-data` 볼륨을 그대로 둔 채 이미지를 바꿔도 걸리는 것이 없다 · 스크립트 전에는 1.1.x 의 기본 계정으로 여전히 로그인되고 뒤에는 거부된다 · 되돌리면(백업 복구) 그 계정이 다시 살아나고 Keycloak 24 에서 스크립트로 다시 막힌다 · `sslRequired=external` 인 1.2 새 설치가 compose 배치(http 공개 주소)에서 그대로 돈다 · 메모리는 1.1.7 묶음 약 3.8 GiB → 1.2 묶음 약 3.0 GiB(Keycloak 1.35 → 0.66 GiB).
- **연동기관이 겪는 것(측정)**: Keycloak 로그인 세션 유실(authorize 는 로그인 화면) · `refresh_token` 400 `invalid_grant` · 만료 전 `access_token` 의 userinfo 401 · **Back-Channel Logout 은 오지 않는다** · 옛 `id_token_hint` 의 RP-Initiated Logout 은 정상(302) · Discovery 26개 항목과 JWKS 의 kid·공개키는 **그대로**(기관 설정 변경 없음) · 기존 client secret(32자)은 유효하고 새로 회전하면 86자 · `sid` 는 36자 UUID → 24자 문자열 · hub 의 FE 세션과 관리자 세션은 유지(업그레이드 전 쿠키로 확인) · 창 직전의 Handoff 티켓(수명 60초)은 만료 · 서비스 중단은 gate 30초·Keycloak 42초·hub 57초. 26 부터는 Keycloak 만 재기동해도 세션이 남는다(컨테이너 재기동 8초 뒤 SSO 확인).
- **보수 창(결정 사항 3)**: **30분 창, 업무 시간 밖, 연동기관 공지는 3영업일 전과 당일**. 1.2 이미지는 창 전에 만든다 — 다른 디렉터리에서 `IDEM_VERSION=1.2.0 docker compose --env-file <운영 중인 install.env> -f infra/docker/compose.install.yml build`(셸 변수가 `install.env` 를 덮는 것을 확인), 창에서는 `up -d --no-build`. 창 안에서 빌드하면 모듈당 2~5분이 중단에 더해진다.
- **문서**: 설치 매뉴얼 §5 에 "0. 보수 창 전에"(공지·이미지 준비·백업 검증·창 길이)와 컨테이너 수치, §3.1 소요 시간, §8 · `docs/sso-agency-operations-guide.md` §6.2 — 기관 앱이 겪는 것과 할 일 표 + **공지 예문** · `docs/sso-im-operations-manual.md` §2.4(신규) — 운영기관의 창 앞뒤 순서 · 영향 평가 §10(신규). 설치 매뉴얼의 "Handoff 티켓은 그대로" 는 틀린 표현이라 고쳤다 — 티켓은 60초라 창 동안 만료되고, 남는 것은 FE 세션이다.
- **Keycloak 중계 로그인(D-19)을 compose 배치로 — 3c 의 근거**: 설치본에는 이 경로를 켜는 변수(`IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS`)가 compose·`install.env.example`·Helm 어디에도 없다. 덧파일로 켜서 프로브를 돌리면 세 번째 홉이 `http://keycloak:8080/…`(compose 내부 이름)라 브라우저 자리에서 끊긴다(판정 1/5). `scripts/dev/broker-login-probe.py` 는 닿지 않는 홉을 예외 대신 `ERR <주소>` 와 실패 판정으로 알리게 고쳤다. 고칠지 문서로 한정할지는 여전히 결정 사항이다(플랜 §5.5 3c).
- **#295 머지 뒤 main**(run 43602699845, main `42d818b`): 잡 21개 성공. Trivy 이미지 10종 **0건**(앱 8종 OS 0·jar 0, 콘솔 2종 0), 서드파티는 그대로(`postgres:16-alpine` gosu 26, `keycloak:26.8.2` jar 1 guava, `redis:7.2-alpine` 0). **OWASP 는 또 끝내지 못했다** — main 수동 실행 run 43604343408 이 이번에는 NVD API **522** 로 2분 28초 만에 멈췄다(11-13 의 503 세 번에 이어 네 번째, 결과 없음).
- **돌리지 못한 것**: 제품 이미지 그대로(빌더 단계·`apk upgrade` 포함)의 compose 1회 — 사용자 환경 리허설 몫으로 남는다. 운영 규모 DB 의 백업·마이그레이션 시간(리허설 DB 는 17 MB).
- **검증**: 고친 프로브의 정상 경로 — 호스트 프로세스 스택(Keycloak 26.8.2 배포본·부트 jar, 새 설치)에서 스모크 76 ✅·SLO 13/13·D-19 **7/7**. `docs-lint` OK, hub `NamingGuardTest` 통과. **CI**: PR #296 run 43606689506(커밋 `fcfd134`) — 잡 16개 성공(Build & Unit Test · 문서 정합성 · 프런트엔드 두 벌 · Helm Lint · `k6 Smoke Test` · Docker Build Check 9종). K8s 리허설·오프라인 설치본 잡은 차트·설치 스크립트 변경이 없어 건너뛰었다.

### 1.2 · PR-1.2-3a — 설치 realm 정리: 기본 시험 계정 제거(보안) · 표시 이름 Idem · 한국어 로그인 화면 · IT 의 PostgreSQL 16 (2026-11-13, 플랜 §5.5 3a)

- **무엇(보안)**: 1.0.0 ~ 1.1.7 의 설치본(compose)과 Helm 차트가 import 하는 `realm-export.json` 에 시험 계정 `poc-testuser` 가 들어 있었고, 그 비밀번호가 저장소에 평문으로 있었다 — **모든 설치에 같은 비밀번호의 기본 계정**이다. 표준 로그인 화면(gate 프런트 → Keycloak)에서 이 계정으로 로그인하면 OIDC_RP 서비스에 인증된 사용자로 들어간다 — 서비스 정책으로 사용자를 좁히지 않았다면 hub 판정도 `idem_state=APPROVED` 다(D-8 프로브·k6 12 가 그 계정으로 돌았다). 같은 파일에 옛 제품명 표시 이름("OnePass 통합인증")·영어 로그인 화면·자리표시자 client id 로 켜진 "카카오 로그인" 버튼·`sslRequired: none` 이 있었다(`docs/analysis/keycloak-26-assessment.md` §8.6 #1~#5 → §9). 제품 코드·API·DB 변경 없음 — realm import·업그레이드 스크립트·시험 도구·스모크·`docs-lint`.
- **이미 설치한 곳(1.0.0 ~ 1.1.7)에서 할 일**: `scripts/upgrade/keycloak-realm-1.2.sh` 를 한 번 돌린다 — **Keycloak 24 에 머문 1.1.x 설치본에서도 돈다**(26.8.2 용 ①~③ 은 건너뛰고 정리만 한다). 스크립트 없이 하려면 Keycloak 관리 콘솔 → realm `idem` → Users 에서 `poc-testuser` 를 지운다. 이미 있는 realm 은 import 를 다시 읽지 않으므로 **설치본만 올려서는 계정이 남는다**(리허설: 1.1.7 → 1.2 로 올린 뒤에도 스크립트 전에는 그 계정으로 로그인됐다). 정리 전에 받은 백업을 복구하면 계정도 되살아난다 — 복구 뒤 스크립트를 다시 돌린다. realm 의 로그인 이벤트 저장은 기본으로 꺼져 있다 — 그 계정의 살아 있는 세션은 Keycloak 관리 콘솔의 그 사용자 Sessions 에서 보고, 스크립트는 비활성화하면서 그 세션을 끊는다.
- **수정 — 새 설치**(`infra/docker/keycloak/realm-export.json` = `infra/helm/idem/files/realm-export.json`): 사람 계정을 뺐다(남는 것은 서비스 계정 둘) · `displayName` "Idem 통합인증" · 국제화 켬(`ko` 기본, `en`) — 로그인 화면이 한국어로 뜨고 브라우저 언어가 영어면 영어 · `social-kakao` 기본 비활성(나머지 셋과 같다 — 실제 client id·secret 을 넣은 뒤 켠다) · `sslRequired` `none` → **`external`** · 내부 client 이름·설명과 역할 설명의 옛 이름(Q-Sign·IdO·OnePass) 정리.
- **`sslRequired=external` 이 뜻하는 것**(샌드박스에서 경우별로 확인, 평가 문서 §9.2): 공개 주소(`IDEM_PUBLIC_URL_GATE`)가 **https** 면 전부 통과한다 — 운영 설치는 종전과 같다. 공개 주소가 **http** 일 때 Keycloak 은 **gate 에 연결한 상대의 주소**를 본다(gate 프록시가 `X-Forwarded-For` 를 자기가 받은 연결의 주소로 쓴다): 루프백·사설 대역(10/8·172.16/12·192.168/16)이면 통과하고, 그 밖(공인 IP·100.64/10)이면 로그인 화면 대신 "HTTPS 필요"(400), 토큰 엔드포인트는 403 이다. 설치본 compose 는 앱 포트를 127.0.0.1 에만 열어 바깥 접속이 항상 리버스 프록시를 거치므로 http 공개 주소로도 통과한다 — **TLS 를 강제하는 장치가 아니라, 프록시 없이 평문으로 직접 노출된 접속을 막는 안전망**이다(Keycloak 의 새 realm 기본값). 걸리는 배치는 gate 포트를 바깥에 직접 연 http 설치와, http 공개 주소에 파드 대역이 사설 대역이 아닌 클러스터다 — 풀려면 `SSL_REQUIRED=none scripts/upgrade/keycloak-realm-1.2.sh`(설치 매뉴얼 §4). 기존 realm 의 값은 스크립트가 바꾸지 않는다(알리기만 한다 — `SSL_REQUIRED=external` 을 주면 맞춘다).
- **수정 — 기존 realm**: `keycloak-realm-1.2.sh` 에 ④~⑦ — ④ `poc-testuser` 비활성화 + 세션 종료(기본; `TEST_USER_ACTION=delete` 로 삭제, `keep` 은 경고만) ⑤ 표시 이름이 옛 기본값 그대로일 때만 Idem 으로, 국제화가 꺼져 있을 때만 켠다 ⑥ 자리표시자 client id 인 채 켜진 인증 제공자를 끈다 ⑦ `sslRequired` 를 알린다. 운영자가 바꿔 둔 값은 건드리지 않고, 보낸 항목만 바뀐다(26.8.2 realm 의 131개 항목 가운데 4개). 멱등. `REALM_CLEANUP=0` 으로 건너뛴다.
- **시험 도구 — 시험 사용자를 그때 만들고 지운다**: `scripts/dev/kc-test-user.py`(새 파일, 표준 라이브러리 — `create`·`delete`·`status`, 무작위 비밀번호는 0600 파일로, 이미 있는 계정은 `--reset` 없이는 건드리지 않는다) · `slo-probe.py`·`broker-login-probe.py` 는 `KC_ADMIN_*` 만 주면 임시 사용자(`idem-probe-<난수>`)를 만들어 쓰고 끝나면 지운다(`OIDC_USER` + `OIDC_PASSWORD` 를 주면 그 사용자로) · `scripts/perf/run-k6.sh` 도 같다(`idem-perf-<시각>`) · k6 `12-oidc-token.js` 는 자격이 없으면 `setup()` 에서 멈춘다(기본 사용자 이름을 없앴다).
- **회귀 방지**: ① `docs-lint` **R 규칙** — realm import 두 벌이 같고, 사람 계정·`credentials` 가 없고, client `secret` 은 `${VAR}` 자리표시자뿐이고, 자리표시자 client id 의 인증 제공자가 꺼져 있고, `sslRequired` 가 none 이 아니고, 옛 이름이 없다(종전 파일에 돌리면 12건). pre-commit 훅이 `realm-export.json` 에서도 돈다. ② 설치본 스모크 ④ 에 둘 — 종전 기본 계정과 공개된 비밀번호로 로그인을 시도해 거부되는지(통하면 실패하고 스크립트를 안내한다), 로그인 화면에 옛 제품명이 없는지. 스모크는 **74 → 76 ✅**.
- **IT 의 PostgreSQL 판**(#294 가 적은 후속): hub(KR hub 포함)·gate·샘플 E2E 의 Testcontainers 기반을 `postgres:15-alpine` → **`16-alpine`** 으로 — 설치본·CI 스모크·registry IT 와 같은 판(네 파일; 저장소의 PostgreSQL 이미지 참조 17곳이 전부 16).
- **검증(샌드박스 실스택, 2026-11-13 — PostgreSQL 16·Redis·Keycloak 배포본·부트 jar; 평가 문서 §9.3)**: ① 새 설치(정리한 import, 26.8.2) — realm import 를 포함한 Keycloak 기동 21초·앱 넷 30초, 스모크 **76 ✅**, D-8 SLO 프로브 13/13·D-19 프로브 7/7(둘 다 임시 사용자), 스크립트는 바꿀 곳 0, realm 사용자는 서비스 계정 둘뿐 ② #293 리허설에서 올려 둔 realm — 스크립트가 계정 비활성·realm 항목 4개·카카오 제공자 끔, 다시 돌리면 0곳; 종전 계정 로그인 거부, 임시 사용자로 SLO 13/13·D-19 7/7·k6 12 드라이런 통과, 임시 사용자 잔여 0 ③ **1.1.7 + Keycloak 24.0.5 그대로** — ①~③ 건너뛰고 ④~⑥ 적용, 1.1.7 앱에서 종전 계정 거부·SLO 13/13 ④ **1.1.7 + 24.0.5 → 26.8.2**(스크립트 한 번) — 스크립트 전에는 종전 계정으로 로그인된다, 뒤에는 거부·스모크 통과·SLO 13/13(업그레이드 전에 만든 기관) ⑤ 로그인 화면(Chromium) — 제목 "Idem 통합인증에 로그인", 한국어 라벨, 소셜 버튼 없음, 언어 선택(한국어·영어) ⑥ 스모크의 새 검사 둘은 계정을 다시 켜거나 표시 이름을 되돌리면 의도한 문구로 실패한다.
- **검증(테스트·CI)**: `./gradlew test integrationTest --continue`(Docker) — **1,954건, 실패 0**(15분 19초; 건너뜀 10 = 샘플 모듈의 `@Disabled` E2E). Testcontainers 통합 테스트 25 클래스 106건이 전부 `postgres:16-alpine`·`redis:7-alpine` 에서 돌았다(테스트 결과에 찍힌 이미지 이름으로 확인 — 15 는 0회). 바뀐 스크립트·realm import 는 hub `NamingGuardTest`(옛 런타임 식별자)와 `docs-lint`(R 규칙 포함)를 통과한다. **CI**: PR #295 run 43373581172(커밋 `268c8df`) — 잡 17개 성공: Build & Unit Test · 문서 정합성(R 규칙) · 프런트엔드 두 벌 · Helm Lint · `k6 Smoke Test`(컨테이너 Keycloak 26.8.2 의 realm import — 스모크 **76 ✅**, 새 검사 둘 통과 → 백업·복구 → 운영 DB 복구 리허설 → k6 11/11) · Docker Build Check 9종 · **`K8s 실배포 리허설`**(Helm 의 realm import, 공개 주소 https + `sslRequired=external` — TLS Ingress 로 스모크 76 ✅, 합계 303초). 오프라인 설치본 잡은 번들 스크립트·compose 설치본·CI 정의 변경이 없어 건너뛰었다. 첫 시도에서 `Docker Build Check (idem-hub kr)` 한 잡이 GitHub Actions 캐시 내보내기 오류(`error writing layer blob: not_found` — 이미지 빌드는 끝난 뒤)로 실패해 실패한 잡만 다시 돌렸다(2차 통과). 이 PR 의 변경과 무관한 러너 쪽 오류다.
- **결정 사항(사용자)**: ⓐ 새 설치의 `sslRequired` 기본을 `external` 로 둔다(위 — https 공개 주소·프록시 뒤 설치는 종전과 같고, 평문으로 직접 노출된 접속만 막힌다) ⓑ 업그레이드 스크립트의 기본 동작은 계정 **비활성화**다(되돌릴 수 있다; 삭제는 `TEST_USER_ACTION=delete`) ⓒ 1.1.x 에 패치 릴리스를 따로 낼지 — 이미 설치한 곳의 조치는 스크립트·관리 콘솔로 끝나고 시험 대상은 1.2 라, 내지 않는 것을 권한다.

### 1.2 · PR-1.2-3b — `snappy-java` 1.1.10.12(보안 패치) · 압축 코덱 가드 · 로컬 IT 전량 실행 (2026-11-13, 플랜 §5.5 3b)

- **무엇**: main run 43160969761(11-12)·43353550972(11-13)의 Trivy 가 앱 이미지 8종에 `org.xerial.snappy:snappy-java 1.1.10.5` HIGH 2건을 보였다(CVE-2026-108106 해제 때 입력이 적어 온 길이대로 메모리를 잡음, CVE-2026-93451 잘못된 압축 입력의 버퍼 넘침 — 수정판 1.1.10.9). kafka-clients 3.9.2 의 전이 의존성이고 Spring Boot BOM 에 속성이 없다 → 루트 `build.gradle.kts` 의 `dependencyManagement` 에 **`org.xerial.snappy:snappy-java:1.1.10.12`**(1.1.2 의 lz4-java 포크와 같은 방식). 제품 코드·설정·API·DB 변경 없음 — 부트 jar 8종의 `BOOT-INF/lib` 에서 `snappy-java-1.1.10.5.jar` 가 `1.1.10.12.jar` 로 바뀔 뿐이다.
- **왜 1.1.10.9 가 아니라 1.1.10.12 인가** — Maven Central 의 판별 소스 jar 를 직접 대조했다(1.1.10.5 → 9 → 10 → 11 → 12):
  - 1.1.10.9: Trivy 가 든 2건의 수정 + **musl 네이티브**(`Linux/x86_64-musl`) 추가.
  - 1.1.10.10: kafka-clients 가 배치를 풀 때 쓰는 **`SnappyInputStream`** 보강 — 청크 헤더가 적어 온 크기만큼 한 번에 잡던 버퍼를 데이터가 오는 만큼 늘리고, 이어 붙인 스트림 헤더를 재귀 대신 반복으로 건너뛴다. `SnappyFramedInputStream` 의 버퍼 이중 반납도 여기서 고쳤다. Trivy DB(11-13)에는 아직 이 판에서 고친 것의 CVE 가 없다(전 심각도로 보면 1.1.10.5 에 MEDIUM 1건 CVE-2026-116590 이 더 있고 그것도 1.1.10.9 에서 고쳐졌다; 1.1.10.9 ~ 12 는 0건).
  - 1.1.10.11·12: 그 보강이 만든 회귀 2건 수정(`Snappy.compress(ByteBuffer, ByteBuffer)` 출력 공간 검사, `SnappyOutputStream` 블록 헤더 크기).
  - Linux x86_64 네이티브 라이브러리는 1.1.10.5 ~ 12 가 바이트 단위로 같다(sha256 대조) — 고친 것은 Java 쪽이다.
- **런타임 이미지에서 본 것**(Docker, 앱 이미지의 기반 `eclipse-temurin:21-jre-alpine` — musl, uid 1001): kafka-clients 의 코덱 5종으로 레코드 배치를 만들어 다시 읽었다. 종전 1.1.10.5 는 **snappy 가 아예 동작하지 않았다**(`UnsatisfiedLinkError … ld-linux-x86-64.so.2` — glibc 용 네이티브뿐), 1.1.10.12 는 통과(`Linux/x86_64-musl`). none·gzip·lz4(JNI)·zstd 는 두 판 모두 통과. Idem 의 프로듀서는 전부 lz4 라 드러나지 않았을 뿐, 지금까지의 이미지는 snappy 로 압축된 배치를 받으면 풀지 못했다 — 이번 올림으로 풀린다. 호스트(glibc) JVM 에서는 두 판 모두 통과하고 압축 결과도 같다.
- **가드 — `idem-common` `KafkaCompressionCodecTest`(7)**: ① kafka-clients 의 레코드 배치(500건·약 150KB)를 코덱 5종으로 만들고 새 버퍼에서 읽어 CRC·내용 일치 — 덮어쓴 코덱 jar(lz4-java 포크·snappy-java)가 kafka-clients 와 맞물리는지 본다. lz4 덮어쓰기(1.1.2)는 지금까지 자동 검증이 없었다(임베디드 Kafka 테스트가 없다). ② 두 jar 의 `Bundle-Version` 이 수정판 이상(snappy-java ≥ 1.1.10.10, lz4-java ≥ 1.11.4) — Spring Boot 를 올리며 덮어쓰기 줄을 지웠을 때 kafka-clients 가 끌고 오는 판이 낮으면 **PR 단계에서** 실패한다(이미지 스캔은 main 머지 뒤에만 돈다). 덮어쓰기 줄을 빼고 돌려 실패(1.1.10.5 < 1.1.10.10)를 확인했다.
- **스캔(머지 전 확인)**: CI 와 같은 Trivy v0.76.1(DB 2026-11-13)·같은 옵션(`CRITICAL,HIGH`·`ignore-unfixed`·`.trivyignore`)으로 부트 jar 를 긁었다 — 이 브랜치의 8종 **0건**, 대조군인 1.1.7 부트 jar 4종은 2건씩(CI 와 같은 CVE). 이미지 단위 결과는 머지 뒤 main run 이 낸다.
- **로컬 IT 전량 실행 — #293 이 돌리지 못한 것**: 이 PR 을 만든 환경에 Docker 데몬이 생겼다(29.9.2 — Docker Hub 는 429 라 `mirror.gcr.io` 에서 받아 태그). `./gradlew test integrationTest --continue` — **1,954건, 실패 0**(15분 42초; 건너뜀 10 = 샘플 모듈의 `@Disabled` E2E). Testcontainers(PostgreSQL 15·16, Redis 7) 통합 테스트 **25 클래스 106건**: hub `integrationTest` 18 클래스 65(#293 이 바꾼 `KeycloakAdminClient` 를 쓰는 `OidcRpProvisioningIntegrationTest` 3·`ServiceApprovalIntegrationTest` 1 포함) · gate `integrationTest` 1 클래스 3 · KR hub `integrationTest` 2 클래스 7 · registry 2 클래스 24 · KR registry 2 클래스 7. 지금까지의 "로컬 IT" 기록은 Testcontainers 대신 로컬 PG·Redis 로 돌린 것이었다 — 컨테이너로 전량을 돌린 것은 이번이 처음이다. 시험 항목표의 IT 행 18개에 적었다.
- **push 전 훅 수리**: `.githooks/pre-push` 는 `:idem-hub:integrationTest` 만 붙이고 있었다 — gate(1.1.4 G2-10)·KR hub 의 `integrationTest` 태스크는 훅도 CI 도 돌리지 않는 테스트였다(D-19 의 gate 쪽 증거 `AuthResultJpaPostgresIntegrationTest` 가 여기에 든다). 세 모듈 모두 붙인다(`docs/local-dev-workflow.md` §3).
- **#293 머지 뒤 main**(run 43353550972, main `de73363`): 잡 21개 성공 — **main 초록 복구**. Trivy: 앱 8종 snappy 2건씩(이 PR 이 메운다)·콘솔 2종 0, `postgres:16-alpine` OS 18 → **0**(상류 재빌드)·gosu 26, `redis:7.2-alpine` 0, `keycloak:26.8.2` OS 0 · jar 1(guava). 점검 문서 2회차 §8.
- **관찰 — Keycloak 패치 태그도 다시 밀린다**: 같은 `quay.io/keycloak/keycloak:26.8.2` 의 digest 가 하루 사이에 `sha256:723b1d6e…`(redhat 9.8) → `sha256:c68e286c…`(redhat 9.9)로 바뀌었다. Keycloak jar 479개는 이름·판이 같다(기반 이미지 갱신). #293 의 "패치 고정" 은 Keycloak 판을 고정할 뿐 이미지 내용을 고정하지 않는다 — digest 까지 고정할지는 결정 사항(`docs/analysis/keycloak-26-assessment.md` §8.3, 권고는 태그 고정 + digest 기록).
- **검증(CI)**: PR #294 run 43358013483(커밋 `f5253dd`) — 잡 16개 성공: Build & Unit Test(새 가드 포함) · 문서 정합성 · 프런트엔드 두 벌 · Helm Lint · `k6 Smoke Test`(설치본 스모크 → 백업·복구 → k6) · Docker Build Check 9종. K8s 리허설·오프라인 설치본은 차트·스크립트 변경이 없어 건너뛰었다. **OWASP 는 끝내지 못했다** — 수동 실행 run 43358073066 이 두 번 모두 NVD API 503 으로 분석 전에 멈췄다(결과 없음). 머지 뒤 main 에서 다시 돌린다.
- **관찰 — IT 의 PostgreSQL 판**: hub(와 그 기반을 쓰는 KR hub)·gate 의 IT 는 `postgres:15-alpine` 에서 돈다(설치본·CI 스모크·registry·KR registry IT 는 16). 실패는 없었지만 시험 대상과 판을 맞추는 편이 낫다 — 플랜 §5.5 에 후속으로 적었다(이 PR 에서 바꾸지 않았다; 16 으로 바꿔 돌린 실험은 75건 실패 0).

### 1.2 · PR-1.2-2 — Keycloak 26.8.2 대응(관리 API 강화 2건) · 이미지 태그 패치 고정 · 리허설 기록 (2026-11-12, 플랜 §5.5)

- **무엇이 깨졌나**: PR-1.2-1(#292) 머지 뒤 main run 43160969761 의 `k6 Smoke Test`·`K8s 실배포 리허설` 이 스모크 ③ 에서 실패 — `E-IDO-122 … Keycloak Admin GET …/clients → 401`. 롤링 태그 `keycloak:26.8` 이 PR 검증 때의 26.8.1 에서 **26.8.2** 로 넘어갔고, 26.8.2 는 관리 REST API 를 두 군데 조였다(샌드박스 재현 + 26.8.1 ↔ 26.8.2 소스 대조, `docs/analysis/keycloak-26-assessment.md` §8):
  1. **scope·audience 검사** — 관리 API 는 토큰에 client scope `kc-admin-api`(와 그 scope 가 넣는 audience `{공개 URL}/admin/realms/{realm}`)가 있어야 받는다. 마이그레이션·새 realm 설정은 이 scope 를 내장 client(`admin-cli`·`security-admin-console`)에만 붙인다 → Idem 의 서비스 계정 `idem-provisioner`(hub 프로비저닝)·`idem-session-manager`(gate 세션 종료)가 **401**.
  2. **protocol mapper 허용 목록** — `manage-realm` 이 없는 관리자는 realm 속성 `allowedProtocolMapperTypesForClientAdministrators` 에 적힌 mapper 종류만 다룰 수 있다(기본값 없음 = 전부 거부) → hub 가 기관 client 를 만들 때 넣는 mapper 둘 때문에 **새 기관 OIDC_RP 온보딩이 403**(이미 만든 client 의 갱신·secret 회전은 된다).
- **수정 — 새 설치**: `realm-export.json`(compose·Helm 두 벌)의 서비스 계정 client 둘에 `defaultClientScopes`(realm 기본 scope + `kc-admin-api`), realm `attributes` 에 hub 가 쓰는 mapper 두 종류(`oidc-usersessionmodel-note-mapper`·`oidc-hardcoded-claim-mapper`)만 허용. 서비스 계정에 `manage-realm` 을 주지 않는다(최소 권한 유지). 24.0.5 에서도 import 된다(모르는 scope 는 WARN 후 무시).
- **수정 — 기존 realm(업그레이드)**: `scripts/upgrade/keycloak-realm-1.2.sh` — Keycloak 관리자 계정으로 두 client 에 scope 를 붙이고 realm 속성에 mapper 두 종류를 더한다(있던 값 유지, 바뀌는 속성은 하나). 멱등이고, 서비스 계정 토큰으로 **실제 호출**(client 조회 · mapper 포함 시험 client 생성 → 삭제 · 사용자 조회)해 확인한다. 비밀은 출력하지 않는다.
- **hub·gate**: hub `KeycloakAdminClient` — 관리 API **401 이면 캐시한 서비스 계정 토큰을 버리고**(운영자가 고친 뒤 재기동·만료 대기 없이 다음 호출이 새 토큰으로) 오류 문구에 조치를 싣는다(콘솔의 E-IDO-122 문구·로그), **403** 에는 mapper 허용 목록 안내. gate `KeycloakLogoutService` — 401 에 같은 처리(캐시 폐기 + ERROR 로그 안내, hub 재시도 큐가 이어 받는다). 그 밖의 동작·API·DB 변경 없음.
- **이미지 태그 정책 변경**: `quay.io/keycloak/keycloak:26.8`(마이너 고정·패치 자동) → **`26.8.2`(패치 고정)** — compose 설치본·개발 compose 2종·Helm `keycloak.image.tag`·CI(스모크 `docker run`·`third-party-scan`·Helm 회귀)·문서. 패치 릴리스가 관리 API 의미를 바꿀 수 있음을 이번에 봤다 — 패치 올림은 한 PR 에서 CI(스모크·K8s 리허설·Trivy)를 거친다. `docs-lint` 에 **K 규칙**(compose.install.yml 의 태그가 단일 출처, 패치까지 X.Y.Z, 11곳 일치) — pre-commit 훅도 그 파일들에서 돈다.
- **회귀 방지**: 설치본 스모크 **④′** — gate 내부 세션 종료 API(`/api/v1/internal/session/logout`, 내부 서명)를 없는 세션 ID 로 불러 `idem-session-manager` 토큰이 Keycloak 관리 API 를 왕복하는지(204 `NOT_FOUND`), 서명 없는 호출이 401 인지 본다. ③ 은 그대로 `idem-provisioner` 의 client 생성(mapper 포함)을 본다. K8s 리허설도 ④′ 를 돈다(`IDEM_HUB_INTERNAL_SIG_SECRET` 전달). 단위 테스트 hub `KeycloakAdminClientTest`(+3)·gate `KeycloakLogoutServiceTest`(+1).
- **리허설(샌드박스 실스택, 2026-11-12 — PostgreSQL 16·Redis·Keycloak 배포본·부트 jar)**: ① 새 설치(26.8.2) — 스모크 74 ✅·D-8 SLO 프로브 13/13 ② 업그레이드(1.1.7 + Keycloak 24.0.5 → 26.8.2, 같은 DB) — 모델 마이그레이션 25.0.0 … 26.8.2, 업그레이드 전 세션 유실 확인, 스크립트 전 401(안내 문구) → 스크립트 1초 → **앱 재기동 없이** 새 기관 온보딩·스모크 74 ✅·SLO 13/13(업그레이드 전에 만든 기관의 32자 secret 그대로) ③ 롤백(백업 복구 + 24.0.5 + 1.1.7) — 스모크·SLO 통과. 26 으로 올라간 스키마에서 24 는 **오류 없이 뜨지만** 26 에서 로그인한 계정의 비밀번호 검증이 실패한다(argon2 재해시) — 되돌릴 때는 반드시 백업 복구. 상세·수치는 평가 문서 §8.
- **CI — `k6 설치` 수리**: 같은 날 `ubuntu-latest` 러너 이미지가 24.04 → **26.04** 로 넘어가 있었다(이미지 20261101). `gpg --no-default-keyring --keyring … --recv-keys` 가 keybox 형식 키링을 만들어 apt 가 k6 저장소 서명을 읽지 못했다(`NO_PUBKEY` → `k6: command not found`) — Keycloak 수정 뒤의 첫 PR run 43168960722 가 이 단계에서 멈췄다(그 앞의 설치본 스모크 ①~⑧c·④′·백업·운영 DB 복구는 통과). k6 를 **GitHub 릴리스 tarball v2.3.0 + sha256 고정**으로 받는다(직전까지 apt 가 깔던 판; apt·keyserver 의존 제거, 버전도 고정). 샌드박스에서 같은 명령으로 받아 체크섬 일치·`k6 스모크` 시나리오 11/11 확인.
- **검증(CI)**: PR #293 run 43171446108(커밋 `514ab14`, 러너 `ubuntu-26.04`) — 잡 전부 성공: Build & Unit Test · 문서 정합성(K 규칙) · 프런트엔드 두 벌 · Helm Lint · `k6 Smoke Test`(컨테이너 Keycloak 26.8.2: 설치본 스모크 ①~⑧c + ④′ → 백업·복구 → 운영 DB 복구 리허설 → k6(tarball v2.3.0) → hub prod 프로파일) · Docker Build Check 10종 · K8s 실배포 리허설 · 오프라인 설치본. **돌리지 못한 것**: 로컬 IT(Testcontainers) — 이 PR 을 만든 환경에 Docker 가 없다. hub 의 바뀐 클래스(`KeycloakAdminClient`)를 쓰는 IT 는 `OidcRpProvisioningIntegrationTest`·`ServiceApprovalIntegrationTest` 둘이고 2xx·500 응답만 다룬다(바뀐 것은 401·403 분기) — 1.2.0 버전 커밋 전에 Docker 가 있는 환경에서 로컬 IT 12건을 다시 돌린다.
- **Keycloak 중계 로그인(D-19) 재실행**: 26.8.2(올린 realm)에서 로그인 프런트 `provider=broker:keycloak` 7홉 끝-끝 통과(verify `APPROVED`, 재검증 409, gate `auth_result`·hub `handoff_audit`). 프로브를 저장소에 넣었다 — `scripts/dev/broker-login-probe.py`(7 단계 판정, `docs/local-dev-workflow.md` §8); 지난달 프로브는 저장소 밖에 있다가 사라졌다.
- **`third-party-scan` 26 첫 결과**(main `8ad3cbe` run 43160969761): `keycloak:26.8`(= 26.8.2, redhat 9.8) **OS 0 · jar 1**(HIGH — guava 33.6.0-jre CVE-2026-102554) ← 24.0 의 OS 22 + jar 77. 점검 문서 2회차 §8.
- **리허설이 드러낸 것(이 PR 에서 고치지 않았다 — 플랜 §5.5 의 3a·3b·3c)**: ① 설치 realm 의 시험 계정 `poc-testuser`(비밀번호가 저장소에 있는 기본 계정)·표시 이름 "OnePass 통합인증"·자리표시자 카카오 IdP 활성·영어 로그인 화면(평가 문서 §8.6) ② 같은 main run 의 Trivy 가 앱 이미지 8종에 `snappy-java 1.1.10.5` HIGH 2건을 새로 보였다(수정판 1.1.10.9 — 2회차 문서 §8) ③ Keycloak 중계 로그인의 인가 URL 이 Keycloak 내부 주소로 만들어져 설치본 배치에서는 브라우저가 닿지 않는다(기본 꺼진 기능, §8.6 #7).

### 1.2 · PR-1.2-1 — Keycloak 24.0 → 26.8 설치본 계약 (D9 결정 2026-10-29, 플랜 §5.5)

- **설치본 계약 변경(§4 규칙상 마이너 — 1.2)**: `infra/docker/compose.install.yml`·개발 compose 2종·CI 스모크·Helm 의 Keycloak 을 `quay.io/keycloak/keycloak:26.8`(마이너 고정)로. 26 에서 제거된 hostname v1·`proxy` 옵션을 v2 이름으로 — `KC_HOSTNAME_URL`→`KC_HOSTNAME`, `KC_HOSTNAME_ADMIN_URL`→`KC_HOSTNAME_ADMIN`, `KC_HOSTNAME_STRICT_HTTPS` 삭제, `KC_PROXY=edge`→`KC_PROXY_HEADERS=xforwarded`; `KEYCLOAK_ADMIN(_PASSWORD)`→`KC_BOOTSTRAP_ADMIN_USERNAME/PASSWORD`(임시 부트스트랩 관리자, 첫 기동·빈 DB 에만); `start-dev` 에 `KC_HTTP_HOST=0.0.0.0`(26.6 부터 기본 바인드가 localhost). **설치본 키 이름(`install.env`·Helm Secret 의 `KEYCLOAK_ADMIN_PASSWORD`)은 그대로** — 컨테이너 변수만 바뀐다. 개발 compose 의 Keycloak 헬스체크는 설치본과 같은 realm 엔드포인트 확인으로.
- Helm: 26 은 health/metrics 가 관리 포트 9000 — `containerPort 9000` 추가, startup/liveness 프로브 9000(readiness 는 `/realms/idem` 8080 그대로, Service 는 내보내지 않는다). CI `third-party-scan` 매트릭스·Helm 회귀 검사의 이미지 태그.
- Idem 코드 변경 없음(`docs/analysis/keycloak-26-assessment.md` §4). 문서: 설치 매뉴얼·`install.md`·`install-inputs.md`·제품 사양·README·내부 스펙·ADR-014·application.yml 주석.
- 업그레이드 절차(세션 유실·DB 백업·변수명 치환)는 PR-1.2-3, 리허설·`third-party-scan` 26 결과 기록·시험 항목표 재실행은 PR-1.2-2, 버전 커밋은 1.2.0. (PR-1.2-2 에서 태그를 `26.8.2` 로 고정했다 — 위.)

### D10 반영 · Spring Boot 4 는 2.0 — 억제 만료 2027-06-30 연장 (2026-10-29)

- `.trivyignore` 3건·`infra/owasp/suppressions.xml` 의 `until` 6건을 2027-01-31 → **2027-06-30** 으로(2회차 결정안 §5 → 2026-10-29 결정 (나)). 전제 조건은 `SpringAdvisoryGuardTest` 가 계속 막고, 매 회차 재확인한다. 코드 변경 없음.

## [1.1.7] — 2026-10-27

1.1.6 의 **보안 패치(프런트엔드) + CI 정의** 다(플랜 §4 — 기능 추가 없음, 제품 코드·설정·API·DB 변경 없음): PR-G2-22 #286 — 취약점 점검 2회차(`docs/certification/vulnerability-review-2026-11.md`)가 찾은 관리 콘솔 `vite` 7.3.7(lockfile), KR 포털 `dompurify` 3.4.17·`js-cookie` 3.0.7, KR 포털 빌더 Node 20(지원 종료) → 22; PR-G2-23 #287 — CI 액션 Node 24 세대·`trivy-action` v0.36.0 고정. 네 앱·SDK 의 코드는 1.1.6 과 같고(버전 문자열만), 바뀌는 이미지는 콘솔·KR 포털 둘(정적 번들)이다. 태그 `v1.1.7`.

### 1.1.7 업그레이드 메모

- **설정·API·DB 변경 없음, 제품 코드 변경 없음** — 바뀌는 것은 콘솔·KR 포털 이미지의 정적 번들(과 KR 포털 빌더)뿐이다. 설치본은 이미지 태그만 바꾼다(compose `IDEM_VERSION=1.1.7`, Helm `global.imageTag=1.1.7`); 네 앱 이미지는 내용이 1.1.6 과 같아 바꾸지 않아도 되지만 태그를 맞추는 쪽이 단순하다. 세션·DB 에 영향이 없어 롤링 교체로 충분하다.
- **왜 새 버전인가**: `v1.1.6` 태그의 KR 포털 Dockerfile 은 `node:20-alpine` 빌더·구 `yarn.lock`(dompurify 3.4.16·js-cookie 2.2.1)이라 그 태그로 만든 포털 이미지에는 수정이 없다 — 수정이 저장소에 있으므로 태그가 있어야 설치본(온라인 재빌드·오프라인 번들)이 따라간다. 콘솔의 `vite` 는 개발 서버 기능이라 산출 번들은 같다. CI 가 GHCR 에 올리는 `latest` 는 #286 머지 뒤 이미 패치본.
- **SDK**: `idem-sdk-java 1.1.7` — 코드 변경 없음.
- **검증**: 1.1.7 코드 상태의 CI(PR #287 최종 커밋 run 40466089318 — `ci.yml` 변경으로 전체: Build & Unit Test·프런트엔드 두 벌(Node 22)·k6 스모크 ①~⑧c + 백업·복구 + 운영 DB 복구 리허설·Docker Build Check 10종·K8s 리허설·오프라인 설치본·Helm lint·문서 정합성) + 시험 항목표 재인용(자동 74·수동 2; 로컬 IT 12건은 코드 변경이 없어 1.1.5 기록 그대로). 머지 뒤 main run 의 Trivy '후' 는 2회차 문서 §8.

### G2-23 · CI 액션 Node 24 세대 (2회차 문서 §3.5 후속)

- `.github/workflows/ci.yml`·`cd.yml` 의 GitHub Actions 를 현재 메이저로 — `actions/checkout` v4 → v7, `actions/cache`(+restore·save) v4 → v6, `actions/upload-artifact` v4 → v7 · `download-artifact` v4 → v8(같은 run 안의 아카이브 주고받기라 함께), `actions/setup-java` v4 → v6, `actions/setup-node` v4 → v7, `docker/build-push-action` v5 → v7 · `setup-buildx-action` v3 → v4 · `login-action` v3 → v4, `github/codeql-action/upload-sarif` v3 → v4, `dorny/paths-filter` v3 → v4, `azure/setup-helm` v4 → v5. 전부 `runs.using: node24` — 러너의 "Node.js 20 is deprecated" 경고가 사라진다. 우리가 넘기는 입력은 전부 새 판에도 있다(각 `action.yml` 대조).
- `aquasecurity/trivy-action` 을 `@master` 에서 **v0.36.0 으로 고정**하고 스캐너 `version: v0.76.1`(master 가 쓰던 판; v0.36.0 기본값은 v0.70.0)을 명시 — 재현성. `DOCKER_BUILD_RECORD_UPLOAD=false` 로 build-push v6+ 의 빌드 기록 아티팩트(run 당 10개)는 끈다. `helm/kind-action@v1` 은 그대로(v1 최신이 이미 node24).
- 제품 코드·설정·API·DB 변경 없음 — CI 정의만. 검증은 PR 의 CI 전체(아카이브 업로드 → K8s 리허설·오프라인 설치본 다운로드 포함).

### G2-22 · 취약점 점검 2회차 (2026-11 회차, 2026-10-27 착수 — 플랜 §7)

- `docs/certification/vulnerability-review-2026-11.md`: 1.1.6 이미지 10종 Trivy 0건(베이스 alpine 3.24.3), 서드파티 3종 변화(redis 0·postgres gosu 26·keycloak OS 22 + `ca-certificates` CRITICAL), Java 라이브러리 최신판 조사(Tomcat 10.1.61·httpclient5 5.6.5·Jackson 2.21.8 등은 CVE 가 없어 **유지**), OWASP 10-26 NVD 503 중단 → 10-27 재실행 0건·게이트 통과, Spring Boot 4·Keycloak 26 → 1.2 결정안(§5).
- **관리 콘솔**: `vite` 7.3.6 → 7.3.7(lockfile 만 — `launch-editor` 경유 HIGH, 개발 서버 기능). `npm audit` 0건.
- **KR 포털**: `dompurify` 3.4.16 → 3.4.17(SAFE_FOR_TEMPLATES 우회 CRITICAL 등 3건), `js-cookie` 2.2.1 → 3.0.7(`resolutions`, react-use 경유 CVE-2026-46625) — 번들 쪽 CRITICAL·HIGH 0. **빌더 Node 20(2026-04 지원 종료) → 22**(Dockerfile 옵션 A/B·CI·Gradle node 플러그인 22.22.2). 제품 코드·설정·API·DB 변경 없음 — 콘솔·KR 포털 이미지의 정적 번들만 바뀐다.
- CI 액션 Node 24 세대 올림은 별도 PR(G2-23).

## [1.1.6] — 2026-10-21

1.1.5 의 **보안 패치(이미지 OS 층)** 다(플랜 §4 — 기능 추가 없음, 제품 코드·설정·API·DB 변경 없음): PR-G2-19 #283 — 1.1.5 머지 뒤 main Trivy 가 보인 alpine `libexpat` CVE-2026-77214(앱 이미지 8종)·`libx11` CVE-2026-88806(KR 포털)을 Dockerfile 런타임 단계의 `apk upgrade` 와 CI 빌드 캐시 규칙으로 메운다. 네 앱·콘솔·SDK 의 코드는 1.1.5 와 같다(버전 문자열만). 태그 `v1.1.6`.

### 1.1.6 업그레이드 메모

- **설정·API·DB 변경 없음, 제품 코드 변경 없음** — 바뀌는 것은 이미지 안의 alpine 패키지 층뿐이다. 설치본은 이미지 태그만 바꾼다(compose `IDEM_VERSION=1.1.6`, Helm `global.imageTag=1.1.6`); 세션·DB 에 영향이 없어 롤링 교체로 충분하다.
- **왜 새 버전인가**: `v1.1.5` 태그의 Dockerfile 로 만든 이미지(온라인 재빌드·오프라인 번들 모두)에는 libexpat 2.9.0-r0 이 없다 — 수정이 Dockerfile 에 있으므로 태그가 있어야 설치본이 따라간다. CI 가 GHCR 에 올리는 이미지는 커밋 SHA·`latest` 태그라 #283 머지 뒤의 `latest` 는 이미 패치본.
- **SDK**: `idem-sdk-java 1.1.6` — 코드 변경 없음.
- **검증**: 1.1.6 코드 상태의 CI(PR #283 최종 커밋 run 39544746680 — Build & Unit Test·프런트엔드 두 벌·k6 스모크 ①~⑧c + 백업·복구 + 운영 DB 복구 리허설·Docker Build Check 10종·K8s 리허설·오프라인 설치본·Helm lint·문서 정합성; Dockerfile 변경으로 리허설·번들 잡까지 돌았다) + 그 빌드 로그에서 `apk upgrade` 가 libexpat 2.8.5-r0 → 2.9.0-r0(앱·포털)·libx11 1.8.13-r0 → 1.8.14-r0(포털)을 올린 것 확인 + 시험 항목표 재인용(자동 74·수동 2; 로컬 IT 12건은 코드 변경이 없어 1.1.5 기록 그대로). #283 머지 뒤 main run 39550082266 의 Trivy(DB 2026-10-21): **이미지 10종 모두 0건**(앱 8종 OS·jar 0, 콘솔 2종 OS 0 — 점검 문서 §7 'G2-19 후' 행; 서드파티 3종은 1.1.4 '후' 와 같다).

### G2-19 · 이미지 OS 층 패치 — alpine libexpat·libx11 (플랜 §7 취약점 점검, 1.1.5 '후' 결과)

- 1.1.5 머지 뒤 main Trivy(DB 2026-10-21)가 **앱 이미지 8종 전부에 HIGH 1건**(alpine 3.24.2 `libexpat` CVE-2026-77214, 수정판 2.9.0-r0)과 KR 포털에 **2건**(같은 libexpat + `libx11` CVE-2026-88806)을 보였다 — 베이스 태그가 아직 담지 못한 alpine 수정이고, 콘솔·포털의 `apk upgrade` 층은 CI 캐시에서 복원돼 새 수정을 받지 못했다. 조치: 앱 이미지 6종(hub·gate·registry·authz·relay·tenant-sample) Dockerfile 런타임 단계에 `apk upgrade --no-cache`(점검 문서 §4.3 의 약속대로; CI 가 빌드하지 않는 KR 포털 옵션 A Dockerfile 도 같이), CI 두 빌드 단계(`Docker Build Check`·`Docker Build (Multistage)`)에 `no-cache-filters: runtime,react-nginx,nginx` — 마지막 단계만 매번 새로 빌드(Gradle·yarn 캐시는 그대로). 콘솔 Dockerfile 의 nginx 단계에 이름(`AS nginx`). 제품 코드·설정·API·DB 변경 없음, 이미지 내용만.
- 점검 문서 §7 에 '2026-10-21 (1.1.5 후)' 행(서드파티 3종은 1.1.4 '후' 와 같음), §4.3 갱신.

## [1.1.5] — 2026-10-17

1.1.4 의 **결함 패치(LOW) + 시험 자동화**다(플랜 §4 — 기능 추가 없음, 설정·API·DB 변경 없음): PR-G2-12 #276(매핑 없는 브로커 이름의 `kc_idp_hint`, LOW — hub·gate 코드 변경은 이것뿐) + 시험 항목표 수동 항목 자동화 PR-G2-13~G2-17 #277~#281(테스트·CI·도구·문서 — 자동 67 → 74, 수동 9 → 2). 태그 `v1.1.5`.

### 1.1.5 업그레이드 메모

- **설정·API·DB 변경 없음**. 이미지 태그만 바꾼다(compose `IDEM_VERSION=1.1.5`, Helm `global.imageTag`). registry·authz·콘솔은 1.1.4 와 코드 차이 없음(버전 문자열만) — hub·gate 만 G2-12 변경.
- **동작 변화(hub·gate, G2-12)**: `idp-hint-mapping` 에 없는 브로커 이름(코어 로그인 프런트의 `broker:keycloak` 등)은 Keycloak authorize 요청에 `kc_idp_hint` 를 붙이지 않는다 — Keycloak 24 는 종전에도 조용히 무시했고(동작 동일), 26 은 로그인마다 WARN 을 남기던 값. 매핑된 이름(kakao·naver·pass·gpki)은 그대로.
- **SDK**: `idem-sdk-java 1.1.5` — 코드 변경 없음.
- **검증**: 1.1.5 코드 상태의 CI(PR #281 최종 커밋 run 38866996154 — Build & Unit Test·프런트엔드 두 벌·k6 스모크 ①~⑧c + 백업·복구 + 운영 DB 복구 리허설·Docker Build Check 9종·Helm lint·문서 정합성·이관 도구 UT; 차트·번들 스크립트의 버전 문자열이 바뀐 버전 커밋 PR #282 의 run 39015412056 에서 K8s 리허설·오프라인 설치본 검증까지 통과) + 시험 항목표 재실행 기록(`docs/manuals/test-items.md` — 자동 74·수동 2) + 로컬 IT(hub 5종·KR registry 1종, 2026-10-16) + 샌드박스 끝-끝(SLO 프로브 13/13, 운영 DB 복구 리허설).

### G2-17 · G-5 운영 DB 복구 리허설을 CI 스모크에 (플랜 §3 후속)

- CI `k6 Smoke Test` 잡에 **"운영 DB 복구 리허설"** 단계 — 설치 매뉴얼 §6 의 운영 절차 그대로: 앱 정지 → `scripts/ops/restore.sh` 로 운영 DB `idem` 를 직전 백업으로 복구(접속 0 확인·DROP·CREATE·pg_restore·ANALYZE) → 첫 기동과 같은 레시피로 재기동 → 헬스 4종·Discovery·기존 관리자 로그인(첫 스모크가 바꾼 비밀번호 + 등록한 2단계 비밀, 러너 임시 파일 0600)·복구된 기관 목록 → 이어지는 k6 스모크가 복구된 DB 로 라운드트립. 시험 항목 **G-5** 의 수동 부분이 CI 로 — 집계 **자동 73 → 74(CI 61 → 62)·수동 3 → 2**. 샌드박스에서 `TARGET=direct` 로 같은 절차를 먼저 1회(주요 표 7개 행 수 일치, 재기동 뒤 관리자·RP 로그인 13/13).
- `scripts/ci/start-apps.sh`: registry·authz·gate·hub 기동 레시피를 ci.yml 에서 스크립트로 추출(첫 기동·재기동이 같은 파일). 설치본 계약(환경변수 이름)은 그대로. 제품 코드 변경 없음.

### G2-16 · D-8 SLO 끝-끝 프로브 (플랜 §3 후속)

- `scripts/dev/slo-probe.py`(표준 라이브러리, 비밀 비출력): 기관 RP 둘을 브라우저 없이 흉내 내 RP-Initiated Logout 을 끝까지 밟고 13 단계를 판정한다 — RP1 로그인(gate 프런트·PKCE → Keycloak 화면 → 토큰 교환·userinfo) → RP2 는 같은 쿠키로 SSO(같은 sid) → RP1 이 `end_session_endpoint` 로 로그아웃 → RP2 의 `backchannelLogoutUri` 에 `logout_token`(events·aud·sid) 수신 → Keycloak 관리 API 세션 0 → RP1·RP2 의 옛 access_token 은 401. 샌드박스 실스택(Keycloak 24.0.5·gate·hub)에서 13/13 — 시험 항목표 D-8 실행 결과에 기록(수동 분류는 그대로, 시험 환경에서 같은 스크립트를 한 번 더). 제품 코드 변경 없음.
- 환경 함정(문서 `docs/local-dev-workflow.md` §7): 프록시가 있는 환경에서는 Keycloak 의 Back-Channel 호출이 `HTTPS_PROXY` 로 가서 RP 에 닿지 않는다 — Keycloak 의 `NO_PROXY` 에 RP 호스트를 넣는다. 프로파일 검증이 루프백·사설 주소를 거부하므로 수신기는 공개 이름이어야 한다.

### G2-15 · 시험 항목표 수동 항목 자동화 3차 — E-6 KR 기업회원 이관 (플랜 §3 후속)

- **E-6 KR 기업회원 이관**을 자동 검사로 — 집계 **자동 72 → 73(로컬 IT 11 → 12)·수동 4 → 3**. 제품 코드 변경 없음.
  - IT `KrMemberImportIntegrationTest`(KR registry, 실제 PostgreSQL, Kafka 없음): 이관 도구 `scripts/kr-member-import/import_members.py` 가 registry 에 보내는 호출을 같은 순서·본문·헤더로 — 개인(CI)·기업(EMAIL) `register-subject` 201 신규 → `biz-members/convert` 201 → `biz_member` 1행; 같은 CSV 재실행은 `register-subject` 200(같은 qimUserId) → `convert` 409 `E-IM-216` → `GET biz-members/{id}` 200 = 도구의 `exists`; `--verify` 조회에 CI 원문 없음; 내부 API 키 없음·불일치 401.
  - 도구 UT `scripts/kr-member-import/test_import_members.py`(표준 라이브러리 unittest 11건 — CSV 검사·본문 조립·재개 목록·`--dry-run`), CI `문서 정합성` 잡에 추가.
- 시험 항목표 E-6 행·집계, gs-kickoff 수치, 형상·결함 관리 §1.2 #279, 플랜 §3 상태·§9, 이관 도구 README.

### G2-14 · 시험 항목표 수동 항목 자동화 2차 (플랜 §3 후속)

- 수동 6건 가운데 실제 PostgreSQL·WireMock 으로 검증할 수 있는 2건을 로컬 IT 로 옮겼다 — 집계 **자동 70 → 72(로컬 IT 9 → 11)·수동 6 → 4**. 제품 코드 변경 없음.
  - **A-5 업그레이드(0.x→1.0)**: IT `LegacySchemaRenamePostgresIntegrationTest` — 현재 마이그레이션을 적용한 뒤 스키마를 `ido` 로 되돌리고 이력 체크섬을 바꿔 "개명 전 파일로 적용된" 설치본을 만들고 hub 기동 때의 Flyway 전략을 호출: 자동 rename·체크섬 repair 1회·데이터 보존·로그 `[Idem 개명]`·두 번째 기동 무동작, 구·신 스키마 공존(새 쪽 이력 없음) 기동 거부·무변경, 이관 끝난 잔재는 경고만, 실패 이력은 repair 없이 거부.
  - **C-7 승인**: IT `ServiceApprovalIntegrationTest` — OIDC_RP 서비스를 INACTIVE 로 등록(Keycloak client `enabled=false`) → gate 의 RP 로그인 판정 거부 `E-AGENCY-301`(registry 등록 없음) → 사유(`X-Change-Reason`)를 달아 ACTIVE 저장 → 판정 허용(APPROVED)·client `enabled=true`·감사 `TENANT_PROFILE_CREATED/UPDATED`·이력 `change_reason` 원문.
- 시험 항목표 A-5·C-7 행·집계, gs-kickoff 수치, 형상·결함 관리 §1.2 #278, 플랜 §3 상태·§9.

### G2-13 · 시험 항목표 수동 항목 자동화 1차 (플랜 §3 후속)

- 수동 9건 가운데 저장소 안에서 검증할 수 있는 3건을 자동 검사로 옮겼다 — 집계 **자동 67 → 70(CI 59 → 61, 로컬 IT 8 → 9)·수동 9 → 6**. 제품 코드 변경 없음.
  - **A-2 필수 비밀 없이 기동**: UT `CastKeyConfigTest` — `IDEM_HUB_CAST_PRIVATE_KEY` 가 비거나 공개키만 있거나 값이 깨지면 키 이름(`idem.hub.cast.private-key`)과 탈출구(`allow-generated-keys`)를 담은 예외로 기동 거부, 탈출구는 명시할 때만 임시 키, 정상 Ed25519 키는 복원.
  - **G-2 감사 불변**: 가드 UT `AuditImmutabilityGuardTest` — 코어·KR 에디션 main 소스에 `audit_log` UPDATE/DELETE/TRUNCATE 없음(Kafka 발행 표식 갱신 1건만 허용), 감사 JPA 저장소에 `@Modifying`·`delete*` 없음, 감사 조회 컨트롤러는 GET 매핑만; `AdminAuthorizationTest.auditIsReadOnlyForEveryRole`(쓰기는 어떤 역할·범위도 불허); IT `AdminAuthIntegrationTest.auditEndpointsAreReadOnly`(SYSTEM_ADMIN 의 PUT/POST/DELETE/PATCH 가 전부 403 `E-IDO-131`, 세션 유지).
  - **B-8 테넌트 범위**: IT `TenantScopeIntegrationTest`(실제 hub·PG·Redis — Tenant·Service 둘·Tenant 관리자 생성 → 임시 비밀번호 로그인·변경 → 다른 Tenant 조회 403 `E-IDO-131`·목록 제외·본문 `service.tenant` 위장 403·자기 Service 200), UT `AdminTenantScopeTest`.
- 시험 항목표 실행 결과 열 머리글을 1.1.4 로(1.1.3 표기 잔재), 형상·결함 관리 §1.2 에 #276·#277, §2 가드 테스트 목록에 `AuditImmutabilityGuardTest`.

### G2-12 · G2 잔여 정리 + `kc_idp_hint` 정리 (플랜 §3·§7 후속)

- **hub·gate — 매핑 없는 브로커 이름은 `kc_idp_hint` 를 붙이지 않는다(LOW)**: `idp-hint-mapping`(kakao→social-kakao 등)에 없는 이름(코어 로그인 프런트의 `broker:keycloak` = Keycloak 계정 직접 로그인)도 종전에는 이름 그대로 `kc_idp_hint` 에 실려 realm 에 없는 별칭이 갔다 — Keycloak 24 는 조용히 무시, 26 은 로그인마다 `Provider not found or not enabled` WARN(Keycloak 26 시험에서 관찰). 이제 매핑이 있을 때만 붙인다(gate `KeycloakProperties.resolveIdpHint`·`KeycloakAuthUrlController`, hub `KeycloakProperties.resolveIdpHint`·`BrokerService`). 매핑된 이름(kakao·naver·pass·gpki)의 동작은 그대로. UT `KeycloakAuthUrlControllerSigTest`(+1)·`KeycloakPropertiesTest`(hub, 신규).
- 형상·결함 관리 §3.3: 결함 밀도 산식을 76항목으로, AI 조사·리허설·캡처·측정·시험(1.0.1 → 1.1.4)이 찾은 제품 결함 17건의 참고 밀도(0.22) 행 추가. 설치 매뉴얼 §3: CI 러너 기준 소요 시간 참고치. 설정·API·DB 변경 없음.

## [1.1.4] — 2026-10-16

1.1.3 의 **결함 패치**다(플랜 §4 — 기능 추가 없음, 설정·API 변경 없음, **DB 변경 1건** gate Flyway V6): PR-G2-10 #274(Keycloak 26 올림 영향 평가 + 그 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건 — 1.0.0 부터 한 번도 끝까지 간 적이 없던 경로). 태그 `v1.1.4`.

### 1.1.4 업그레이드 메모

- **DB 변경 1건(자동)**: gate Flyway V6 가 `idem_gate.idp_provider` 에 `KEYCLOAK_OIDC`·`PASS_OIDC`·`GPKI_OIDC` 행 3건을 넣는다 — gate 첫 기동에서 자동 적용, 데이터 변환 없음(`ON CONFLICT DO NOTHING`). 1.1.3 으로 되돌려도 행은 해가 없다.
- **hub 와 gate 를 함께 올린다**: gate 가 hub 완료 콜백(`/api/internal/v1/oidc/complete`) 본문에 `subjectScheme`/`subjectKey` 를 더 보낸다(hub 는 이미 받는 필드). 새 gate + 옛 hub 는 동작하지만, 옛 gate + 새 hub 는 종전처럼 주체 키 없음으로 거부된다 — Keycloak 중계 로그인을 쓰려면 둘 다 1.1.4.
- **Keycloak 중계 로그인(1.0 브로커 경로·1.1 `broker:<name>`)이 처음으로 끝까지 간다**: 1.0.0~1.1.3 설치본에서 이 경로로 시도된 로그인은 전부 실패했고 gate `auth_result`·outbox 에도 남지 않았다(복구할 데이터 없음). MOCK(SPI) 제공자·표준 OIDC(OIDC_RP)·Handoff 발급 API 는 영향 없었다.
- **Keycloak 은 그대로 24.0**(= 24.0.5). 26 올림은 1.2 의 일이다(`docs/analysis/keycloak-26-assessment.md` — 설치본 환경변수 계약이 바뀐다).
- **설정·API 변경 없음**. 이미지 태그만 바꾼다(compose `IDEM_VERSION=1.1.4`, Helm `global.imageTag`). 콘솔·registry·authz 는 1.1.3 과 코드 차이 없음(버전 문자열만).
- **SDK**: `idem-sdk-java 1.1.4` — 코드 변경 없음.
- **검증**: 1.1.4 코드 상태의 CI(PR #274 최종 커밋 run 38706630581 — Build & Unit Test·프런트엔드 두 벌·k6 스모크 ①~⑧c·Docker Build Check 9종·Helm lint·문서 정합성; K8s 리허설·오프라인 설치본 검증은 버전 커밋 PR #275 의 run 38847819956 에서 통과) + 시험 항목표 재실행 기록(`docs/manuals/test-items.md`, D-19 추가) + 로컬 IT(hub 3종 15·gate 1종 3) + 샌드박스 끝-끝 프로브(Keycloak 26.8.1·24.0.5 각 2회).

### G2-10 · Keycloak 26 올림 영향 평가 + 시험이 드러낸 Keycloak 중계 로그인 경로 결함 5건 (플랜 §7)

- `docs/analysis/keycloak-26-assessment.md`: Keycloak **26.8.1** 을 샌드박스에서 실제로 띄워(24.0.5 스키마 복사본의 자동 마이그레이션 25.0.0→26.8.0, 빈 스키마에 저장소 `realm-export.json` 새 설치) 전체 스택 + 설치본 스모크 ①~⑧·k6 시나리오 12(표준 OIDC 토큰 교환)·브로커(Keycloak 중계) 로그인 끝-끝을 돌렸다. **Idem 코드 변경 없음**. 설치본 계약은 바뀐다 — hostname v1·`KC_PROXY` 제거(26.0) → `KC_HOSTNAME`/`KC_HOSTNAME_ADMIN`/`KC_PROXY_HEADERS=xforwarded`, `KEYCLOAK_ADMIN` → `KC_BOOTSTRAP_ADMIN_*`, compose `start-dev` 는 26.6 부터 localhost 바인드 → `KC_HTTP_HOST=0.0.0.0`, Helm 프로브 `/health/*` 는 관리 포트 9000, 업그레이드 창에 Keycloak 세션 유실. 구 환경변수 그대로 올리면 기동은 되지만 옵션이 무시돼 issuer 가 틀어진다. 권고: **1.2 에서 올림**(Spring Boot 4 와 독립, 먼저) — 결정은 2026-11 회차.
- **결함(HIGH, Keycloak 중계 로그인 경로 — 1.0.0 부터)**: `/api/v1/broker/{provider}/authorize` → gate → hub 완료 콜백 경로(1.1 로그인 프런트의 `broker:<name>` 포함)가 한 번도 끝까지 간 적이 없었다. ① hub `ProviderConfigRepository` 의 `@Cacheable(unless = "#result.isEmpty()")` — Spring 은 `Optional` 의 `#result` 를 벗겨 넘기므로 SpEL 이 항상 던져 **브로커 시작이 항상 500**(+ 캐시 값에 타입 정보가 없어 적중해도 캐스트 실패) ② hub 완료 콜백의 returnUrl 화이트리스트가 hub 자신의 로그인 프런트 continue 주소를 거부 ③ gate 가 주체 키(`subjectScheme`/`subjectKey`) 없이 완료를 알려 hub 가 거부(운영 기본 `allow-ciless-identity=false`) ④ gate `auth_result.claims`·`outbox.payload` 의 jsonb 바인딩 실패(PostgreSQL 이 INSERT 거부 → 인증 결과 트랜잭션 롤백) ⑤ gate `idp_provider` 에 `KEYCLOAK_OIDC`·`PASS_OIDC`·`GPKI_OIDC` 없음(FK 위반). 수정 + hub IT `BrokerLoginIntegrationTest`(q-sign 모드 끝-끝·캐시 적중·미캐시)·gate IT `AuthResultJpaPostgresIntegrationTest`(실제 PostgreSQL, gate 에 `integrationTest` 태스크 신설)·UT. 시험 항목 **D-19**.
- DB 변경: gate Flyway **V6**(`idp_provider` 행 3건, 데이터 변환 없음) — gate 첫 기동에서 자동. 설정·API 변경 없음(gate → hub 완료 콜백 본문에 `subjectScheme`/`subjectKey` 가 추가됐으므로 hub·gate 를 같이 올린다).
- `lombok.config`(루트): `@Jacksonized` 를 Jackson 2 로 고정 — 컴파일 클래스패스에 Jackson 3 가 함께 있어 Lombok 1.18.46 이 내던 "Ambiguous: Jackson2 and Jackson3 exist" 경고.

## [1.1.3] — 2026-10-15

1.1.2 의 **보안·결함 패치**다(플랜 §4 — 기능 추가 없음, 설정·API 변경 없음, **DB 변경 1건** Flyway V32): PR-G2-8 #272(성능 측정이 드러낸 감사 유실 결함 2건 — 코어 로그인 프런트 발급의 `handoff_audit`·outbox 유실(V32), 호출자 `X-Correlation-Id` 무검증에 의한 감사 유실(`TraceparentFilter`) — 와 성능 측정 자산·보고서) · PR-G2-7 #271(Spring Boot 4 이행 영향 평가, 서드파티 이미지 Trivy 잡, 1.1.2 '후' 기록). 태그 `v1.1.3`.

### 1.1.3 업그레이드 메모

- **DB 변경 1건(자동)**: Flyway V32 가 `idem_hub.handoff_audit.auth_result_id` 를 VARCHAR(36) → VARCHAR(100) 으로 넓힌다 — hub 첫 기동에서 자동 적용, 데이터 변환 없음(ALTER 한 번, 행 재작성 없음). 1.1.2 로 되돌릴 때 100자 값이 있으면 열을 36 으로 줄일 수 없다 — 그 행을 먼저 지운다.
- **호출자에 보이는 동작 변경**: `X-Correlation-Id` 가 규격(`[A-Za-z0-9._:-]` 1~36자) 밖이면 hub 가 새 id 로 바꿔 응답 헤더로 돌려준다(종전에는 그대로 메아리쳤고 감사가 유실됐다). SDK 는 UUID 를 보내므로 영향 없음. 기관 연동 코드가 37자 이상의 추적 id 를 쓰고 있었다면 응답 헤더의 값을 기록하도록 바꾼다.
- **1.1.0~1.1.2 설치본의 과거 데이터는 복구되지 않는다**: 코어 로그인 프런트로 발급된 티켓의 `handoff_audit` 행과 outbox `HANDOFF_ISSUED` 이벤트는 남아 있지 않다(`audit_log` 의 `HANDOFF_ISSUED` 감사는 남아 있다). 37자 이상의 `X-Correlation-Id` 로 들어온 호출의 감사는 `audit_log` 에서도 빠져 있다(WAL 재생에서 폐기). 1.1.3 부터 정상.
- **설정·API 변경 없음**. 이미지 태그만 바꾼다(compose `IDEM_VERSION=1.1.3`, Helm `global.imageTag`). hub 만 올려도 된다(콘솔·gate·registry·authz 는 1.1.2 와 코드 차이 없음 — 버전 문자열만).
- **SDK**: `idem-sdk-java 1.1.3` — 코드 변경 없음.
- **검증**: 1.1.3 코드 상태의 CI(PR #272 최종 커밋 run 38670726832 — Build & Unit Test·프런트엔드 두 벌·k6 스모크 ①~⑧c·Docker Build Check 9종·Helm lint·문서 정합성; K8s 리허설·오프라인 설치본 검증은 버전 커밋 PR #273 의 run 38680800783 에서 통과) + 시험 항목표 재실행 기록(`docs/manuals/test-items.md`) + 로컬 전체 스택(Keycloak 포함)의 설치본 스모크·k6 3종(`docs/manuals/performance-report.md`).

### G2-8 · 성능 보고 — 1.1 계약의 k6 시나리오·실행기·보고서 + 측정 중 발견한 결함 2건 (플랜 §3)

- `k6/scripts/10-handoff-login.js`(브라우저 Handoff 로그인 끝-끝, MOCK 제공자)·`11-handoff-issue-api.js`(발급·검증 API p95 + 기관 한도 200 tps — 100 rps 유지 → 300 rps 초과 → 회복)·`12-oidc-token.js`(표준 OIDC code+PKCE: gate → Keycloak 로그인 → **토큰 교환(hub 정책 판정)** → userinfo), 공통 `k6/lib/idem.js`. 2026-05 의 OnePass·Mock 서버 스위트는 `k6/legacy/` 로 — 1.1 계약(기관 키 `X-Agency-Key`·FE 세션 쿠키·봉투 없는 응답·KR 전용 엔드포인트 404)과 맞지 않는다.
- 실행기 `scripts/perf/run-k6.sh`(헬스 → 관리자 로그인 → 시험 서비스 프로파일·기관 키·OIDC client 준비 → k6 `--summary-export` → `scripts/perf/summarize-k6.py` 요약) — 같은 명령을 샌드박스·GS 시험 환경에서 쓴다. 보고서 양식과 샌드박스 측정값 `docs/manuals/performance-report.md`, 결과 `k6/reports/2026-10-15-sandbox/`.
- **결함(HIGH, 1.1 코어 로그인 프런트)**: `handoff_audit.auth_result_id` 가 VARCHAR(36) 이라 제공자 txId(MOCK `mock-`+UUID 41자, SPI 제공자는 형식 자유)로 발급하면 감사 INSERT 가 "value too long" 으로 실패하고('무시' 로그) 같은 `@Transactional` 발급 안의 outbox 적재(HANDOFF_ISSUED)까지 "current transaction is aborted" 로 따라 실패했다 — 발급 자체는 Redis 라 성공으로 끝나 CI 스모크·IT 가 잡지 못했고, 감사 이력과 기관 이벤트가 조용히 유실되고 있었다(1.1.0 부터). **Flyway V32** 로 100자로 넓힘. IT `HandoffLoginIntegrationTest` 가 감사 행·outbox 행을 확인한다.
- **결함(HIGH, 보안)**: 호출자의 `X-Correlation-Id` 를 길이·문자 검사 없이 그대로 저장했다 — 37자 이상이면 `handoff_audit`·`audit_log` 의 `correlation_id`(VARCHAR(36)) INSERT 가 실패해 감사 이력이 WAL 로 갔다가 재생 때 제약 위반으로 폐기(유실)되고 outbox 적재도 실패했다. 기관 키를 가진 외부 호출자가 헤더 하나로 감사를 비울 수 있었다. `TraceparentFilter` 가 규격(`[A-Za-z0-9._:-]` 1~36자) 밖이면 새 id 로 바꾸고 응답 헤더·컨트롤러(`@RequestHeader`)·감사가 같은 값을 본다(길이만 경고 로그). UT `TraceparentFilterTest`, IT `HandoffIntegrationTest`.
- 취약점 점검 문서 §4.4·§7: 설치본 서드파티 이미지 3종의 첫 Trivy 결과(run 38665901991 — `keycloak:24.0` OS 21 HIGH + jar 77(CRITICAL 6, 수정판은 26.x → 2026-11 결정 사항에 Keycloak 26 올림 추가), `postgres:16-alpine` gosu 25(Go 1.24.6), `redis:7.2-alpine` openssl 2).
- DB 변경: Flyway V32(열 넓힘, 데이터 변환 없음). 설정·API 변경 없음(응답 헤더 `X-Correlation-Id` 가 규격 밖 입력에서만 달라진다).

### G2-7 · 취약점 트랙 후속 — Spring Boot 4 이행 영향 평가·서드파티 이미지 Trivy·1.1.2 '후' 기록 (플랜 §7)

- `docs/analysis/spring-boot-4-assessment.md`: 1.1.2 코드를 Spring Boot 4.1.1 에 시험 컴파일한 결과(2회 — 모듈화가 1차 장벽, Jackson 3 가 코드 수준의 큰 일, Security 미사용), BOM·생태계 호환 표, 영향 지표, 단계 계획(1단계 Jackson 2 공존 2~3주 → 2단계 Jackson 3 1~2주 → 리허설), 2026-11 회차 결정 사항(1.2 vs 2.0).
- CI: main push 마다 설치본 서드파티 이미지 3종(postgres:16-alpine·redis:7.2-alpine·keycloak:24.0)도 Trivy 로 본다(`third-party-scan`, 보고만).
- 취약점 점검 문서 §0·§5·§7: 1.1.2 머지 뒤 main Trivy(run 38391201983) **이미지 10종 0건**, OWASP 재실행(run 38392875577) **0건·게이트 통과** — 1회차 종료.

## [1.1.2] — 2026-10-10

1.1.1 의 **보안·결함 패치**다(플랜 §4 의 패치 규칙 — 기능 추가 없음, DB·설정·API 변경 없음): PR-G2-5 #269(의존성·이미지 취약점 점검 1회차 — Spring Boot 3.5.16·BOM 덮어쓰기 7종·BouncyCastle 1.86·nginx 1.30·프런트엔드 패치, 억제·가드) · PR-G2-4 #268(동의 화면 CSP form-action 결함 HIGH) · PR-G2-3 #267(변경 사유 헤더 한글 결함) · PR-G2-2 #266(문서 정합성 검사 docs-lint). 태그 `v1.1.2`. 같이 들어간 제출물(사용자·관리자 매뉴얼 화면 캡처 27장, 형상·결함 관리 문서, 취약점 점검 기록)은 문서다.

### 1.1.2 업그레이드 메모

- **DB·설정·API 변경 없음** — Flyway 마이그레이션 없음, 새 환경변수 없음, 오류 코드·API 경로 동결 유지. 이미지 태그만 바꾼다(compose `IDEM_VERSION=1.1.2`, Helm `global.imageTag`). 1.1.1 → 1.1.2 는 재기동 외 절차가 없다.
- **hub 와 관리 콘솔은 함께 올린다** — 콘솔이 프로파일 변경 사유를 percent-encoding 으로 보내고 hub 가 `ChangeReason.decode` 로 푼다. 1.1.1 콘솔 + 1.1.2 hub 는 한글 사유 저장이 여전히 실패하고, 1.1.2 콘솔 + 1.1.1 hub 는 사유가 인코딩된 채 감사에 남는다.
- **이용자 화면 동작 변경**: 동의 화면 응답의 CSP `form-action` 에 그 요청의 기관 콜백 출처가 더해진다 — Chromium 에서 "동의하고 계속"·"동의하지 않음" 뒤 기관으로 돌아간다(1.1.1 까지는 화면이 그대로 남았다). 더해지는 출처는 화이트리스트 검증을 지난 콜백뿐이다.
- **의존성**: Spring Boot 3.5.16(Framework 6.2.19·Security 6.5.11·Data 2025.0.13·Kafka 3.3.16·Micrometer 1.15.12) + Jackson 2.21.7·Tomcat 10.1.60·Netty 4.1.139·pgjdbc 42.7.14·httpclient5 5.6.4/httpcore5 5.4.4·log4j 2.25.5·commons-lang3 3.18.0·lz4 포크(`at.yawk.lz4`) 1.11.4(#269 머지 뒤 Trivy 가 잡은 CVE-2026-106451 — 이 버전 커밋에서), hub BouncyCastle 1.86, 콘솔·KR 포털 이미지 `nginx:1.30-alpine` + nginx 단계 `apk upgrade`(베이스 태그 이후의 alpine 패키지 수정 3건 — libexpat·pcre2·tiff), KR 포털 번들 axios 1.20·dompurify 3.4.16·react-router-dom-v5-compat 6.30.6. Jackson 2.19 → 2.21 은 BOM 의 결정 — 응답 JSON·웹훅 봉투·감사 열은 단위 테스트 1,844건과 CI 스모크로 확인했다. 남는 CVE 와 근거는 `docs/certification/vulnerability-review-2026-10.md` §4(Spring Framework 6.2.x 3건·Reactor Netty 1건 — OSS 수정판이 Spring Boot 4 뿐, 전제 조건이 없음을 가드로 묶고 억제는 2027-01-31 만료).
- **동작 변경(authz)**: `idem-authz` 가 Swagger UI 화면(`/swagger-ui.html`)을 더 싣지 않는다 — 번들 DOMPurify 3.2.4 의 XSS CVE 20건 때문에 springdoc 를 API 전용 스타터(2.8.17)로 바꿨다. OpenAPI JSON `/api-docs` 는 그대로(필요하면 로컬 Swagger UI 로 연다). 매뉴얼·스모크·콘솔은 이 화면을 쓰지 않았다.
- **억제 목록 확대**: 머지 뒤 OWASP 재실행이 잡은 Spring Framework 6.2.19 의 2026-08-20 일괄 14건(전부 6.2.20 Enterprise 전용 수정)과 Spring Data JPA·Reactor Netty 1건씩을 전제 조건 부재 근거로 `infra/owasp/suppressions.xml` 에 2027-01-31 만료로 더했고, 가드 테스트 토큰도 같이 늘렸다. 억제가 17건이 된 만큼 Spring Boot 4 이행 착수 여부를 2026-11 회차에서 정한다(점검 문서 §6).
- **SDK**: `idem-sdk-java 1.1.2` — 코드 변경 없음. 선택 Apache HttpClient 어댑터의 권장 버전 `httpclient5` 5.6.4(`compileOnly`), 문서의 HMAC 필수 환경변수 이름 정정.
- **빌드 환경**: 관리 콘솔 빌드는 Node 22(이미지 빌더·CI). 설치본 이용자에게는 영향 없다.
- **검증**: 1.1.2 코드 상태의 전체 CI(Build & Unit Test·프런트엔드 두 벌·k6 스모크 ①~⑧c·Docker Build Check 9종·K8s 리허설·오프라인 설치본·문서 정합성) + 시험 항목표 자동 66 재실행 기록(`docs/manuals/test-items.md`) + 머지 뒤 main 의 Trivy(이미지 10종)·OWASP 재실행(점검 문서 §7).

### G2-5 · 의존성·이미지 취약점 점검 1회차 (플랜 §7)

- **점검**: 1.1.1 이미지 10종의 Trivy 표(main run 38017327913), OWASP Dependency-Check 수동 실행(첫 실행은 NVD API 장애로 60분 타임아웃 — CI 잡의 정리 단계가 프로세스 종료를 기다려 NVD 캐시 진행분을 보존하도록 고치고 타임아웃 90분; 재실행은 완주해 Trivy 가 못 보는 MEDIUM·CPE 매치를 더 잡았다: commons-lang3·log4j-api·httpclient5·spring-retry·reactor-netty, kotlin/OTel 오탐), 관리 콘솔 `npm audit`·KR 포털 `yarn audit`. 앱 이미지는 OS 층 0건이지만 Java 라이브러리 CRITICAL 8~13·HIGH 28~49(Tomcat 인증 우회·Netty SNI 우회·Spring Boot/Kafka 원격 코드 실행 계열 포함), 콘솔 이미지 2종은 `nginx:1.27-alpine` OS 층 43건(OpenSSL CVE-2026-31789 CRITICAL). 결과·근거·잔여 위험·다음 회차 절차는 `docs/certification/vulnerability-review-2026-10.md`.
- **올림**: Spring Boot 3.5.9 → **3.5.16**(Framework 6.2.19·Security 6.5.11·Data 2025.0.13·Kafka 3.3.16·Micrometer 1.15.12·Jackson 2.21). BOM 이 못 미치는 것은 루트 `build.gradle.kts` 에서 BOM 속성으로 덮어쓴다 — Tomcat 10.1.60, Netty 4.1.139, Jackson 2.21.7, pgjdbc 42.7.14, httpclient5 5.6.4/httpcore5 5.4.4, log4j 2.25.5(api·브리지), commons-lang3 3.18.0(lz4 는 kafka-clients 3.9.2 가 유지 관리 포크 1.10.1 로 옮김). hub BouncyCastle 1.78.1 → 1.86, SDK 선택 어댑터 httpclient5 5.3.1 → 5.6.4(Java 8 타겟 유지). 콘솔·KR 포털 이미지 베이스 `nginx:1.30-alpine`. 관리 콘솔 lockfile(source-map-js)·vitest 5(Node 22 — CI·Dockerfile 빌더·`engines`), KR 포털 번들 라이브러리(axios 1.20·dompurify 3.4.16·react-router-dom-v5-compat 6.30.6 — axios 1.20 타입에 맞춰 토큰 재발급 재요청 헤더 복사 한 곳 수정).
- **억제·가드**: OSS 수정판이 없는 Spring Framework 6.2.x 3건(CVE-2026-47884·47890·47892 — 6.2.20 은 Enterprise 전용)은 전제 조건(XsltView·SSE 조각 렌더링·WebFlux 함수형 엔드포인트)이 제품에 없음을 `SpringAdvisoryGuardTest` 로 묶고 루트 `.trivyignore` 와 `infra/owasp/suppressions.xml`(둘 다 만료 2027-01-31)로 CI 표·OWASP 게이트에서 뺀다. Reactor Netty CVE-2026-47874(서버 전용, OSS 수정판은 Spring Boot 4)는 같은 가드가 서버 전환(`spring-boot-starter-webflux`·Netty 서버 API)을 막는다. kotlin-stdlib·opentelemetry 의 CPE 오탐 2건은 OWASP 억제 파일에 근거와 함께. 2027-01 회차에서 Spring Boot 4 이행을 결정한다.
- **업그레이드 영향**: 의존성 패치만 — DB·설정·API 변경 없음. 설치본에는 다음 버전 커밋(1.1.2)으로 들어간다.

### G2-4 · 사용자 매뉴얼 화면 캡처 + 동의 화면 CSP 결함 (플랜 §3)

- `scripts/dev/login-front-screenshots.cjs`(Playwright·Chromium): 코어 로그인 프런트를 Mock 본인확인으로 끝까지 밟으며 이용자 화면 9장을 `docs/manuals/images/login/` 에 — 인증 방법 선택, 동의(거부·필수 누락·동의), 기관 콜백 복귀(스크립트가 띄운 예시 서버), 이미 로그인된 재진입, 오류 3종(E-AGENCY-307·E-AGENCY-304·E-IDO-400). 사용자 매뉴얼 §2·§5 에 그림 삽입. 시험 항목 D-16·D-18 의 브라우저 E2E 기록.
- **수리한 결함(HIGH)**: 동의 화면의 CSP `form-action 'self'` 를 **Chromium 이 form POST 뒤의 302 대상에도 적용**해, "동의하고 계속"·"동의하지 않음" 을 눌러도 기관 콜백으로 돌아가지 못하고 동의 화면이 그대로 남았다(서버는 302 를 냈고 감사도 남아 서버 단 테스트·IT 는 통과했다; Firefox 는 막지 않는다). 동의 화면 응답의 CSP 에 그 요청의 기관 콜백 출처를 더한다(`SecurityHeadersFilter.allowFormActionOrigin`, 콜백은 이미 화이트리스트 검증을 지난 값). 그 밖의 경로는 종전(`'self'`/`'none'`) 그대로. UT `SecurityHeadersFilterTest`·`HandoffLoginControllerTest`(+1), IT `consentFlow` 헤더 단언, 브라우저 E2E.

### G2-3 · 관리 콘솔 화면 캡처 자동화 + 변경 사유 헤더 결함 (플랜 §3)

- `scripts/dev/console-screenshots.cjs`(Playwright·Chromium): 실제 스택과 콘솔 앞에서 첫 로그인(2단계 등록 QR → 코드 → 비밀번호 변경 강제) → 데모 데이터 시드(기관 3·플랫폼/서비스 동의 항목·역할 2·할당 2·역할 부여·테넌트·관리자) → 화면 18장을 `docs/manuals/images/console/` 에 쓴다. 재실행(바뀐 비밀번호·2단계 비밀 파일·같은 스텝 코드 재사용 거부)도 처리. 관리자 매뉴얼 §1~§14 에 그림 삽입, 재생성 절차는 `docs/local-dev-workflow.md` §5. 시험 항목 B-2(QR 끝-끝)·B-16 의 E2E 기록.
- **수리한 결함**: 콘솔이 프로파일 저장의 변경 사유를 `X-Change-Reason` 헤더에 원문으로 넣어 **한글 사유면 브라우저 fetch 가 헤더를 거부**해 저장이 실패했다(`Invalid character in header content`). 콘솔은 percent-encoding(`changeReasonHeaders`)으로 보내고 hub 는 `ChangeReason.decode` 로 풀어 감사·이력에 원문을 남긴다(`%` 없는 ASCII 사유는 그대로, `+` 유지, 500자 절단). UT `ChangeReasonTest`, 콘솔 `api.test.ts`.

### G2-2 · 문서 정합성 검사 docs-lint (플랜 §7)

- `scripts/ci/docs-lint.py`(의존성 없음): 버전 단일 출처(루트 `build.gradle.kts` ↔ Helm 차트·콘솔 package·SDK README/CHANGELOG·웹훅 `platformVersion` 기본값·현재 버전 문구·제품 설명서·GS 착수·설치 매뉴얼 번들 이름·연동 가이드 예시 21곳), 시험 항목표 집계(표 행 수 = 제목 = 합계 = 그룹 합 = ID 목록, docs/README·gs-kickoff 수치), 운영 문서가 인용한 오류 코드의 정의 여부, 구 런타임 이름(`IDO_*`·`${ido.*}`), 상대 링크, CHANGELOG 첫 헤더 = 빌드 버전. CI 잡 `문서 정합성`(PR 마다), pre-commit 훅(문서·버전 파일 스테이징 시). 제외는 줄 끝 `<!-- docs-lint:ignore -->`.
- 첫 실행이 잡은 결함: SDK 문서·javadoc 의 `IDO_HMAC_SIG_REQUIRED`(hub 는 `IDEM_HUB_HMAC_SIG_REQUIRED` 를 읽는다), README 의 깨진 링크 4개(내부 문서 이동·분리된 테스트베드), 단계적 전환 문서의 FeatureFlags 경로. <!-- docs-lint:ignore -->

## [1.1.1] — 2026-10-09

`docs/post-1.0-plan.md` §2 "G1 — 시험 준비" 의 AI 몫 4건이 들어갔다: PR-G1-2 #261(오프라인 설치본·백업/복구 스크립트) · PR-G1-4 #262(웹훅 서명 비밀 KMS 봉인·회전 API, 네 앱 Prometheus 지표) · PR-G1-3 #263(할당 관리 화면·기관 목록 페이징·TOTP 등록 QR) · PR-G1-5(이 버전 커밋). 태그 `v1.1.1`. 남은 G1-1(시험 항목 75 전수 1회 완주 — 자동 66 은 CI, 수동 9·로컬 IT 는 사용자 환경, 운영 DB 복구·폐쇄망 반입 리허설)은 사용자 환경에서 한다. 1.0.x 패치는 `release/1.0`.

### 1.1.1 업그레이드 메모

- **DB**: 첫 기동에서 Flyway 가 hub V31(`agency_webhook_config.signing_secret_sealed`·`secret_rotated_at`, `signing_secret_hash` NOT NULL 해제)을 자동 적용한다. 되돌리는 마이그레이션은 없다 — 올리기 전 `scripts/ops/backup.sh` 로 백업(`restore.sh` 로 새 DB 에 복구해 보면 백업이 유효한지 확인된다).
- **웹훅 서명 비밀**: 1.0.x·1.1.0 이 `signing_secret_hash` 에 **원문**으로 두던 비밀을 첫 기동에 KMS 로 봉인하고 해시로 바꾼다(`idem.hub.webhook.seal-legacy-on-boot`, 기본 true). KMS 제공자(`idem.hub.kms.provider` — local 마스터키·Vault·NHN)와 키가 운영과 같아야 발송 때 풀 수 있다. 비밀이 없는 기관(관리 API 로 만든 기관 — 1.0.x 는 웹훅 설정 INSERT 가 조용히 실패했다)은 발송이 재시도 없이 FAILED(`NO_SIGNING_SECRET` 감사)로 남는다 — `POST /api/v1/admin/agencies/{code}/webhook/rotate-secret`(콘솔 "웹훅 서명 비밀" 카드)로 발급해 기관 수신기에 전달한다.
- **동작 변경**: `GET /api/v1/admin/agencies` 응답이 배열에서 봉투 `{items, page, size, total}` 로 바뀌었다(콘솔 전용 관리 API — SDK·기관 API 무관). hub 이미지와 콘솔 이미지를 **함께** 올린다(구 콘솔은 목록이 비어 보인다). 네 앱 `/actuator/prometheus` 가 200 을 낸다(1.0.x·1.1.0 은 레지스트리가 없어 404) — 스크랩 설정을 걸 수 있다. 관리 API 로 기관을 등록·수정하면 `agency_meta.webhook_enabled`·`webhook_endpoint` 가 반영된다(종전엔 아무 코드도 켜지 않았다).
- **새 것(기본 켜짐, 추가 설정 없음)**: 할당 관리 API `/api/v1/admin/services/{code}/assignments·roles`(idem-authz 필요 — authz 를 끈 SSO 단독 설치본은 `503 E-IDO-116`), 기관 목록 `page/size/q`, 콘솔 2단계 등록 QR, 오류 코드 `E-IDO-126`~`E-IDO-129`. 스크립트 `scripts/release/make-offline-bundle.sh`·`load-offline-bundle.sh`, `scripts/ops/backup.sh`·`restore.sh`(설치 매뉴얼 §3.3·§6·§8, 운영 매뉴얼 §4).
- **설치본 검증**: CI 가 PR 마다 보태진 것 — 백업→새 DB 복구→표·행 수 대조, 오프라인 번들 생성→이미지 삭제→복원→대조(`offline-bundle-check`), 네 앱 지표 200, 웹훅 비밀 회전(봉인·지문), 실제 authz 로 할당 끝-끝(스모크 ⑧c). 기관 클러스터 1회(`CLUSTER=existing`)·운영 DB 복구·폐쇄망 반입은 사용자 리허설(시험 항목 G-5·G-6).

### G1-2 · 오프라인 설치본 + 백업·복구 스크립트 (플랜 §2.2)

- **오프라인 설치본**: `scripts/release/make-offline-bundle.sh` — compose 와 같은 이름·태그의 Idem 이미지(`idem-hub:<V>-<ED>` …, `IMAGES=build|local|pull`) + 서드파티(postgres·redis·keycloak, compose 에서 읽는다) `docker save`, 소스 `git archive`(v 태그), Helm 차트 패키지, `MANIFEST.txt`·`SHA256SUMS`. `scripts/release/load-offline-bundle.sh` — 체크섬 검증 → `docker load` → MANIFEST 대조 → (`EXTRACT_SOURCE=1`) 소스 풀기 → `IDEM_VERSION` 안내. CI `offline-bundle-check`(스크립트·compose 변경 PR): 번들 생성 → 이미지 삭제 → 복원 → 대조.
- **백업·복구**: `scripts/ops/backup.sh`(컨테이너 안 `pg_dump -Fc` — `TARGET=compose|docker|k8s|direct`, `.sha256`·`.meta`(Flyway 최신 버전·주요 표 행 수), `pg_restore -l` 아카이브 확인, `KEEP=N`), `scripts/ops/restore.sh`(체크섬 → 살아 있는 접속 확인(`FORCE=1`) → DB 재생성 → `pg_restore --no-owner` → ANALYZE → 요약, `TARGET_DB`·`VERIFY_SOURCE_DB` 로 운영 DB 를 건드리지 않는 유효성 검증). CI 설치본 스모크에 "백업·복구" 단계(백업 → 새 DB 복구 → 표·행 수 대조).
- 문서: 설치 매뉴얼 §3.3·§6·§8, 운영 매뉴얼 §4, 시험 항목 G-5·G-6(자동 부분 명시), `docs/install.md` 체크리스트. 운영 DB 복구·폐쇄망 반입의 실제 리허설은 G1-1(사용자 환경).

### G1-4 · 웹훅 서명 비밀 관리 API + Prometheus 지표 (플랜 §2.4)

- **웹훅 서명 비밀을 KMS 로 봉인 저장**: `agency_webhook_config.signing_secret_sealed`(V31, `KmsClient.encrypt`) + `signing_secret_hash` 는 이제 이름대로 SHA-256(지문용). 종전에는 `signing_secret_hash` 컬럼에 **원문**이 있었다. 1.0.x 행은 첫 기동에 `WebhookSigningSecrets` 가 봉인하고 해시로 바꾼다(`idem.hub.webhook.seal-legacy-on-boot`, 기본 true). 발송 때 봉인값을 풀어 서명한다(봉인값 기준 캐시).
- **회전 API** `POST /api/v1/admin/agencies/{code}/webhook/rotate-secret`(SYSTEM·POLICY, 테넌트 범위): 32바이트 난수 → 봉인 저장, 원문은 응답에 1회, 감사 `WEBHOOK_SECRET_ROTATED`. 엔드포인트 없는 기관은 `404 E-IDO-126`. `GET …/webhook` 상태(엔드포인트·발송 여부·봉인 여부·지문·회전 시각 — 원문 없음). 콘솔 기관 상세 "웹훅 서명 비밀" 카드.
- **수리한 결함 2건**: ① 관리 API 로 기관을 만들 때 웹훅 설정 INSERT 가 조용히 실패했다(경고만) — 등록 시에는 JPA 가 아직 flush 하지 않아 FK(agency_meta) 위반, 수정 시에는 `signing_secret_hash NOT NULL` 위반 → `saveAndFlush` 뒤 INSERT, NOT NULL 해제, 실패는 오류로. ② `agency_meta.webhook_enabled` 를 아무 코드도 켜지 않아 관리 API 로 만든 기관은 발송 대상이 아니었다 → 등록·수정 때 `webhook_enabled`·`webhook_endpoint` 반영. 비밀이 없는 기관의 발송은 재시도 없이 FAILED(`NO_SIGNING_SECRET` 감사) — 비밀을 발급하면 다음 이벤트부터 나간다.
- **Prometheus 지표**: hub·gate·registry·authz 에 `micrometer-registry-prometheus` 추가 — 1.0.x 는 네 앱 모두 노출 설정만 있고 레지스트리가 없어 `/actuator/prometheus` 가 404 였다(시험 항목 G-3 의 "gate·registry·authz 는 됨" 은 잘못이었다 — 정정). CI 스모크 ⑧a(네 앱 200 + jvm 지표)·prod 단계(hub 관리 포트 200)·K8s 리허설(hub 관리 포트)에서 확인한다.
- 설치본 스모크 ⑧b: 웹훅 기관 등록 → 회전 → 상태(봉인·지문·원문 없음). `IDEM_HUB_WEBHOOK_SIGNING_SECRET` 는 기동 검증(F4.3)에만 남는다 — 2.0 에서 제거 예정(설치 입력 문서).
- 테스트: `WebhookSigningSecretsTest`, `AgencyAdminServiceTest`(+3), `WebhookDispatchOutboxRelayTest`(+2), IT `WebhookSecretIntegrationTest`(등록 → 회전 → 봉인·지문 → 실제 발송 서명 검증 → 1.0.x 행 봉인 → 404). 문서: 운영 가이드 §3, 개발자 가이드 §8.1, 관리자 매뉴얼 §9, 제품 설명서 F20·F22, 시험 항목 B-15·G-3(+집계 68), 설치 입력, 운영 매뉴얼 §13.

### G1-3 · 관리 콘솔 보완 3건 (플랜 §2.3)

- **할당 관리 화면**: 기관 상세 "할당 관리 — 사용자·역할" 카드 — 할당 목록(페이징)·직접 할당·해제, 역할(그룹) 카탈로그·생성, 사용자별 역할 부여·회수. hub 관리 API `/api/v1/admin/services/{code}/assignments`(GET 봉투 `{items,page,size,total,hasNext}` · POST 201 · DELETE 204), `…/roles`(GET · POST 201), `…/assignments/{qimUserId}/roles`(GET · POST 201 · DELETE …/{roleCode} 204) — `AssignmentAdminController`·`AssignmentAdminService`(서비스 존재 `404 E-AGENCY-307`·테넌트 범위·입력 `[A-Za-z0-9_.:-]{1,100}`), 상태는 idem-authz(`QAuthzClient` 관리 호출 8종, source `CONSOLE`, `X-Actor`). authz 거부 매핑 새 코드 `E-IDO-127`(없음)·`E-IDO-128`(중복·부여 불가)·`E-IDO-129`(그 밖 4xx), 장애 `E-IDO-117`, 꺼진 설치본 `E-IDO-116`. 감사 `ADMIN/ASSIGNMENT_GRANTED·ASSIGNMENT_REVOKED·ROLE_CREATED·ROLE_GRANTED·ROLE_REVOKED`. 인가 매트릭스는 "그 외" 규칙(GET 전 역할, 쓰기 SYSTEM·POLICY).
- **기관 목록 페이징·검색**: `GET /api/v1/admin/agencies?page&size&q` — 응답이 배열에서 봉투 `{items, page, size, total}` 로 바뀌었다(size 기본 50·최대 200, `q` 는 코드·이름 부분 일치 대소문자 무시, 테넌트 범위는 DB 에서 거른다 — 종전엔 500건을 받아 메모리에서 걸렀다). 콘솔 목록은 서버 페이징 + 300ms 지연 검색.
- **TOTP 등록 QR**: 콘솔 첫 로그인 등록 화면에 `otpauth://` QR(`qrcode` 1.5.4, 브라우저 안에서 PNG data URL — 비밀이 서버·네트워크로 다시 나가지 않는다, `otpauth://totp/` 아니면 그리지 않음). base32 비밀·URI 문구는 그대로(QR 을 못 찍을 때).
- 설치본 스모크 ⑧c(실제 authz): 목록 봉투·검색 → 직접 할당 → 역할 생성(201|재실행 409) → 부여 → 사용자 역할 → 회수 → 해제 → 없는 서비스 404, 감사에 `ASSIGNMENT_GRANTED·ROLE_GRANTED·ASSIGNMENT_REVOKED`.
- 테스트: UT `QAuthzClientAdminTest`·`AssignmentAdminServiceTest`·`AssignmentAdminControllerTest`·`AgencyAdminServiceTest.listAgencies_pagingAndSearch`·`AdminAuthorizationTest`(+행), IT `AssignmentAdminIntegrationTest`(authz WireMock), 콘솔 `assignments.test.ts`·`qr.test.ts`. 문서: 관리자 매뉴얼 §1·§2·§14, 제품 설명서 F18, 시험 항목 B-2·B-16·B-17(집계는 G2 에서 75 로 정정 — 1.1 추가 14 누락분), GS 착수, 인가 매트릭스.
- 호환: 기관 목록 API 의 응답 모양 변경은 콘솔 전용 관리 API 에 한한다(SDK·기관 API 무관). 이전 콘솔 빌드와 새 hub 를 섞어 쓰면 목록이 비어 보인다 — 콘솔 이미지를 함께 올린다.

## [1.1.0] — 2026-10-08

`docs/post-1.0-plan.md` §5 "1.1 — 기능 공백 해소" 8건이 PR 9개로 들어갔다: PR-1 #251(연합 인가 정합성·할당 변경 전파·SLO IdP 재시도) · PR-2 #252(감사 WAL 폴백·그룹·속성 규칙 할당) · PR-3 #253(코어 로그인 프런트) · PR-4 #254(Java 에이전트 저장소 분리) · PR-5 #255(SCIM 2.0 아웃바운드) · PR-6 #256(K8s 실배포 리허설) · PR-7 #257(AI 운영 보조, 선택) · PR-8 #258(감사 이상 탐지, 관찰 모드) · PR-9 #259(동의 카탈로그). 태그 `v1.1.0`. 1.0.x 패치는 `release/1.0`.

### 1.1.0 업그레이드 메모

- **DB**: 첫 기동에서 Flyway 가 hub V27~V30(shedlock·SLO 재시도·SCIM 아웃박스·이상 플래그), authz V5~V6(아웃박스 topic·피드 인덱스·규칙 할당), registry PostgreSQL V2 / MariaDB V10(동의 버전 범위)을 자동 적용한다. 되돌리는 마이그레이션은 없다 — 올리기 전 백업.
- **동작 변경**: 규칙 파라미터로 할당 필수를 풀거나 셀프 가입을 열 수 없다(PR-1). prod/stage 에서 `idem.hub.authz.enabled=false` 는 기동 거부(PR-1). gate `POST /api/v1/internal/session/logout` 은 Keycloak 실패를 502 로 낸다(PR-1). Keycloak 기본 메모리 한도 1536Mi → 2Gi(PR-6). 감사 분류 `AUTHZ`·`SCIM` 추가(PR-1·PR-5). 웹훅 `platformVersion`/`X-Platform-Version` 기본값 `1.0` → `1.1.0`(`IDEM_HUB_PLATFORM_VERSION`).
- **새 선택 구성**: 프로파일 `protocol.scim`(PR-5)·`consent`(PR-9), compose `--profile ai`/Helm `ai.*`(PR-7, 기본 꺼짐), `idem.hub.audit.anomaly.*`(PR-8, 기본 켜짐·관찰 모드 — 플래그만), 감사 WAL 디렉터리(PR-2, compose 볼륨·Helm `hub.auditWal`), `IDEM_HUB_AUTHZ_EVENTS_POLL_ENABLED`(PR-1, 기본 true).
- **제거**: `idem-agent`·`idem-agent-testbed`(PR-4, 별도 저장소 번들로 전달). Java 에이전트 사용 기관은 1.0 연동 방식(OIDC·Handoff)으로 — 개발자 가이드 §10.
- **설치본 검증**: CI 가 PR 마다 kind 에 Helm 설치→스모크→prod 전환→롤백→제거를 돈다(PR-6). 기관 클러스터 1회(`CLUSTER=existing`)와 설치본 스모크의 동의 단계는 남아 있다.

### 1.1 PR-9 · 동의 카탈로그 (플랜 §5 #8)

- **registry 카탈로그에 범위**: `consent_version.service_code`(V2, null = 플랫폼 공통). 내부 API `GET /api/v1/internal/consent-versions?serviceCode&includeInactive&catalog`(catalog = 공통 + 서비스 전용 ACTIVE), `POST …/consent-versions`(발행 — 같은 범위·유형의 ACTIVE 는 SUPERSEDED, 유형 `[A-Z][A-Z0-9_]{1,49}`, 위반 `E-IM-208`), `POST …/consent-versions/{id}/retire`, `GET …/users/{id}/consents/missing?serviceCode`(미동의 항목). 종전 활성 목록·최신 버전 조회는 플랫폼 공통만 본다(서비스 전용 버전이 공통 목록에 섞이지 않는다).
- **hub 관리 API·콘솔**: `/api/v1/admin/services/{code}/consents`(목록·발행·종료, 테넌트 범위; 종료는 그 서비스 범위의 버전만 — 아니면 `404 E-IM-207`), `/api/v1/admin/consents`(플랫폼 공통, 전역 관리자만). 감사 `ADMIN/CONSENT_VERSION_PUBLISHED·RETIRED`. 콘솔 "동의 항목" 메뉴(전역)·기관 상세 카드·프로파일 폼 체크박스. `ConsentRegistryClient`(registry 4xx 는 그 코드·본문 그대로, 장애 `E-IDO-106`).
- **코어 로그인 프런트의 동의 단계**: 프로파일 `consent {enabled, includePlatform}`(스키마 블록, 폼 밖 키처럼 보존). 켜진 서비스는 발급 전에 registry 미동의 항목을 확인해 **필수**가 남아 있으면 동의 화면(같은 경로 `POST /api/v1/handoff/login/consent` 로 form, 선택 항목도 함께; 서버가 다시 계산한 목록 안의 항목만 기록, 출처 `LOGIN_FRONT:<서비스>`·IP), 감사 `MEMBER/CONSENT_AGREED`; 거부는 `302 callback?error=E-IDO-125`(감사 `CONSENT_DECLINED`); registry 장애는 발급하지 않는다(오류 화면, 콜백 없음). 선택 항목만 남았거나 이미 동의한 사용자는 화면 없이 발급. hub CSP 는 `/api/v1/handoff/login/**` 만 `form-action 'self'`(그 밖은 종전 `'none'`). OIDC_RP·발급 API 직접 호출 경로는 적용 밖(개발자 가이드 §6.1).
- 테스트: hub UT(신규 `ConsentRegistryClientTest`·`ConsentAdminControllerTest`·`SecurityHeadersFilterTest`, `HandoffLoginControllerTest` 동의 7건, 검증기·인가 행), IT `HandoffLoginIntegrationTest.consentFlow`, registry UT(`ConsentControllerTest`·`ConsentServiceImplTest`), 콘솔 `consent.test.ts`·`profile.test.ts`. 문서: 개발자 가이드 §6.1·§11·§13.1, 관리자 매뉴얼 §13, 제품 설명서 F25, 시험 항목 D-18(+1.1 집계에 D-16·D-17 누락 정정), 요구 체크리스트 §3, 인가 매트릭스, 플랜 §5 #8·§9.
- 알려진 것: KR 회원 포털(`editions/idem-kr-portal`)이 부르는 `/api/v1/ext/consent/token`·`/api/v1/ext/consent` 는 hub 에 없다(구 경로) — KR 에디션 후속.

### 1.1 PR-8 · 감사 로그 이상 탐지 — 관찰 모드 (플랜 §5 #7)

- **아웃박스 이후 비동기 점수, 플래그만**: `AuditAnomalyScorer` 가 30초마다 커서(`audit_anomaly_cursor`, UUIDv7 순서) 뒤의 감사 행을 최대 200행 읽어 `AnomalyRules` 5개를 평가하고 `idem_hub.audit_anomaly_flag`(V30) 에 점수·심각도·축·근거를 남긴다. `audit_log` 는 불변, 경보·차단 없음, 인증 경로와 무관. 복제본은 커서 잠금(SKIP LOCKED)으로 하나만 돈다. 첫 실행은 현재 최대 `audit_id` 에 맞춘다(소급 없음), `lag-seconds` 창, WAL 재삽입 행은 제외. 기준 시각은 행의 `occurred_at`.
- **규칙** (`docs/audit-anomaly.md`): `ADMIN_LOGIN_FAILURE_BURST`(10분 5건, 50+10×초과) · `ADMIN_NEW_SOURCE_IP`(30일 기준선, 첫 로그인 제외, 40) · `ADMIN_OFF_HOURS_WRITE`(`idem.hub.zone` 22~07시·주말, 30) · `AGENCY_FAILURE_BURST`(10분 20건 이상 **그리고** 7일 창 평균의 3배, 50+비율×5) · `TICKET_REPLAY`(10분 3건, 70). 축당 창 안 플래그 하나. 설정 `idem.hub.audit.anomaly.*`.
- **검토가 산출물**: `GET/POST /api/v1/admin/anomalies/**`(목록·통계·검토, 전 역할 — AUDITOR 도 검토한다, 인가 매트릭스 별도 행; 테넌트 관리자는 `agencyCode` 필수) → 콘솔 "이상 징후"(필터·근거·정탐/오탐/모름·규칙별 정밀도·"판단"). 검토는 감사 `ADMIN/ANOMALY_REVIEWED`. **3개월 뒤**: 규칙당 검토 20건 이상에서 정밀도 0.7↑ 승격 후보, 0.3↓ 규칙 조정(§4). 지표 `audit.anomaly.scanned.total`·`audit.anomaly.flagged.total{rule}`. AI 장애 요약 스냅샷에 24시간 규칙별 플래그 수.
- 테스트: `AnomalyRulesTest`·`AnomalyAdminControllerTest`·`AdminAuthorizationTest`(+anomalies·ai 행), IT `AuditAnomalyIntegrationTest`, 콘솔 `anomaly.test.ts`. 문서: `docs/audit-anomaly.md`, 관리자 매뉴얼 §12, 제품 설명서 F24, 시험 항목 G-10, 설치 입력, 운영 매뉴얼, 인가 매트릭스.

### 1.1 PR-7 · AI 운영 보조 — 선택 컨테이너 (플랜 §5 #6)

- **세 가지 보조, 전부 관리 API 뒤·인증 경로 밖·저장 없음** (`/api/v1/admin/ai/**`, `AiAssistantService`): ① `POST /profile-draft` 자연어 → 프로파일 JSON 초안 — 서버가 `ServiceProfileValidator` 로 검증해 위반 목록을 같이 돌려주고, 기존 기관이면 `service.code`·테넌트 관리자면 `service.tenant` 를 고정한다. 콘솔 "AI 초안" 카드 → "JSON 탭에 넣기" → 저장은 관리자. ② `GET /audit-summary` 감사 요약 — `AuditDigest` 가 집계(분류·결과·행위·기관별, 실패 상위)와 표본 40행만 보낸다(IP·metadata 제외, 행위자 `ab***`), 테넌트 규칙은 감사 조회와 같다. ③ `GET /incident-summary` 장애 요약(전역 관리자) — `OpsSnapshotService` 가 health 구성요소·웹훅/SCIM 아웃박스·SLO 재시도 큐(상태별·5분 초과 PENDING·24h FAILED·마지막 오류)·감사 FAILURE 1h/24h·감사 유실/WAL 지표를 모으고 LLM 이 판정·확인 순서를 적는다. 콘솔 "AI 운영" 메뉴(스냅샷 표도 그대로 보인다).
- **LLM**: OpenAI 호환 Chat Completions(`LlmClient`, Ollama·vLLM·LM Studio). `idem.hub.ai.*`(`IDEM_HUB_AI_ENABLED` 기본 false, `_BASE_URL`, `_MODEL`, 비밀 `_API_KEY`). **사설망·루프백 밖 엔드포인트는 `_ALLOW_PUBLIC_ENDPOINT=true` 없이는 켜지지 않는다**(데이터가 설치본 밖으로 안 나가게). 꺼지면 `/status` 만 200(콘솔이 메뉴를 숨긴다), 나머지 404 `E-IDO-140`; `E-IDO-141` LLM 실패, `E-IDO-142` 응답 해석 실패, `E-IDO-143` 요청 오류. 호출마다 감사 `ADMIN/AI_PROFILE_DRAFT·AI_AUDIT_SUMMARY·AI_INCIDENT_SUMMARY`(내용 없이 모델·크기·위반 수).
- **설치본**: compose `--profile ai` 의 `idem-ai`(Ollama 0.6.8, 볼륨 `ai-models`, 포트 비공개) + hub 환경변수 pass-through; Helm `ai.*`(hub env, `ai.ollama.enabled` 면 `idem-ai` Deployment/Service, `apiKeySecret`), CI helm-lint 가 렌더·kubeconform. 콘솔 nginx 는 `/api/v1/admin/ai/` 만 읽기 타임아웃 180s.
- 문서: 관리자 매뉴얼 §11, 제품 설명서 F23, 시험 항목 G-9, 설치 입력, 운영 매뉴얼, 인가 매트릭스(`docs/admin-auth.md`).

### 1.1 PR-6 · K8s 실배포 리허설 (플랜 §5 #5)

- **`scripts/k8s/rehearsal.sh`**: Helm 차트를 실제 클러스터에 올려 끝까지 돈다 — `up`(kind + ingress-nginx + 리허설용 PostgreSQL 16·Redis 7) → `install`(비밀 한 벌 Secret, 자체 CA TLS Secret, `helm install --wait`; 리비전·Pod Ready·hub 프로파일·Service 에 관리 포트 없음(M7)·Ingress 호스트·관리 포트 health 검사) → `smoke`(TLS Ingress 경유 + registry·authz·관리 포트 port-forward 로 `install-smoke.sh` ①~⑧) → `upgrade`(운영 전환: prod 프로파일·Mock off, 리비전 2, MOCK 제공자 없음) → `rollback`(리비전 1 로, MOCK 복귀) → `down`(uninstall → Pod 0 → 클러스터 삭제). `CLUSTER=existing` 으로 기관 클러스터에도, `IMAGES=local|archive|registry` 로 이미지 출처를 고른다. 실패하면 Pod·이벤트·로그를 모은다. 코어 에디션만.
- **CI `k8s-rehearsal` 잡**: 차트·스크립트·워크플로가 바뀐 PR(`changes` 잡, 이미지는 `docker-build-check` 가 남긴 아카이브 `idem-*:pr`)과 main push(GHCR `:<sha>`)·수동 실행(`:latest`) 마다 kind 에서 위 스크립트를 돈다. 단계별 소요가 잡 요약에 남는다. 종전 "실제 클러스터 배포는 아직 못 했다"(설치 매뉴얼 §8·차트 README) 정정 — 기관 클러스터(운영 Ingress·바깥 DB) 1회는 남았다.
- **첫 통과 기록**(PR #256, GitHub 호스팅 러너, kind): up 65s · install 84s · 스모크 10s · 업그레이드 45s · 롤백 40s · 제거 13s, 합계 4분 17초 — `scripts/k8s/README.md` 결과 기록.
- **리허설이 드러낸 차트 결함 수리**: Keycloak production 모드(`start`)는 기본 이미지에 없는 빌드 옵션(db·health) 때문에 첫 기동마다 auto-build 를 하는데, 종전 한도 1536Mi 에서 OOMKilled(exit 137) 되어 CrashLoop → 기본 한도 2Gi(Keycloak Operator 기본과 같음) + `keycloak.optimized`(빌드해 둔 이미지로 `start --optimized`) + `KC_PROXY=edge`(deprecated) → `KC_PROXY_HEADERS=xforwarded`.
- 부수: 설치본 스모크에 `HUB_MGMT_URL` 등 관리 포트 주소(분리 배포에서 ① 헬스는 관리 포트, ②′ 는 앱 포트에 actuator 없음 확인). 비밀 생성기 `scripts/lib/gen-install-env.sh` 를 CI 스모크와 리허설이 공용(예시 파일 키 완전성 검사 포함). `docker-build-check` 의 태그를 차트 규칙(`<tag>-<edition>` 은 hub·registry 만)으로.

### 1.1 PR-1 · 연합 인가 정합성 + 할당 변경 전파 + SLO 재시도 (S8-b PR-2·D2 "남긴 것")

- **할당 정책 단일 해석기 (`AssignmentPolicyResolver`)**: Handoff 페이로드·OIDC 토큰 교환·CAST·`AssignmentRule` 이 같은 답을 낸다. 프로파일 `policy.rules[{type:ASSIGNMENT, params}]` 의 파라미터는 블록 `policy.assignment` 을 **조이기만** 한다(`required` OR, `selfSignup` AND). 종전에는 규칙 파라미터 `required=false` 로 규칙은 통과시키면서 상태는 할당 기준으로 계산되는 불일치가 있었다. **동작 변경**: 규칙 파라미터로 할당 필수를 풀거나 셀프 가입을 열 수 없다.
- **운영에서 authz 비활성 금지**: `FailSecureBootGuard` 가 prod/stage 에서 `idem.hub.authz.enabled=false`(항상 빈 역할) 를 기동 거부한다 — 코어 = SSO + IM. `application.yml` 의 "fail-open(빈 역할)" 주석 잔재 정정.
- **할당 변경 이벤트 전파**: authz 가 `assign`(신규·재활성)·`unassign`(상태 변경 시)·할당 만료에 아웃박스 이벤트 `AUTHZ_ASSIGNED`·`AUTHZ_UNASSIGNED`·`AUTHZ_ASSIGNMENT_EXPIRED` 를 적재한다(종전에는 역할 부여·회수·만료만). 새 읽기 전용 피드 `GET /api/v1/internal/authz/events`(키셋 `(createdAt,eventId)`, `X-Internal-Api-Key`). hub `AuthzEventPoller`(`IDEM_HUB_AUTHZ_EVENTS_POLL_ENABLED`, 기본 true, Kafka 유무 무관) → `AuthzEventConsumer` 가 `processed_event` 멱등으로 소비해 기관 웹훅 **`ASSIGNMENT_CHANGED`**(`change`=ASSIGNED·UNASSIGNED·ASSIGNMENT_EXPIRED·ROLE_GRANTED·ROLE_REVOKED·ROLE_EXPIRED, `agencySubjectId`, `roleCode`) 를 적재하고 감사(`AUTHZ/ASSIGNMENT_CHANGED`) 한다. 페이로드에 `qimUserId` 없음. authz V5: 아웃박스 topic 기본값을 코드와 맞추고 피드 인덱스 추가.
- **SLO IdP 단계 재시도 큐**: gate `POST /api/v1/internal/session/logout` 은 Keycloak 실패를 204 로 감추지 않고 **502**(+`X-Idp-Logout-Outcome: FAILED`) 로 낸다. hub `IdpSessionRevoker` 가 비 2xx·예외·FAILED 헤더를 실패로 판정해 `idem_hub.slo_idp_logout_retry`(V28) 에 적재하고 `SloIdpLogoutRetryRelay` 가 지수 백오프(10s·20s·40s·80s·160s, `IDEM_HUB_SLO_RETRY_*`) 로 재시도, 초과 시 FAILED + 감사 `SLO_IDP_LOGOUT_FAILED`. 종전에는 WARN 만 남고 Keycloak 세션이 살아 있을 수 있었다.

### 1.1 PR-5 · SCIM 2.0 아웃바운드 — Idem → 기관 프로비저닝 (플랜 §5 #3)

- **서비스별 opt-in**: 프로파일 `protocol.scim {enabled, baseUrl, credentialRef, groups, onUnassign, onWithdraw}`. 토큰은 프로파일에 없다 — `credentialRef=secrets/agency/{code}/scim-token` 이 hub 환경변수 `SECRETS_AGENCY_{CODE}_SCIM_TOKEN`(K8s Secret) 을 가리킨다(`AgencyCredentialStore`). `baseUrl` 은 백채널 로그아웃과 같은 SSRF 규칙(루프백·사설망 거부, 폐쇄망은 `IDEM_HUB_SCIM_ALLOW_PRIVATE_HOSTS=true`).
- **무엇이 가는가**: 기관향 식별자(agencySubjectId)를 SCIM `externalId`·`userName` 으로 — qimUserId·PII 는 가지 않는다. 할당 → `ENSURE_USER`(있으면 active=true, 없으면 POST /Users), 해제·만료 → `onUnassign`(DEACTIVATE 기본 / DELETE / NONE), 역할 부여·회수 → SCIM Group(displayName=roleCode) 멤버 add/remove(`groups`), registry 정지 → active=false, 탈퇴 → `onWithdraw`(DELETE 기본). 기관이 authz 인바운드 SCIM(`/scim/v2/Groups`) 으로 만든 변경(actor=SCIM)은 되돌이 방지로 밀어내지 않는다.
- **경로**: authz 이벤트(`AuthzEventConsumer`)·registry 정지·탈퇴(`QimEventConsumer` → `ScimUserLifecycleHandler`, 할당된 기관만) → `idem_hub.scim_outbox`(V29, 웹훅 아웃박스와 분리 — 그 표는 릴레이 둘·기관 피드가 읽는다) → `ScimOutboxRelay`(SKIP LOCKED, 10s·20s·40s·80s·160s 백오프, 400/401/403/501 은 즉시 FAILED, `IDEM_HUB_SCIM_*`) → `ScimClient`(RFC 7644 부분집합: `filter=externalId eq`, POST, PATCH replace active / members add·remove, DELETE, Bearer). 감사 `SCIM/SCIM_DISPATCHED·SCIM_DISPATCH_FAILED·SCIM_SYNC_REQUESTED`.
- **관리 API**: `GET /api/v1/admin/services/{code}/scim/status`(아웃박스 집계·마지막 오류), `POST …/scim/sync`(전체 동기화 — ACTIVE 할당 전부를 ENSURE_USER + 역할 그룹으로 적재; 도입·재조정용). authz 내부 API `GET /users/{id}/assignments`, `GET /agencies/{code}/assignments?page&size`. 콘솔 화면은 아직 없다(JSON 탭으로 블록 편집, 할당·규칙 화면과 같은 과제).
- **샘플 기관**: `idem-tenant-sample` 에 SCIM 서버 참조 구현(`/scim/v2/Users`·`/Groups`, 메모리, `AGENCY_SCIM_TOKEN`).
- **결함 수리**: 1.1 PR-1 의 `ASSIGNMENT_CHANGED` 감사가 쓰는 분류 `AUTHZ` 가 `audit_log` CHECK 에 없어 INSERT 가 조용히 실패하고 있었다(WAL 도입 뒤에는 재시도 반복) → V29 가 `AUTHZ`·`SCIM` 을 허용. WAL 재생기는 제약 위반 행을 재시도하지 않고 폐기·`audit.lost.total` 로 센다.

### 1.1 PR-4 · Java 에이전트 저장소 분리 (플랜 §5 #1, 사용자 결정 2026-09-29)

- `idem-agent`·`idem-agent-testbed` 와 에이전트 문서 7건(`docs/idem-agent-*.md`, `internal/architecture/idem-agent-architecture.md`·`jeus-sso-deep-dive.md`, `internal/development/idem-agent-developer-reference.md`)을 모노레포에서 **제거**하고 별도 저장소로 옮긴다. 에이전트가 부르는 검증 API(`/api/v1/agency/token/verify`)는 1.0.x 서버에 없어 1.0 연동 수단이 아니었고(제품 설명서 F7), 살리려면 hub 검증 API·브라우저 토큰 발급 설계가 먼저라 모노레포 밖에서 따로 다룬다.
- 정리: `settings.gradle.kts` include, 루트 `build.gradle.kts` 의 에이전트 제외 분기, 서비스 Dockerfile 6개의 `COPY idem-agent/build.gradle.kts`, `.githooks/pre-push` 대상 목록, `THIRD-PARTY-NOTICES.md`(Byte Buddy agent·Javassist 행), 문서 링크. **CI·설치본·런타임 동작 변경 없음**(어느 모듈도 에이전트를 의존하지 않았다).
- 새 저장소 씨앗: 단일 커밋 번들(코드·테스트베드·문서·README·settings·.gitignore, jar·비밀 없음). 이력은 끌고 가지 않는다 — 옛 `onepass-agent.properties` 의 비밀값 정리 이력(`docs/public-release-checklist.md`)이 모노레포 이력에 있어 새 저장소에 복제하지 않기 위해서다.

### 1.1 PR-3 · 코어 로그인 프런트 — Handoff 브라우저 진입 (플랜 §5 #2) + FE 세션 쿠키 수리

- **코어 로그인 프런트 (hub)**: Handoff 유형(DIRECT·BRIDGE·APACHE_GATE·INTERNAL_SSO) 서비스의 브라우저 진입을 core 가 제공한다. 기관 화면의 "Idem 으로 로그인" 은 **`GET {hub}/api/v1/handoff/login?service=&callback=[&provider=][&level=][&state=]`** 로 보내면 된다. hub 가 기관·활성·연동 유형·`callbackWhitelist` 를 검사하고(밖이면 오류 화면 — 콜백으로 되돌리지 않는다), 본인인증 SPI 제공자(플러그인)로 로그인(제공자가 하나면 자동, 여럿이면 선택 화면 `/start`, 브로커 `broker:<name>` 은 `IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS` 로 허용) → `/continue` 에서 registry 확정·FE 세션·`feSessionId` 쿠키 → **hub 안에서 발급**(API 발급과 같은 정책·레이트리밋·감사) → `302 callback?ticketId=…[&state=…]`. 정책 거부는 `302 callback?error=E-IDO-120&error_description=…[&state=…]`. 기관 API 키는 브라우저 어디에도 없고 기관은 종전대로 서버 간 `verify` 만 한다. 진입 상태는 Redis(`idem:handoff:login:*`, 10분, 1회)에만 있어 쿼리로 기관·콜백을 바꿀 수 없다. 화면은 CSP(`default-src 'none'`) 안에서 링크만 쓰는 최소 HTML — 운영기관이 자기 화면을 원하면 같은 URL 계약으로 대체한다. 진입 경로는 IP 레이트리밋(`/api/v1/auth/**` 와 같은 규칙) 대상.
- **FE 세션 쿠키 이름 불일치 수리 (결함)**: 발급 쪽(Keycloak·NonOidc 콜백, `/oidc/complete`, `/api/v1/fe-session`, KR 전환)은 `feSessionId` 를 쓰고 Handoff 발급 API 와 CAST 는 `Fe-Session-Id` 를 읽어 **브라우저에서 API 발급은 항상 `E-IDO-107`** 이었다(단위·통합 테스트가 쿠키를 직접 심어 드러나지 않았다). `FeSessionCookie.NAME`(`feSessionId`) 하나로 통일. **동작 변경**: `POST /api/v1/handoff/issue` 와 `POST /api/v1/agency/cast/issue` 가 읽는 쿠키 이름이 `feSessionId` 다(문서도 정정).
- **발급 API 기관 바인딩 (결함)**: `POST /api/v1/handoff/issue` 가 `X-Agency-Code`(키 검증된 기관) 과 본문 `agencyCode` 를 비교하지 않아 어느 기관 키로든 다른 기관 티켓을 발급할 수 있었다 → 불일치는 `403 E-AGENCY-302`.
- **qsign 모드 FE 세션 쿠키 전달 (결함)**: gate 콜백 → hub `/api/internal/v1/oidc/complete` 응답의 쿠키를 gate 가 전달하지 않아 설치본 기본(qsign) 모드에서 브라우저에 FE 세션 쿠키가 닿지 않았다. hub 가 1회용 바인드 코드 URL(`{public-url}/api/v1/fe-session/bind?code=…`, 60초, `idem:fe:bind:*`) 을 redirectUrl 로 돌려주고 브라우저가 거기서 쿠키를 받은 뒤 returnUrl 로 간다.
- **본인인증 SPI 절차 공유**: `IdentityLoginService`(initiate·complete·registry 확정·감사) 를 API(`/api/v1/auth/providers/**`)와 로그인 프런트가 함께 쓴다(동작 동일).
- **설정**: `idem.hub.public-url`(`IDEM_PUBLIC_URL_HUB`, 기본 `http://localhost:8083`) — hub 가 브라우저를 되돌릴 자기 주소(compose·Helm 반영). `idem.hub.handoff.login.broker-providers`.
- **샘플 기관 (`idem-tenant-sample`)**: `GET /agency/login` → hub 로그인 프런트 → `GET /agency/callback?ticketId&state`(state 쿠키 검증, 서버 간 verify, AGSID 세션) — 브라우저가 올 수 있는 Handoff 콜백 참조 구현(종전 `POST /agency/entry` 는 기관 키가 필요해 브라우저가 직접 올 수 없었다). `idem.sample.public-url`(`AGENCY_STUB_URL`), `idem.sample.ido.public-url`(`IDEM_PUBLIC_URL_HUB`).
- **설치본 스모크 ⑦b**: DIRECT 프로파일 PUT → `rotate-key` → 진입 → MOCK → 발급 → 콜백(ticketId·state·`feSessionId` 쿠키) → verify → 재검증 409 → 화이트리스트 밖 403. 종전 개발자 가이드의 "브라우저 경로가 시뮬레이터·D-10 으로 검증돼 있다" 는 서술은 부정확했다(시뮬레이터는 서버 간 발급만, D-10 은 API 만) — 정정.

### 1.1 PR-2 · 감사 WAL 폴백 + 그룹·속성 규칙 할당 (S8-b PR-2·H-16 "남긴 것" 마감)

- **감사 WAL 폴백 (hub)**: `idem_hub.audit_log` INSERT 가 실패하면 항목을 버리지 않고 로컬 JSON Lines WAL(`AuditWal`, `IDEM_HUB_AUDIT_WAL_DIR`, 기본 `./data/audit-wal`, append + fsync)에 남긴다. `AuditWalReplayer` 가 주기(`IDEM_HUB_AUDIT_WAL_REPLAY_INTERVAL_MS`, 기본 60초)마다 세그먼트를 회전해 `ON CONFLICT (audit_id) DO NOTHING` 으로 재삽입(원래 `occurred_at` 보존, 부분 실패 시 남은 줄만 다시 씀). 재삽입 행은 `kafka_published=false` 라 기존 Kafka 재발행 스케줄러가 이어받는다. 종전(1.0.1)에는 WARN 한 줄 남기고 감사 항목이 사라졌다. 지표 `audit.wal.appended.total`·`audit.wal.replayed.total`·`audit.wal.pending.lines`·`audit.lost.total`(WAL 마저 실패). prod/stage 에서 `IDEM_HUB_AUDIT_WAL_ENABLED=false` 는 기동 거부. compose 는 named volume `hub-audit-wal`, Helm 은 `hub.auditWal.{dir,existingClaim}`(기본 emptyDir) 에 둔다 — 파드 삭제까지 버티려면 PVC.
- **그룹·속성 규칙 할당 (authz + hub)**: authz V6 `authz_assignment_rule`(`GROUP`: `agencyCode:roleCode` 역할이 유효한 사용자 / `ATTRIBUTE`: 발급 컨텍스트 속성 `authLevel`·`providerCode` 가 허용 값 목록에 있는 사용자, `*` = 값 있으면 통과, `expiresDays` = 실체화 할당 유효 일수) + `authz_assignment.rule_id`. 규칙은 hub 발급 경로의 **접근 평가 시점에 실체화**된다: 직접 할당이 없으면 규칙을 순서대로 보고 첫 일치에서 `source=RULE` 할당을 만든다(`AUTHZ_ASSIGNED` 전파·감사 `ASSIGN`). `source=RULE` 할당은 매 평가마다 그 규칙을 재확인해 꺼졌거나 불일치면 회수(`UNASSIGNED` 전파) 후 다른 규칙을 본다. 규칙 비활성화(`DELETE /assignment-rules/{id}`)는 그 규칙이 만든 ACTIVE 할당을 즉시 회수한다. 직접 할당(CONSOLE·SCIM·API·SELF_SIGNUP·ROLE_GRANT)이 있으면 규칙은 보지 않고, 명시 회수된 직접 할당은 규칙이 되살리지 않는다(거부가 이긴다; 만료된 한시 할당은 규칙 대상). 내부 API `POST/GET /api/v1/internal/authz/assignment-rules`, `DELETE /assignment-rules/{id}`(→ `{revoked}`), **`POST /users/{id}/access`**(`{agencyCode, attributes}`, hub Handoff 발급·OIDC 토큰 교환·CAST 가 호출; verify 경로의 `GET /access` 는 읽기 전용 그대로). hub 는 `AssignmentContext` 의 두 키(`authLevel`·`providerCode`)만 보낸다 — 프로파일 identity 속성(PII)은 인가 서비스로 가지 않는다. 감사 `RULE_CREATED`·`RULE_DISABLED`, 오류 `E-AUTHZ-404-RULE`. 관리 콘솔 화면은 아직 없다(할당 관리 화면과 함께, `post-1.0-plan` §2.3).

## [1.0.1] — 2026-09-26

3차 적대적 점검(`docs/analysis/adversarial-review-1.0.md`) 후속. PR-A(보안, #244) → PR-B(설치본, #245) → PR-C(기능·문서). 태그 `v1.0.1`.

### 보안 (PR-A)
- **관리 API 인증 우회 수정 (H1)**: `AdminAuthFilter` 가 원본 URI 를 정규화(`RequestPath`)해 보호 경로를 판정하고, 경로 파라미터(`;x`)·퍼센트 인코딩(`%61`)·점 세그먼트·중복 슬래시로 위장한 요청은 세션과 무관하게 403 + 감사(`non-canonical path`). 모든 관리 엔드포인트(읽기 포함)와 Handoff 강제 취소가 `AdminPrincipal` 인자를 받아 필터를 지나쳐도 401 로 끝난다.
- **gate 프록시 경로 이탈 수정 (H2)**: `KeycloakProxy` 가 정규형 경로만 전달하고 설정된 realm 아래·`/resources/**` 만 허용 — `..`/`%2e%2e` 로 Keycloak 관리 콘솔·master realm·admin REST 에 닿을 수 없다(400 `invalid_request`). Location 재작성은 호스트·포트 비교(루프백 별칭 포함)로 내부 URL 누출을 막는다.
- **relay Flyway 제거 (H3)**: relay 가 `idem_hub` 에 `repair()` 를 돌려 hub 마이그레이션 이력을 지우던 결함. `BatchFlywayConfig`·relay `V19` 삭제, `shedlock` 은 hub `V27` 이 만든다.
- **관리자 역할·테넌트 변경 시 세션 종료 (M2)**, **TOTP 코드 1회 사용 (M3, RFC 6238 §5.2)** — 같은 스텝의 코드 재사용은 `E-IDO-134` "이미 사용한 2단계 인증 코드"(Redis `idem:admin:totp:{adminId}:{step}`), `scripts/lib/admin-login.sh` 는 다음 스텝으로 재시도.
- **Back-Channel Logout 검증 강화 (M4)**: `aud` 는 원소 정확 일치(`idem-gate-foo` 거부), `iat`·`jti` 필수, `exp`/최대 수명 검사, `jti` 재사용 거부(`idem:gate:bc-logout:jti:*`).
- **`backchannelLogoutUri` 검증 (M15)**: 공개 http(s) 호스트만 — 루프백·사설망·링크로컬·`.local/.internal`·이름만인 호스트(컨테이너 이름) 거부(SSRF).
- **gate 공개 OIDC 프런트 IP 레이트리밋 (M17)**: `/realms/**` 에 IP 당 20/s·300/min(`IDEM_GATE_FRONT_RL_*`), 초과 429 `rate_limited`, Redis 장애 시 503(fail-closed). `X-Forwarded-For` 는 `trust-forwarded-for=true` 일 때 마지막 홉만.
- hub: 지원하지 않는 메서드·Content-Type 은 500 이 아니라 405 `E-IDO-405`·415 `E-IDO-415`. authz: 없는 경로·메서드·미디어 타입도 플랫폼 본문(`E-AUTHZ-404/405/415`, 경로 반사 없음).
- 주석 정정: registry `QimWebMvcConfig`(상태 API 는 내부 키 필수), 레이트리밋 Redis 키 접두 `idem:*`, relay ShedLock 표 위치.

### 설치본 (PR-B)
- **Helm Pod 기동 (H4)**: 모든 Idem 이미지가 숫자 UID/GID 1001(`USER 1001:1001`)로 바뀌고 차트가 `runAsUser/runAsGroup/fsGroup`(앱 1001, Keycloak 1000)을 명시한다 — 종전에는 `runAsNonRoot` 가 이름 사용자를 거부해 앱 Pod 전부 `CreateContainerConfigError`.
- **`global.imageRegistry` 접두 (H5)**: Idem 이미지(짧은 이름)에만 붙는다. Keycloak·postgres 는 `image.registry: ""`.
- **관리 콘솔·KR 포털 이미지 (H6)**: `.dockerignore` 예외로 두 Dockerfile 이 빌드된다. CI `docker-build`(main, GHCR)·`docker-build-check`(PR) 매트릭스에 `idem-console-admin`·`idem-kr-portal` 추가 — `cd.yml` 이 배포하던 이미지가 이제 실제로 만들어진다.
- **업그레이드 데이터 고아 방지 (H7)**: `init-db.sql` 은 구 스키마(`ido`·`qsign`·`qim`·`authz`)가 있으면 새 스키마를 만들지 않는다(Helm 훅·compose 공통). `LegacySchemaRename` 과 `rename-db-1.0.sh` 는 구·신 스키마가 둘 다 있고 새 쪽에 Flyway 이력이 없으면 멈춘다(이력이 있으면 "구 스키마 남음" 경고). 스키마 존재는 `pg_namespace` 로 본다.
- **`rename-db-1.0.sh` (H8)**: 실행 사용자가 `onepass` 여도 임시 슈퍼유저를 만들어 역할을 옮긴다. `IDEM_DB_PASSWORD` 가 있으면 rename 뒤 비밀번호를 다시 설정(MD5 비밀번호는 rename 으로 지워진다), 없으면 경고.
- **Flyway repair 1회 (M1)**: 매 기동 `repair()` 대신 `validate` 를 먼저 하고 체크섬 불일치만 있을 때 1회 repair. 빠진·실패한 마이그레이션은 검증 오류로 드러난다. `IDEM_NAMING_LEGACY_REPAIR=false` 면 repair 하지 않는다.
- **`SPRING_PROFILES_ACTIVE=prod` (M6)**: compose(`IDEM_SPRING_PROFILE`)·Helm(`appDefaults.springProfile`)·CI 설치 스모크 모두 prod 프로파일로 뜬다. 켜 보니 hub 가 기동을 거부했다 — `prod` 에서는 KMS Off(평문 키 재료)가 금지되는데 설치본에 Vault 가 없다. 새 KMS provider **`local`**(`LocalMasterKeyKmsClient`): 설치본 비밀 `IDEM_HUB_KMS_MASTER_KEY`(base64 32바이트)로 회전된 Handoff 키 재료를 AES-256-GCM 봉인(`local:v1:` 접두). 1.0 이 남긴 평문 재료는 WARN 과 함께 읽는다(`IDEM_HUB_KMS_LOCAL_ACCEPT_LEGACY`). compose·Helm·CI 기본이 `local`, Vault 는 `provider=vault`.
- **actuator 관리 포트 (M7)**: `management.server.port=${IDEM_MANAGEMENT_PORT:${server.port}}`. Helm 은 9090 으로 분리하고 Service·Ingress 는 앱 포트만 내보낸다(프로브도 관리 포트). compose 는 앱 포트 그대로 — 리버스 프록시가 `/actuator` 를 막는다(문서).
- **compose 플러그인 플래그 (M8)**: `IDEM_PLUGINS_NICE_OACX_ENABLED`·`IDEM_PLUGINS_ANYID_ENABLED` 를 `install.env` 로 켠다.
- **Keycloak (M9·M10)**: Helm `KC_HOSTNAME_ADMIN_URL` 기본 `http://localhost:8088`(port-forward), `replicaCount>1` 은 `KC_CACHE_STACK` 없이는 렌더링 거부. realm-export 의 내부 client redirect URI·webOrigins 는 `${IDEM_PUBLIC_URL_GATE}`·`_HUB`·`_CONSOLE` 자리표시자 — compose·Helm·CI 가 Keycloak 에 그 값을 준다.
- **프로파일 `limits.tps/daily` 적용 (H9, PR-C)**: Handoff 발급(`HandoffServiceImpl`)과 표준 OIDC 토큰 교환(`OidcRpAccessService`)이 프로파일 한도를 `AgencyRateLimiter` 에 전달한다(없으면 설치본 기본 200 tps·1,000,000/일). 초과는 Handoff `429 E-AGENCY-306`, OIDC 토큰 교환 `429 temporarily_unavailable` + `Retry-After`(gate).
- **문서 정정 (PR-C)**: 온보딩 예시 `schemaVersion: 1`(정수)·모르는 키는 400·`INACTIVE` 는 authorize 단계 400·`status` 생략 시 ACTIVE·admin-login 환경변수 이름; 관리자 매뉴얼 PUT 순서(테넌트 → 스키마 → 저장 → Keycloak, 같은 트랜잭션); `install-inputs` 읽는 쪽 3건·`IDEM_HUB_INTERNAL_SIG_SECRET` 규칙·완료 판정 regex `[A-Z0-9_]`(CI 도); 제품 설명서 지표 이름(`slo.*` 등, hub prometheus 미등록)·감사 표현·K8s/Helm 버전 근거·주체 스킴 `PLATFORM_ID`·SCIM 인바운드; 시험 항목표 자동화 재집계(51 중 자동 41 = CI 37 + 로컬 IT 4, 수동 10)와 GS 착수 문서.
- **개명 잔재·가드 (PR-C)**: KR 포털 FE 의 `IDO_API_*`·`X-IDO-API-Key`·`ucube-qsign`·`onepassCli`·`QSIGN_*`, 스모크의 `AUTHZ_URL` 정리. `NamingGuardTest` 가 FE 소스(`.ts/.tsx`)·`.py`·Dockerfile·`AUTHZ_/BATCH_` 접두도 본다. <!-- docs-lint:ignore -->
- 버전 1.0.1 (루트 build, 콘솔 package, Helm Chart, 매뉴얼).
- LOW: Trivy 스캔이 `docker-build` 의 실제 이미지를 스캔한다(종전 `helm-lint` 끝에서 존재하지 않는 이미지를 스캔하고 항상 통과). `DB_SSLMODE`/`IDEM_*_DB_SSLMODE` 로 gate·hub·authz 도 JDBC TLS 를 켤 수 있다(Helm `infra.postgres.sslMode`). Helm `idem.host` 가 경로·포트 있는 URL 을 다룬다. 문서: Docker Compose ≥ 2.17.

## [1.0.0] — 2026-09-26

첫 동결 릴리스. 2026-09-10 부터의 범용화(`docs/generalization-plan.md` S1~S9·D1~D3)를 마감한다.

### 제품
- 제품 3개 재편: Idem SSO(`idem-gate`·`idem-hub`) · Idem IM(`idem-registry`·`idem-authz`) · KR 에디션(`editions/`, 플러그인). 코어는 에디션을 모른다(가드 테스트).
- 개명 OnePass → Idem 완료: 패키지 `io.github.hipstermin.idem.*`, 설정 키 `idem.*`, 환경변수 `IDEM_*`, DB `idem`·스키마 `idem_*`, Keycloak realm `idem`·client `idem-gate`/`idem-hub`. 구 이름은 1 릴리스 호환 계층(`LegacyNames`·`LegacySchemaRename`).
- 표준 OIDC 제공(OIDC_RP): issuer 는 공개 gate URL, Keycloak 은 숨김, client 자동 프로비저닝, PKCE 필수, 토큰 교환 시 정책 판정, SLO·Back-Channel Logout.
- 서비스 프로파일(JSON 스키마 v1): 프로토콜·주체 스킴·속성 카탈로그/마스킹/매핑·정책(인증 수준·제공자·세션·점검·규칙·할당)·한도·UI. 정책 시뮬레이션.
- 연합 인가: 역할 원장·할당(사용자·그룹 ↔ 서비스)·만료·회수, 미할당 거부 또는 GUEST.
- 관리자 인증·인가: 자체 계정 + TOTP 2단계, 역할 3종, 테넌트 범위, 잠금·비밀번호 정책·CSRF, 감사 검색. 관리 콘솔 `idem-console-admin`.
- 본인확인 SPI(`IdentityVerificationProvider`) 와 플러그인(Mock · KR: NICE OACX·Any-ID). 벤더 SDK·자격증명은 저장소 밖.
- registry: 없는 경로는 500 이 아니라 404 표준 오류 본문(`E-IM-404`)으로 답한다 — KR 전용 경로를 코어에 부른 경우를 도구가 구분할 수 있다.
- fail-secure: 필수 비밀 없으면 기동 거부, 의존 장애 시 거부, 시드 기관 없음, Mock 기본 off. `CryptoProvider` SPI 로 암호 모듈 교체 가능.

### 설치본
- Docker Compose 단일 설치본(PostgreSQL·Redis·숨긴 Keycloak·앱·콘솔, Kafka 없음) — CI 가 PR 마다 실기동 스모크 8단계.
- Helm 차트 `infra/helm/idem` — 같은 계약, `global.edition` core/kr, 비밀 한 벌, pre-install 스키마 Job. 이미지 `<tag>-<edition>`.
- 0.x → 1.0 업그레이드: `scripts/upgrade/rename-db-1.0.sh` + 첫 기동 자동 스키마 rename·Flyway repair.
- KR 회원 일회성 이관 도구 `scripts/kr-member-import`.

### 문서
- 설치·입력값·온보딩·요구사항 체크리스트·관리자 인증·개명 대응표, 1.0 매뉴얼 초안 4종(`docs/manuals/`), GS 착수 문서.

### 알려진 제한
- SAML SP·SCIM 아웃바운드·동의 카탈로그·Audit Sink SPI 없음. API 경로·오류 코드(`E-IDO-1xx`, `/admin/agencies`)와 에이전트 설정 키(`onepass.agent.*`, 외부 계약)는 1.0 에서 동결, 개명은 2.0.
- 실제 K8s 배포·오프라인 설치·백업 복구는 리허설 전(`docs/manuals/installation-manual.md` §8).

[1.0.0]: https://github.com/HipsterMIN/integration-sso/releases/tag/v1.0.0
