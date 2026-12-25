# 자체 발급 엔진 설계 (2.0 · PR-2.0-2a)

> **상태**: 설계 + 시제품 측정(2026-12-05). 구현은 §9 의 PR 순서대로다  
> **근거**: `wiki/adr/ADR-016-own-oidc-provider.md`(결정), `docs/post-1.0-plan.md` §0.2·§6 #2~#4(순서)  
> **대상 독자**: 이 단계의 구현 PR 을 쓰는 사람·검토하는 사람. 설치·운영 문서는 2.0 동결 때 다시 쓴다(D15)

## 0. 요약

- **gate 가 OIDC Provider 가 된다.** Spring Security 7.2 의 authorization server 를 gate 에 올린다. 프로토콜 처리(인가 코드·PKCE·토큰·JWKS·introspect·revoke·Discovery)는 프레임워크가 하고, 우리는 연결부만 짠다. 로그아웃은 우리가 짠다(§3.5 — 프레임워크의 로그아웃은 gate 에 세션이 있다고 본다. 2e-3 에서 바로잡았다).
- **로그인은 hub 로그인 프런트 하나다.** gate 는 브라우저 세션을 갖지 않는다. 인가 요청마다 hub 를 한 번 다녀오고, hub 가 정책을 지난 로그인 결과를 1회용 코드로 돌려준다 — **정책이 인가 코드 앞에 온다.**
- **시제품으로 확인했다**(§8): 본체 930줄, 끝-끝 흐름 9개 통과, 실제 gate 를 띄워 기존 경로가 그대로임을 확인. 프레임워크에서 알게 된 것이 여섯이고 넷은 함정이다 — 그중 하나는 **등록되지 않은 redirect_uri 가 통과하는** 설정 실수였다.
- **ADR-016 의 미결 여섯을 정했다**(§6): 저장소는 PostgreSQL 에 **토큰 값 없이 해시만**, `sub` 는 서비스별 가명(기본), 세션은 hub 의 것 하나, 서명 키는 KMS 로 봉인한 gate 의 키 레지스트리, 이용자용 아이디·비밀번호는 hub 의 인증 수단 하나, 외부 OIDC·소셜은 2.0 에서 하지 않는다.
- **구현은 PR 여덟**(§9). 시제품이 보여 준 것: 프레임워크 연결부는 작다. 일의 대부분은 hub 쪽 연결, 설치본·시험의 전환, 삭제다.
- **확인하지 못한 것**(§11): hub 쪽은 대역(stub)이었다. PostgreSQL 저장소·키 봉인·다중 인스턴스·성능·OpenID 적합성 시험은 구현 PR 의 몫이다.

## 1. 범위

**한다** — gate 의 발급 엔진, 표준 경로의 로그인 위임, client = 서비스 프로파일, 서명 키, 인가 상태 저장소, 로그아웃(RP-Initiated + Back-Channel Logout **송신**), 이용자용 아이디·비밀번호 인증 수단, Keycloak 제거.

**하지 않는다(2.0)** — SAML(2.1, D13) · 외부 OIDC·소셜 인증 수단(§6.7) · 동적 client 등록 · PAR · device flow · `client_credentials`·token exchange · DPoP·mTLS · `response_mode=form_post` · `offline_access` · 1.x 에서의 이관·호환(D14 — issuer 와 경로가 바뀐다).

## 2. 구조

```
 기관 RP ──① /oauth2/authorize──▶ gate (발급 엔진) ──② 로그인 요청 등록(내부 API)──▶ hub
    ▲                                │                                              │
    │                                └──③ 302 ───────────────▶ hub 로그인 프런트 ◀──┘
    │                                                           인증 수단 · 동의 · FE 세션 · 정책(PolicyEngine)
    │                                ┌──④ 302 callback?tx&code ─────────┘
    │                                ▼
    └──⑥ redirect_uri?code&state── gate ──⑤ 1회용 코드 → 로그인 결과(내부 API)──▶ hub
 RP ──⑦ /oauth2/token──▶ gate (ID 토큰·액세스 토큰·refresh 토큰)        registry(사람) · authz(할당)
```

| 무엇 | 1.2 (Keycloak) | 2.0 |
|---|---|---|
| 발급(코드·토큰·JWKS·Discovery) | Keycloak. gate 는 프록시 | **gate** — Spring Security authorization server |
| 로그인 화면·인증 수단 | Keycloak 화면(아이디·비밀번호) | **hub 로그인 프런트**(Handoff 와 같은 것) |
| 세션 | Keycloak 세션 + hub FE 세션 | **hub FE 세션 하나**. gate 는 세션이 없다 |
| 정책 | 토큰이 나온 **뒤** gate 가 hub 에 묻고, 거부면 회수 | 코드가 나가기 **전** hub 가 판정 |
| client | Keycloak client `idem-svc-{code}`(hub 가 프로비저닝) | **서비스 프로파일 그 자체**(프로비저닝·`E-HUB-122` 없음) |
| client secret | Keycloak 안 | hub 가 만들고 해시로 보관 |
| 서명 키 | Keycloak 안 | gate 의 키 레지스트리 — KMS 봉인, 서명은 `CryptoProvider` |
| 사용자 저장소 | Keycloak 계정 → registry 에 `(sub, providerCode)` 로 따로 등록 | registry 하나(인증 수단이 무엇이든 같은 사람) |
| Back-Channel Logout 송신 | Keycloak | **gate**(직접 구현 — 프레임워크에 없다) |

gate 가 새로 갖는 것: Spring Security(발급 엔드포인트에만), KMS 접근(서명 키 봉인), 표 셋(§6.1·§6.4·§3.5). hub 가 새로 갖는 것: OIDC 로그인 요청·결과 내부 API, client secret 보관, 아이디·비밀번호 인증 수단.

## 3. 흐름

### 3.1 인가 코드 (정상)

1. RP 가 `GET {gate}/oauth2/authorize?response_type=code&client_id&redirect_uri&scope=openid …&state&nonce&code_challenge&code_challenge_method=S256` 로 보낸다.
2. gate(프레임워크의 사전 검증): client 가 있는가, `redirect_uri` 가 등록된 것과 **글자까지 같은가**, scope, PKCE. 여기서 떨어지면 hub 로 가지 않는다(§3.3).
3. gate 는 이 브라우저가 로그인했는지 모른다. 인가 요청을 Redis 에 `tx` 로 저장하고(10분), 이 브라우저에 쿠키(`HttpOnly`·`Secure`·`SameSite=Lax`)를 심고, hub 에 로그인 요청을 등록한다(내부 API). 브라우저를 hub 가 준 주소로 보낸다. 쿠키는 왕복마다 하나다 — 이름에 `tx`, 값은 그 브라우저만 아는 무작위 값(gate 는 해시만 둔다), https 면 `__Host-`. 하나를 돌려 쓰면 한 브라우저의 로그인 둘이 서로를 덮어쓴다(2c-4). **구현(2d-3)**: 열쇠 둘(왕복 · 그 결과)이고 결과는 `SET NX` 로 한 번만 붙는다. 쿠키 이름에서 읽는 `tx` 는 꼴(영숫자 · `-` · `_` 20~64자)을 본다 — 브라우저가 보낸 값이 저장소의 열쇠가 되기 때문이다. Redis 에 닿지 않으면 로그인을 시작하지 않고 `temporarily_unavailable` 로 RP 에 돌려보낸다.
4. hub 로그인 프런트: FE 세션이 있으면 바로 다음으로, 없으면 인증 수단 선택 → 인증. 그다음 동의(빠진 항목만), **정책 평가**(`PolicyEngine.evaluate` — Handoff 발급과 같은 호출). 통과하면 로그인 결과를 1회용 코드(60초)로 묶어 `{gate}/oidc/login/callback?tx&code` 로 돌려보낸다. 거절(정책 · 동의 거부 · `prompt=none` 인데 화면이 필요)도 같은 길로 돌려보낸다. 동의 화면의 form 제출 뒤에는 302 가 아니라 **중간 화면**이 넘긴다(§7 — 2d-2).
5. gate 콜백: 그 `tx` 의 쿠키가 이 브라우저에 있고 값이 맞는지 본다. 코드를 내부 API 로 로그인 결과와 바꾼다(한 번만). 결과를 `tx` 에 붙이고 저장해 둔 인가 요청 주소로 다시 보낸다. hub 가 모르는 코드(없는 것 · 쓴 것 · 다른 왕복의 것)면 400 이고 `tx` 는 건드리지 않는다(2d-3 — 주소의 `code` 만 바꾼 요청이 진행 중인 로그인을 끝내지 못한다). **주소로는 `tx` 와 코드만 받는다 — 오류도 코드를 바꿔서 받는다**(주소는 브라우저를 쥔 사람이 고칠 수 있다).
6. gate: 이 요청 **한 번에만** 이용자가 인증된 것으로 본다(`tx` 는 꺼내는 순간 지운다). 로그인 결과가 이 client 의 서비스 것인지 한 번 더 보고, 인가 코드를 내준다(60초).
7. RP 가 `POST {gate}/oauth2/token`(client 인증 + `code` + `code_verifier`)으로 토큰을 받는다.

ID 토큰의 claim: `iss` `aud` `azp` `exp` `iat` `jti` `nonce` `sub`(§6.2) `sid`(§6.3) `auth_time` `acr`(인증 수준 L1~L3) `amr`(인증 수단 코드) `idem_service`. 이용자 정보는 전부 hub 의 로그인 결과에서 온다 — gate 는 사람을 모른다.

### 3.2 SSO · `prompt` · `max_age`

- **SSO**: 두 번째 서비스의 인가 요청도 hub 를 다녀온다. FE 세션이 살아 있으면 hub 는 화면 없이 바로 결과를 돌려준다(정책·동의는 서비스마다 다시 본다).
- **`prompt=none`**: 프레임워크는 인증되지 않은 요청에 곧바로 `login_required` 를 낸다. gate 는 세션을 모르므로 그 오류를 가로채 hub 에 `prompt=none` 으로 다녀온다. hub 는 세션이 없으면 `login_required`, 동의가 빠졌으면 `consent_required`, 인증 수준이 모자라면 `interaction_required` 를 돌려주고 gate 가 그대로 RP 에 전한다.
- **`prompt=login`·`max_age`·`acr_values`**: 프레임워크는 다루지 않는다. gate 가 hub 에 넘기고 hub 가 재인증을 판단한다(`auth_time` 이 `max_age` 보다 오래됐으면 다시 인증).
- **구현(2d-2)** — 세션으로 답하는 조건 셋: ① `prompt=login`·`select_account` 는 요청 뒤에, `max_age` 는 그만큼 안에 인증한 세션만. ② 인증 수준이 `acr_values` 의 첫 아는 값과 **서비스의 최소 수준**(`policy.minAuthLevel`) 가운데 높은 쪽 이상 — 모자라면 거부하지 않고 더 강한 인증을 받게 한다(서비스마다 최소 수준이 다른 SSO). ③ 인증 수단을 아는 세션만(토큰의 `amr`). 조건에 맞지 않으면 다시 인증하고, **같은 사람이면 세션을 잇는다**(`sid` 그대로, `auth_time` 만 새것 — 이미 나간 토큰도 같은 세션의 것이다). 다른 사람이 인증했으면 앞 사람의 세션을 끝낸다.

### 3.3 거부·오류

| 경우 | 응답 |
|---|---|
| 모르는 client, 등록되지 않은 `redirect_uri` | **400 화면**. 어디로도 돌려보내지 않는다 |
| scope·PKCE·`response_type` 오류 | `redirect_uri?error=invalid_scope` 등 + `state` |
| 정책 거부(점검·인증 수준·허용 인증 수단·사용자 상태·할당) | 코드가 나가지 않는다. `redirect_uri?error=access_denied&error_description=E-HUB-1xx …&state` — `error_description` 의 첫 낱말이 Idem 오류 코드다(1.2 와 같은 규칙) |
| 동의 거부 | `error=access_denied`(`E-HUB-125`) |
| hub 에 닿지 않음 | `error=temporarily_unavailable`(닫힌 쪽으로 실패) |
| 다른 브라우저의 `tx`, 재사용된 코드 | 400 |

### 3.4 토큰 · refresh · userinfo

- 액세스 토큰은 JWT(RS256, 5분), refresh 토큰은 불투명 문자열이고 **쓸 때마다 바뀐다**(회전).
- **refresh 와 userinfo 는 hub 에 다시 묻는다**(`POST /api/internal/v1/oidc-rp/access` — 지금 있는 API, 키만 Keycloak `sub` 에서 플랫폼 ID 로). 그 사이 세션이 끝났거나 사용자가 막혔거나 할당이 풀렸으면 `invalid_grant`. 판정은 지금처럼 Redis 에 짧게 둔다.
- userinfo 는 `sub` 와 `idem_*`(서비스·상태·식별자·역할·할당·세션 정책 — Handoff 검증 응답과 같은 어휘)를 준다.
- 이미 나간 액세스 토큰은 만료(5분)까지 유효하다. introspect 는 폐기를 바로 반영한다.

### 3.5 로그아웃

세션(`sid`)이 끝나는 길은 셋이고, gate 가 하는 일은 같다 — ① 그 `sid` 의 인가 상태를 모두 폐기, ② 그 `sid` 로 토큰을 받아 간 **모든 client** 에 Back-Channel Logout 송신.

| 시작 | 경로 |
|---|---|
| RP (`GET` · `POST` `{gate}/connect/logout?id_token_hint&client_id&post_logout_redirect_uri&state`) | gate 가 요청을 검증해 hub 에 등록하고 브라우저를 hub 의 로그아웃 프런트로 보낸다. hub 가 **그 브라우저의 세션**을 끝낸다(ID 토큰이 없거나 다른 세션의 것이면 먼저 묻는다). 그 뒤는 아랫줄과 같다 — hub 가 gate 에 알리고 gate 가 ①② 를 한다. 브라우저는 `post_logout_redirect_uri` 로 간다(2e-3) |
| 이용자(포털의 로그아웃 — hub `SloServiceImpl`) | hub 가 gate 에 세션 종료를 알린다(`POST /api/v1/internal/oidc/session-end` — 2e-1). gate 는 ①② 를 한다(① 은 2e-1, ② 는 2e-2) |
| 관리자·정책(계정 잠금·탈퇴) | hub 가 그 사용자의 세션마다 위와 같이 |

**hub 가 gate 에 알리는 방법**(2e-1): 세션을 끝내는 자리는 전부 `FeSessionService` 를 지난다 — 로그아웃 · 단일 로그아웃 · 다른 사람의 재인증 · 일괄 무효화 · IdP 의 종료 통지(서비스의 동시 세션 상한은 fix-14 부터 세션을 끝내지 않는다 — §6.3). 거기서 사건(`FeSessionEnded`)이 나고, 듣는 쪽이 큐(`idem_hub.oidc_session_end`)에 줄을 넣고 릴레이를 깨운다. 릴레이가 gate 를 부른다(전용 스레드 하나 — hub 의 다른 주기 작업이 같이 쓰는 스케줄러 스레드에서 gate 를 기다리지 않는다. 줄마다 트랜잭션, `SKIP LOCKED`, 실패하면 20초부터 두 배씩, 10번째에도 안 되면 포기하고 감사에). 세션이 끝나는 자리는 gate 를 기다리지 않는다.

- 알리는 것은 **표준 OIDC 로그인이 나간 세션**뿐이다. 승인할 때 표시(`idem:fe:oidc:{세션}`)를 적고 세션이 끝날 때 지우면서 읽는다. 표시는 세션 값과 따로 둔다 — 세션 값은 여러 요청이 통째로 다시 쓰므로 안에 두면 서로 덮어쓴다. Handoff 로만 쓴 세션은 gate 가 모른다.
- **수명이 다한 세션은 알리지 않는다.** 토큰은 다음 갱신의 재판정에서 끝난다. RP 에 로그아웃을 알리는 것은 누군가 세션을 끝냈을 때의 일이다.
- 통지는 적어도 한 번이고 gate 는 몇 번을 받아도 같다. 통지가 닿지 않아도 토큰은 재판정에서 끝난다 — 통지가 더하는 것은 "그 전에, hub 에 묻지 않는 introspect 에서도, 교환 전의 코드도" 와 RP 에 알리는 일(2e-2)이다.
- 초안은 종전 API(`POST /api/v1/internal/session/logout`)와 종전 재시도 큐(`slo_idp_logout_retry`)를 다시 쓰기로 했다. 그 둘의 `sub` · `sid` 는 Keycloak 의 것이다. 뜻이 다른 값을 같은 길에 싣지 않고 새 API 와 새 큐를 뒀다. 종전 것은 Keycloak 과 함께 지운다(2h).

**Back-Channel Logout 송신**(OpenID Connect Back-Channel Logout 1.0): 로그아웃 토큰은 RS256·`typ=logout+jwt`·`events`·`sid`·`sub`·`jti`, `nonce` 없음, 수명 2분. 배달은 표(`idem_gate.backchannel_logout_delivery`)에 넣고 릴레이가 보낸다 — 실패하면 간격을 늘려 다시(30초 → 2분 → 10분 → 1시간, 24시간 뒤 포기하고 감사에 남긴다). 서비스마다 `sub` 가 다르므로 토큰은 client 마다 따로 만든다.

**구현(2e-2)**:

- 세션 종료 통지를 받으면 한 트랜잭션에서 폐기하고(①) 줄을 만든다(②의 시작). 폐기가 먼저다 — 폐기가 그 세션의 줄을 잠근 뒤에 "토큰을 받아 간 client" 를 읽는다. 코드만 받은 client 는 넣지 않고, 토큰이 이미 끊긴 client 는 넣는다.
- 줄은 세션 · client 마다 하나다(유일 제약). hub 가 같은 세션 종료를 다시 알려도 RP 는 한 번만 듣는다. 그래서 보낸 줄을 7일 남긴다.
- 보내는 쪽은 전용 스레드 하나다. 줄을 집으면 2분 임대하고(`SKIP LOCKED`), RP 를 부르는 동안 DB 트랜잭션을 잡지 않는다. 보내다 죽으면 임대가 끝난 뒤 다시 집힌다 — 적어도 한 번.
- 토큰은 저장하지 않고 보낼 때마다 만든다. `jti` 는 줄의 id 라 다시 보내도 같다.
- 받을 주소는 보낼 때 hub 에 묻는다. 없으면 줄을 지운다. hub 에 닿지 않으면 횟수를 세지 않고 30초 뒤 다시.
- 연결조차 안 되는 RP 에는 30초 동안 다른 줄도 보내지 않는다(죽은 RP 가 다른 RP 의 통지를 줄 세우지 않게).
- 보낼 주소는 보내기 직전에 이름을 풀어 본다(§7). 리다이렉트는 따라가지 않는다.
- 포기는 지금 ERROR 로그다. 감사로 보내는 것은 2e-4.

**RP 가 시작하는 로그아웃 — 구현(2e-3)**(OpenID Connect RP-Initiated Logout 1.0):

- **gate 는 검증하고 넘긴다. 세션을 끝내는 것은 hub 다.** 세션도 그 쿠키도 hub 의 것이다 — gate 는 이 브라우저가 어느 세션인지 모른다. 초안은 gate 가 먼저 ①② 를 하고 hub 에 알리기로 했다. 그러면 hub 에 닿지 못했을 때 토큰은 끊기고 세션은 살아 있는, 반쯤 끝난 로그아웃이 남는다. 순서를 뒤집었다: hub 가 세션을 끝내고, 그 통지(2e-1)가 gate 로 돌아와 ①② 를 한다. hub 에 닿지 않으면 503 이고 아무것도 끝나지 않는다.
- **끝나는 것은 그 브라우저의 세션뿐이다.** ID 토큰은 "이 세션을 끝내려는 것이 맞다" 는 표시다 — 묻는 화면을 건너뛰게 할 뿐이다. 쿠키 없이 ID 토큰만 들고 온 요청은 아무 세션도 끝내지 못한다(새어 나간 ID 토큰으로 남을 로그아웃시킬 수 없다). 초안이 쓰려던 `…/session/idp-logout` 은 `sid` 만으로 세션을 끝내는 API 다 — 쓰지 않았다.
- **gate 의 검증** — 틀리면 gate 의 오류 화면(400)에서 끝나고 어디로도 보내지 않는다:
  - `id_token_hint`: 우리 키의 서명과 `iss`. **만료된 것도 받는다**(RP 는 오래전에 받은 것을 낸다). ID 토큰이어야 한다 — 같은 키로 서명하는 액세스 토큰과 로그아웃 토큰은 받지 않는다(`azp` 가 있고 `events` 가 없어야 한다). 프레임워크는 "저장된 마지막 ID 토큰과 글자가 같은가" 로 본다 — refresh 로 ID 토큰이 바뀐 뒤 처음 것을 내는 RP 가 거절된다. 그래서 서명으로 본다.
  - `client_id`: 등록된(켜진) client. ID 토큰과 같이 오면 그 `aud` 와 같아야 한다.
  - `post_logout_redirect_uri`: 그 client 의 프로파일에 글자까지 같은 값. client 를 모르면(ID 토큰도 `client_id` 도 없다) 대조할 것이 없다 — 돌려보내지 않고 hub 의 "로그아웃되었습니다" 화면에서 끝난다. hub 는 등록을 받을 때 프로파일과 다시 대조한다(브라우저를 보낼 곳을 정하는 것은 프로파일을 가진 쪽이다).
  - 같은 매개변수가 두 번 오거나 너무 길면 거절한다(`state` 512자). 오류 화면에는 요청의 값을 그리지 않는다.
- **hub 의 로그아웃 프런트**(`{hub}/api/v1/handoff/logout?req=` — 주소에는 요청의 id 뿐이다. 요청은 Redis 에 10분, 한 번만 꺼낸다):
  - 세션이 있고 요청의 `sid` 와 같다 → 묻지 않고 끝낸다.
  - 세션이 있는데 `sid` 가 없거나 다르다 → "로그아웃하시겠습니까?" 화면(명세: 그럴 때는 반드시 묻는다). "로그아웃" 이면 끝내고 "취소" 면 그대로 둔다. **답은 그 화면을 본 세션의 브라우저에서 온 것만 받는다** — 화면을 그릴 때 요청에 그 세션(해시)을 적어 두고 답이 올 때 대조한다. 요청의 id 는 gate 의 `/connect/logout` 을 부르면 누구나 하나 얻으므로, id 를 아는 것만으로는 답할 수 없어야 한다.
  - 세션이 없다 → 끝낼 것이 없다. 돌아갈 곳이 있으면 보낸다. **쿠키는 요청이 내민 것만 지운다**(끝난 세션의 쿠키다). 쿠키 없이 온 요청에는 지우는 헤더를 내지 않는다 — 다른 사이트가 낸 form 제출에는 브라우저가 세션 쿠키를 싣지 않는데, 그 답이 쿠키를 지우면 세션을 끝내지 못하는 요청으로 그 브라우저의 로그인을 풀 수 있게 된다(처음에는 늘 지웠다 — 리허설에 꾸민 답을 넣으면서 찾았다).
  - 로그아웃은 포털의 로그아웃과 같은 일이다 — 세션 종료(→ gate 통지) · 기관 로그아웃 webhook · 감사 · 쿠키 삭제. 감사에 `SESSION/OIDC_RP_LOGOUT`(어느 서비스의 요청인가, 물었는가)이 하나 더 남는다.
  - 끝나면 등록된 주소에 `state` 를 붙여 보낸다(주소는 다시 조립하지 않는다. `state` 의 빈칸은 `%20`, 더하기는 `%2B`). 확인 화면의 form 제출 뒤에는 302 가 아니라 중간 화면으로 넘긴다(§7 — 동의 화면과 같은 까닭).
- 로그아웃을 청한 RP 도 Back-Channel Logout 을 받는다 — 그 세션으로 토큰을 받아 간 client 전부에 간다.
- **코드를 토큰으로 바꿀 때도 hub 에 다시 묻는다.** 2e-2 에서 적은 틈을 닫는다: hub 가 로그인을 승인한 뒤 gate 가 인가 상태를 적기 전에 세션이 끝나면, 폐기는 아직 없는 줄을 지나친다. 그 코드를 교환할 때 다시 물으면 끝난 세션으로는 토큰이 나가지 않는다. 묻고 난 뒤에 끝난 세션은 폐기가 잡는다 — 줄이 이미 있으므로 저장이 버전에서 지거나, 저장된 토큰이 곧바로 폐기된다. "hub 가 로그인 결과를 내줄 때 세션을 다시 본다" 는 방법은 틈을 반만 닫는다(결과를 받은 뒤 브라우저가 gate 를 한 번 더 다녀와야 줄이 생긴다) — 쓰지 않았다.

## 4. gate ↔ hub 내부 API

전부 내부 서명을 쓴다 — 꼴 v2(fix-12, 4차 점검 M5).

```
X-Internal-Caller: idem-gate            보낸 쪽
X-Internal-Ts:     1765432100           시각(초). 받는 쪽은 ±60초만 받는다
X-Internal-Nonce:  무작위 16바이트의 hex   1회용 값. 받는 쪽은 한 번만 받는다(Redis `idem:internal-nonce:*`, 130초)
X-Internal-Sig:    v2=hex(HMAC-SHA256(비밀, 아래 글))

idem-internal-v2 \n 보낸 쪽 \n 받는 쪽 \n 메서드 \n 경로?쿼리 \n 시각 \n 1회용 값 \n hex(SHA-256(본문))
```

- 서명은 **받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시**를 묶는다. 종전의 꼴(`HMAC(상관관계 ID:시각)`)은 요청의 어느 것도 묶지 않았다 — 서명 하나를 본 쪽은 60초 동안 아무 내부 API 에 아무 본문이나 몇 번이든 보낼 수 있었고, 두 방향(gate → hub · hub → gate)의 비밀과 꼴이 같아 한쪽의 서명이 다른 쪽에서도 통했다.
- 확인은 **컨트롤러 앞의 필터**(`InternalSignatureFilter`, idem-common)가 한다: 헤더의 꼴과 시각 → 본문을 상한(1MB)까지만 읽기 → 서명 → 1회용 값. 종전에는 컨트롤러가 봤고 그때는 본문이 이미 객체가 된 뒤였다. 컨트롤러는 필터가 남긴 표시를 다시 본다 — 필터의 경로 맞춤을 비켜 간 요청도 받지 않는다.
- 거절은 전부 401 이고 본문이 없다(있는 경로와 없는 경로의 답이 같다). 1회용 값의 저장소(Redis)에 닿지 않으면 503 이다 — 한 번만 받는다는 것을 지킬 수 없으면 받지 않는다.
- 받는 쪽은 서명을 확인한 요청의 답에 제 이름을 붙인다(`X-Internal-Responder`). gate 는 그것이 있는 답만 hub 의 답으로 읽는다 — 잘못 가리킨 주소나 인그레스의 기본 백엔드가 낸 404 를 "그런 client 는 없다" 로 읽으면 배달할 줄을 지우고, 400 을 "읽지 못한 묶음" 으로 읽으면 감사 사건을 지운다.
- 경로는 보낸 그대로다. 내부 주소(`idem.gate.hub.base-url` · `idem.hub.gate.base-url`)는 상대 서비스를 바로 가리킨다 — 사이에서 경로를 고치는 프록시를 두면 서명이 맞지 않는다.
- 비밀은 하나다(`IDEM_HUB_INTERNAL_SIG_SECRET`). 방향은 서명 안의 "받는 쪽" 이 가른다.

| 방향 | API | 내용 |
|---|---|---|
| gate → hub | `GET /api/internal/v1/oidc/clients/{clientId}` **신규** | 프로파일에서 온 client: 서비스 코드·활성 여부·`redirectUris`·`postLogoutRedirectUris`·`backchannelLogoutUri`·`clientAuthMethod`·secret 해시(§6.5)·세션 정책. gate 가 짧게 기억한다(**5초** — 2d-3 에서 30초를 줄였다. secret 을 회전한 뒤 이 시간만큼은 옛 해시로 대조한다. 없는 client 도 기억하고 1,000개를 넘지 않는다). **2d-1 에서 했다** — 404 는 없는 client 뿐이고, 서명이 틀리면 client 가 있는지도 답하지 않는다(다른 내부 API 와 같은 422) |
| gate → hub | `POST /api/internal/v1/oidc/login-requests` **신규** | `{tx, clientId, prompt, maxAge, acrValues}` → `{loginUrl}`. hub 는 Handoff 의 로그인 요청과 같은 저장소(Redis 10분)에 넣는다. **2d-2 에서 했다** — 돌아갈 gate 콜백은 요청에 싣지 않고 hub 의 설정(`idem.hub.oidc.issuer`)에서 읽는다 |
| 브라우저 | hub 로그인 프런트 → `{gate}/oidc/login/callback?tx&code` | 결과도 오류도 주소에 싣지 않는다 — 거절한 로그인도 코드를 주고, gate 가 그 코드를 바꿔 오류를 받는다(2c-4 에서 좁혔다) |
| gate → hub | `POST /api/internal/v1/oidc/login-results` **신규** | `{tx, code}` → 로그인 결과(한 번만): 플랫폼 ID·`sub`·서비스·인증 수준·인증 수단·`auth_time`·`sid`. **2d-2 에서 했다** — 역할·상태는 여기에 싣지 않는다(토큰에 들어가지 않는다. userinfo 때 재판정이 준다). 모르는 코드 · 쓴 코드 · 다른 `tx` 의 코드는 404 |
| gate → hub | `POST /api/internal/v1/oidc/access` **신규**(2d-2) | 코드 교환(2e-3 부터) · refresh · userinfo 의 재판정 — `{clientId, userId, sid, touch}` → `{allowed, denyCode, temporary, claims}`. 기존 `…/oidc-rp/access`(Keycloak 의 `sub` 로 묻는다)는 Keycloak 길이 쓰므로 고치지 않고 새로 뒀다 — Keycloak 과 함께 지운다(2h). `touch` 는 세션의 유휴 시간을 미루는가(refresh 는 미루고 userinfo 는 아니다), `temporary` 는 다시 해 보면 될 수 있는 거부인가(의존 장애 — gate 는 이것을 `invalid_grant` 로 답하지 않는다) |
| gate → hub | `POST /api/internal/v1/oidc/logout-requests` **신규**(2e-3) | RP 가 시작한 로그아웃의 등록 — `{clientId?, sid?, postLogoutRedirectUri?, state?}` → `{logoutUrl}`. hub 는 돌아갈 곳을 프로파일과 다시 대조한다(다르면 400). 초안은 기존 `…/session/idp-logout`(`sid` 로 세션을 끝낸다)을 쓰기로 했다 — 쓰지 않았다(§3.5). 그 API 는 Keycloak 길이 쓰므로 그대로 두고 Keycloak 과 함께 지운다(2h) |
| 브라우저 | gate `/connect/logout` → `{hub}/api/v1/handoff/logout?req` → `post_logout_redirect_uri` | 주소에는 요청의 id 뿐이다. 서비스 · 세션 · 돌아갈 곳은 등록된 요청에 있다 |
| hub → gate | `POST /api/v1/internal/oidc/session-end` **신규**(2e-1) | 세션 종료 — `{sid, reason}` → `{revoked}`. gate 는 §3.5 의 ①② 를 한다. 서명이 틀리면 401, `sid` 의 꼴이 다르면 400. 몇 번을 불러도 같다. 종전의 `…/internal/session/logout`(Keycloak 세션을 끊는다)은 Keycloak 길이 쓰므로 그대로 두고 Keycloak 과 함께 지운다(2h) |
| gate → hub | `POST /api/internal/v1/oidc/audit-events` **신규**(2e-4a) | 발급 엔진에서 난 사건을 감사로 — `{events:[{id, occurredAt, action, outcome, actorType, actorId?, resourceType?, resourceId?, clientId?, sourceIp?, detail?, metadata?}]}` → `{accepted, duplicates}`. 한 번에 200개까지. 사건의 `id` 가 감사 행의 id 다 — 같은 사건이 다시 와도 한 번만 들어간다. 분류는 언제나 `OIDC`, 출처는 `idem-gate` 다(요청이 고르지 못한다). 읽지 못하는 사건이 하나라도 있으면 400 이고 아무것도 적지 않는다. DB 에 적지 못하면 503 이다. DB 가 그 사건의 값을 받지 않는 것이면 400 이다(§7.1) |

**gate 가 hub 의 답을 읽는 규칙**(2d-3): hub 가 말한 것만 그렇게 읽는다 — client 없음은 404, 모르는 코드는 404, 재판정의 거부는 `allowed=false` 이고 `temporary` 가 아닌 것, 로그아웃 요청의 거절은 400(2e-3), 감사 사건의 묶음을 읽지 못한다는 것도 400(2e-4a — 400 에 뜻이 있는 것은 이 둘뿐이다). 그 밖의 전부(연결 실패 · 시간 초과 · 서명 거절 · 다른 4xx · 5xx · 읽을 수 없는 답 · 빠진 항목 · 물은 것과 다른 client)는 "hub 에 닿지 않음" 이다. 닿지 않으면 코드도 토큰도 내주지 않는다: 인가 요청은 `temporarily_unavailable` 로 RP 에(client 를 확인할 수 없을 때는 503 — 돌려보낼 곳을 믿을 수 없다), 토큰 · userinfo 는 503 이고 토큰은 그대로 남는다. gate 의 호출은 연결 3초 · 읽기 5초를 기다린다(gate 가 종전에 쓰던 HTTP 클라이언트).

**hub 로그인 프런트의 변화**: `HandoffLoginController` 는 "로그인 → 동의 → 정책 → 결과 전달" 가운데 마지막만 Handoff 전용이다(티켓을 만들어 기관 콜백으로). 결과 전달을 전략 둘로 나눈다 — Handoff(티켓, 기관의 `callbackWhitelist`), OIDC(1회용 결과 코드, gate 의 콜백 고정 주소). 지금은 OIDC_RP 프로파일이 이 프런트에 들어오면 오류 화면이다(`usesHandoff()` 가 거짓) — OIDC 진입은 gate 가 등록한 요청으로만 열린다.

## 5. 프레임워크가 하는 일과 우리가 만드는 것

| 항목 | Spring Security 7.2 | 우리 코드 |
|---|---|---|
| 인가 엔드포인트 | 요청 검증, 코드 발급 | 로그인 위임(진입점·콜백·`tx`), `prompt=none` 우회, 오류 전달 |
| 토큰 엔드포인트 | client 인증, 코드·refresh 교환, 회전 | claim(`sid`·`acr`·`amr`·`idem_service`), 코드 교환 · refresh 재판정 |
| JWT | claim 조립, `auth_time` | **서명**(`JwtEncoder` 구현 — `CryptoProvider` 에 맡긴다), 키 레지스트리 |
| JWKS | 엔드포인트 | 공개키만 내는 `JWKSource` |
| client | `RegisteredClientRepository` 인터페이스 | 프로파일에서 읽는 구현. 고정 규칙(인가 코드만, 동의 화면 없음)은 기관이 못 바꾼다. PKCE(S256)는 기본으로 필수고 프로파일이 서비스별로 끌 수 있다(`protocol.oidc.requirePkce` — 2j, §11) |
| 인가 상태 | `OAuth2AuthorizationService` 인터페이스 | PostgreSQL 구현(§6.1). 프레임워크의 JDBC 구현은 쓰지 않는다 |
| userinfo | 엔드포인트, 액세스 토큰 검증 | 응답 내용(`idem_*`), 재판정 |
| RP-Initiated Logout | 쓰지 않는다 — gate 에 세션이 있다고 보고, ID 토큰을 저장된 것과 글자로 대조한다 | 전부: 검증 · hub 로 넘기기(§3.5) |
| Back-Channel Logout 송신 | **없다** | 전부 |
| Discovery | 문서 생성 | 지원하는 것만 남기기(§6.8) |
| introspect·revoke | 전부 | — |

## 6. 결정 — ADR-016 의 미결 항목

### 6.1 인가 상태의 저장소: PostgreSQL, 토큰 값은 저장하지 않는다

- **PostgreSQL(`idem_gate`)에 둔다.** refresh 토큰은 세션만큼 살아야 하고, 백업·복구 절차 안에 있어야 한다. Redis 가 비면 전원이 다시 로그인하는 구조("버전 올림 = 전원 재로그인")를 다시 만들지 않는다. Redis 에는 `tx`(10분)만 둔다.
- **토큰 값을 저장하지 않는다.** 코드·액세스 토큰·refresh 토큰·ID 토큰 모두 SHA-256 해시로만 찾는다. DB 나 백업이 새도 쓸 수 있는 토큰이 나오지 않는다. 프레임워크의 JDBC 구현은 값을 평문으로 둔다 — 그래서 쓰지 않는다.
- **주체는 우리 필드로 둔다.** 프레임워크의 JDBC 구현은 `Authentication` 객체를 타입 정보가 든 JSON 으로 직렬화한다(허용 목록 관리가 필요한 다형 역직렬화). 우리는 로그인 결과의 필드(플랫폼 ID·`sub`·`sid`·서비스·인증 수준·인증 수단·`auth_time`)를 열로 두고 읽을 때 다시 만든다. 역할은 두지 않는다 — refresh·userinfo 때 hub 에 다시 묻는 값이다(§3.4).
- 시제품으로 확인한 가정: **프레임워크는 "찾을 때 낸 그 토큰" 말고는 값을 요구하지 않는다.** 코드 교환·refresh 회전·introspect·revoke·logout·userinfo 가 해시만 남긴 저장소로 통과했다(§8).
- 만료된 행은 스케줄러가 지운다(묶음으로, `SKIP LOCKED` — 여러 인스턴스가 같이 돌아도 서로의 줄을 건너뛴다. 삭제는 몇 번을 해도 같아서 ShedLock 은 쓰지 않았다). refresh 토큰이 회전된 뒤 **옛 값이 다시 오면** 그 인가 상태 전체를 폐기하고 감사에 남긴다(탈취 신호 — 프레임워크는 그냥 `invalid_grant` 만 낸다). **구현(2e-1)**: 토큰 요청(refresh grant)에 온 것만 재사용으로 본다 — introspect · revoke 에 넣은 것은 아니다. 봐주는 시간은 없다: 같은 refresh 토큰을 두 번 보내는 RP(응답을 못 받아 다시 보내거나, 한 세션의 요청 둘이 같은 토큰으로 갱신)는 그 로그인을 잃고, 세션이 살아 있으면 화면 없이 다시 된다. 같은 세션의 다른 로그인은 그대로다. 감사로 보내는 것은 2e-4 이고 지금은 WARN 로그다.
- **동시 사용은 행 버전으로 막는다**(구현하면서 더했다). 프레임워크는 읽고 → 고치고 → 저장하며 잠그지 않는다 — 같은 코드가 동시에 두 번 오면 둘 다 토큰을 만든다. 읽을 때의 버전을 저장할 때 대조해, 코드 하나에서 토큰 묶음은 하나 · refresh 토큰 하나에서 다음 토큰은 하나만 나오게 하고, 폐기(revoke·세션 종료)를 그 전에 읽어 간 요청이 덮어쓰지 못하게 한다. 진 쪽은 `invalid_grant` 다.

표(`idem_gate`, Flyway V8 — 2c-3): `oidc_authorization`(id, version, registered_client_id, client_id, 주체: principal_name·user_id·service_code·sid·auth_level·provider_code·auth_time, 인가 요청에서 남기는 것: authorization_uri·redirect_uri·scope·nonce·PKCE — `state` 와 그 밖의 매개변수는 두지 않는다, 토큰 종류마다 hash·issued_at·expires_at·invalidated, 액세스 토큰과 ID 토큰의 claim(JSONB), expires_at) — 인덱스는 해시 넷(유일)과 `sid`·`expires_at`. `oidc_refresh_consumed`(회전으로 물러난 refresh 토큰의 해시 전부 — 초안의 "이전 해시 하나" 를 바꿨다: 직전 것만 두면 한쪽이 두 번 앞서간 뒤의 재사용을 알아채지 못한다).

- **구현(2c-3)**: `gate.issuer.authorization` — `IdemAuthorizationService`(프레임워크의 `OAuth2AuthorizationService`). 줄에서 되살린 토큰에는 값 대신 자리표시를 넣고, claim 은 프레임워크가 타입으로 꺼내는 것(`iat`·`exp`·`nbf`·`auth_time`)만 되돌린다. 테스트는 프레임워크의 실제 처리기를 저장소 위에서 돌린다 — 같은 것을 메모리 대역과 실제 PostgreSQL 에. 세션(`sid`) 일괄 폐기와 물러난 토큰 조회는 만들어 두었고, 2e-1 에서 세션 종료 통지와 재사용 처리에 이었다.

### 6.2 `sub`: 서비스별 가명이 기본

- `sub` 는 프로파일의 `identity.subjectScheme` 을 따른다 — **파생 스킴만**. 기본은 `PAIRWISE_HMAC`(서비스별 가명, 지금의 기관향 기본값), 명시하면 `PLATFORM_ID`(플랫폼 ID 그대로 — 서비스끼리 같은 값을 받는다).
- 저장 스킴(`EMAIL`·`PHONE`·`EXTERNAL_SUB`)을 고른 서비스도 `sub` 는 `PAIRWISE_HMAC` 이다. OIDC 의 `sub` 는 바뀌거나 다른 사람에게 다시 쓰이면 안 된다. 고른 값은 지금처럼 `idem_subject`·`idem_subject_scheme` 으로 나간다.
- Discovery 의 `subject_types_supported` 는 `["pairwise","public"]`.
- 플랫폼 ID 는 ID 토큰에 싣지 않는다. userinfo 의 `idem_user_id` 는 지금처럼 준다(1.2 와 같다 — 뺄지는 §11).

### 6.3 세션 · `sid` · 수명

- **세션은 hub 의 FE 세션 하나다.** 유휴 30분·절대 8시간(설치본의 값). gate 는 세션을 만들지 않는다.
- **서비스의 세션 한도(`policy.session`)는 그 서비스의 판정에만 쓴다**(fix-14 — 4차 점검 M7). 종전(1.0.1)에는 서비스로 넘어가는 순간 그 서비스의 한도로 hub 의 세션 자체를 조였다 — 절대 만료를 당기고, 동시 세션 상한을 넘는 같은 사람의 다른 세션을 끝냈다. 세션은 여러 서비스가 함께 쓴다: 테넌트 관리자가 `{idle: 1, absolute: 1, concurrent: 1}` 인 서비스를 두고 이용자를 화면 없이(`prompt=none`) 보내면 그 이용자의 세션이 끊겼고, 악의가 없어도 엄격한 서비스 하나가 다른 서비스의 로그인을 끊었다. 2.0 의 화면 없는 승인과 갱신마다의 재판정이 그것을 드러냈다.
  - **절대 만료** = "이 서비스는 N분 안에 한 인증만 받는다". 인증한 때(`auth_time`)에서 잰다. 넘었으면 그 서비스에는 다시 인증하고 들어가고(로그인 프런트 — `prompt=none` 이면 `login_required`), 이미 나간 토큰은 재판정에서 끝난다. `max_age` 와 같은 뜻이다.
  - **유휴** = 그 서비스의 활동(승인 · 토큰 갱신)이 없는 시간. 세션 · 서비스의 짝마다 시계를 둔다(Redis `idem:hub:fe:svc-idle:*` — 수명이 곧 한도다). 다른 서비스의 활동이 이 서비스의 시계를 미루지 않는다. 다 되면 그 서비스의 재판정이 거부된다 — RP 는 인가 요청을 다시 보내고, hub 의 세션이 살아 있으면 화면 없이 된다.
  - **동시 세션** = 그 서비스에 로그인한 세션끼리 센다. 넘으면 오래된 로그인이 그 서비스에서 밀려난다(세션은 끝나지 않는다 — 다른 서비스에는 그대로 통한다). 밀려난 쪽이 그 서비스에 다시 들어오면 가장 새 로그인이 된다.
  - 재판정의 거부는 "세션이 끝났다"(`E-HUB-107`)로 답한다 — gate 는 그 서비스의 토큰을 끝낸다. 같은 값은 Handoff 페이로드(`sessionPolicy`)에도 실려 기관이 제 세션에 적용한다(종전 그대로).
  - **달라진 것 · 남는 것**: 밀려난 것을 서비스에 먼저 알리지 않는다. 종전에는 오래된 세션이 통째로 끝나면서 Back-Channel Logout 과 로그아웃 webhook 이 나갔다 — 이제 표준 OIDC 의 RP 는 다음 토큰 갱신 · userinfo 에서 알게 되고, Handoff 로 붙는 기관은 페이로드의 `concurrent` 로 제 세션을 센다. 한 서비스 · 한 세션만 끝내는 통지(client 하나의 Back-Channel Logout)는 2.1 이후다.
- **끝난 세션은 되살아나지 않는다**(fix-14 — 4차 점검 M8): 갱신 · 재인증 · 안내 플래그는 있는 세션에만 쓴다(`SET … XX`). 종전에는 읽고 → 고쳐 → 조건 없이 써서, 그 사이에 끝난 세션(관리자가 계정을 껐다)을 늦게 온 쓰기가 되살렸다 — 색인이 이미 지워져 다시 무효화해도 잡히지 않는 세션이었다.
- `sid` 는 FE 세션마다 붙는 별도의 난수다. 세션 쿠키의 값이 아니다. FE 세션의 `idpSub`·`idpSid`(Keycloak 세션 연결)는 없어진다.
- **구현(2d-2)**: FE 세션에 `sid` · 인증 수단 · 인증 시각을 더했다. `sid` 는 세션을 만들 때 정해지고 다시 인증해도 바뀌지 않는다. **인증 수단을 모르는 세션은 표준 OIDC 에 쓰지 않는다** — 브로커(외부 IdP 중계)나 종전 API(`FeSessionController` · KR 에디션의 전환 세션)로 만든 세션에는 인증 수단이 남지 않는다. 그런 세션으로 OIDC 서비스에 오면 다시 인증한다. 그 길들에 인증 수단을 남기는 것은 필요해질 때 한다. 재판정에서 refresh 는 세션의 유휴 시간을 미룬다(RP 를 쓰는 동안 세션이 살아 있다).
- 수명: 인가 코드 60초 · 액세스 토큰 5분 · ID 토큰 30분(프레임워크 고정값 — 바꾸려면 `exp` 를 덮어쓴다) · refresh 토큰은 세션의 절대 수명까지. refresh 때마다 hub 가 세션이 살아 있는지 본다 — **세션이 끝나면 토큰도 끝난다.** `offline_access` 는 없다.

### 6.4 서명 키

- **gate 가 키 레지스트리를 갖는다**(`idem_gate.signing_key`: kid·알고리즘·공개키·KMS 로 봉인한 개인키·상태·시각). hub 의 `KeyVersionRegistry`(Handoff 키)와 같은 방식이다.
- **봉인은 KMS 가 한다.** `KmsClient`(`local`·NHN·Vault)는 idem-common 에 있다(2c-1 에서 hub 에서 옮겼다 — 설정 키 `idem.kms.*`). gate 는 `@Import(KmsClientConfiguration.class)` 로 쓰고, 제 `application.yml` 에서 환경변수를 잇는다.
- **서명 연산은 `CryptoProvider` 가 한다.** `JwtEncoder` 를 직접 구현해 JWT 를 조립하고 서명만 맡긴다. Nimbus 는 개인키를 보지 않는다 — KCMVP 모듈로 바꾸는 지점이 하나다.
- 알고리즘은 RS256 으로 시작한다(OIDC 가 요구하는 기본값). 키마다 알고리즘을 적어 두어 PS256·ES256 을 더할 수 있게 한다 — KCMVP 검증 대상과의 관계는 질의 대상이다(ADR-016).
- 회전: 새 키를 JWKS 에 먼저 올리고(예고), 그다음 서명에 쓰고, 옛 키는 그 키로 서명한 토큰이 다 만료될 때까지 JWKS 에 둔다. 여러 인스턴스가 같은 표를 본다.
- **구현(2c-2)**: `gate.issuer.key` — 표 `idem_gate.signing_key`(상태 `PENDING`·`ACTIVE`·`RETIRED`, "ACTIVE 하나·PENDING 하나" 는 부분 유일 인덱스), 기본값 사용 90일 · 예고 24시간 · 물린 뒤 24시간 · 재읽기 60초, kid 는 JWK thumbprint(RFC 7638). 전환은 예고 키의 행을 잠그고 한다 — 실제 PostgreSQL 에서 동시 전환·동시 첫 기동을 확인했다.

### 6.5 client 와 secret

- `client_id` 는 서비스 코드다. Keycloak 의 `idem-svc-` 접두는 없어진다.
- secret 은 hub 가 만들고(무작위 32바이트), **해시만** 보관한다(`idem_hub.oidc_client_secret`). 발급·회전 응답에서 한 번만 보인다(지금과 같다). 무작위 고엔트로피 값이라 느린 해시가 필요 없다 — SHA-256, 상수 시간 비교.
- 회전할 때 옛 secret 을 잠깐 함께 받는다(겹침 기간 — 기본 24시간, 0 이면 즉시 폐기).
- gate 는 해시만 받는다. 인증 방식은 프로파일의 `clientAuthMethod` 하나(`client_secret_basic` 또는 `client_secret_post`).
- **구현(2d-1)**: `hub.oidc.client` — 표 `idem_hub.oidc_client_secret`(Flyway V33. `expires_at` 이 NULL 인 행이 지금의 secret 이고 부분 유일 인덱스가 서비스마다 하나로 묶는다), 내부 API `GET /api/internal/v1/oidc/clients/{clientId}`. 정한 것:
  - **겹치는 옛 secret 은 하나뿐이다.** 겹침 중에 또 회전하면 더 오래된 것은 그 자리에서 끝난다 — 한 client 가 받는 secret 은 많아야 둘이다. 겹침은 0 ~ 7일.
  - **겹침의 기본값은 지금 0 이다**(위의 24시간이 아니다). 전환기에는 secret 을 Keycloak 이 만들고 Keycloak 에는 겹침이 없다 — 두 길의 기본 동작을 같게 뒀다. 24시간으로 올리는 것과 콘솔의 선택지는 전환(2g) 때 한다.
  - **전환기에는 Keycloak 이 만든 secret 의 해시를 둔다.** secret 하나가 두 길에서 통하고, Keycloak 호출은 그대로다. hub 가 secret 을 만드는 것은 Keycloak 을 걷어낼 때(2h)다. **2h-1 에서 그렇게 했다** — hub 가 32바이트(base64url 43자)를 만들고 해시만 둔다. 프로파일 저장은 바깥을 부르지 않는다.
  - 같은 서비스의 회전은 서비스 행을 잠가 한 줄로 세운다. 표준 OIDC 를 그만 쓰는 서비스의 secret 은 지운다.

### 6.6 이용자용 아이디·비밀번호 인증 수단

- **hub 의 인증 수단 하나로 만든다** — `IdentityVerificationProvider` 구현, 코드 `LOCAL_PASSWORD`, 코어에 둔다(플러그인이 아니다). 인증 수준은 비밀번호만 L1, TOTP 까지 L2.
- 계정은 hub 에 둔다(`idem_hub.local_account` + 비밀번호 이력). registry 는 지금처럼 비밀번호를 갖지 않는다. registry 와는 다른 인증 수단처럼 잇는다 — `subjectKey` = 계정 ID, 스킴 `EXTERNAL_SUB`.
- **관리자 인증 모듈(ADR-015)과 나누는 것**: 비밀번호 해시(PBKDF2-HMAC-SHA256 310,000회), 비밀번호 정책, 잠금(5회 → 15분), TOTP 와 재사용 방지, 비밀 봉인. 한 패키지로 뽑아 둘이 쓴다. **나누지 않는 것**: 계정 표, 세션, 역할.
- 계정 관리는 콘솔에서 한다(만들기·임시 비밀번호·잠금 해제·TOTP 초기화 — 관리자 계정 화면과 같은 모양). 첫 로그인에서 비밀번호를 바꾼다. 비밀번호 화면은 hub 로그인 프런트(`LoginPages`)에 더한다.
- 하지 않는 것: 이용자 스스로 가입, 이메일로 비밀번호 찾기(보낼 수단이 없다), 간편인증으로 가입한 회원과 계정을 잇는 일.
- **구현(2f-1)**: 공통부는 `hub.credential` 이다 — 비밀번호 규칙과 해시(`PasswordRules`), TOTP(`TotpCodes`), 비밀의 봉인(`SecretSealer`), 잠금 규칙(`Lockout`), `Base32`. 관리자 쪽 클래스(`PasswordPolicy` · `TotpService` · `AdminSecretCipher`)는 이름과 동작을 그대로 두고 여기에 맡긴다. 계정은 `hub.localaccount` 다 — 표 `idem_hub.local_account` · `local_account_password_history`(Flyway V36), 관리 API `/api/v1/admin/local-accounts`. 정한 것:
  - **관리는 전역 SYSTEM_ADMIN 만 한다**(읽기도). 이용자 계정은 플랫폼 전체의 것이라 테넌트 범위의 관리자가 다루지 못한다.
  - 비밀번호 규칙의 수는 `idem.hub.local-account.password.*` 로 따로 둔다(기본값은 관리자와 같다).
  - 상태는 ACTIVE · LOCKED · DISABLED 다. 잠금은 실패 횟수만 건다 — 관리자는 비활성 · 되살리기 · 잠금 해제를 한다.
  - 이름은 소문자 · 숫자 · `._-` 3~64자이고 만든 뒤에 바꾸지 못한다. registry 와 잇는 열쇠는 이름이 아니라 계정 ID 다.
  - 계정을 지우는 길은 없다 — 감사와 registry 의 연결이 남는다. 쓰지 않는 계정은 비활성으로 둔다.
  - 봉인의 쓰임새 이름(AAD)이 다르면 같은 키여도 서로 열리지 않는다 — 이용자의 TOTP 비밀은 관리자의 것과 다른 이름으로 봉인한다(2f-2).
  - 로그인 · 잠금 걸기 · TOTP · 이용자의 비밀번호 변경 · 세션 끝내기는 2f-2 에서 온다. 그때까지 이 계정으로는 로그인할 수 없다.
- **구현(2f-2)**: 인증 수단 `LOCAL_PASSWORD`(`hub.localaccount.LocalPasswordProvider`)와 화면(`/api/v1/handoff/login/local` — 로그인 프런트의 아래라 같은 CSP 와 같은 주소당 요청 한도가 걸린다. 스크립트 없는 HTML 이다). `idem.hub.local-account.login.enabled=true` 일 때만 등록된다 — 기본은 꺼져 있고 설치본에서 켜는 것은 2g 다. 정한 것:
  - **걸음**: 비밀번호 → (임시 비밀번호면 바꾸기) → (2단계가 필요하면 TOTP 등록 · 검증) → 로그인 프런트로 복귀. 걸음은 건너뛰지 못한다.
  - **2단계가 필요한 때**: 이 로그인이 L2 이상을 청했다(요청의 `acr_values` · Handoff 의 `level` 과 서비스의 최소 수준 `policy.minAuthLevel` 가운데 높은 쪽 — Handoff 는 2.0 fix-17 부터 서비스의 최소 수준을 본다) · 계정이 이미 등록했다 · 설정(`mfa.required`). 인증 수준은 그 로그인이 지난 데까지다 — 비밀번호만 L1, TOTP 까지 L2. 로그인 프런트가 청한 수준을 인증 수단에 넘긴다(`requestedLevel`). **등록은 관리자가 연 기간 안에서만 스스로 한다**(fix-13 — 4차 점검 M12): 계정을 만들 때 · 임시 비밀번호를 낼 때 · 2단계를 초기화할 때 기간이 열리고(`IDEM_HUB_LOCAL_ONBOARDING_HOURS`, 기본 168시간 — 표의 `mfa_enroll_until`), 등록하면 닫힌다. 기간 밖에서 2단계가 필요한 로그인은 끝나지 않는다("관리자에게 2단계 초기화를 요청하세요"). 종전에는 그 자리에서 등록했다 — "필요" 는 요청이 정할 수 있어(`level=L2`), 비밀번호만 아는 사람이 남의 계정에 제 TOTP 를 등록할 수 있었다: L2 를 요구한 서비스가 받는 보증이 비밀번호 하나였고, 주인은 관리자가 초기화해 줄 때까지 들어오지 못했다. 임시 비밀번호도 같은 기간만 통한다(지난 뒤에는 맞게 넣어도 "새 임시 비밀번호를 요청하세요").
  - **브라우저에 묶는다**: 화면을 처음 연 브라우저에 쿠키를 심고 그 해시를 로그인 상태에 둔다. 다른 브라우저 · 쿠키 없는 요청 · 화면을 열지 않고 보낸 요청은 이어 가지 못한다. 쿠키는 HttpOnly · SameSite=Lax 다 — 다른 사이트가 form 을 대신 보내지 못한다. 공개 주소가 https 면 이름에 `__Host-` 를 붙이고 `Secure` 로 낸다(fix-13 — 형제 하위 도메인이 이 쿠키를 심지 못한다). http(개발 · CI)면 둘 다 뺀다.
  - **끝나면 1회용 값을 준다**: 돌아가는 주소에 1회용 값을 붙이고, 인증 결과는 그 값을 댄 요청에만 한 번 나간다. 로그인 프런트의 요청(`req`)은 브라우저에 묶여 있지 않다 — 값이 없으면 로그인을 시작한 쪽(주소를 아는 쪽)이 이용자가 인증을 마친 틈에 결과를 가져갈 수 있다. 서비스로 넘길 때는 302 가 아니라 중간 화면을 쓴다(form 제출 뒤의 리다이렉트에는 `form-action` 이 적용된다).
  - **돌아갈 주소**: hub 로그인 프런트의 `continue` 만 받는다. 인증 수단의 API 로 시작하면서 남의 주소를 주면 거절한다 — 받으면 hub 의 화면에서 인증한 이용자를 1회용 값과 함께 밖으로 보내게 된다.
  - **실패와 잠금**: 비밀번호와 2단계 코드의 실패를 계정마다 함께 센다. 5회 → 15분. 실패 수는 한 문장으로 올린다(동시에 온 시도가 하나로 세어지지 않는다). 잠금은 이미 로그인한 세션을 끊지 않는다 — 남의 이름으로 틀린 비밀번호를 넣어 그 사람을 로그아웃시키지 못한다. **시도는 검증보다 먼저 센다**(fix-13): 종전에는 틀린 것을 확인한 뒤에 세어, 동시에 보낸 시도는 잠기기 전에 모두 검증됐다(15분에 5번이라던 것이 연결 풀의 크기만큼). 먼저 세고 한도를 넘긴 시도는 검증하지 않는다 — 맞은 시도는 올린 것을 되돌린다(0 으로 지우지는 않는다. 지우는 것은 로그인이 끝났을 때다 — 비밀번호를 다시 넣어 2단계의 실패 수를 지우지 못한다).
  - **같은 말, 같은 시간**: 없는 이름 · 틀린 비밀번호 · 꺼진 계정은 같은 말로 답하고, 없는 이름에도 해시를 한 번 계산한다. 잠긴 계정은 잠겼다고 알린다(관리자 로그인과 같다).
  - **자격 증명의 판**(fix-13 — 4차 점검 M10): 계정에 판(`credential_version`)이 있고 비밀번호 · 2단계가 바뀔 때마다 오른다(주인이 바꿨든 관리자가 다시 냈든). 로그인은 비밀번호 걸음에서 본 판을 적어 두고, 뒤 걸음과 끝(1회용 값을 내줄 때)에서 계정의 지금 판과 대조한다. 쓰기도 조건부다 — 비밀번호 바꾸기 · TOTP 등록은 그 판일 때만 하고 판을 올린다. 종전에는 뒤 걸음이 계정이 꺼졌는지만 다시 봐서, 비밀번호 걸음을 지나 세워 둔 로그인이 그사이 다시 낸 임시 비밀번호 · 초기화한 2단계 · 주인이 바꾼 비밀번호 뒤에도 10분 동안 끝까지 갔다: 임시 비밀번호를 본 사람이 변경 걸음에 세워 둔 로그인으로 주인이 정한 비밀번호를 덮어쓸 수 있었다.
  - **해시는 묶어서 계산한다**(fix-13 — 4차 점검 M11): 비밀번호 해시(PBKDF2 31만 회)는 DB 연결을 쥐지 않고 계산한다(로그인 길에 트랜잭션이 없다 — 계정은 짧게 읽고, 적는 것은 문장 하나씩이다). 동시에 도는 해시의 수에 상한이 있고(코어 수의 절반, 적어도 2 — 차례가 오지 않으면 "잠시 뒤 다시"), 로그인 한 건으로 낼 수 있는 제출은 열 번이며(넘으면 처음부터 다시), 한 주소의 실패는 분당 60건까지만 감사에 적는다. 종전에는 로그인하지 않은 요청 하나가 연결 하나 · 해시 하나 · 감사 행 하나였고 막는 것이 주소당 한도(초 100)뿐이었다. 비밀번호가 맞았다는 사실은 로그인을 끝내지 않아도 감사에 남는다(`LOCAL_PASSWORD_ACCEPTED` — 2단계에서 멈춘 로그인은 비밀번호가 새어 나갔다는 신호일 수 있다).
  - **registry 와의 연결**: 계정 ID 로 등록한다(`EXTERNAL_SUB`). 로그인이 registry 등록까지 끝나면 그 사용자 ID 를 계정에 적는다(V37 `member_id`). 관리자가 계정을 끄거나 임시 비밀번호 · 2단계를 다시 내면 그 사람의 세션을 끝낸다 — 표준 OIDC 로그인이 나간 세션이면 gate 의 토큰도 폐기된다(2e-1).
  - **TOTP 비밀**: 관리자와 같은 키(`IDEM_HUB_ADMIN_SECRET_KEY`), 다른 쓰임새 이름으로 봉인한다 — 설치 입력값이 늘지 않고 서로 열리지 않는다. 쓴 코드는 같은 스텝에서 다시 쓰지 못한다.
  - **감사**(분류 AUTH): `LOCAL_LOGIN_FAILED` · `LOCAL_ACCOUNT_LOCKED` · `LOCAL_PASSWORD_CHANGED` · `LOCAL_MFA_ENROLLED` · `LOCAL_MFA_FAILED`. 성공한 로그인은 인증 수단의 공통 감사가 남긴다. 없는 이름으로 온 시도에는 넣은 이름을 적지 않는다(이름 칸에 비밀번호를 넣는 일이 있다).
  - **하지 않은 것**: 로그인한 이용자가 스스로 비밀번호를 바꾸거나 2단계를 등록 · 해제하는 화면. 지금은 임시 비밀번호로 들어올 때와 2단계가 필요해질 때만 한다.
- **구현(2f-3)**: 관리 콘솔의 "이용자 계정" 화면(`idem-console-admin` — 전역 SYSTEM_ADMIN 에게만 보인다). 추가(임시 비밀번호 1회 표시) · 표시 이름과 상태 · 임시 비밀번호 다시 내기 · 잠금 해제 · 2단계 초기화. 관리자 계정 화면과 같은 모양이다. 상태는 ACTIVE 와 DISABLED 만 고른다(잠금은 실패 횟수가 건다). 세션이 끝나는 작업(끄기 · 임시 비밀번호 · 2단계 초기화)은 그렇다고 묻고 한다. 이것으로 2f 가 끝났다.

### 6.7 외부 OIDC·소셜 인증 수단: 2.0 에서 하지 않는다

Keycloak 의 중계 로그인과 소셜 자리표시자는 Keycloak 과 함께 없어진다. 카카오·네이버 같은 표준 OIDC 사업자를 hub 의 인증 수단으로 직접 붙이는 일은 **2.1 후보**로 넘긴다 — 설치한 곳이 없어 요구가 없고(D14), 인증 수단 SPI 가 있어 나중에 플러그인 하나로 더할 수 있다. **사용자 확인이 필요한 결정이다**(§11).

**직접 브로커에서 돌아오는 길**(fix-16 — 4차 점검 M9). 직접 브로커(플러그인 어댑터 — KR 에디션의 Any-ID · 설정으로 붙이는 비표준 사업자)는 남는다. 그 길의 끝을 코어가 정한다(`BrokerReturn`):

- **받는 귀환 주소(`returnUrl`)는 hub 로그인 프런트의 주소뿐이다**(`{hub}/api/v1/handoff/login/continue?…`). 브로커는 로그인 프런트가 시작하고 끝나면 프런트로 돌아온다 — 서비스로 넘기는 일(콜백 화이트리스트 · 정책 · 동의)은 프런트가 한다. 종전에는 요청이 준 주소를 대조 없이 `Location` 에 넣었다(인증을 마친 브라우저를 아무 주소로나 보내는 오픈 리다이렉트). 남의 주소로는 시작하지 않고(브로커 진입 · 비표준 사업자의 시작), 사업자를 거쳐 돌아온 콜백의 값도 다시 본다(그 값은 쿼리에 실려 온다 — 요청이 고쳐 쓸 수 있다).
- **돌아갈 곳이 없으면 hub 의 안내 화면으로 보낸다**(`…/login/signed-in`), 끝내지 못했으면 `…/login/failed?code=…&cid=…`. 종전의 `/conversion/complete` 와 `/error?code=…&detail=…` 는 2.0.0 의 설치본에 없는 회원 포털의 경로였고, `detail` 에는 예외의 글이 그대로 실렸다. 안내 화면은 주소에 적힌 코드 · 추적 ID 를 꼴이 맞을 때만 보인다.
- **세션 쿠키는 코어가 짓는다.** 플러그인의 완료 포트(`BrokerAuthCompletion`)가 돌아갈 곳(`returnTo`)과 쿠키(`sessionCookie`)를 돌려준다 — 플러그인이 제 이름(`fe_session`)으로, `Secure` 없이 짓던 쿠키는 로그인 프런트가 읽지 못해 그 로그인이 프런트에서 끝나지 않았다.
- **남는 것**: 직접 브로커가 만든 세션의 주체는 아직 인증 결과의 id 다(registry 의 사용자로 잇지 않는다 — 1.x 부터의 자리표시자). Any-ID 의 끝-끝은 벤더 자격증명이 있어야 본다(사용자 몫 — 인계 메모).

### 6.8 Discovery 와 약속

issuer 는 gate 의 공개 주소 그대로다(`/realms/idem` 이 없어진다). 엔드포인트는 프레임워크의 기본 경로다. **2c-4 는 로그아웃 없이 열었다** — `/connect/logout` 과 아래 표의 로그아웃 항목은 2e 에서 세션 종료와 함께 더한다(프레임워크의 기본 로그아웃은 아무것도 끝내지 않는다). 2e-2 가 Back-Channel Logout 을, 2e-3 이 `/connect/logout`(`end_session_endpoint`)을 열었다 — 표의 로그아웃 항목이 다 찼다. RFC 8414 의 메타데이터 주소(`/.well-known/oauth-authorization-server`)는 내지 않는다. 문서 전체는 흐름 테스트가 고정한다.

| 항목 | 값 |
|---|---|
| 엔드포인트 | `/oauth2/authorize` · `/oauth2/token` · `/oauth2/jwks` · `/userinfo` · `/oauth2/introspect` · `/oauth2/revoke` · `/connect/logout` · `/.well-known/openid-configuration` |
| `response_types_supported` | `code` |
| `response_modes_supported` | `query` |
| `grant_types_supported` | `authorization_code` · `refresh_token` |
| `code_challenge_methods_supported` | `S256`(필수) |
| `token_endpoint_auth_methods_supported` | `client_secret_basic` · `client_secret_post` |
| `id_token_signing_alg_values_supported` | `RS256` |
| `subject_types_supported` | `pairwise` · `public` |
| `scopes_supported` | `openid` · `profile` |
| 로그아웃 | `end_session_endpoint`, `backchannel_logout_supported`·`backchannel_logout_session_supported` = true, front-channel 없음 |

**1.2 의 Discovery 에서 빠지는 것**: `form_post`(프레임워크에 없다) · `email` scope 와 `email`·`name` 계열 claim(Keycloak 의 사용자 프로필에 기대던 것 — Idem 에는 출처가 없다. 프로파일의 `identity.attributes` 를 claim 으로 내는 일은 §11) · `identity_provider` claim(`amr` 로 바뀐다).

**프레임워크의 기본 Discovery 는 쓰지 않는 것까지 광고한다** — `private_key_jwt`·`tls_client_auth`·DPoP·`client_credentials`·token exchange. 문서를 줄이고, 줄인 것이 실제로도 거부되는지 테스트로 고정한다(시제품: `client_credentials` → `unauthorized_client`).

## 7. 보안

- **보안 체인은 둘이다.** 발급 엔드포인트만 잡는 체인과, 나머지 전부를 종전대로 통과시키는 체인. 뒤의 것은 **항상** 있어야 한다 — Spring Security 를 클래스패스에 올리기만 하면 gate 의 모든 경로가 401 이 된다(§8). gate 의 기존 보호(내부 서명·보안 헤더 필터)는 그대로 맡는다.
- **redirect_uri 검증을 끄지 않는다.** 인가 요청 검증기를 더하는 설정은 기본 검증기를 **대체**한다(§8). 기본 검증기 뒤에 붙이고, 등록되지 않은 `redirect_uri` 가 400 임을 테스트로 고정한다.
- **로그인 결과는 한 번만, 같은 브라우저에서만, 그 서비스에만 쓴다.** `tx` 쿠키와 주소의 `tx` 대조, 꺼내는 순간 삭제, 저장해 둔 인가 요청과 지금 요청의 대조, 결과의 서비스 코드와 client 의 대조.
- **정책이 발급 앞에 온다.** 거부된 요청에는 코드가 없다. refresh·userinfo 는 다시 묻는다. hub 에 닿지 않으면 닫힌 쪽으로 실패한다.
- **쉬는 데이터**: 토큰은 해시만(§6.1), 개인키는 KMS 봉인(§6.4), client secret 은 해시만(§6.5), 비밀번호는 PBKDF2(§6.6).
- **레이트리밋**: 지금의 `/realms/*` IP 제한을 새 경로로 옮긴다. 토큰 엔드포인트의 client 인증 실패는 client 별로도 센다.
- **감사**: 로그인·동의·정책은 hub 에서 일어나므로 지금의 감사에 그대로 남는다. gate 의 사건(토큰 발급, client 인증 실패, 토큰 요청의 거절, 폐기, Back-Channel 배달의 결과, refresh 재사용)은 hub 의 감사로 보낸다 — 감사 기록은 한 곳이다(2e-4a, §7.1).
- **gate 가 밖으로 보내는 요청의 주소를 본다**(2e-2 · fix-11): Back-Channel Logout 의 받을 주소는 테넌트 관리자가 적는다. hub 는 저장할 때 글자를 보고(1.0.1), gate 는 보내기 직전에 이름을 풀어 나온 주소를 본다 — 링크로컬(클라우드 메타데이터) · 멀티캐스트 · 와일드카드 · 브로드캐스트는 언제나, 사설망은 기본으로 거절한다. 내부망의 RP 를 쓰는 설치본만 `idem.gate.issuer.backchannel-logout.allow-private-hosts` 로 연다. **루프백은 사설망을 열어도 거절한다**(fix-11) — gate 자신과 같은 파드의 사이드카(관리 포트)가 거기 있고, 운영의 RP 가 루프백에 있을 일은 없다. 개발 · 테스트만 `allow-loopback` 으로 연다(설치본은 넘기지 않는다). **IPv6 주소가 품은 IPv4 를 꺼내 다시 본다**(fix-11 — 4차 점검 M3): JDK 의 분류 메서드는 16바이트 주소의 접두만 봐서 `::ffff:169.254.169.254` 를 통과시켰다(글자로 적은 주소는 JDK 가 IPv4 로 바꾸지만 이름 풀이의 결과는 바꾸지 않는다). 꺼내는 꼴은 IPv4-mapped · IPv4-compatible · SIIT · NAT64(`64:ff9b::/96`) · 6to4 · Teredo · ISATAP 이고, 품은 주소가 공개 주소면 그대로 보낸다(IPv6 전용망의 RP). 빠져 있던 대역(`192.0.0.0/24` · `198.18.0.0/15` · `240.0.0.0/4`)도 내부로 본다. 리다이렉트를 따라가지 않는다. **응답의 본문을 기다리지 않는다**(fix-11 — 4차 점검 M4): 머리를 받으면 상태 코드를 들고 돌아와 연결을 닫는다 — JDK 클라이언트의 요청 제한 시간은 머리까지만 재므로, 본문을 끝까지 읽던 종전의 처리기는 본문을 끝내지 않는 RP 하나에 영영 묶였고 보내는 스레드는 하나라 모든 RP 의 통지가 멎었다. 보내기 전체에도 기한이 있다(연결 제한 시간 + 응답 제한 시간). 이름 풀이에도 기한이 있다(연결 제한 시간 — 풀이는 끊을 수 없는 호출이라 다른 스레드에서 하고 기다리는 시간만 정한다. 풀지 못한 이름은 닿지 못한 RP 로 다뤄 그 RP 의 다른 줄을 30초 미룬다). **결과를 적지 못하는 줄도 끝난다**(fix-11): 줄을 집을 때 횟수를 올린다 — 일정이 낼 수 있는 횟수(24시간이면 28번)에 여유(10)를 더한 것을 넘기면 보내지 않고 포기한다. 종전에는 횟수를 결과와 함께 적어, 보내는 도중에 멎는 줄은 0 인 채로 임대가 끝날 때마다 영영 다시 집혔다. 한 차례의 몫은 실제로 다룬 줄로 센다 — 보내 보지 않고 미룬 줄(방금 닿지 못한 RP 의 줄)이 몫을 써서 다른 RP 의 줄을 기다리게 하지 않는다. 이름 풀이와 연결 사이의 틈(DNS rebinding)은 JVM 의 이름 캐시에 기댄다 — 방금 푼 주소로 연결한다. **남는 것**: 캐시가 그 사이에 만료되면 HTTP 클라이언트가 이름을 다시 푼다. 닫으려면 검사한 주소로 직접 연결해야 하는데(소켓 · TLS 를 손으로) 얻는 것이 본문이 고정된 눈먼 POST 하나라 하지 않았다.
- **로그아웃 요청을 꾸며 넣지 못한다**(2e-3): 세션을 끝낼 수 있는 것은 그 세션의 쿠키를 가진 브라우저다. ID 토큰은 묻는 화면을 건너뛰게 할 뿐이고, ID 토큰 없는 요청(남이 걸어 둔 링크일 수 있다)은 hub 가 먼저 묻는다. 확인의 답은 그 확인 화면을 본 세션의 브라우저에서 온 것만 받는다(요청에 세션의 해시를 적어 두고 대조한다 — 요청의 id 는 무작위 128비트 · 10분 · 한 번이지만 gate 를 부르면 누구나 하나 얻으므로 그것만으로는 답할 수 없다). 세션 쿠키도 `SameSite=Lax` 라 다른 사이트의 form 제출에 실리지 않는다 — 둘 가운데 하나에만 기대지 않는다. 화면은 다른 사이트의 틀 안에 뜨지 않는다(`frame-ancestors 'none'`). 돌아갈 곳은 프로파일에 등록된 주소뿐이고 gate 와 hub 가 각각 대조한다 — 로그아웃을 거쳐 아무 데로나 보내는 길이 없다.
- **로그인 프런트의 요청은 그것을 시작한 브라우저의 것이다**(fix-8 — 4차 점검 H2): 진입(`/login` · `/login/oidc`)에서 브라우저에 쿠키(`idemLoginBind` — HttpOnly · SameSite=Lax, 공개 주소가 https 면 `__Host-` 와 `Secure`)를 두고 그 해시를 요청에 적는다. 인증 수단의 시작 · 복귀 · 동의는 그 브라우저에서 온 것만 받는다 — 다른 브라우저가 연 복귀 주소로는 세션을 만들지도, 있던 세션을 끝내지도, 인증 수단의 결과를 꺼내지도 않는다(410). 표준 OIDC 의 요청은 gate 가 서버 사이에서 등록하므로 처음 연 브라우저에 묶인다. 값은 로그인마다가 아니라 브라우저마다 하나다(탭 둘이 서로를 덮어쓰지 않는다).
- **동의의 답은 동의 화면을 본 세션의 것이다**(fix-8 — 4차 점검 M6): 화면을 그릴 때 요청에 그 세션의 해시를 적고 답이 올 때 대조한다. 화면은 세션이 조건에 맞은 뒤에만 그려지므로, 답을 받는 문으로 재인증을 건너뛰지 못한다.
- **출처 검사는 공개 주소로 한다**(fix-8 — 4차 점검 H1): hub 의 허용 출처에는 hub 자신의 공개 출처(`idem.hub.public-url`)가 언제나 들어간다. Spring 은 `Origin` 을 서블릿이 본 scheme · host · port 와 견주는데, TLS 를 끝내는 프록시 뒤에서 그 값은 브라우저가 보는 주소와 다르다 — 같은 출처의 form 제출(아이디 · 비밀번호 · 동의 · 로그아웃 확인)이 전부 403 이었다. 허용 출처의 설정(`idem.hub.cors.allowed-origins`)도 읽히지 않고 있었다(YAML 목록을 `@Value` 로). 설치본은 다른 출처를 넘기지 않는다 — 관리 콘솔은 제 nginx 가 같은 출처로 넘긴다.
- **동의 화면 뒤는 중간 화면으로 넘긴다**(2d-2): Chromium 은 form 제출 뒤의 리다이렉트 사슬 전체에 그 화면의 CSP `form-action` 을 적용한다. 표준 OIDC 에서 그 사슬은 hub → gate → 기관 RP → (RP 가 보내는 곳)이라 출처를 다 알 수 없다. 동의의 form 제출에는 200 화면으로 답하고 그 화면이 새 탐색(`meta refresh` + 링크, 스크립트 없음)으로 넘긴다. 동의 화면의 `form-action` 은 `'self'` 로 남는다. 실제 Chromium 으로 확인했다 — gate 출처를 `form-action` 에 더하는 것으로는 풀리지 않는다(gate → RP 에서 막힌다).
- **gate 콜백의 주소는 hub 의 설정에서 온다**(2d-2): 로그인 요청의 본문으로 받지 않는다. 요청을 꾸며 넣을 수 있는 쪽이 있더라도 로그인 결과는 진짜 gate 로만 간다(내부 서명은 fix-12 부터 본문을 묶는다 — 이 규칙은 그와 무관하게 둔다).
- **지금 있는 구멍 하나를 먼저 막는다**: gate 의 `POST /api/v1/auth/oidc` 는 내부 서명도 ID 토큰 서명 검증도 없이 "인증 성공" 기록(`auth_result`)을 만든다. 부르는 곳이 없는 경로다. 첫 구현 PR 에서 지운다(§9).

### 7.1 gate 의 사건을 hub 의 감사로 (2e-4a)

gate 는 감사 표를 따로 두지 않는다. 발급 엔진에서 난 사건을 hub 의 감사(`idem_hub.audit_log`)에 분류 `OIDC` · 출처 `idem-gate` 로 넣는다. 관리 콘솔의 감사 조회에서 분류로 걸러 본다.

| 사건 | 언제 | 주체 | 함께 남는 것 |
|---|---|---|---|
| `OIDC_TOKEN_ISSUED` | 인가 코드를 토큰으로 바꿨다 | 이용자 | 서비스 · `sid` · 인가 상태의 id · scope |
| `OIDC_CLIENT_AUTH_FAILED` | client 인증에 실패했다(토큰 · introspect · revoke) | client | 엔드포인트 · 요청 종류 |
| `OIDC_TOKEN_DENIED` | 토큰 요청을 거절했다 | 이용자 또는 client | 오류 코드 · 요청 종류 · hub 가 거부했으면 그 오류 코드 · 쓴 코드였는가(`codeUsed`) |
| `OIDC_REFRESH_TOKEN_REUSED` | 회전으로 물러난 refresh 토큰이 다시 왔다 | 이용자 | 서비스 · `sid` · 인가 상태의 id · 이번에 폐기했는가 |
| `OIDC_TOKEN_REVOKED` | RP 가 토큰의 폐기를 청했다 | 이용자 | 서비스 · `sid` · 인가 상태의 id |
| `OIDC_SESSION_TOKENS_REVOKED` | 세션이 끝나 그 세션의 인가 상태를 폐기했다 | gate | `sid` · 폐기한 수 · 까닭 · 알릴 RP 의 수 |
| `OIDC_BACKCHANNEL_LOGOUT` | 세션이 끝난 것을 RP 에 알렸다 / 알리지 못하고 포기했다 | gate | 서비스 · `sid` · 몇 번째에 · `jti` · 포기한 까닭 |

- **주체의 규칙**: 이용자를 아는 사건은 그 이용자(플랫폼 ID)로 적는다 — 그 사람의 로그인에 일어난 일이고, 이용자로 찾으면 다 나온다. 요청을 보낸 서비스는 기관 코드 칸에 있다. 이용자를 알 수 없는 사건만 주체가 client 다. client 인증 실패는 요청이 댄 이름으로 적되 서비스 코드의 꼴일 때만 적는다(요청이 준 아무 글자가 감사에 들어가지 않는다).
- **적지 않는 것**: refresh 로 다시 받은 토큰(양이 많고 새 사실이 아니다), introspect · userinfo, 인가 요청과 로그인 왕복(hub 가 적는다), hub 에 닿지 못해 503 으로 끝난 요청(거절이 아니다), 모르는 토큰의 폐기 요청, 두 번째부터의 세션 종료 통지, Back-Channel 배달을 다시 해 보는 동안의 실패.
- **싣지 않는 것**: 토큰 · 코드 · client secret · 그 해시, 서비스별 가명(`sub`). 사건의 칸과 줄의 칸은 테스트가 고정한다.
- **토큰 요청의 거절에서 이용자를 아는 경우**: hub 의 재판정이 거부했을 때, 그리고 그 client 에 내준 코드에 관한 거절일 때다. 쓴 코드가 다시 오면 프레임워크가 그 코드로 나간 토큰을 폐기하고(§11), verifier 가 틀린 것은 코드가 새어 나갔다는 신호다 — 누구의 로그인인지 남아야 한다. 다른 client 가 들고 온 코드는 그 client 의 이름으로만 적는다. refresh 토큰으로는 찾지 않는다(그 조회는 재사용 탐지를 겸한다 — 두 번 부르면 두 번 적힌다).

**전달**: 사건이 난 자리에서 gate 의 DB 줄(`idem_gate.issuer_audit_outbox`, V10)에 한 줄을 적는다. 전용 스레드 하나가 5초마다 줄을 묶어(기본 100개, 상한 200개) hub 로 넘기고, hub 가 받았다고 답한 줄만 지운다. 묶음의 줄을 고르는 SELECT 는 CTE 에 둔다(아래 "PostgreSQL 에서 알게 된 것").

- **적어도 한 번, 그리고 한 번만**: 보낸 뒤 지우기 전에 죽으면 같은 줄이 다시 간다(집은 줄은 1분 동안 임대한다 — 여러 인스턴스가 같이 돌아도 한 줄은 한 곳만 집는다). hub 는 사건의 id 를 감사 행의 id 로 쓰고 이미 있는 id 는 건너뛴다.
- **포기하지 않는다**: hub 에 닿지 않으면 5초 → 15초 → 1분 → 5분 간격으로 끝까지 다시 한다. 15분 넘게 못 간 줄이 있으면 ERROR 로 알린다(10분에 한 번). 세션 종료 통지 · Back-Channel 배달과 다른 점이다 — 그 둘은 늦으면 뜻이 없어지지만 감사는 늦어도 있어야 한다.
- **읽지 못하는 줄은 하나만 버린다**: hub 가 묶음을 읽지 못하면(400) 하나씩 보내 그 줄만 버리고(ERROR) 나머지는 보낸다. gate 가 만든 사건이 여기 걸릴 일은 없다 — 판이 어긋난 채 배포됐을 때의 일이다. DB 가 그 사건의 값을 받지 않을 때도 hub 는 400 으로 답한다(503 이 아니다). 다시 보내도 같은 답이므로 503 이면 전달이 그 사건에서 멈춘다 — 한 줄이 나머지를 막는다.
- **제어 문자는 빈칸으로 바꿔 적는다**: 0 바이트가 든 글은 PostgreSQL 이 받지 않는다 — 그대로 두면 줄에 적지 못해 그 사건을 잃는다. 까닭 글에는 밖에서 온 글이 실린다. RP 가 깨진 응답을 보내면 HTTP 클라이언트의 예외 글에 그 바이트가 그대로 들어간다(상태 줄에 0 바이트를 보내 재현했다). metadata 의 글자 값도 같다 — hub 의 감사 표(JSONB)는 0 바이트의 이스케이프를 받지 않는다.
- **요청을 막지 않는다**: 줄에 적지 못해도(DB 장애) 토큰 발급은 그대로 간다. 그 사건은 잃는다 — ERROR 와 건수가 남는다. hub 의 감사와 같은 원칙이다.

**사건의 id 는 난 시각으로 만든 UUID v7 이다.** hub 의 감사 행은 id 가 시간 순서이고 이상 탐지(`AuditAnomalyScorer`)가 그 순서로 커서를 옮긴다. 시각과 무관한 id 가 하나 들어가면 커서가 그 뒤로 넘어가 그 사이의 행을 영영 읽지 않는다. 처음에는 gate 가 무작위 id(v4)를 만들었다 — 테스트를 쓰기 전에 hub 의 이상 탐지를 읽다가 찾았다. hub 는 id 가 v7 의 꼴(소문자)인지, id 의 시각이 `occurredAt` 과 1초 안에서 같은지 본다. 앞날의 사건은 5분까지만 받는다(시계의 어긋남).

- **gate 의 실패 사건도 이상 탐지에 든다**: client 는 기관 코드 칸에 들어가므로 기관 실패 버스트 규칙(`AGENCY_FAILURE_BURST`)이 센다. client secret 을 맞혀 보는 시도가 이 규칙에 걸린다.
- **늦게 닿은 사건은 방아쇠가 되지 못한다**: id 가 커서보다 앞이라 이상 탐지가 그 행을 읽지 않는다. 감사 조회에는 보이고, 다른 행이 규칙을 건드릴 때 창 안의 건수에는 든다. hub 가 제 사건을 WAL 에서 되살릴 때와 같다. 운영 기본값에서 이상 탐지는 5초보다 오래된 행만 읽고 gate 는 5초마다 보낸다 — 평소에는 거의 다 제때 닿는다(재지 않았다).

**프레임워크에서 알게 된 것 둘**

1. **토큰 엔드포인트의 실패 처리기가 불릴 때 보안 컨텍스트는 이미 비어 있다.** 프레임워크가 처리기를 부르기 전에 비운다. 인증을 마친 client 를 컨텍스트에서 읽으면 언제나 없다 — 실제 HTTP 로 도는 흐름 테스트가 찾았다(단위 테스트는 컨텍스트를 채워 놓고 불러서 통과했다). 요청이 댄 이름에서 읽는다. client 인증이 끝난 요청이므로 그 이름이 곧 인증을 마친 client 다.
2. **코드 교환의 PKCE 검사는 client 인증 단계에서 난다.** 모르는 코드 · 틀린 verifier 의 `invalid_grant` 는 토큰 엔드포인트가 아니라 client 인증의 실패 처리기로 온다. 그 처리기를 우리 것으로 바꿨다 — 기본 처리는 필터 안에 있어 감쌀 수 없다. 답은 기본 처리와 글자까지 같아야 한다(`invalid_client` 는 401, 그 밖은 400, 본문은 오류 코드뿐). 테스트가 프레임워크의 필터를 그대로 돌려 두 답을 견준다 — 판이 올라 기본 처리가 바뀌면 거기서 드러난다. 오류 코드로 사건을 가른다: `invalid_client` 는 인증 실패, 그 밖은 토큰 요청의 거절이다.

**PostgreSQL 에서 알게 된 것**

`UPDATE … WHERE id IN (SELECT … LIMIT n FOR UPDATE SKIP LOCKED)` 는 `LIMIT` 을 지키지 않을 수 있다. 줄을 집는 SQL 을 처음에 이 꼴로 썼다.

- 실행 계획이 그 SELECT 를 바깥 줄마다 다시 돌리는 것이면, 다시 돌 때 같은 문장이 방금 고친 줄은 건너뛰고 다음 줄을 내놓는다. 바깥 줄마다 "다음 n 개" 가 새로 나오므로 때가 된 줄이 전부 집힌다.
- 표가 비어 있을 때 선 계획이 그렇다. 줄은 대개 비어 있고(autovacuum 이 통계를 그렇게 적는다), 같은 문장을 되풀이한 연결에는 그때 선 계획이 남는다. 줄이 쌓인 뒤에도 통계가 다시 적힐 때까지 그 계획으로 돈다.
- 샌드박스 DB 에서 `LIMIT 10` 으로 30줄이 집혔다. 잃는 것은 없다 — hub 는 200개를 넘는 묶음을 받지 않고(400) gate 는 하나씩 보낸다. 다만 쌓였을 때 가장 느린 길로 간다.
- 고르는 SELECT 를 CTE(`WITH … AS MATERIALIZED`)에 두면 문장마다 한 번만 돈다. 통합 테스트가 같은 조건(빈 표의 통계, 서버에 준비된 문장, 값과 무관한 계획)을 만들어 놓고 돈다.
- `WHERE id = (SELECT … LIMIT 1 FOR UPDATE SKIP LOCKED)` 는 괜찮다(하위 질의가 문장마다 한 번 돈다) — Back-Channel 배달의 줄이 이 꼴이다. 2c-3 의 만료 정리(`AuthorizationStore.deleteExpired`)는 `IN` 의 꼴이었다. 만료된 줄만 지우므로 틀린 줄을 지우지는 않았지만 묶음 상한이 듣지 않았다 — fix-4 에서 같은 꼴(CTE)로 고쳤다.

### 7.2 요청 한도와 요청 주소 (2e-4b)

**요청 주소.** 요청 한도의 열쇠와 감사에 남는 주소는 같은 값이어야 한다. `X-Forwarded-For` 는 요청이 적어 보낼 수 있는 값이다 — 믿을 수 있는 것은 우리 프록시가 덧붙인 부분뿐이고, 프록시는 받은 값의 뒤에 붙인다.

- 필터 하나(`ClientAddressFilter` — idem-common 의 자동 구성으로 모든 웹 앱에, 맨 앞)가 요청마다 한 번 정한다. 쓰는 쪽은 `ClientAddress.of(request)` 만 부른다.
- **compose 설치본**: 앞단 프록시가 몇 겹인지(`IDEM_TRUSTED_PROXIES`, 기본 0)로 정한다. 0 이면 소켓의 주소다(헤더를 보지 않는다). 한 겹이면 헤더의 마지막 값, 두 겹이면 끝에서 두 번째 값이다. 헤더의 값이 겹 수보다 모자라거나 주소의 꼴이 아니면 소켓의 주소다. 겹 수를 적으면 앱의 포트는 프록시에서만 닿아야 한다 — 바로 닿는 요청은 헤더를 지어낸다.
- **Kubernetes**: Spring Boot 가 Tomcat 의 전달 헤더 처리(`RemoteIpValve`)를 기본으로 켠다. Tomcat 이 헤더의 오른쪽부터 사설 대역의 주소(프록시로 본다)를 건너뛰고 처음 만난 값을 소켓의 주소 자리에 넣는다. 겹 수는 0 으로 두고 그 값을 쓴다 — 설치하는 쪽이 적을 것이 없다.
- **둘을 함께 쓰지 못한다.** Tomcat 은 고른 값의 앞에 있던 값 — 요청이 적어 보낸 값 — 만 헤더에 남긴다. 그 위에 겹 수를 적용하면 요청이 지어낸 주소를 고르게 된다. 그 구성으로는 기동하지 않는다. 첫 값을 믿는 전략(`server.forward-headers-strategy=framework`)으로도 기동하지 않는다. Tomcat 의 처리는 전략 말고 `server.tomcat.remoteip.remote-ip-header` · `protocol-header` 로도 켜진다(Spring Boot 는 둘 가운데 하나에 글자가 있으면 `RemoteIpValve` 를 건다 — 전략이 `none` 이어도). 가드는 그것도 본다(fix-15 — 종전에는 전략만 보아 이 길을 지나쳤다).
- **겹 수가 실제와 다를 때 알린다**(fix-15). 기본값 0 은 그대로 둔다 — 틀렸을 때 안전한 쪽이다(주소를 지어낼 수 없다). 대신 틀린 것이 조용하지 않게 한다: ① 공개 주소가 https 인데 겹 수가 0 이면 기동 때 WARN(앱은 TLS 를 끝내지 않는다 — 앞에 프록시가 있다. 모든 요청이 그 주소로 세어져 주소당 한도가 전체의 한도가 되고 감사의 주소가 전부 같아진다) ② 겹 수가 0 인데 헤더가 달린 요청이 오면 한 번 WARN(종전 그대로) ③ 겹 수를 적었는데 헤더 없는 요청이 공개 경로로 오면 한 번 WARN(프록시가 헤더를 붙이지 않는 것일 수 있다 — 그런 프록시는 요청이 적어 보낸 값을 그대로 넘긴다. 바깥 요청을 받는 hub · gate 에서만, 내부 경로와 제 컨테이너의 헬스체크는 빼고). 기본값을 1 로 바꾸는 것도 보았다(compose 의 운영에는 언제나 프록시가 있다): 프록시 없이 닿는 요청이 주소를 지어낼 수 있게 되고, 프록시가 헤더를 붙이지 않으면 조용히 뚫린다 — 하지 않았다.
- **관리 콘솔의 nginx 는 겹으로 세지 않는다**(fix-15). 받은 `X-Forwarded-For` 를 그대로 넘긴다. 종전에는 제 앞의 주소를 덧붙여서 관리 API 로 가는 길만 한 겹이 더 많았다 — 겹 수 하나로 공개 경로와 관리 경로를 함께 맞출 수 없었고, 공개 경로에 맞추면 관리 요청의 주소가 전부 앞단 프록시의 주소가 됐다(감사에 남는 관리자의 주소 · 관리자 로그인 한도의 열쇠). Kubernetes 에서는 결과가 같다(Tomcat 이 사설 대역의 주소를 건너뛴다). 프록시 없이 콘솔에 바로 붙는 구성(평가)에서는 관리 요청의 주소가 콘솔 컨테이너의 주소다 — 종전과 같다.
- 첫 값을 믿던 일곱 곳(hub 넷 · authz 셋)을 이것으로 바꿨다. hub 의 인증 한도는 그 값을 열쇠로 쓰고 있었다 — 헤더 하나로 한도를 피해 가고 남의 주소의 한도를 대신 써 버릴 수 있었다.

**발급 엔드포인트의 한도.** 보안 필터 체인보다 먼저 도는 필터(`IssuerRateLimitFilter`)가 주소마다 초당 · 분당 수를 센다(기본 100 · 3000). 넘기면 429 와 `Retry-After` 다. 세는 곳은 Redis 다(인스턴스가 여럿이어도 한 곳에서 센다). 닿지 않으면 503 이다 — 로그인 왕복의 저장소와 같은 쪽으로 닫는다.

- 기본값은 넉넉하다. 토큰 엔드포인트를 부르는 것은 기관의 서버이고(한 기관이 한 주소), 인가 · 로그아웃에는 한 기관의 이용자가 같은 주소(NAT)로 온다. 같은 주소로 나오는 기관이 여럿이거나 introspect 를 자주 부르는 기관이 있으면 올린다.
- **client 인증 실패로는 막지 않는다.** 주소로 막으면 같은 주소를 쓰는 다른 기관의 토큰 발급이 함께 막힌다 — 한 기관이 secret 을 잘못 넣은 것만으로. client 로 막으면 아무나 틀린 secret 을 보내 그 기관의 토큰 발급을 막을 수 있다(client 의 이름은 요청이 적어 보내는 값이다). secret 은 서버가 만든 무작위 값이라 맞혀 보는 것으로는 닿지 않고, 요청의 수는 주소당 한도가 묶는다. 한 client 를 두드리는 것은 감사의 기관 실패 버스트 규칙이 본다(§7.1).
- **감사에 적는 실패의 수는 묶는다.** client 인증 실패는 인증 없이 일으킬 수 있고 하나가 감사 행 하나다(§7.1). 한 주소의 실패는 분당 30건(기본)까지만 적는다. 넘긴 실패에도 답은 같다(401). 30건이 찍힌 분에는 실패가 더 있었을 수 있다 — 넘긴 때는 앱 로그에 남는다.
- hub 의 인증 엔드포인트 한도(로그인 · 로그아웃 프런트 포함)도 기본값을 같은 수로 맞췄다(초당 100 · 분당 3000, 일별은 세지 않음). 종전 값(20 · 100 · 1000)은 직원 수백 명인 기관의 아침 로그인을 막는다. 계정을 두드리는 것은 계정 쪽 장치가 막는다 — 관리자 계정의 잠금, 본인확인 제공자, 2f 의 아이디/비밀번호 잠금.

## 8. 시제품 결과

gate 모듈에 시제품을 올려 쟀다(저장소에는 넣지 않았다). hub 는 대역(인터페이스 하나의 메모리 구현), RP 의 로그아웃 수신부는 WireMock.

| | |
|---|---|
| 본체 | 18개 파일 930줄 — 보안 구성 246, 해시 저장소 146, 나머지는 60줄 이하 |
| 흐름 테스트 | 366줄, 9개 — 실제 HTTP 로 한 걸음씩 |
| 실제 gate 기동 | PostgreSQL·Redis 에 붙여 기동, 기존 경로와 새 경로를 함께 확인 |

**통과한 흐름**

| # | 흐름 | 확인한 것 |
|---|---|---|
| 1 | Discovery | 줄인 문서, 뺀 것(`client_credentials`)이 실제로 거부됨, 틀린 secret 은 401 |
| 2 | 기존 경로 | 인증 없이 통과, 보안 헤더·쿠키가 새로 붙지 않음 |
| 3 | 코드 + PKCE 끝-끝 | hub 왕복, ID 토큰 서명을 JWKS 로 검증(JDK 만으로), claim, userinfo, refresh 회전, introspect, revoke, **저장소에 토큰 글자가 없음** |
| 4 | 정책 거부 | 코드 없이 `access_denied` + `E-HUB-120` + `state` |
| 5 | `prompt=none` | hub 로 다녀와 세션이 없으면 `login_required`, 있으면 코드 |
| 6 | 잘못된 요청 | 모르는 client·미등록 `redirect_uri` 는 400(hub 로 가지 않음), scope·PKCE 오류는 RP 로, implicit 은 400 |
| 7 | 로그인 결과의 결합 | 다른 브라우저 400, 재사용은 다시 hub 로, 다른 서비스의 결과는 `access_denied` |
| 8 | refresh 재판정 | 그 사이 막힌 사용자는 `invalid_grant`, userinfo 도 거부 |
| 9 | 로그아웃 | hub 통지, 같은 세션의 client 둘에 Back-Channel Logout, 로그아웃 토큰의 서명·`typ`·`events`·`sid`, 서비스마다 다른 `sub` |

**알게 된 것**

| # | 무엇 | 뜻 |
|---|---|---|
| 1 | Spring Security 를 올리기만 하면 gate 의 **모든 경로가 401**(헬스 제외) | "나머지는 통과" 체인이 항상 있어야 한다. 기존 단위 테스트 142건은 이것을 잡지 못한다(전체 컨텍스트로 띄우는 테스트가 없다) — 가드 테스트를 넣는다 |
| 2 | 인가 요청 검증기 설정(`authorizationCodeRequestAuthenticationValidator`)은 기본 검증기를 **대체**한다 | 시제품 첫 판에서 **등록되지 않은 `redirect_uri` 가 로그인까지 통과했다.** 테스트가 잡았다. 기본 검증기 뒤에 붙인다 |
| 3 | ID 토큰의 `auth_time` 은 주체의 `FactorGrantedAuthority` 발급 시각에서 온다. 없으면 토큰 엔드포인트가 **500** | 주체에 인증 수단과 시각을 실어야 한다. refresh 때는 앞선 ID 토큰의 `auth_time` 을 `Date` 로 꺼낸다 — 저장소가 타입을 되돌려야 한다 |
| 4 | 프레임워크의 기본 Discovery 가 지원하지 않을 것까지 광고한다 | §6.8 |
| 5 | `prompt=none` 을 프레임워크가 먼저 끊는다 | 오류 처리기에서 hub 로 우회한다(§3.2). **2c-4 에서 고쳐 적는다**: 프레임워크가 `login_required` 를 내는 곳은 인가 엔드포인트의 처리기이고, 로그인하지 않은 요청은 거기까지 가지 않는다(앞의 인가 필터가 진입점으로 보낸다). `prompt` 가 무엇이든 진입점 하나로 hub 에 간다 |
| 6 | 프레임워크에 `form_post`·`max_age`·`acr_values` 처리가 없다 | 약속에서 빼거나 hub 로 넘긴다 |
| 7 | **OIDC 를 켜면 프레임워크가 인가 요청마다 HTTP 세션을 만든다**(2c-4 에서 알았다 — 시제품은 보지 못했다). `request.getSession()` 을 불러 `JSESSIONID` 를 내고 메모리 세션 목록에 올리며, ID 토큰의 `sid`·`auth_time` 을 거기서 얻는다. 세션 정책이 STATELESS 여도 그렇다 | 뗀다. gate 는 세션을 만들지 않는다(§6.3) — 인스턴스마다 다른 메모리이고 요청마다 쌓인다. `sid`·`auth_time` 은 hub 의 로그인 사실에서 넣는다. 테스트가 "HTTP 세션 0개" 를 고정한다 |

**시제품이 하지 않은 것**: hub 쪽 전부(로그인 프런트 연결·내부 API·client secret) · PostgreSQL 저장소(메모리에서 "행에 들어갈 것만" 남기는 방식으로 확인) · KMS 봉인과 키 회전(기동할 때 만든 키 하나) · Redis `tx` · Back-Channel 재시도 · 아이디·비밀번호 인증 수단 · 다중 인스턴스 · 성능.

## 9. 구현 순서

main 은 PR 마다 초록이어야 하고 설치본 스모크는 Keycloak 경로로 돌고 있다. 그래서 **새 엔진을 옆에 짓고(끈 채로), 전환하고, 지운다.**

| PR | 내용 | 크기 |
|---|---|---|
| 2b 기반 | gate 의 무인증 `POST /api/v1/auth/oidc` 제거 · gate 에 Spring Security + "나머지는 통과" 체인 + 기존 경로 가드 테스트 · 기본 사용자 제외 | 중 |
| 2c 발급 엔진 | **2c-1** `KmsClient` 를 idem-common 으로(설정 키 `idem.kms.*`, 환경변수는 그대로 — 2b 에서 넘어왔다) · **2c-2** 서명 키 레지스트리와 `JwtEncoder` · **2c-3** 인가 상태 저장소 · **2c-4** 발급 체인(기본은 끔) · 프로파일 client · 키 레지스트리(KMS 봉인·JWKS·회전) · `JwtEncoder` · 저장소(PostgreSQL·해시, Flyway) · Discovery 계약 테스트 · 흐름 테스트(hub 대역) | 대 |
| 2d 로그인 위임 | **2d-1** hub: client API 와 secret 보관·회전(관리 API. 콘솔은 2g) · **2d-2** hub: OIDC 로그인 요청·결과 API, 로그인 프런트의 결과 전달 전략, `sid` · **2d-3** gate: 내부 API 호출, `tx` 를 Redis 로, 실제 스택에서 끝-끝 | 대 |
| 2e 로그아웃 | **2e-1** hub 의 세션 종료를 gate 에 알리기(인가 상태 폐기) · refresh 재사용 탐지 · **2e-2** Back-Channel Logout 송신·재시도 · **2e-3** RP 가 시작하는 로그아웃 · **2e-4a** gate 사건의 감사 전달 · **2e-4b** 요청 한도와 클라이언트 IP(레이트리밋 이전) | 중 |
| 2f 아이디·비밀번호 | **2f-1** 공통 모듈 추출 + 계정 저장소 · 관리 API · **2f-2** `LOCAL_PASSWORD` 인증 수단과 로그인 화면(비밀번호 · 첫 로그인 변경 · TOTP) · **2f-3** 콘솔 화면 | 대 |
| 2g 전환 | **2g-1** 설치본(compose · Helm)에서 발급 엔진과 아이디 · 비밀번호 로그인을 켠다 · 설치본 스모크의 새 발급 엔진 구간 · 실제 스택 리허설 · **2g-2** k6 · tenant-sample RP · 프로브 · 캡처 스크립트를 새 issuer 로. 앱의 기본값은 그대로(끔)이고 설치본이 켠다 — 관리 콘솔이 기관에 보이는 값(issuer · client_id)은 2h 에서 바뀐다 | 대 |
| 2h Keycloak 제거 | gate `keycloak`(1,565줄)·`oidcfront` 의 프록시 쪽, hub `broker/keycloak`(1,436줄)·`OidcRpClientProvisioner`, 설치본의 Keycloak 서비스·`KC_*`·realm 파일 두 벌·서비스 계정 비밀, 스크립트, docs-lint 의 K·R 규칙, CI 단계, 문서. 셋으로 나눈다 — **2h-1** 표준 OIDC 의 Keycloak 길(gate `oidcfront` · hub 의 프로비저너와 Keycloak 관리 클라이언트 · 관리 API 의 client 가 프로파일에서 답한다) · **2h-2** 중계 로그인과 Keycloak 세션(gate `keycloak` · hub `broker/keycloak` · 단일 로그아웃의 IdP 재시도) · **2h-3** 설치본 · 스크립트 · CI · 문서와 Keycloak 없는 실제 스택 리허설 | 대(대부분 삭제) |
| 2i 적합성 | OpenID 적합성 시험 리허설과 거기서 나온 수리 | 미정 |

2f 는 2d 뒤면 언제든 할 수 있다. 2g 는 2c~2f 가 모두 있어야 한다(Keycloak 의 아이디·비밀번호 로그인을 대신할 것이 필요하다).

**공수**: 플랜의 "6~10주"는 재지 않은 값이었다. 시제품이 알려 준 것은 비율이다 — 프레임워크 연결부(2c 의 gate 쪽)는 작고 위험이 낮다. 큰 것은 hub 연결(2d), 화면이 있는 2f, 그리고 전환과 삭제(2g·2h — Keycloak 을 언급하는 파일이 설치·스크립트·CI 50개, 테스트 33개, 문서 128개)다. 주 단위 숫자는 여전히 재지 못했다.

## 10. 시험

- **계약 테스트**(제품 테스트로 남긴다): Discovery 문서, 시제품의 흐름 9개, 미등록 `redirect_uri` 400, 기존 경로 무변화, 뺀 기능의 거부.
- **통합 테스트**(Testcontainers): 저장소(해시 조회·회전·재사용 탐지·만료 정리), 키 레지스트리(봉인·회전 중 검증), hub 로그인 위임(로그인 → 동의 → 정책 → 결과).
- **실스택**: 설치본 스모크·단일 로그아웃 프로브·tenant-sample RP 끝-끝을 새 issuer 로 다시 쓴다(2g). 2g 에서 했다 — 설치본 스모크의 ⑨(2g-1), 프로브 `scripts/dev/slo-probe.py` 와 기관 샘플 RP(2g-2). 샌드박스의 실제 스택에서 셋 다 통과했다.
- **OpenID 적합성 시험**(conformance suite): **공식 suite 는 돌리지 못했다**(2i, 2026-12-09). 이 환경의 네트워크 정책이 suite 의 이미지 저장소(`registry.gitlab.com` 의 CDN)를 막고, 호스팅된 suite(certification.openid.net)는 공개 주소의 OP 가 있어야 한다. 소스에서 빌드하는 길은 값에 견줘 무거워 가지 않았다(2026-12-08 의 검증 지시). 대신 suite 가 Basic OP · Config OP · RP-Initiated Logout 프로필에서 돌리는 시험 모듈(`oidcc-*`)의 요청을 하나씩 보내 답을 견주는 프로브를 만들었다 — `scripts/dev/oidc-conformance-probe.py`(검사 41개, PKCE 를 끈 서비스를 하나 더 주면 46개. CI 의 스모크 잡이 PR 마다 돈다). 모듈의 목록과 기대하는 답은 suite 의 소스(`OIDCCBasicTestPlan` 등, 2026-12-09 의 master)에서 읽었다. 결과: 고칠 것이 하나 나왔고(토큰 엔드포인트의 401 에 `WWW-Authenticate` 가 없었다 — RFC 6749 §5.2. 고쳤다), 일부러 다르게 한 것과 내놓지 않는 선택 기능이 여섯이다(§11). Back-Channel Logout 은 `scripts/dev/slo-probe.py` 가 본다. **공식 시험은 2.0 동결(플랜 §6 #6)에 남는다** — PKCE 를 끈 서비스(`protocol.oidc.requirePkce=false`, 2j)로 돌린다(§11).
- **4차 적대적 점검**: 2.0 동결 전(플랜 §6 #6).

## 11. 확인하지 못한 것 · 열린 질문

**사용자 확인이 필요한 것**
1. **외부 OIDC·소셜 인증 수단을 2.0 에서 뺀다**(§6.7 — 권고).
2. **`sub` 의 기본값을 서비스별 가명으로 한다**(§6.2 — 권고. 지금의 기관향 기본값과 같다).
3. Kafka 를 켠 구성(플랜 §8 — 이 단계와 무관하게 남아 있다).

**구현하면서 정할 것**
- 프로파일의 `identity.attributes`(Handoff 페이로드의 속성 선택)를 OIDC claim 으로 내는 방법과 scope 의 대응. 2.0 의 첫 판은 `sub` 와 `idem_*` 만 낸다.
- userinfo 의 `idem_user_id`(플랫폼 ID)를 계속 줄지. `PAIRWISE_HMAC` 을 고른 서비스에는 가명의 뜻이 없어진다.
- 로그인 프런트의 주소 이름(`/api/v1/handoff/login` 이 OIDC 에도 쓰인다) — 5단계 개명 때 함께.
- **introspect 가 답하는 범위**(2c-4 에서 했다): 프레임워크는 호출한 client 의 토큰인지 보지 않는다 — 다른 서비스의 토큰을 넣어도 그 claim 을 준다. 호출한 client 의 것만 답한다.
- **인가 요청의 `nonce` 검증**(2c-4 에서 했다): 프레임워크는 `nonce` 가 여러 번 온 요청을 막지 않고, 토큰을 만들 때 그 값을 글자로 캐스팅하다 500 을 낸다. 요청 검증에서 `invalid_request` 로 거절한다(여러 번 · 제어 글자 · 512자 초과).
- **내부 서명이 묶는 것**(4차 점검 — 플랜 §6 #6): 지금의 내부 서명은 `HMAC(상관관계 ID:시각)` 이다. 경로도 본문도 묶지 않는다 — 서명 하나를 본 쪽은 ±60초 동안 다른 내부 API 를 다른 본문으로 부를 수 있다. 내부망을 전제한 종전 방식이고 2d 에서 바꾸지 않았다. 새 내부 API(client · 로그인 결과)가 여기에 실리므로 점검에서 다룬다. 그때까지 새 API 는 이 약점을 전제로 짠다 — 받은 본문의 주소로 브라우저를 보내지 않는다. **fix-12 에서 닫았다**(4차 점검 M5): 서명이 받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시를 묶고, 1회용 값은 한 번만 받는다(§4). 점검이 더 찾은 것 — 두 방향의 서명이 서로 통했다 · 재사용을 막는 것이 없었다(`nonce-ttl-seconds` 는 읽는 코드가 없는 설정이었다) · 서명을 보기 전에 본문을 읽었다 — 도 함께 닫혔다. 남는 것: gate ↔ hub 구간은 평문 HTTP 다(같은 망 안 — 서명과 본문을 볼 수 있는 쪽은 그 요청을 다시 쓰지는 못해도 내용은 읽는다). Helm 인그레스가 내부 경로를 밖으로 내보내는 것은 fix-15 에서 막는다.
- **Handoff 의 동의 뒤 콜백**(2d-2 에서 알게 된 것): Handoff 는 동의 화면의 `form-action` 에 기관 콜백의 출처를 더해 302 로 보낸다(1.1.1). 기관 콜백이 **다른 출처**로 다시 보내면 Chromium 이 막는다 — 표준 OIDC 에서 푼 것과 같은 문제다. Handoff 는 건드리지 않았다. 같은 중간 화면으로 바꿀지 정한다.
- **로그인 프런트의 IP 당 한도**(2d-2 에서 알게 된 것 — 2e-4b 에서 정했다): hub 는 로그인 프런트(`/api/v1/handoff/login/**`)에 IP 당 한도를 건다 — 초당 100 · 분당 3000, 하루 한도는 세지 않는다(`IDEM_HUB_AUTH_RL_*`. 1.1 의 기본값은 초당 20 · 분당 100 · 하루 1,000 이었고 2e-4b 에서 올렸다 — §7.2). 표준 OIDC 의 진입(`…/login/oidc`)도 이 한도 안이다. 넘으면 429 이고 RP 로 돌아가지 않는다 — **화면이 아니라 JSON 응답이다**(한도 처리가 관리 · 인증 API 와 같은 장치다. 이용자는 글자만 본다 — 제품 설명서 §6.2). 통합 테스트는 이 한도를 올려 두고 돈다(빠르게 돌면 한도에 닿았다).
- **로그인 요청 등록의 빈도**(2e): 인증하지 않은 인가 요청 하나가 gate 의 왕복 하나와 hub 의 로그인 요청 하나(Redis 10분)를 만든다. gate 의 레이트리밋을 옮길 때 함께 막는다. **fix-9 에서 다시 봤다**(4차 점검 H3): 건수의 한도는 메모리를 묶지 못했다 — 건당 크기가 요청이 정하는 값이었다. 길이를 보는 것은 `nonce` 뿐이어서 1.9MB 의 익명 POST 하나가 Redis 에 약 8MB 를 10분 올렸다(다시 퍼센트 인코딩하면서 늘어난다). 인가 요청 전체에 상한(이름과 값을 인코딩해 이은 길이 6,000자 — 넘으면 400 이고 hub 에도 저장소에도 가지 않는다)을 두고, gate 의 폼 본문 상한을 32KB 로 낮췄다. 로그인 뒤에는 같은 매개변수의 GET 으로 돌아오므로 요청 줄에 실리지 못할 요청은 어차피 끝나지 못한다 — 상한이 막는 정상 요청이 없다.
- **요청 한도가 세는 것**(2d-2 에서 정했다): 서비스의 `limits.tps/daily` 는 로그인만 센다. 재판정(refresh · userinfo)은 세지 않는다 — 1.2 는 gate 가 판정을 잠깐 캐시해 드물게 물었고, 2.0 은 매번 묻는다. 그대로 세면 한도의 뜻이 "로그인 몇 번" 에서 "토큰 갱신 몇 번" 으로 바뀐다.
- **hub 연결에서 정할 것**(2d — 2d-3 까지 다 했다): client 조회의 캐시(5초) · 로그인 왕복의 Redis 저장소 · 거절한 로그인도 1회용 코드로 돌려주기(gate 는 주소로 오는 오류를 받지 않는다).
- **재판정은 기억하지 않는다**(2d-3): refresh · userinfo 마다 hub 를 한 번 부른다. 세션이 끝난 것이 다음 요청에 바로 보이게 하려는 것이다(1.2 는 판정을 잠깐 기억했다). 그 값은 성능 측정(2g 의 k6)에서 다시 본다. 2g-2 에서 시나리오 12 를 새 엔진용으로 다시 썼다. 부하를 건 측정은 2.0 의 재시험(성능 보고) 때 한다 — 샌드박스의 1회 실행(부하 없음)에서는 토큰 교환 57 ms · userinfo 47 ms 였다.
- **Redis 가 내려갔을 때**(2d-3): 새 로그인은 시작도 마무리도 되지 않는다(`temporarily_unavailable` · 503). 이미 나간 토큰의 갱신과 userinfo 는 된다 — 인가 상태는 PostgreSQL 에 있다. hub 의 세션도 Redis 에 있다 — 같은 Redis 가 내려가면 hub 의 재판정이 오류(5xx)로 끝나고, gate 는 그것을 "닿지 않음" 으로 읽어 503 으로 답한다(`invalid_grant` 가 아니므로 RP 가 세션을 버리지 않는다). 이 마지막 것은 코드를 읽어 확인했고 실제로 내려 보지는 않았다.
- **code 를 다시 내면 그 code 로 나간 토큰도 끝난다**(프레임워크의 동작 — 2d-3 의 리허설에서 봤다). RP 가 같은 code 를 두 번 내는 버그가 있으면 로그인이 풀린다. RFC 6749 §4.1.2 가 권하는 동작이라 그대로 둔다.
- **로그인 승인과 세션 종료가 겹치는 틈**(2e-2 에서 알게 된 것 — **2e-3 에서 닫았다**): hub 가 로그인을 승인한 뒤 gate 가 그 결과를 받아 코드를 내기 전에 세션이 끝나면, gate 의 폐기는 아직 없는 줄을 지나친다. 코드를 토큰으로 바꿀 때 hub 에 다시 묻게 했다 — 끝난 세션으로는 토큰이 나가지 않는다(§3.5). 교환되지 않은 코드의 줄은 코드의 수명(60초)이 지나면 정리가 지운다.
- **내부망 설치본의 Back-Channel Logout**(2e-2 — 2g): gate 의 `allow-private-hosts` 를 켜도 hub 는 받을 주소의 IP 글자(`10.x` · `192.168.x`)를 저장에서 거절한다(1.0.1 — 끄는 설정은 SCIM 에만 있다). 이름으로 적으면 된다. hub 에도 같은 설정을 둘지, 설치 입력값에 어떻게 실을지를 설치본을 넘길 때 정한다. **2g-1 에서**: gate 의 설정을 설치 입력값에 실었다(`IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS` — compose 가 넘긴다). hub 는 그대로다 — 주소를 이름으로 적는다.
- **포기한 Back-Channel 배달**(2e-2): 24시간 뒤 `FAILED` 로 남고 ERROR 로그가 난다. 감사에도 남는다(2e-4a — `OIDC_BACKCHANNEL_LOGOUT` 실패). 다시 보내는 관리 기능은 없다.
- **감사에 남는 요청 주소**(2e-4a → 2e-4b 에서 닫았다): gate 의 사건에 적는 주소는 요청 한도의 열쇠와 같은 값이다(§7.2).
- **인증 없이 만들 수 있는 감사 행**(2e-4a → 2e-4b 에서 묶었다): client 인증 실패는 누구나 일으킬 수 있고 요청 하나가 감사 행 하나가 된다. 주소 하나에 분당 30건까지만 적는다(§7.2). 주소를 바꿔 가며 보내는 것은 묶지 못한다 — 인그레스 쪽의 일이다. IPv6 는 주소 하나하나를 따로 센다(/64 로 묶지 않는다). **fix-9 에서 다시 닫았다**(4차 점검 M1 · M2): 묶인 것은 `invalid_client` 뿐이었다. client 인증 단계의 `invalid_request`(깨진 Basic 헤더 · 빈 secret · 두 번 온 `client_id`)는 secret 을 보기 전에 나는데 "secret 은 맞았다" 로 다뤄 한도 없이, 요청이 댄 client 의 "토큰 요청 거절" 로 적혔다. 이제 인증을 마친 뒤의 오류로 보는 것은 `invalid_grant` 하나다(코드 교환의 PKCE 검사) — 나머지는 세고 `OIDC_CLIENT_AUTH_FAILED` 로 적는다. 함께: 발급 체인이 잡는 경로를 내놓는 엔드포인트로 좁혔다(프레임워크의 매처에는 켜지 않은 `/oauth2/par` · `/oauth2/device_authorization` 이 들어 있어 그 두 경로가 요청 한도 밖에서 client 인증에 닿았다) · bearer 토큰은 userinfo 에서만 읽는다(유효한 JWT 를 단 토큰 요청이 "인증된 요청" 으로 처리기까지 가서 요청이 댄 이름으로 적혔다).
- **로그인 프런트의 요청이 브라우저에 묶여 있지 않다**(2f-2 에서 봤다): 로그인 프런트의 진입 상태(`req`)는 주소만 알면 이어 갈 수 있다. 아이디 · 비밀번호 수단은 스스로 묶고 1회용 값을 쓴다(§6.6). 다른 인증 수단(본인확인 벤더)의 화면은 벤더가 지키는데, 돌아온 뒤의 걸음(`continue`)은 먼저 온 요청이 가져간다 — 시작한 쪽이 이용자의 인증을 가로챌 수 있는지는 벤더가 돌려주는 값에 달렸다. 로그인 프런트 자체를 브라우저에 묶는 것은 따로 해야 한다. **fix-8 에서 묶었다**(4차 점검 H2): 나쁜 것은 적어 둔 방향(가져가기)이 아니라 반대 방향이었다 — 공격자가 제 계정으로 인증만 마치고 복귀 주소를 남에게 열게 하면 그 브라우저에 공격자 계정의 세션이 심기고 있던 세션이 끝났다(로그인 CSRF). 이제 요청은 그것을 시작한 브라우저의 것이다(§7).
- **잠금으로 남을 막기**(2f-2): 이름을 아는 사람이 틀린 비밀번호를 다섯 번 넣어 그 계정을 15분 막을 수 있다. 주소당 요청 한도가 늦출 뿐이다 — 잠금을 두는 한 남는 일이다.
- **Kubernetes 에서의 요청 주소**(2e-4b): Tomcat 의 처리에 맡긴다(§7.2). 사설 대역의 주소를 프록시로 보므로, 이용자가 사설 주소에서 오고 인그레스가 받은 헤더에 덧붙이는 구성이면 이용자가 적어 보낸 값이 주소가 된다. 인그레스가 받은 헤더를 버리고 제 앞의 주소만 적으면 생기지 않는다. 실제 인그레스 뒤에서 확인하지 않았다 — 2g 의 K8s 리허설에서 본다. **2g-1 에서**: 설치본 스모크가 지어낸 `X-Forwarded-For` 를 달고 토큰 엔드포인트를 부른 뒤, 그 실패가 감사에 남긴 주소가 지어낸 값이 아닌지 본다. CI 의 K8s 리허설(kind · ingress-nginx 의 기본 설정)이 같은 스모크를 인그레스 뒤에서 돌린다 — 인그레스가 받은 헤더에 덧붙이게 한 구성은 여전히 보지 않았다. #325 의 K8s 리허설에서 통과했다 — 인그레스 뒤에서 감사에 남은 주소는 인그레스가 본 주소(러너, `172.18.0.1`)였고 지어낸 값이 아니었다.
- **줄에 적지 못한 사건**(2e-4a): gate 의 DB 에 닿지 않는 동안 난 사건은 잃는다(§7.1). 그때는 인가 상태도 읽지 못하므로 토큰 요청 자체가 실패한다 — 잃는 것은 주로 client 인증 실패다.
- **Kafka 로도 감사를 내는 구성**(2e-4a): hub 가 받은 gate 의 사건은 Kafka 발행 전 상태(`kafka_published=false`)로 들어가 기존 재발행 스케줄러가 낸다. 실제 Kafka 에서 돌려 보지 않았다(Kafka 구성은 플랜 §8 의 결정을 기다린다).
- **인가 코드를 냈다는 사건은 없다**(2e-4a): 로그인의 승인은 hub 의 감사에 있고, gate 는 토큰이 나갈 때 적는다. 코드를 받고 바꾸지 않은 로그인은 hub 의 행만 남는다.
- **refresh 토큰을 두 번 보내는 RP**(2e-1): 재사용 탐지에 봐주는 시간이 없다(§6.1). 흔한 RP 라이브러리는 한 세션의 요청 둘이 같은 refresh 토큰으로 동시에 갱신하는 것을 막지 않는다 — 그러면 한쪽이 `invalid_grant` 를 받고, 늦게 온 쪽이 재사용으로 읽히면 이긴 쪽의 토큰도 끝난다. 이용자에게는 화면 없는 재로그인 한 번이다. 연동 가이드에 "갱신은 세션마다 하나씩" 을 적는다(2h — 연동 가이드를 새 issuer 로 고칠 때). 봐주는 시간을 둘지는 적합성 시험과 기관 연동에서 다시 본다.
- **세션 종료 통지가 닿지 않는 경우**(2e-1): ① 세션을 끝낸 쪽의 DB 트랜잭션이 되돌려졌다(큐의 줄이 같이 사라진다 — 세션은 Redis 에서 이미 끝났다) ② 릴레이가 10번째에도 실패해 포기했다(감사에 남는다 — 다시 보내는 관리 기능은 없다) ③ 유휴 시간이 다해 Redis 가 세션을 지웠다(알리지 않기로 한 경우다). 셋 다 토큰은 다음 재판정에서 끝난다. ①② 에서는 RP 가 로그아웃 통지(2e-2)를 받지 못한다.
- **일괄 무효화의 사유**(2e-1): `FeSessionService.invalidateByQimUserId` 의 사유는 부르는 쪽이 정한 글자다(사건 이름 · `MANDATORY_SECURITY`). 탈퇴 처리(`QimSpReceiverService`)는 그 자리에 상관관계 ID 를 넣는다(종전부터). 그 값이 통지의 까닭으로 간다. 까닭의 어휘를 정리할지는 감사 전달(2e-4)에서 함께 본다.
- **로그아웃의 `id_token_hint`**(2e-3 에서 했다): 프레임워크는 저장된 마지막 ID 토큰과 글자가 같아야 받는다. refresh 로 ID 토큰이 바뀐 뒤에도 처음 받은 것을 내는 RP 는 거절된다. 프레임워크의 로그아웃을 쓰지 않고 서명으로 본다(§3.5).
- **쿠키 없는 브라우저에서 온 로그아웃**(2e-3): hub 의 쿠키가 없는 브라우저에서 RP 가 로그아웃을 보내면 hub 의 세션은 끝나지 않는다 — 유휴 시간이 다할 때까지 남고, 그 세션의 다른 RP 는 갱신을 계속한다. 흔치 않다(RP 의 세션과 hub 의 쿠키는 같은 브라우저에 있다). ID 토큰만으로 세션을 끝내게 하면 닫히지만, 새어 나간 ID 토큰으로 남을 로그아웃시킬 수 있게 된다 — 하지 않았다. RP 가 제 로그인만이라도 끝내려면 refresh 토큰을 폐기하면 된다(`/oauth2/revoke`).
- **`id_token_hint` 와 서명 키의 수명**(2e-3): 물린 키는 24시간 뒤 지운다(`idem.gate.issuer.keys.retire`). 그 뒤에는 그 키로 서명한 ID 토큰을 확인할 수 없어 로그아웃이 오류 화면에서 끝난다. 세션의 절대 수명(기본 8시간)이 이보다 짧으므로 기본값에서는 닿지 않는다. 절대 수명을 24시간보다 길게 잡는 설치본은 `retire` 도 그만큼 늘린다 — 설치 입력값을 넘길 때(2g) 적는다. 2g-1 에서 적었다(`docs/install-inputs.md` §4 — `IDEM_GATE_ISSUER_KEY_RETIRE`).
- **ID 토큰도 `client_id` 도 없이 온 `post_logout_redirect_uri`**(2e-3): 대조할 서비스를 몰라 돌려보내지 않는다. 적합성 시험이 이 경우에 무엇을 기대하는지는 리허설(2i)에서 본다.
- **코드 교환마다 hub 를 한 번 더 부른다**(2e-3): 로그인 한 번에 정책 판정이 두 번이다(승인 · 코드 교환). 성능 측정(2g 의 k6)에서 다시 본다 — 무거우면 코드 교환 때는 세션만 보는 가벼운 물음으로 바꿀 수 있다. 시나리오 12 는 2g-2 에서 새 엔진용으로 다시 썼다 — 측정은 재시험 때.
- **"취소" 한 뒤**(2e-3): hub 의 "로그아웃하지 않았습니다" 화면에서 끝난다. RP 로 돌려보내지 않는다(RP 는 로그아웃이 된 줄 안다). RP 는 대개 제 세션을 이미 지웠다 — 이용자가 서비스로 돌아가면 화면 없이 다시 로그인된다.
- **동의 화면의 답은 세션에 묶여 있지 않다**(2e-3 에서 알게 된 것): 로그아웃 확인의 답은 그 화면을 본 세션에서 온 것만 받는다(§3.5). 로그인 프런트의 동의 화면(1.1)은 요청의 id 만 본다 — Handoff 진입은 누구나 부를 수 있어 id 를 얻을 수 있다. 지금은 쿠키의 `SameSite=Lax` 와 `/api/v1/handoff/**` 의 출처 검사(`idem.hub.cors.*`)가 다른 사이트의 form 제출을 막는다. 같은 방식으로 묶을지 정한다. **fix-8 에서 닫았다**(4차 점검 M6): 동의의 답은 동의 화면을 본 세션에서 온 것만 받는다. 답을 받는 문이 재인증 조건(`prompt=login` · `max_age` · `acr_values`)을 보지 않아, 인증 화면에 서 있는 요청에 답만 보내면 결과 전달까지 갔다. 출처 검사도 고쳤다(§7 — 서블릿이 본 주소가 아니라 공개 주소로).
- **Discovery 의 주소**(2g): `/.well-known/openid-configuration` 은 지금 Keycloak 프런트(`OidcFrontController`)가 답한다. 발급 엔진을 켜면 같은 주소를 새 엔진이 가져간다(2c-4 에서 확인했다 — Keycloak 프런트의 문서는 `/realms/{realm}/…` 에 남는다). 2g-1 의 리허설에서 다시 봤다 — 발급 엔진을 켠 gate 에서 그 주소는 새 엔진의 문서다(issuer 에 경로가 없다).
- **관리 콘솔이 기관에 보이는 값**(2g-1): 콘솔의 OIDC client 카드는 아직 Keycloak 의 issuer(`…/realms/idem`)와 client_id(`idem-svc-{코드}`)를 보인다. 새 엔진의 값은 issuer = gate 의 공개 URL(경로 없이) · client_id = 서비스 코드이고 secret 은 같다(§6.5). 전환기에는 두 길이 모두 통한다. 콘솔은 Keycloak 을 걷어내는 2h 에서 바꾼다 — 그 API(`…/oidc-client`)가 Keycloak 의 관리 API 를 읽고 있어서 함께 바뀐다. **2h-1 에서 바꿨다**: 관리 API 와 콘솔이 새 엔진의 값을 보이고, Keycloak 의 길(`…/realms/idem` · `idem-svc-{코드}`)은 없어졌다(404 · 400).
- **scope 는 `openid` 와 `profile` 뿐이다**(2g-2 에서 봤다): 그 밖의 값(`email` 등)을 청하면 `invalid_scope` 로 돌려보낸다. Keycloak 은 `email` 을 받았다 — 기관 샘플 RP 의 기본값이 `openid profile email` 이라 그대로는 로그인되지 않았고, 기본값을 고쳤다. 기존 RP 설정을 옮기는 기관이 같은 일을 겪는다 — 연동 가이드에 적는다(2h).
- **이용자의 2단계 등록 화면에 QR 이 없다**(2g-1 의 화면 확인에서 봤다): 키와 `otpauth:` 링크만 보인다. PC 에서 등록하려면 키를 손으로 옮겨야 한다. 관리 콘솔은 QR 을 그린다. 코어 로그인 프런트는 스크립트를 쓰지 않으므로(CSP) 서버에서 그림을 만들어야 한다 — 할지 정한다.
- **compose 설치본이 넘기지 않는 선택 입력값**(2g-1 에서 봤다): `docs/install-inputs.md` §4 가 compose 의 입력값으로 적은 이름 가운데 30개가 `compose.install.yml` 에 없었다 — `install.env` 에 적어도 컨테이너에 닿지 않는다(compose 는 `environment:` 에 적힌 것만 넘긴다). 2g-1 은 발급 엔진의 것(요청 한도 4개와 새로 적은 4개)을 넘기게 했다. 나머지 26개(1.0.1 · 1.1 의 것 — hub 인증 한도 · gate 프런트 한도 · SCIM · SLO 재시도 · 감사 이상 탐지 …)는 순서 밖의 수리 PR 로 고친다. Helm 은 `config` 맵이 통째로 가므로 해당하지 않는다. **fix-5 에서 닫았다.** 정확히 세면 31개였다 — 위의 수는 compose 의 주석에만 나온 이름 하나를 넘기는 것으로 잘못 세었다. 발급 엔진의 4개는 2g-1 이, hub 의 18개(인증 한도 · 할당 변경 전파 · SCIM · 감사 이상 탐지 · 감사 WAL)는 fix-5 가 넘긴다. 남은 9개는 일부러 넘기지 않고 문서의 그 줄에 그렇다고 적었다 — Keycloak 과 함께 없어지는 8개(gate 프런트 한도 · 세션 종료 재시도 · 중계 로그인)와 개명 호환 1개. `scripts/ci/docs-lint.py` 의 I 규칙이 문서 · compose · 앱의 기본값이 어긋나면 잡는다. **fix-6 에서 하나를 바로잡았다**: 남은 9개 가운데 로그인 프런트의 브로커 제공자(`IDEM_HUB_HANDOFF_LOGIN_BROKER_PROVIDERS`)는 Keycloak 과 함께 없어지지 않는다 — 플러그인의 직접 브로커 인증 수단(KR 에디션의 Any-ID)이 같은 설정으로 선택 화면에 나온다. compose 가 넘기게 했다(일부러 넘기지 않는 것은 8개).
- **secret 을 발급하지 않은 client**(2h-1): 1.2 는 Keycloak 이 client 를 만들 때 secret 도 만들어 두었다(아무도 본 적 없는 값). 이제 프로파일을 저장한 직후의 client 에는 secret 이 없다 — 토큰 요청은 `401 invalid_client` 다. 관리 API 의 상태(`secretIssued` · `secretRotatedAt`)와 콘솔의 카드가 알린다. 저장하면서 함께 발급하지 않은 까닭: secret 은 응답에서 한 번만 보여야 하는데 프로파일 저장의 응답은 프로파일이다.
- **중계 로그인의 브라우저 구간**(2h-1): 브라우저가 Keycloak 의 로그인 화면에 닿던 길이 gate 의 프런트(`/realms/**`)였다. 프런트를 지우면서 그 길이 끊겼다 — hub 의 `broker.mode=keycloak` 과 Keycloak 을 거치는 인증 수단은 이 PR 뒤로 동작하지 않는다(코드는 2h-2 에서 지웠다 — 브로커 진입은 외부 OIDC 사업자를 `502 E-IDP-401` 로 거절한다). 기본 설치본은 그 길을 쓰지 않는다(브로커 제공자 기본값이 비어 있고 realm 의 외부 IdP 는 꺼져 있다). 플러그인의 직접 브로커(KR 의 Any-ID)는 Keycloak 을 거치지 않아 그대로다.
- **KR 포털**(2h 의 범위 조사에서 봤다 — 2026-12-10 결정으로 닫혔다): `editions/idem-kr-portal` 의 로그인 화면은 Keycloak 의 로그인 테마가 넘겨주는 값(`action_url` 등)에 기대고 있어 2.0 에서 갈 곳이 없다. 가입 · 아이디와 비밀번호 찾기 · 정보 수정 · 탈퇴 화면이 부르는 `/api/v1/ext/**` 는 저장소에 백엔드가 없다(`generalization-plan.md` 가 이미 적고 있었다). **2.0.0 의 설치본과 지원 범위에서 뺐다**(PR-2.0-4a — 세 안: 뺀다 · 로그인만 hub 에 연결 · 셀프서비스 백엔드를 만든다 가운데 첫째). 코드는 저장소에 둔다. 로그인은 hub 의 로그인 프런트 하나다(ADR-016). 회원 셀프서비스(가입 · 찾기 · 비밀번호 재설정 · 정보 수정 · 탈퇴)는 2.1 이후의 과제다 — 회원전환의 화면도 포털에 있어 2.0.0 에는 API 만 있다.
- **Keycloak 과 함께 없어진 것의 자리**(2h-2): FE 세션의 `idpSub` · `idpSid`(Keycloak 의 사용자 · 세션 id)와 그 역인덱스, 단일 로그아웃의 IdP 단계와 재시도 큐, 바인드 코드(`/api/v1/fe-session/bind`), gate 의 PKCE 저장소 · Keycloak JWKS 캐시 · 내부 세션 종료 API 가 없어졌다. 남은 것이 둘 있다 — DB 의 `idem_hub.slo_idp_logout_retry` 표(쓰는 코드가 없다)와 registry 의 소셜 계정 조회 · 등록 내부 API(`…/find-by-social-sub` · `…/register-social` — 부르는 곳이 없다). 둘 다 호환 제거 단계에서 지운다.

- **설치본에서 Keycloak 이 없어진 뒤**(2h-3): 컨테이너가 하나 줄고(7개) 설치 입력값이 여섯 준다. 1.x 설치본을 올리는 길은 만들지 않았다(D14) — 운영 매뉴얼 §2.4 의 보수 창 절차와 `keycloak-realm-1.2.sh` 도 없어졌다. hub 의 재시도 표(`slo_idp_logout_retry`) · registry 의 소셜 계정 내부 API · gate 의 resilience4j 의존성은 PR-2.0-3a 에서 지웠다. 남은 Keycloak 흔적은 셋이다: DB 마이그레이션의 파일 이름과 열(hub V3 · gate V6 — 그대로 둔다), 동결 문서(매뉴얼 · 시험 항목표 · GS 증적)와 옛 본문(`docs/internal` · `wiki` · README 의 기록 절 — 2.0 동결의 재작성 때), KR 포털의 코드(위 항목 — 설치본에서 뺐고 코드만 남는다). docs-lint 의 K 규칙이 설치본에 Keycloak 이 돌아오는 것을 막는다.

- **공식 적합성 시험과 어긋나는 것**(2i 의 프로브가 "참고"로 적는 여섯 — 일부러 그렇게 했거나 선택 기능이다. suite 의 소스에서 각 모듈이 어떻게 판정하는지 읽었다):
  1. **PKCE(S256)는 기본으로 필수다 — 서비스별로 끌 수 있다**(2j. 2026-12-09 결정: 서비스별 선택 · 모두 필수의 두 안 가운데 서비스별 선택, 기본은 필수). suite 의 Basic OP 모듈은 하나(`oidcc-ensure-request-with-valid-pkce-succeeds`)를 빼고 PKCE 를 보내지 않는다 — 공식 시험은 PKCE 를 끈 서비스(`protocol.oidc.requirePkce=false`)로 돌린다. PKCE 를 보내지 못하는 옛 RP 라이브러리를 쓰는 기관도 그렇게 붙는다. **끈 서비스에서도 낮추는 길은 없다**: RP 가 `code_challenge` 를 보냈으면 verifier 가 맞아야 하고, challenge 없이 받은 code 에 verifier 를 붙인 교환은 거절한다(프레임워크의 규칙 그대로 — 흐름 테스트가 본다). `plain` 은 어느 쪽에서도 받지 않는다. gate 는 hub 가 `requirePkce=false` 라고 말한 client 에서만 끈다 — 값이 없거나 불 값이 아니면 요구한다. 끄는 것은 프로파일의 변경이라 변경 이력에 남는다. 기본값은 그대로라 프로브는 기본 서비스에서 이것을 여전히 "참고"로 적는다.
  2. 내놓지 않는 scope(`email` 등)를 청하면 `invalid_scope` 로 거절한다. OIDC Core 3.1.2.1 은 모르는 scope 를 무시하라고 권한다(SHOULD). suite 의 scope 모듈은 `scopes_supported` 에 없는 것을 건너뛰므로 시험에는 걸리지 않는다. 흔한 RP 설정(`openid profile email`)이 그대로는 로그인되지 않는다 — 가이드에 적혀 있다.
  3. `request_uri` 는 RP 로 `request_uri_not_supported` 를 돌려보내지 않고 오류 화면(400)으로 거절한다 — 프레임워크가 그 파라미터를 PAR 의 것으로 읽는다. suite 는 `none` 서명의 요청 객체를 내놓지 않는 서버에서 그 모듈을 건너뛴다. `request` 는 `request_not_supported` 로 돌려보낸다.
  4. userinfo 는 본문에 실은 access token 을 받지 않는다(RFC 6750 §2.2 — 선택. suite 는 경고로 끝낸다).
  5. `profile` scope 에 표준 프로필 클레임(`name` 등)이 없다 — 기관에는 가명 식별자와 `idem_*` 클레임만 준다(설계). suite 는 경고로 적는다.
  6. 공개 주소가 https 가 아니면 suite 의 Discovery 검사가 실패한다(샌드박스와 CI 는 http 다 — 운영 주소는 https 다).
  프로브가 보지 않은 것: 오류 화면의 모양(suite 는 캡처를 올리게 한다), `display` · `ui_locales` 가 화면에 실제로 반영되는지, 30초 뒤의 code 재사용, `client_secret_post` 로 등록한 client 의 흐름(단위 테스트가 본다), 동적 등록(내놓지 않는다).

**확인하지 못한 것**
- hub 쪽 설계는 코드를 읽고 쓴 것이다. 시제품에서는 대역이었다.
- 다중 인스턴스(Helm 의 복제)에서의 동작 — `tx` 와 키 레지스트리를 공유 저장소에 두는 것으로 설계했다. 2d-3 에서 gate 둘을 요청마다 번갈아 받게 하고 끝-끝을 돌렸다(샌드박스의 분배기 뒤 두 대 — 인가 요청 · 콜백 · 돌아온 인가 요청 · 토큰 · userinfo 가 서로 다른 인스턴스로 갔다). Helm 의 복제로는 아직 돌리지 않았다.
- 성능. 토큰 엔드포인트가 요청마다 DB 에 쓴다. 1.1 의 k6 시나리오 12(OIDC 토큰 교환)를 다시 잰다. 시나리오는 2g-2 에서 새 엔진용으로 다시 썼다(`k6/scripts/12-oidc-token.js` — Mock 본인확인으로 로그인한다). 부하를 건 측정은 재시험 때 한다.
- KCMVP 검증 대상 알고리즘과 RS256 의 관계(ADR-016 — 사무국·평가기관 질의).
- 적합성 시험을 어디서 돌릴지.

## 부록 — 시제품의 뼈대

구현 PR 이 그대로 시작할 수 있도록 함정이 있던 자리만 남긴다.

```java
// 체인 둘 — 발급 엔드포인트만 / 나머지는 종전대로
@Bean @Order(1)
SecurityFilterChain issuerChain(HttpSecurity http, …) throws Exception {
    OAuth2AuthorizationServerConfigurer as = new OAuth2AuthorizationServerConfigurer();
    http.securityMatcher(as.getEndpointsMatcher())
        .with(as, server -> server
            .authorizationEndpoint(a -> a
                // 이 설정은 기본 검증기(redirect_uri·scope)를 대체한다 — 반드시 기본 검증기 뒤에 붙인다
                .authorizationCodeRequestAuthenticationValidator(
                    new OAuth2AuthorizationCodeRequestAuthenticationValidator().andThen(ctx -> afterLogin(ctx)))
                .errorResponseHandler(…))          // login_required(prompt=none) → hub 로, hub 의 오류 → RP 로
            .oidc(oidc -> oidc
                .providerConfigurationEndpoint(p -> p.providerConfigurationCustomizer(…))   // 지원하는 것만
                .userInfoEndpoint(u -> u.userInfoMapper(…))
                .logoutEndpoint(l -> l.logoutResponseHandler(…))))
        .authorizeHttpRequests(a -> a.anyRequest().authenticated())
        .oauth2ResourceServer(rs -> rs.jwt(Customizer.withDefaults()))                     // userinfo 의 액세스 토큰
        .securityContext(sc -> sc.securityContextRepository(new LoginTxContextRepository(txs)))   // tx 가 가리키는 로그인 결과 — 이 요청 한 번
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(r -> r.disable()).csrf(c -> c.disable())
        .exceptionHandling(e -> e.authenticationEntryPoint(hubLoginDelegation));          // 인증되지 않은 인가 요청 → hub
    return http.build();
}

@Bean @Order(2)
SecurityFilterChain everythingElse(HttpSecurity http) throws Exception {
    http.securityMatcher("/**").authorizeHttpRequests(a -> a.anyRequest().permitAll())
        .csrf(c -> c.disable()).headers(h -> h.disable()).logout(l -> l.disable()).requestCache(r -> r.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    return http.build();
}

// 주체 — auth_time 이 여기서 나온다(없으면 토큰 엔드포인트 500). 이름 = 이 서비스에 내줄 sub
super(List.of(new SimpleGrantedAuthority("ROLE_USER"),
        FactorGrantedAuthority.withFactor(login.providerCode()).issuedAt(Instant.ofEpochSecond(login.authTime())).build()));

// 서명 — JWT 를 직접 조립하고 서명만 CryptoProvider 에. JWKS 에는 공개키만
String signingInput = b64(json(header)) + "." + b64(json(claims));        // 시각(Instant·Date)은 초 단위 숫자로
String token = signingInput + "." + b64(crypto.sign("SHA256withRSA", privateKey, signingInput.getBytes(US_ASCII)));

// 저장소 — 값을 모르는 토큰은 자리표시("{h}" + 해시)로 되살리고, 저장할 때 해시를 그대로 되돌려 쓴다
String value = kind.equals(presentedKind) ? presentedValue : "{h}" + row.hash();
```
