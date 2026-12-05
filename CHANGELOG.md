# Idem — 변경 이력

형식: [Keep a Changelog](https://keepachangelog.com/ko/1.1.0/). 버전은 루트 `build.gradle.kts` 와 태그(`vX.Y.Z`)를 따른다. SDK 는 `idem-sdk-java/CHANGELOG.md`.

## [Unreleased]

_(1.2.0 뒤의 변경은 여기에 — 2.0 개발: `docs/post-1.0-plan.md` §6)_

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
