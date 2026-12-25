# Idem 2.0 관리자 매뉴얼

> 2.0 동결 문서(PR-2.0-4c 에서 다시 썼고 PR-2.0-4d, 2026-12-25 에 재시험과 화면 캡처를 채웠다). 그림 20장(`images/console/`)은 모두 2.0.0 빌드를 띄워 다시 찍었다. 이 문서의 화면 이름 · 버튼 글자는 콘솔의 화면 코드(`idem-console-admin/src/`)와 그림에서, 경로 · 오류 코드는 관리 API 컨트롤러와 `PlatformErrorCode.java` 에서 확인한 것이다(§10).

> 대상: 운영기관 관리자(SYSTEM_ADMIN · POLICY_ADMIN · AUDITOR). 관리 콘솔(`idem-console-admin`, 공개 URL `{console}`)의 화면과 그 뒤의 관리 API(`/api/v1/admin/**`)를 기능별로 적는다. 인증·인가 모델은 `docs/admin-auth.md`, 기관 온보딩 절차는 `docs/onboarding-guide.md`.

콘솔의 메뉴는 "기관" · "테넌트" · "감사" · "이상 징후" · "동의 항목"(전역 관리자만) · "이용자 계정"(전역 SYSTEM_ADMIN 만) · "관리자"(전역 SYSTEM_ADMIN 만) · "AI 운영"(AI 운영 보조가 켜져 있고 전역 관리자일 때만)이다. 오른쪽 위에 로그인한 사용자 · 역할과 "비밀번호" 링크가 있다.

## 1. 로그인·2단계·비밀번호

| 화면 | 하는 일 | 규칙 |
|---|---|---|
| 로그인 | 사용자명·비밀번호 → 2단계 코드 | 실패 5회 → 15분 잠금(`E-HUB-133`). 세션 쿠키 `idemAdminSid`, 유휴 15분 · 절대 8시간 · 동시 1개(새 로그인이 이전 세션을 끝낸다) |
| 첫 로그인 | 인증 앱으로 **QR 을 찍거나**(`otpauth://` URI 를 브라우저 안에서 QR 로 그린다, 서버·네트워크로 다시 나가지 않는다) base32 비밀을 직접 입력 → 코드 입력 → **비밀번호 변경 강제**(`E-HUB-137`) | 비밀번호 정책: 10자 이상, 대/소문자·숫자·특수문자 중 3종, 사용자명 포함 금지, 최근 3개 재사용 금지 |
| 비밀번호 변경 | 현재 비밀번호 + 새 비밀번호 + 새 비밀번호 확인(오른쪽 위 "비밀번호" 링크) | 감사 `ADMIN_PASSWORD_CHANGED` |
| 로그아웃 | 세션 종료 | 이후 같은 쿠키는 401 |

![로그인 화면](images/console/01-login.png)

![첫 로그인 — 2단계 등록 QR 과 base32 비밀](images/console/02-mfa-enroll-qr.png)

![첫 로그인 — 비밀번호 변경 강제](images/console/03-password-change-forced.png)

![비밀번호 변경 화면 — 현재 · 새 · 확인 세 칸과 규칙 안내](images/console/18-password.png)

첫 관리자(`admin`)는 설치 때 `IDEM_HUB_ADMIN_BOOTSTRAP_PASSWORD` 로 만들어진다. 관리자가 한 명이라도 있으면 그 값은 더 쓰이지 않는다. 인증 앱을 잃은 관리자는 다른 SYSTEM_ADMIN 이 **2단계 초기화**(§6) 한다. 관리자 계정은 **관리 콘솔에 들어오는 사람**이고, 서비스의 이용자가 로그인하는 아이디 · 비밀번호 계정은 따로 있다(§15).

## 2. 서비스(연동기관) 목록·상세

- **목록**(메뉴 "기관", 제목 "기관(Service)"): 관리자의 테넌트 범위 안 서비스만 보인다(SYSTEM_ADMIN 은 전부). 코드·이름·연동·인증수준·상태(ACTIVE/INACTIVE)·수정 시각. 서버 페이징(한 페이지 50, 최대 200)과 검색(코드·이름 부분 일치, 대소문자 무시) — 입력 300ms 뒤에 검색하고 검색어가 바뀌면 1쪽으로 돌아간다. 쓰기 권한이 있으면 "새 기관 온보딩" 버튼이 있다.
- **상세**(행을 누른다): 프로파일 폼(§3), "상태·API 키" 카드(활성화/비활성화 · API 키 회전 — API 키는 Handoff 로 붙는 기관의 것이다), "웹훅 서명 비밀" 카드(§9), "표준 OIDC client" 카드(§4 — `protocol.type=OIDC_RP` 인 서비스에만 나온다), "정책 시뮬레이션"(§5), "동의 항목 — 이 서비스 전용"(§13), "할당 관리 — 사용자·역할"(§14), 변경 이력.
- API: `GET /api/v1/admin/services?page&size&q` → `{items, page, size, total}`, `GET /api/v1/admin/services/{code}`, `GET …/{code}/profile`, `GET /api/v1/admin/services/profile-schema`, `GET …/{code}/history`, `POST …/{code}/activate` · `deactivate` · `rotate-key`(새 키가 응답에 한 번만 나온다).

![기관 목록 — 검색·페이징](images/console/04-services-list.png)

![기관 상세 — 프로파일 폼](images/console/05-service-detail-profile.png)

![기관 상세 — 상태·API 키 카드](images/console/06-status-api-key.png)

![기관 상세 — 변경 이력(변경 사유 포함)](images/console/11-history.png)

## 3. 프로파일 작성·수정

콘솔 **새 기관 온보딩 / 편집** — 폼은 "폼" 과 "JSON (전체 스키마)" 탭이 있고 필수 항목은 `schemaVersion`·`service`·`protocol`·`policy`. 스키마 파일은 `idem-hub/src/main/resources/service-profile/service-profile.v1.schema.json` 이고 최상위는 `schemaVersion` · `service` · `protocol` · `identity` · `policy` · `limits` · `consent` 일곱 개다. **`protocol.security` · `ui` 는 없다**(선언만 있고 동작이 없어 2.0 에서 뺐다). 저장(`PUT …/{code}/profile`)은 다음을 한 번에 한다:

1. 테넌트 범위 확인(`403 E-HUB-131`)
2. 스키마 검증(위반이면 400 + 오류 목록, 저장 안 됨)
3. 저장 + 감사(변경 사유 `X-Change-Reason` 포함 — 폼의 "변경 사유 (감사 기록, 선택)")

**프로파일 저장은 바깥을 부르지 않는다.** `protocol.type=OIDC_RP` 의 client 는 프로파일 그 자체라서 따로 만들어지는 것이 없다. 저장 뒤에 client secret 을 **한 번은 발급**해야 한다(§4).

주요 항목(폼의 이름 → 프로파일 키):

| 폼 | 키 | 비고 |
|---|---|---|
| 서비스 — 기관 코드 · 이름 · 상태 · 테넌트 | `service.code` · `name` · `status` · `tenant` | 코드는 영문·숫자·`_`·`-` 2~64자, 저장 뒤 변경 불가. 테넌트를 비우면 `DEFAULT` |
| 연동 프로토콜 — 유형 | `protocol.type` | `OIDC_RP`(표준 OIDC) · `DIRECT` · `BRIDGE` · `APACHE_GATE` · `INTERNAL_SSO`(뒤의 넷은 Handoff 티켓) |
| OIDC_RP 의 redirect URIs · post-logout redirect URIs · Back-Channel Logout URI · client 인증 방식 · PKCE | `protocol.oidc.redirectUris` · `postLogoutRedirectUris` · `backchannelLogoutUri` · `clientAuthMethod` · `requirePkce` | redirect URI 는 줄마다 하나, 와일드카드·fragment 금지. client 인증 방식은 `CLIENT_SECRET_BASIC`(기본) · `CLIENT_SECRET_POST` |
| Handoff 유형의 콜백 허용 목록 등 | `protocol.endpoints.callbackWhitelist` · `bridge` · `apacheGate` · `ssoDomain` · `ssoEntry` | |
| 식별자·속성 | `identity.subjectScheme` · `attributes` | 스킴: `PAIRWISE_HMAC`(기본) · `PLATFORM_ID` · `EMAIL` · `PHONE` · `EXTERNAL_SUB` |
| 정책 | `policy.minAuthLevel`(L1·L2·L3) · `allowedProviders` · `session` · `assignment.required` · `selfSignup` · (폼 밖) `maintenance` · `rules` | |
| 한도 | `limits.tps` · `daily` | |
| 동의 | `consent.enabled` · `includePlatform` | §13 |

상태 `service.status`: `INACTIVE`(작성·시험 — 실 로그인 거부) / `ACTIVE`(운영). 생략하면 스키마 기본값 **ACTIVE** 다. 승인은 SYSTEM_ADMIN 이 ACTIVE 로 저장하는 것이다(`onboarding-guide.md` §4). 프로토콜 유형·주체 스킴 변경은 사용자 식별자가 바뀌므로 점검 시간에 기관과 합의해 한다.

**`policy.session`(세션 한도)의 뜻**: 그 서비스의 판정에만 쓰인다. Idem 의 로그인 세션을 조이거나 끝내지 않는다(`CHANGELOG.md` 의 `PR-2.0-fix-14`, `docs/oidc-issuer-design.md` §6.3).

- `absoluteMinutes` — 그 서비스가 받는 인증의 나이다(인증한 때에서 잰다, `max_age` 와 같다). 넘었으면 그 서비스에는 다시 인증하고 들어간다(`prompt=none` 이면 `login_required`).
- `idleMinutes` — 그 서비스의 활동(승인 · 토큰 갱신)에서 잰다. 다 되면 그 서비스의 토큰 갱신 · userinfo 가 거부된다.
- `concurrent` — 그 서비스에 로그인한 세션끼리 센다. 넘으면 오래된 로그인이 **그 서비스에서만** 밀려난다. 다른 서비스에는 그대로 통하고 Idem 세션도 끝나지 않으므로, 이때 Back-Channel Logout · 로그아웃 webhook 은 나가지 않는다. 표준 OIDC 의 RP 는 다음 토큰 갱신(`invalid_grant`)이나 userinfo(401 `invalid_token`)에서 알게 된다.
- Handoff 로 붙는 기관에는 같은 값이 페이로드의 `sessionPolicy` 로 나가 기관이 제 세션에 적용한다.

![새 기관 온보딩 — 프로파일 폼(서비스·연동 프로토콜·식별자·속성·정책·한도·동의)](images/console/12-onboarding-new.png)

## 4. OIDC client

**client 는 서비스 프로파일 그 자체다**(`protocol.type=OIDC_RP`). `client_id` 는 서비스 코드이고(1.2 의 `idem-svc-{code}` 는 없다), issuer 는 gate 의 공개 주소(경로 없이), Discovery 는 `{issuer}/.well-known/openid-configuration` 이다. Authorization Code + PKCE(S256), scope 는 `openid` · `profile`. PKCE 는 기본으로 필수고 프로파일의 `protocol.oidc.requirePkce=false` 로 서비스별로 끈다(PKCE 를 못 보내는 RP 에만 — 끈 서비스에서도 RP 가 보낸 PKCE 는 검증한다).

기관 상세의 "표준 OIDC client" 카드가 보이는 것:

| 항목 | 뜻 |
|---|---|
| client_id | 서비스 코드 |
| issuer · discovery | gate 의 공개 주소 · Discovery 주소 |
| client | "프로파일이 곧 client"(또는 "표준 OIDC 가 아님") · 켜짐/꺼짐(서비스가 ACTIVE 인가) |
| client_secret | 발급됨(시각) 또는 "없음 — 발급해야 토큰을 받는다" |
| redirect URIs | 프로파일의 `protocol.oidc.redirectUris` |

- **secret 발급·회전**(카드의 "client secret 발급" / "client secret 회전" 버튼, API `POST /api/v1/admin/services/{code}/oidc-client/secret`): hub 가 새 secret 을 만들어 응답에 **한 번만** 보이고 hub 에는 해시만 남는다. 프로파일을 저장한 뒤 한 번은 발급해야 한다 — 발급 전의 client 는 토큰을 받지 못한다. 기관에는 **issuer · client_id · client_secret** 셋만 안전한 경로로 전달한다(나머지는 RP 가 Discovery 로 찾는다). 콘솔의 회전은 옛 secret 을 바로 무효로 한다 — 기관과 시각을 맞춘다. 겹쳐 받게 하려면 API 에 `?overlapHours=`(0~168, 기본 0)를 준다 — 옛 secret 을 그 시간만큼 함께 받는다. 감사에 남는다. `OIDC_RP` 가 아닌 서비스는 `400 E-HUB-121`.
![표준 OIDC client 카드 — client_id · issuer · discovery · client 상태 · secret 발급 시각 · redirect URIs, 버튼 "client secret 회전"](images/console/19-oidc-client.png)

- **상태 보기**(`GET …/{code}/oidc-client`): `provisioned` · `clientId` · issuer · discoveryUrl · redirectUris · `enabled` · `secretIssued` · `secretRotatedAt`. secret 은 보이지 않는다.
- 서비스에 `ACTIVE` 가 아니거나 Idem 의 정책(점검 · 인증수준 · 허용 제공자 · 사용자 상태 · 할당)이 거부하면 코드가 나가지 않고 RP 의 콜백으로 `error=access_denied`(사유 `E-HUB-1xx`)가 돌아온다. 코드 교환 · 토큰 갱신 · userinfo 때 다시 판정한다. 토큰 수명은 인가 코드 60초 · 액세스 토큰 5분 · ID 토큰 30분이고 refresh 는 세션이 끝나면 함께 끝난다(`docs/oidc-issuer-design.md` §6.3).

### 4.1 로그아웃

관리자가 설정으로 만지는 것은 프로파일의 두 항목이다.

| 항목 | 뜻 |
|---|---|
| `protocol.oidc.postLogoutRedirectUris` | RP 가 시작하는 로그아웃(`GET`·`POST {gate}/connect/logout?id_token_hint&client_id&post_logout_redirect_uri&state`)이 끝난 뒤 브라우저가 돌아갈 주소의 목록. 프로파일에 글자까지 같은 값만 받는다. 맞지 않으면 gate 의 오류 화면(400)에서 끝나고 어디로도 보내지 않는다 |
| `protocol.oidc.backchannelLogoutUri` | 세션이 끝나면 gate 가 이 서비스(RP)에 Back-Channel Logout 을 보내는 주소 |

세션이 끝나는 길은 셋이고 gate 가 하는 일은 같다 — 그 세션의 인가 상태(토큰)를 모두 폐기하고, 그 세션으로 토큰을 받아 간 모든 client 에 Back-Channel Logout 을 보낸다: ① RP 가 시작한 로그아웃(gate → hub 의 로그아웃 프런트), ② 이용자의 로그아웃(hub 의 단일 로그아웃), ③ 관리자 · 정책이 끝낸 세션(계정 잠금 · 탈퇴 · 이용자 계정을 끄거나 임시 비밀번호 · 2단계를 다시 낸 경우). 알아 둘 것:

- RP 가 내부망(사설 주소)에 있으면 gate 는 기본으로 통지를 보내지 않는다 — 그런 설치본은 `IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS=true`(`docs/install-inputs.md` §4). `backchannelLogoutUri` 는 IP 글자가 아니라 이름으로 적는다.
- gate 의 서명 키를 회전한 뒤 물린 키는 JWKS 에 `IDEM_GATE_ISSUER_KEY_RETIRE`(기본 24h)만큼만 남는다. 서비스의 세션 절대 수명을 그보다 길게 잡으면 이 값도 늘린다 — 물린 키로 서명한 ID 토큰으로 온 로그아웃(`id_token_hint`)을 확인하지 못한다.
- 서비스의 동시 세션 상한을 넘겨 밀려난 로그인에는 Back-Channel Logout 이 나가지 않는다(§3).

## 5. 정책 시뮬레이션

기관 상세의 "정책 시뮬레이션" 카드(인증수준 · 제공자 · 사용자 상태 · "서비스에 할당된 사용자" 체크 → "판정"). API `POST …/{code}/policy/simulate` `{authLevel, providerCode, userStatus, at, assigned}` → `{allowed, decisions[]}`. 저장된 프로파일로 "이런 요청이 오면 어느 규칙이 어떻게 판정하는가"를 실제 발급 없이 본다. 모든 규칙을 끝까지 평가하므로 거부 사유가 여럿이면 모두 보인다. 온보딩 검증(`onboarding-guide.md` §2)과 장애 문의("왜 거부됐나")에 쓴다. `at` 은 점검 시간대 판정 시각이고 콘솔 카드에는 입력란이 없다(API 로만).

![정책 시뮬레이션 — 규칙별 판정](images/console/08-policy-simulation.png)

## 6. 관리자 관리 (SYSTEM_ADMIN, 전역만)

| 작업 | API | 비고 |
|---|---|---|
| 목록·조회 | `GET /api/v1/admin/admins`, `GET …/{id}` | |
| 추가 | `POST …` `{username, displayName, role, tenantCode?}` | 임시 비밀번호가 **한 번만** 표시 → 본인에게 전달, 첫 로그인에서 변경 강제 |
| 수정 | `PUT …/{id}` `{displayName?, role?, tenantCode?, status?}` | 마지막 활성 SYSTEM_ADMIN 은 강등·비활성 불가(`E-HUB-136`) |
| 비밀번호 초기화 | `POST …/{id}/reset-password` | 임시 비밀번호 1회 표시 |
| 잠금 해제 | `POST …/{id}/unlock` | 실패 5회 잠금 해제 |
| 2단계 초기화 | `POST …/{id}/reset-mfa` | 다음 로그인에서 다시 등록 |

콘솔의 "관리자" 화면은 같은 작업을 "저장" · "비번 재설정" · "잠금 해제" · "2단계 초기화" 버튼으로 한다(본인 행은 비활성).

역할: `SYSTEM_ADMIN`(전부) · `POLICY_ADMIN`(자기 테넌트의 서비스 프로파일·시뮬레이션·secret 회전) · `AUDITOR`(읽기·감사만). 인가 매트릭스는 `docs/admin-auth.md` §4. 모든 거부는 `403 E-HUB-131` 로 감사(`ADMIN_ACCESS_DENIED`)된다. `SYSTEM_ADMIN` 은 최소 2명 두는 것을 권한다(한 명이 2단계를 잃으면 다른 한 명이 초기화한다).

![관리자 관리](images/console/17-admins.png)

## 7. 테넌트

여러 기관 집단(예: 본부/지방청)을 나눌 때 쓴다. `GET /api/v1/admin/tenants` · `GET/PUT /api/v1/admin/tenants/{code}` `{name, status}`(쓰기는 전역 SYSTEM_ADMIN). 콘솔 "테넌트" 화면의 "테넌트 추가·수정" 폼(코드 · 이름 · 상태 → "저장", 같은 코드면 수정)이다. 서비스 프로파일의 `service.tenant` 와 관리자의 `tenantCode` 가 이 코드를 가리킨다. 단일 기관 설치는 `DEFAULT` 하나로 충분하다.

![테넌트](images/console/13-tenants.png)

## 8. 감사 조회

`GET /api/v1/admin/audit?from&to&category&action&actorId&agencyCode&outcome&correlationId&page&size(≤200)`. 콘솔 **감사** 화면("감사 로그")에서 시작·끝·분류·사건(action)·주체(actorId)·기관 코드·결과로 검색한다. 분류는 `ADMIN` · `AUTH` · `AUTHZ` · `HANDOFF` · `MEMBER` · `OIDC` · `SCIM` · `SESSION` · `SYSTEM` · `WEBHOOK` 이다. 발급 엔진(gate)의 사건(토큰 발급 · client 인증 실패 · refresh 재사용 · 토큰 폐기)은 `OIDC` 로 hub 의 감사에 남는다. 테넌트 관리자는 자기 기관(`agencyCode`)만. 감사 행은 삭제·수정 API 가 없다(INSERT 전용). 보존 기간과 외부 반출은 운영 정책(`docs/sso-im-operations-manual.md`).

자주 쓰는 검색: 기관별 관리 행위(`agencyCode=…&category=ADMIN`), 로그인 실패 추적(`action=ADMIN_LOGIN_FAILED`), 표준 OIDC 의 사건(`category=OIDC`), 이용자 계정의 로그인 실패(`category=AUTH&action=LOCAL_LOGIN_FAILED`), 특정 요청 추적(`correlationId=…`).

![감사 조회 — 필터와 결과(관리 행위·웹훅 발송 실패·할당 변경이 섞여 보인다)](images/console/14-audit.png)

## 9. 운영 작업

| 작업 | 절차 |
|---|---|
| 비밀 회전 | `docs/install-inputs.md` §2 의 "회전 영향" 열대로. 표준 OIDC client secret 은 §4(기관과 시각을 맞춘다). 회전 불가 키(`IDEM_REGISTRY_CI_AES_KEY_V1` · `IDEM_REGISTRY_DI_SECRET`)는 바꾸지 않는다. `IDEM_GATE_KMS_MASTER_KEY` 를 바꾸면 gate 가 뜨지 않는다. `IDEM_HUB_ADMIN_SECRET_KEY` 는 바꾸기 전에 2단계를 초기화한다(§15) |
| 점검 시간 | 프로파일 `policy.maintenance` 로 기관별. 전체 점검은 gate · hub 앞 프록시에서 |
| 상태 확인 | `/actuator/health`(무인증) · `/actuator/prometheus`(무인증, 지표) · 그 밖의 actuator 는 SYSTEM_ADMIN 세션. 프록시는 `/actuator` 를 밖으로 내보내지 않는다(`docs/install.md` §7) |
| 장애 "로그인이 거부된다" | 시뮬레이션(§5) → 감사(§8, `correlationId`) → hub 로그 `[PolicyEngine]` |
| 장애 "기관 RP 가 토큰을 받지 못한다" | client 카드(§4)에서 secret 발급 여부 · 서비스 ACTIVE 여부 · redirect URI → 감사 `category=OIDC`(`OIDC_CLIENT_AUTH_FAILED`) → gate 로그 |
| 업그레이드·백업 | `installation-manual.md` §5·§6 |

- **웹훅 서명 비밀 회전**: 기관 상세 → "웹훅 서명 비밀" 카드 → **서명 비밀 회전** → 한 번만 보이는 새 비밀을 기관 수신기 담당자에게 전달한다(API `POST …/{code}/webhook/rotate-secret`, 상태 `GET …/{code}/webhook`). 서버에는 KMS 봉인값과 지문(해시 앞 8자)만 남는다. 구 비밀은 즉시 무효이므로 기관이 두 비밀을 잠시 함께 받도록 준비한 뒤 회전한다. 엔드포인트가 없는 기관(카드에 "웹훅 엔드포인트가 없습니다")은 기관 등록·수정 API 의 `webhookEndpoint` 로 먼저 둔다. 비밀이 없는 기관에는 웹훅이 나가지 않고 감사 `WEBHOOK_DISPATCH_FAILED(NO_SIGNING_SECRET)` 만 남는다. `IDEM_HUB_WEBHOOK_SIGNING_SECRET` 은 기동 검증용일 뿐 실제 서명에 쓰이지 않는다(`docs/install-inputs.md` §2).

![웹훅 서명 비밀 카드 — 회전 직후(원문 1회 표시, 봉인·지문·회전 시각)](images/console/07-webhook-secret.png)

## 10. 검증한 것 / 못 한 것

재시험(2026-12-25, 2.0.0 빌드)은 샌드박스 한 호스트에서 PostgreSQL 16 · Redis 7 컨테이너와 boot jar 넷(gate · hub · registry · authz)으로 했다 — CI 의 설치본 스모크와 같은 레시피이고 `docker compose up` 으로 올린 것이 아니다. 화면 캡처는 같은 스택에 콘솔을 띄워 찍었다.

- ✅ 코드로 확인한 것: 메뉴 · 화면 제목 · 버튼 글자(`idem-console-admin/src/App.tsx` · `pages/*.tsx`), 관리 API 경로(`idem-hub/…/*AdminController.java`), 프로파일 항목(스키마 파일), 오류 코드(`PlatformErrorCode.java`), 이용자 계정의 기본값과 규칙(`LocalAccountProperties` · `LocalAccountService`).
- ✅ CI 설치본 스모크(`scripts/ci/install-smoke.sh`)가 관리자 로그인 → OIDC_RP 프로파일 PUT → client 상태 · secret 발급 → 이용자 계정 만들기(임시 비밀번호 → 첫 로그인 변경) → 계정을 끄면 세션과 토큰 종료 → 감사 조회를 실기동으로 본다(§2~§4 · §8 · §15 의 흐름). 2026-12-25 재시험에서 118 항목 모두 통과했다(실패 0). 그 밖의 결과는 `installation-manual.md` §8 과 시험 항목표의 실행 결과 열.
- ✅ **그림 20장은 2.0.0 빌드를 띄워 다시 찍었다**(2026-12-25, `scripts/dev/console-screenshots.cjs`, Chromium 하나). 새 그림은 "표준 OIDC client" 카드(19)와 "이용자 계정" 화면(20)이다. 2단계 등록 화면(02)은 비밀 글자를 가리고 QR 을 흐리게 했고 웹훅 서명 비밀(07)은 값을 가렸다. 그림이 없는 화면(AI 운영 §11 · 규칙 할당 · SCIM 상태)의 서술은 코드를 읽고 쓴 것이다.
- ⚠️ 그림은 한 해상도의 Chromium 으로 찍었다 — 다른 브라우저 · OS 에서의 모양은 확인하지 못했다. 기관 상세(05)와 온보딩(12)의 그림은 `DIRECT`(Handoff) 서비스라서 "표준 OIDC client" 카드가 없다(카드는 `OIDC_RP` 서비스에만 나온다 — 19).
- ⚠️ 콘솔에 화면이 없는 것: 규칙 할당(authz 의 `assignment-rules` — 내부 API 를 `X-Internal-Api-Key` 로 직접 호출: `POST /api/v1/internal/authz/assignment-rules {agencyCode, ruleType: GROUP|ATTRIBUTE, matchKey, matchValues[], expiresDays}`, `GET …?agencyCode=`, `DELETE …/{id}`), SCIM 아웃바운드(프로파일 `protocol.scim` 블록은 "JSON (전체 스키마)" 탭으로 편집, 상태·전체 동기화는 `GET /api/v1/admin/services/{code}/scim/status` · `POST …/scim/sync`).
- ⚠️ AI 운영 보조(§11)는 단위 테스트와 콘솔 빌드로만 확인했다 — 실제 LLM 컨테이너와의 끝-끝은 `--profile ai` 설치본에서 운영자가 한 번 돌려 본다(응답 품질은 모델에 달렸다).
- ⚠️ 감사 이상 징후(§12)의 운영 기준선(3개월)은 설치 뒤 쌓인다.
- ⚠️ 이 문서의 1.x 판이 적던 "관리 콘솔 실기동 끝-끝" 확인(S7)과 1.1.1 의 화면 캡처 기록은 2.0 의 결과가 아니라서 뺐다. 2.0 의 콘솔은 화면을 띄워 캡처했고 스모크가 관리 API 의 흐름을 봤지만, 모든 버튼을 사람이 눌러 본 끝-끝 확인은 아니다.

## 11. AI 운영 보조 (선택)

설치본이 `IDEM_HUB_AI_ENABLED=true`(compose `--profile ai` 의 Ollama 컨테이너 또는 기관의 온프레미스 LLM, `docs/install-inputs.md`)로 켜져 있을 때만 보인다. 꺼져 있으면 버튼·메뉴가 없다(`GET /api/v1/admin/ai/status`). **인증 경로와 무관하다** — 관리 API 뒤에서만 돌고, 아무것도 저장하지 않는다.

| 어디서 | 무엇 | 보내는 것 | 역할 |
|---|---|---|---|
| 기관 상세 → 프로파일 폼 위 "AI 초안" | 자연어 요청 → 프로파일 JSON 초안(`POST /api/v1/admin/ai/profile-draft`). 서버가 스키마로 검증해 위반 목록을 함께 준다. "JSON 탭에 넣기" 뒤 **저장은 관리자가 검토해 누른다**(기존 기관이면 코드 고정, 테넌트 관리자는 자기 테넌트로 고정) | 요청 문장 + (선택) 현재 프로파일 + 스키마 | SYSTEM·POLICY |
| 감사 → "AI 요약" | 현재 필터의 기록을 집계(분류·결과·행위·기관별 건수, 실패 상위)해 요약(`GET /api/v1/admin/ai/audit-summary`) | **집계와 표본 40행만** — IP·metadata 는 빼고 행위자 ID 는 앞 두 글자만 | 전 역할(테넌트 관리자는 기관 코드 필수) |
| "AI 운영" 메뉴 → "지금 상태 요약" | 운영 스냅샷(health 구성요소, 웹훅·SCIM 아웃박스·SLO 재시도 큐의 상태별 건수·5분 초과 PENDING·24h FAILED·마지막 오류, 감사 FAILURE 1h/24h, 감사 유실·WAL 지표)을 읽고 정상/주의/장애 의심 판정과 확인 순서(`GET /api/v1/admin/ai/incident-summary`) | 건수·상태·지표만 | 전역 관리자 |

- 모든 호출은 감사 `ADMIN / AI_PROFILE_DRAFT · AI_AUDIT_SUMMARY · AI_INCIDENT_SUMMARY` 로 남는다 — 내용은 남기지 않고 모델·크기·위반 수만.
- LLM 출력은 참고다. 수치는 스냅샷·집계 표에서 직접 확인한다(화면에 같이 나온다). 사설망 밖 LLM 은 `IDEM_HUB_AI_ALLOW_PUBLIC_ENDPOINT=true` 를 명시해야 켜진다.
- 오류 코드: `E-HUB-140`(꺼짐, 404) · `E-HUB-141`(LLM 호출 실패, 502) · `E-HUB-142`(응답 해석 실패) · `E-HUB-143`(요청 오류).

## 12. 감사 이상 징후 — 관찰 모드

메뉴 "이상 징후"(제목 "감사 이상 징후 (관찰 모드)"). 감사 기록이 저장된 뒤 비동기로 규칙 5개(관리자 로그인 실패 버스트 · 새 출처 IP · 업무 외 시간 쓰기 · 기관 실패 버스트 · Handoff 티켓 재검증 반복)를 평가해 **플래그만** 남긴다 — 경보·차단은 없고 인증 경로와 무관하다. 규칙·임계·근거는 `docs/audit-anomaly.md`. API 는 `GET /api/v1/admin/anomalies` · `GET …/stats` · `POST …/{flagId}/review`.

1. **검토**: 미검토 필터로 보고, 행을 펼쳐 근거(건수·창·기준선)·행위자·IP·correlationId 를 확인한 뒤 **정탐 / 오탐 / 모름** 을 누른다(메모 선택). 전 역할이 할 수 있다 — 감사자의 일이다. 검토는 감사 `ANOMALY_REVIEWED` 로 남는다.
2. **기준선 표**("규칙별 기준선 — 최근 N일"): 규칙별 플래그·정탐·오탐·정밀도와 "판단"(승격 후보 / 규칙 조정 / 관찰 계속)을 보인다. 설치 뒤 약 3개월, 규칙당 검토 20건 이상 모이면 그 판단으로 경보 승격을 정한다.
3. 테넌트 관리자는 기관 코드를 지정해야 하고 자기 기관의 플래그만 본다·검토한다.
4. 플래그가 하루에 수십 건이면 임계를 올린다(`IDEM_HUB_AUDIT_ANOMALY_*`). 야간 점검이 잦은 설치본은 업무 외 시간 규칙의 오탐이 많다 — 정밀도대로 조정한다.

![감사 이상 징후 — 플래그 목록·규칙별 통계(기준선이 쌓이기 전이라 비어 있다)](images/console/15-anomalies.png)

## 13. 동의 카탈로그

서비스 이용에 필요한 동의 항목(이용약관·개인정보 처리방침·마케팅 수신 등)을 **버전**으로 관리하고, hub 로그인 프런트가 서비스로 넘기기 전에 미동의 항목을 묻는다. 항목은 registry 가 가진다 — 프로파일에는 켜고 끄는 스위치만 있다.

1. **플랫폼 공통 항목** — 메뉴 "동의 항목"(전역 관리자만). 유형(`TERMS_OF_SERVICE` 처럼 영대문자·숫자·`_`), 버전 태그, 제목(로그인 화면 문구), 전문 URL(http(s), "전문 보기" 링크), 필수 여부, 시행 시각(비우면 즉시)을 넣고 **발행**한다. 같은 유형의 이전 버전은 자동으로 종료(SUPERSEDED)되고, 사용자는 다음 로그인에서 새 버전에 다시 동의한다. **종료**는 더 묻지 않게 한다(동의 기록은 남는다). API `GET/POST /api/v1/admin/consents` · `POST …/{versionId}/retire`.
2. **서비스 전용 항목** — 기관 상세의 "동의 항목 — 이 서비스 전용" 카드(테넌트 관리자는 자기 테넌트 기관만). 입력은 공통과 같다. 로그인 화면에는 공통 + 전용이 함께 보인다. API `GET/POST /api/v1/admin/services/{code}/consents` · `POST …/{versionId}/retire`.
3. **켜기** — 프로파일 폼 "로그인 화면 동의 단계"(`consent.enabled`). "플랫폼 공통 항목 포함"(`consent.includePlatform`, 기본 켜짐)을 끄면 그 서비스는 전용 항목만 묻는다. 코드상 hub 로그인 프런트의 동의 단계는 서비스 유형과 무관하게 같은 판정을 쓴다 — 표준 OIDC 로 붙는 서비스에도 적용된다(`HandoffLoginController`, `docs/oidc-issuer-design.md` §3.1·§3.3). 폼의 체크박스 글자도 "Handoff · 표준 OIDC 공통" 이다(2.0 fix-17 에서 고쳤다 — 종전에는 "Handoff 유형" 이라고 적혀 있었다).
4. **동작** — 필수 미동의 항목이 있을 때만 동의 화면이 뜨고, 그때 선택 항목도 같이 보인다. 필수를 빼고 제출하면 다시 묻는다. "동의하지 않음" 은 Handoff 서비스에서는 기관 콜백으로 `error=E-HUB-125`, 표준 OIDC 서비스에서는 RP 의 콜백으로 `error=access_denied`(`E-HUB-125`)를 보낸다. 표준 OIDC 의 `prompt=none` 요청에 동의가 빠져 있으면 `consent_required` 다. registry 가 응답하지 않으면 발급하지 않는다(오류 화면 `E-HUB-106`).
5. **감사** — 발행·종료는 `ADMIN/CONSENT_VERSION_PUBLISHED·CONSENT_VERSION_RETIRED`(범위·유형·버전), 사용자의 동의·거부는 `MEMBER/CONSENT_AGREED·CONSENT_DECLINED`(버전 ID 목록, 출처 IP). 동의 기록 자체는 registry `consent_record`(INSERT 전용, 경로 `LOGIN_FRONT:<서비스코드>`).
6. **권한** — 목록은 전 역할, 발행·종료는 SYSTEM_ADMIN·POLICY_ADMIN. 플랫폼 공통은 전역 관리자만(테넌트 관리자는 403).

![플랫폼 공통 동의 항목](images/console/16-consents-platform.png)

![기관 상세 — 이 서비스 전용 동의 항목](images/console/09-consent-service.png)

## 14. 할당 관리 — 사용자·역할

서비스에 누가 들어갈 수 있는지(할당)와 그 안에서 어떤 역할(그룹)을 갖는지를 기관 상세의 "할당 관리 — 사용자·역할" 카드에서 본다. 상태는 `idem-authz` 가 가진다 — hub 는 테넌트 범위를 검사하고 감사를 남기며 authz 내부 API 를 대신 부른다. authz 를 끈 설치본(`IDEM_HUB_AUTHZ_ENABLED=false`, SSO 단독)에서는 카드가 안내만 보인다(`503 E-HUB-116`).

1. **할당 목록** — 사용자 ID(registry `qimUserId`)·상태·출처(CONSOLE·SCIM·RULE …)·부여 시각/부여자·만료. 한 페이지 50, "이전/다음". API `GET /api/v1/admin/services/{code}/assignments?page&size` → `{items, page, size, total, hasNext}`.
2. **직접 할당**("직접 할당" 버튼) — 사용자 ID(영숫자·`_ . : -` 1~100자), 만료(비우면 무기한, 과거는 거부), 사유(선택). 이미 할당된 사용자는 authz 가 멱등 처리(만료·출처·사유 갱신)한다. API `POST …/assignments {qimUserId, expiresAt?, reason?}` → 201, 출처 `CONSOLE`, 부여자 = 관리자 사용자명. 감사 `ADMIN/ASSIGNMENT_GRANTED`.
3. **해제** — 행의 "해제"(사유 입력, 선택). API `DELETE …/assignments/{qimUserId}?reason` → 204. 감사 `ASSIGNMENT_REVOKED`. 해제는 기관 웹훅 `ASSIGNMENT_CHANGED{UNASSIGNED}` 로 전파된다.
4. **역할(그룹) 카탈로그** — 서비스 안의 역할 목록과 "만들기"(코드·이름·설명). API `GET …/roles`, `POST …/roles {roleCode, name, description?}` → 201, 같은 코드가 있으면 `409 E-HUB-128`. 감사 `ROLE_CREATED`. 부여 가능(`assignable`)이 꺼진 역할은 부여할 수 없다(authz `E-AUTHZ-409-ROLE` → `409 E-HUB-128`).
5. **사용자 역할** — 행의 "역할" 을 누르면 그 사용자의 역할(상태·부여·만료·출처)과 "역할 부여" 폼(카탈로그에서 고른다, 만료·사유 선택). API `GET …/assignments/{qimUserId}/roles`, `POST …/assignments/{qimUserId}/roles {roleCode, expiresAt?, reason?}` → 201, `DELETE …/assignments/{qimUserId}/roles/{roleCode}?reason` → 204(콘솔의 "회수"). 감사 `ROLE_GRANTED`·`ROLE_REVOKED`. 부여된 역할은 authz `effective-roles`(SDK 의 `roles` 클레임)로 내려간다.
6. **오류** — 없는 서비스 `404 E-AGENCY-307`, 범위 밖 기관 `403`, 입력 형식 `400 E-HUB-129`, authz 가 모르는 사용자·역할 `404 E-HUB-127`, 중복·부여 불가 `409 E-HUB-128`, authz 장애 `503 E-HUB-117`. authz 의 원래 코드(`E-AUTHZ-*`)는 hub 로그에 남는다.
7. **권한** — 목록·역할·사용자 역할 GET 은 전 역할(AUDITOR 포함), 할당·해제·역할 생성·부여·회수는 SYSTEM_ADMIN·POLICY_ADMIN. 테넌트 관리자는 자기 테넌트 기관만.

![할당 관리 카드 — 할당 목록·직접 할당 폼·사용자 역할(user-1001)·역할 카탈로그](images/console/10-assignments.png)

## 15. 이용자 계정 (2.0)

서비스의 이용자가 **아이디 · 비밀번호로 로그인**하는 계정(hub 의 인증 수단 `LOCAL_PASSWORD`)이다. §1 의 관리자 계정과 다르다 — 관리 콘솔에 들어오지 못하고, 서비스(표준 OIDC · Handoff)의 로그인 화면에서 쓴다. **계정은 관리자가 만든다.** 이용자가 스스로 가입하거나 이메일로 비밀번호를 찾는 길은 없고, 로그인한 이용자가 스스로 비밀번호를 바꾸거나 2단계를 등록·해제하는 화면도 없다(임시 비밀번호로 들어올 때와 2단계가 필요해질 때만 한다). 계정을 지우는 길도 없다 — 쓰지 않는 계정은 끈다.

**누가 보나**: 메뉴 "이용자 계정" 은 전역 SYSTEM_ADMIN 에게만 보인다. API(`/api/v1/admin/local-accounts/**`)는 읽기도 전역 SYSTEM_ADMIN 만 된다(이용자 계정은 플랫폼 전체의 것이라 테넌트 범위의 관리자는 다루지 못한다).

**켜기**: `IDEM_HUB_LOCAL_LOGIN_ENABLED`(설치본 기본 true — compose · Helm 이 준다. 앱의 코드 기본값은 false 다). false 면 계정 관리만 되고 로그인 화면에는 나오지 않는다. `IDEM_HUB_LOCAL_MFA_REQUIRED`(기본 false) 가 true 면 모든 계정이 2단계(TOTP)를 등록한다 — false 면 그 로그인이 L2 이상을 청할 때(서비스의 최소 인증 수준 `policy.minAuthLevel` 이 L2 이상이거나, 요청이 Handoff 의 `level` · 표준 OIDC 의 `acr_values` 로 청할 때)와 이미 등록한 계정만. 인증 수준은 비밀번호만 L1, 2단계까지 L2 다. L1 로 로그인한 세션으로 L2 를 요구하는 서비스에 가면 거절하지 않고 다시 인증하게 한다(2단계까지).

### 화면에서 하는 일

![이용자 계정 — 추가 폼과 계정 목록(2단계 열의 "미등록" · "비번 변경 필요", 행마다 저장 · 임시 비밀번호 · 잠금 해제 · 2단계 초기화)](images/console/20-local-accounts.png)

"이용자 계정 추가" 폼 — **아이디**(소문자·숫자·`._-` 3~64자, 만든 뒤에는 바꿀 수 없다) · **표시 이름**(100자 이하, 선택) → **추가**. 임시 비밀번호가 **지금만 한 번** 표시된다 — 이용자에게 안전한 경로로 전한다. 목록(아이디 · 표시 이름 · 상태 · 2단계 · 마지막 로그인 · 작업)의 행마다:

| 버튼 / 입력 | 하는 일 | 비고 |
|---|---|---|
| 표시 이름 · 상태 → **저장** | 표시 이름을 고치고 상태를 `ACTIVE` ↔ `DISABLED` 로 바꾼다 | **끄면**(확인을 묻는다) 그 계정으로 로그인한 세션이 끝난다 — 표준 OIDC 로 나간 세션이면 gate 의 토큰도 폐기된다. 다시 `ACTIVE` 로 하면 잠금도 풀린다 |
| **임시 비밀번호** | 새 임시 비밀번호를 한 번 표시한다 | 확인을 묻는다. 로그인한 세션이 끝나고, 종전 비밀번호로 세워 둔 로그인도 끝난다. 다음 로그인에서 비밀번호를 바꾸게 한다 |
| **잠금 해제** | 실패 횟수를 지우고 잠금을 푼다 | 잠긴 계정에서만 눌린다(상태 옆에 "잠김") |
| **2단계 초기화** | 인증 앱 등록을 지운다 | 확인을 묻는다. 2단계를 등록한 계정에서만 눌린다. 로그인한 세션이 끝난다 |

2단계 열은 "등록" / "미등록"과, 임시 비밀번호를 아직 바꾸지 않았으면 "비번 변경 필요" 를 보인다. 상태 `LOCKED` 는 고를 수 없다 — 잠금은 실패 횟수가 건다.

API: `GET /api/v1/admin/local-accounts` · `GET …/{id}` · `POST …` `{username, displayName?}`(201, `temporaryPassword` 한 번) · `PUT …/{id}` `{displayName?, status?(ACTIVE|DISABLED)}` · `POST …/{id}/reset-password` · `…/unlock` · `…/reset-mfa`. 오류: `E-HUB-150`(없는 계정) · `E-HUB-151`(이름 중복) · `E-HUB-152`(요청이 틀림 — 이름의 꼴 · 표시 이름의 길이 · 받지 않는 상태) · `E-HUB-153`(비밀번호 정책 위반).

### 로그인의 규칙

- 걸음: 비밀번호 → (임시 비밀번호면 바꾸기) → (2단계가 필요하면 TOTP 등록·검증) → 서비스로 복귀. 건너뛰지 못한다.
- 비밀번호 정책: 10자 이상, 대/소문자·숫자·특수문자 중 3종, 최근 3개 재사용 금지(`idem.hub.local-account.password.*`). 잠금: 비밀번호와 2단계 코드의 실패를 함께 세어 5회 → 15분. 잠금은 이미 로그인한 세션을 끊지 않는다.
- **임시 비밀번호의 기한과 2단계 등록 기간**: `IDEM_HUB_LOCAL_ONBOARDING_HOURS`(기본 168시간, 최소 1시간)가 **관리자가 낸 임시 자격으로 처음 들어올 수 있는 기간**이다. 임시 비밀번호가 통하는 기간이고, 2단계를 스스로 등록할 수 있는 기간이다. 계정을 만들 때 · 임시 비밀번호를 낼 때 · 2단계를 초기화할 때 열리고, 등록하면 닫힌다. 임시 비밀번호는 그 기간이 지나면 맞아도 쓰지 못한다(이용자는 "임시 비밀번호의 유효 기간이 지났습니다. 관리자에게 새 임시 비밀번호를 요청하세요." 를 본다). 기간 밖에서 2단계가 필요한 로그인은 끝나지 않는다 — 이용자가 "관리자에게 2단계 초기화를 요청하세요" 안내를 받는다. 이때 관리자는 **임시 비밀번호**(기한이 지난 경우) 또는 **2단계 초기화**(등록 기간이 지난 경우)로 기간을 다시 연다.
- 인증 앱을 잃은 이용자: **2단계 초기화**를 눌러 기간을 다시 열면 다음 로그인에서 스스로 다시 등록한다.
- **`IDEM_HUB_ADMIN_SECRET_KEY` 를 바꿀 때의 영향**: 이 키가 관리자와 이용자 계정의 2단계(TOTP) 비밀을 봉인한다(쓰임새가 달라 서로 열리지는 않는다). 바꾸면 **모든 관리자와 2단계를 등록한 모든 이용자 계정이 2단계를 다시 등록한다.** 바꾸기 전에 관리자는 `reset-mfa`(§6)로, 이용자 계정은 이 화면의 "2단계 초기화"로 초기화한다 — 초기화하면 등록 기간이 다시 열려 다음 로그인에서 스스로 등록한다. 초기화 없이 바꾸면 그 계정의 2단계 걸음이 "2단계 인증 정보를 읽을 수 없습니다" 로 끝나고(감사 `LOCAL_MFA_FAILED` · 사유 `totp secret unreadable`, hub 로그 ERROR), 관리자가 계정마다 초기화해야 한다(`docs/admin-auth.md` §6).
- **감사**: 관리 행위는 분류 `ADMIN` 의 `LOCAL_ACCOUNT_CREATED` · `LOCAL_ACCOUNT_UPDATED` · `LOCAL_ACCOUNT_PASSWORD_RESET` · `LOCAL_ACCOUNT_UNLOCKED` · `LOCAL_ACCOUNT_MFA_RESET`. 로그인의 사건은 분류 `AUTH` 의 `LOCAL_LOGIN_FAILED` · `LOCAL_ACCOUNT_LOCKED` · `LOCAL_PASSWORD_CHANGED` · `LOCAL_MFA_ENROLLED` · `LOCAL_MFA_FAILED` · `LOCAL_PASSWORD_ACCEPTED`(비밀번호는 맞았는데 2단계에서 멈춘 로그인 — 비밀번호가 새어 나갔다는 신호일 수 있다). 없는 이름으로 온 시도에는 넣은 이름을 적지 않는다.
