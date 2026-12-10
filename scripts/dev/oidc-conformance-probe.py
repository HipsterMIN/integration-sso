#!/usr/bin/env python3
"""OpenID 적합성 프로필(Basic OP · Config OP · RP-Initiated Logout)이 발급 엔진에 요구하는 동작을 브라우저 없이 대조한다 — 자체 발급 엔진(2.0, gate)용.

공식 적합성 시험(OpenID Foundation conformance suite)을 대신하지 않는다. 그 suite 가 프로필마다 돌리는 시험 모듈(oidcc-*)이
보내는 요청을 하나씩 보내 보고, 프로필이 요구하는 답과 견준다 — 설치본을 바꾼 뒤 프로토콜 동작이 그대로인지 보는 회귀 도구다.

    [OK]   프로필이 요구하는 대로 답했다
    [FAIL] 프로필의 요구와 다르다 — 고쳐야 한다(종료 코드 1)
    [참고] 일부러 다르게 한 것 · 선택 기능을 내놓지 않는 것 — 판정에 넣지 않는다. 공식 시험에서 걸리는 것은 그렇게 적는다

괄호 안의 이름은 conformance suite 의 시험 모듈이다. 단일 로그아웃의 전파(Back-Channel Logout)는 scripts/dev/slo-probe.py 가 본다.

준비: OIDC_RP 서비스 하나(redirectUris 에 OIDC_REDIRECT_URI), client secret, 인증 수단(MOCK 이거나 LOCAL_PASSWORD 의 이용자 계정) —
      slo-probe.py 와 같다. 그 스크립트의 HTTP · 로그인 도우미를 빌려 쓴다(같은 디렉터리에 있어야 한다).

환경변수: GATE_URL(http://localhost:8081) HUB_URL(http://localhost:8083)
          OIDC_CLIENT_ID(SLO_RP) OIDC_CLIENT_SECRET(필수) OIDC_REDIRECT_URI(프로파일 redirectUris 중 하나)
          LOGIN_PROVIDER(MOCK | LOCAL_PASSWORD) — LOCAL_PASSWORD 면 OIDC_USER · OIDC_PASSWORD, 2단계를 등록한 계정이면 OIDC_TOTP_SECRET
          OIDC_NOPKCE_CLIENT_ID · OIDC_NOPKCE_CLIENT_SECRET(선택) — PKCE 를 끈 서비스(protocol.oidc.requirePkce=false, redirectUris 는 위와 같게).
          주면 공식 Basic OP 모듈이 보내는 그대로(PKCE 없이) 흐름이 도는지도 본다
표준 라이브러리만 쓴다. 비밀 · 토큰은 출력하지 않는다. [FAIL] 이 없으면 종료 코드 0.
"""
from __future__ import annotations
import base64, hashlib, importlib.util, json, os, pathlib, secrets, sys, time, urllib.parse

_spec = importlib.util.spec_from_file_location("slo_probe", pathlib.Path(__file__).with_name("slo-probe.py"))
m = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(m)

CID, SEC, RU = m.CLIENT_ID, m.CLIENT_SECRET, m.REDIRECT_URI
NOPKCE_CID, NOPKCE_SEC = os.environ.get("OIDC_NOPKCE_CLIENT_ID", ""), os.environ.get("OIDC_NOPKCE_CLIENT_SECRET", "")
FORM = {"Content-Type": "application/x-www-form-urlencoded"}
results: list[tuple[str, bool]] = []
notes: list[str] = []
disc: dict = {}


def check(name: str, ok: bool, detail: str = "") -> bool:
    results.append((name, ok))
    print(f"  [{'OK' if ok else 'FAIL'}] {name}{(' — ' + detail) if detail else ''}")
    return ok


def note(text: str) -> None:
    notes.append(text)
    print(f"  [참고] {text}")


def pkce() -> tuple[str, str]:
    verifier = secrets.token_urlsafe(48)
    return verifier, base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()


def login_through(st: int, url: str, body: bytes) -> tuple[list[str], int, str]:
    """로그인 화면이 나오면 밟는다 → (보인 화면들, 상태, 멈춘 주소)"""
    screens: list[str] = []
    if url.startswith(m.HUB + "/api/v1/handoff/login/oidc?") and st == 200:
        screens.append("선택")
        req = urllib.parse.parse_qs(urllib.parse.urlsplit(url).query).get("req", [""])[0]
        st, url, body = m.browse(m.HUB + "/api/v1/handoff/login/start?" + urllib.parse.urlencode({"req": req, "provider": m.PROVIDER}))
    if url.startswith(m.HUB + "/api/v1/handoff/login/local?") and st == 200:
        screens.append("아이디 · 비밀번호")
        st, url, body = m.local_password(url)
    return screens, st, url


class Authz:
    """인가 요청 한 번의 결과."""

    def __init__(self, extra: dict | None = None, drop: tuple = (), with_pkce: bool = True, login: bool = True, post: bool = False):
        self.verifier, challenge = pkce()
        self.state, self.nonce = secrets.token_urlsafe(8), secrets.token_urlsafe(8)
        p = {"response_type": "code", "client_id": CID, "redirect_uri": RU, "scope": "openid", "state": self.state, "nonce": self.nonce}
        if with_pkce:
            p.update({"code_challenge": challenge, "code_challenge_method": "S256"})
        else:
            self.verifier = ""
        p.update(extra or {})
        for k in drop:
            p.pop(k, None)
        self.sent_nonce = p.get("nonce")
        endpoint = disc["authorization_endpoint"]
        if post:
            st, h, body = m.call("POST", endpoint, m.form(p), FORM)
            loc = urllib.parse.urljoin(endpoint, h.get("Location", "")) if h.get("Location") else ""
            if st in (302, 303) and (loc.startswith(m.GATE + "/") or loc.startswith(m.HUB + "/")):
                st, url, body = m.browse(loc)
            else:
                url = loc or endpoint
        else:
            st, url, body = m.browse(endpoint + "?" + urllib.parse.urlencode(p))
        self.screens: list[str] = []
        if login:
            self.screens, st, url = login_through(st, url, body)
        self.status, self.url = st, url
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(url).query)
        self.returned = url.startswith(RU)                      # RP 의 콜백으로 돌아왔는가
        self.code = q.get("code", [""])[0] if self.returned else ""
        self.error = q.get("error", [""])[0] if self.returned else ""
        self.state_ok = q.get("state", [""])[0] == self.state

    def ok(self) -> bool:
        return bool(self.code) and self.state_ok

    def why(self) -> str:
        if self.returned:
            return f"error={self.error}" if self.error else ("code" if self.code else "code 없음") + ("" if self.state_ok else " · state 가 다르다")
        return f"HTTP {self.status} {self.url.split('?')[0]}"

    def tokens(self, post_auth: bool = False) -> tuple[int, dict, dict]:
        f = {"grant_type": "authorization_code", "code": self.code, "redirect_uri": RU}
        if self.verifier:
            f["code_verifier"] = self.verifier
        return token_request(f, post_auth)


def token_request(fields: dict, post_auth: bool = False, secret: str | None = None) -> tuple[int, dict, dict]:
    headers = dict(FORM)
    if post_auth:
        fields = dict(fields, client_id=CID, client_secret=SEC if secret is None else secret)
    else:
        headers["Authorization"] = m.basic(CID, SEC if secret is None else secret)
    st, h, body = m.call("POST", disc["token_endpoint"], m.form(fields), headers, use_cookies=False)
    try:
        return st, json.loads(body or b"{}"), h
    except ValueError:
        return st, {}, h


def header(headers: dict, name: str) -> str:
    return next((v for k, v in headers.items() if k.lower() == name.lower()), "")


def userinfo(method: str, access_token: str, in_body: bool = False) -> tuple[int, dict]:
    if in_body:
        st, _, body = m.call("POST", disc["userinfo_endpoint"], m.form({"access_token": access_token}), FORM, use_cookies=False)
    else:
        h = {"Authorization": "Bearer " + access_token}
        st, _, body = m.call(method, disc["userinfo_endpoint"], b"" if method == "POST" else None, dict(h, **FORM) if method == "POST" else h, use_cookies=False)
    try:
        return st, json.loads(body or b"{}")
    except ValueError:
        return st, {}


def id_token_problems(tok: str, jwks: dict, nonce: str | None) -> list[str]:
    """ID 토큰이 OIDC Core 3.1.3.7 의 검증을 통과하는가 → 어긋난 것의 목록"""
    head, c, now = m.jwt_part(tok, 0), m.jwt_part(tok, 1), time.time()
    bad = []
    if not m.rs256_ok(tok, jwks):
        bad.append("서명(RS256 · JWKS 의 kid)")
    if not head.get("kid"):
        bad.append("kid 없음")
    if c.get("iss") != disc.get("issuer"):
        bad.append("iss")
    aud = c.get("aud")
    if not (aud == CID or (isinstance(aud, list) and CID in aud)):
        bad.append("aud")
    if isinstance(aud, list) and len(aud) > 1 and c.get("azp") != CID:
        bad.append("azp")
    if not (isinstance(c.get("exp"), (int, float)) and c["exp"] > now):
        bad.append("exp")
    if not (isinstance(c.get("iat"), (int, float)) and c["iat"] <= now + 60):
        bad.append("iat")
    sub = c.get("sub")
    if not (isinstance(sub, str) and 0 < len(sub) <= 255 and sub.isascii()):
        bad.append("sub")
    if nonce is not None and c.get("nonce") != nonce:
        bad.append("nonce")
    return bad


def pkce_off_service(jwks: dict) -> None:
    """PKCE 를 끈 서비스(protocol.oidc.requirePkce=false) — 공식 Basic OP 모듈이 보내는 그대로(PKCE 없이) 흐름이 도는가.

    그 서비스에서도 RP 가 보낸 PKCE 는 검증하고, challenge 없이 받은 code 에 verifier 를 붙인 교환은 거절한다.
    """
    global CID, SEC
    keep = (CID, SEC)
    CID, SEC = NOPKCE_CID, NOPKCE_SEC
    try:
        m.cookies.clear()
        a = Authz(with_pkce=False)
        st, t, _ = a.tokens() if a.ok() else (0, {}, {})
        ok = check("PKCE 를 끈 서비스: PKCE 없는 인가 코드 흐름이 토큰까지 간다 (oidcc-server 가 보내는 그대로)",
                   a.ok() and st == 200 and bool(t.get("id_token")), a.why() if not a.ok() else f"token HTTP {st} {t.get('error', '')}")
        if ok:
            bad = id_token_problems(t["id_token"], jwks, a.nonce)
            check("PKCE 를 끈 서비스: ID 토큰 — 서명 · iss · aud · nonce", not bad, "어긋난 것: " + ", ".join(bad) if bad else "")
        a = Authz(with_pkce=False)
        st, t, _ = token_request({"grant_type": "authorization_code", "code": a.code, "redirect_uri": RU, "code_verifier": pkce()[0]})
        check("PKCE 를 끈 서비스: challenge 없이 받은 code 에 verifier 를 붙이면 invalid_grant", a.ok() and st == 400 and t.get("error") == "invalid_grant",
              a.why() if not a.ok() else f"HTTP {st} {t.get('error', '')}")
        a = Authz()
        st, t, _ = token_request({"grant_type": "authorization_code", "code": a.code, "redirect_uri": RU})
        check("PKCE 를 끈 서비스: RP 가 보낸 PKCE 는 검증한다 — verifier 없는 교환은 invalid_grant", a.ok() and st == 400 and t.get("error") == "invalid_grant",
              a.why() if not a.ok() else f"HTTP {st} {t.get('error', '')}")
        st, t, _ = a.tokens()
        check("PKCE 를 끈 서비스: 맞는 verifier 로는 토큰을 준다", st == 200 and bool(t.get("id_token")), f"HTTP {st} {t.get('error', '')}")
    finally:
        CID, SEC = keep
        m.cookies.clear()


def main() -> int:
    global disc
    if not SEC:
        print("OIDC_CLIENT_SECRET 이 필요하다", file=sys.stderr)
        return 2
    if m.PROVIDER == "LOCAL_PASSWORD" and not (m.USER and m.PASSWORD):
        print("LOGIN_PROVIDER=LOCAL_PASSWORD 면 OIDC_USER · OIDC_PASSWORD 가 필요하다", file=sys.stderr)
        return 2
    print(f"OIDC 적합성 프로브 — gate={m.GATE} hub={m.HUB} client={CID} 인증 수단={m.PROVIDER}")

    # ── Config OP: Discovery · JWKS ─────────────────────────────────────────
    print("Discovery · JWKS (Config OP)")
    st, h, body = m.call("GET", m.GATE + "/.well-known/openid-configuration", use_cookies=False)
    try:
        disc = json.loads(body)
    except ValueError:
        disc = {}
    m.disc = disc
    required = ("issuer", "authorization_endpoint", "token_endpoint", "jwks_uri", "response_types_supported", "subject_types_supported",
                "id_token_signing_alg_values_supported")
    missing = [k for k in required if not disc.get(k)]
    if not check("Discovery 문서의 필수 항목 (oidcc-discovery-endpoint-verification)", st == 200 and not missing and header(h, "Content-Type").startswith("application/json"),
                 f"HTTP {st}" + (f" · 없는 것: {', '.join(missing)}" if missing else "")):
        return 1
    check("issuer 가 문서를 받은 주소와 같다", disc["issuer"] == m.GATE, f"issuer={disc['issuer']}")
    check("code 흐름 · RS256 을 내놓는다", "code" in disc["response_types_supported"] and "RS256" in disc["id_token_signing_alg_values_supported"])
    check("권장 항목 — userinfo_endpoint · scopes_supported(openid) · claims_supported", bool(disc.get("userinfo_endpoint")) and "openid" in disc.get("scopes_supported", [])
          and bool(disc.get("claims_supported")))
    endpoints = [v for k, v in disc.items() if k.endswith("_endpoint") or k == "jwks_uri"]
    check("엔드포인트가 모두 issuer 아래에 있다", all(isinstance(v, str) and v.startswith(disc["issuer"] + "/") for v in endpoints))
    if not disc["issuer"].startswith("https://"):
        note("issuer 가 https 가 아니다 — 운영 주소(IDEM_PUBLIC_URL_GATE)는 https 여야 한다. 공식 시험은 모든 엔드포인트가 https 인지 본다")
    st, h, body = m.call("GET", disc["jwks_uri"], use_cookies=False)
    try:
        jwks = json.loads(body)
    except ValueError:
        jwks = {}
    keys = jwks.get("keys", [])
    private = [k for key in keys for k in key if k in ("d", "p", "q", "dp", "dq", "qi", "k")]
    check("JWKS 의 키 — kty · kid · n · e, 비공개 값 없음, kid 가 겹치지 않는다 (oidcc-server 의 JWKS 검사)",
          st == 200 and bool(keys) and all(k.get("kty") == "RSA" and k.get("kid") and k.get("n") and k.get("e") for k in keys) and not private
          and len({k.get("kid") for k in keys}) == len(keys), f"키 {len(keys)}개" + (f" · 비공개 값 {private}" if private else ""))

    # ── Basic OP: 기본 흐름 ─────────────────────────────────────────────────
    print("기본 흐름 (Basic OP)")
    m.cookies.clear()
    first = Authz()
    if not check("인가 요청 → 로그인 → code (oidcc-server)", first.ok(), first.why() + (f" · 화면: {' → '.join(first.screens)}" if first.screens else "")):
        return 1
    st, tok, h = first.tokens()
    idt, at = tok.get("id_token", ""), tok.get("access_token", "")
    check("토큰 교환 — id_token · access_token · token_type=Bearer, 캐시 금지 헤더", st == 200 and bool(idt) and bool(at) and str(tok.get("token_type", "")).lower() == "bearer"
          and "no-store" in header(h, "Cache-Control"), f"HTTP {st}")
    bad = id_token_problems(idt, jwks, first.nonce)
    check("ID 토큰 — 서명 · kid · iss · aud · exp · iat · sub · nonce", not bad, "어긋난 것: " + ", ".join(bad) if bad else "")
    sub = m.jwt_part(idt, 1).get("sub")
    st, ui = userinfo("GET", at)
    check("userinfo GET · Bearer 헤더 — sub 가 ID 토큰과 같다 (oidcc-userinfo-get)", st == 200 and ui.get("sub") == sub, f"HTTP {st}")
    st, ui = userinfo("POST", at)
    check("userinfo POST · Bearer 헤더 (oidcc-userinfo-post-header)", st == 200 and ui.get("sub") == sub, f"HTTP {st}")
    st, _ = userinfo("POST", at, in_body=True)
    if st != 200:
        note(f"userinfo 는 본문의 access_token 을 받지 않는다(HTTP {st}) — RFC 6750 §2.2 는 선택이다 (oidcc-userinfo-post-body)")
    st, h, _ = m.call("GET", disc["userinfo_endpoint"], use_cookies=False)
    check("userinfo 는 토큰 없이 401 + WWW-Authenticate: Bearer", st == 401 and header(h, "WWW-Authenticate").startswith("Bearer"), f"HTTP {st}")

    # ── Basic OP: 요청의 변형 (지금 로그인된 브라우저로) ─────────────────────
    print("인가 요청의 변형 (Basic OP)")
    a = Authz(drop=("nonce",))
    check("nonce 없는 요청 (oidcc-ensure-request-without-nonce-succeeds-for-code-flow)", a.ok(), a.why())
    a = Authz(extra={"extra": "foobar"})
    check("모르는 파라미터는 무시한다 (oidcc-ensure-request-with-unknown-parameter-succeeds)", a.ok(), a.why())
    a = Authz(post=True)
    check("인가 엔드포인트의 POST (oidcc-ensure-post-request-succeeds)", a.ok(), a.why())
    for k, v, mod in (("login_hint", "buffy@example.com", "oidcc-login-hint"), ("ui_locales", "se", "oidcc-ui-locales"), ("claims_locales", "se", "oidcc-claims-locales"),
                      ("acr_values", "1 2", "oidcc-ensure-request-with-acr-values-succeeds"), ("display", "page", "oidcc-display-page"), ("display", "popup", "oidcc-display-popup"),
                      ("claims", json.dumps({"userinfo": {"name": {"essential": True}}}), "oidcc-claims-essential")):
        a = Authz(extra={k: v})
        check(f"{k} 가 있어도 로그인된다 ({mod})", a.ok(), a.why())
    a = Authz(extra={"id_token_hint": idt})
    hinted = m.jwt_part(a.tokens()[1].get("id_token", ""), 1).get("sub") if a.ok() else None
    check("id_token_hint — 같은 이용자로 답한다 (oidcc-id-token-hint)", a.ok() and hinted == sub, a.why())
    a = Authz(extra={"scope": "openid profile"})
    st, tok2, _ = a.tokens() if a.ok() else (0, {}, {})
    check("scope=openid profile (oidcc-scope-profile)", a.ok() and st == 200 and "profile" in str(tok2.get("scope", "")).split(), a.why())
    if a.ok() and st == 200:
        standard = {"name", "family_name", "given_name", "middle_name", "nickname", "preferred_username", "profile", "picture", "website", "gender", "birthdate", "zoneinfo", "locale",
                    "updated_at"}
        if not standard & set(userinfo("GET", tok2.get("access_token", ""))[1]):
            note("profile scope 에 표준 프로필 클레임(name 등)이 없다 — 기관에는 가명 식별자와 idem_* 클레임만 준다(설계). 공식 시험은 경고로 적는다")
    a = Authz(extra={"scope": "profile openid"})
    check("scope 의 순서가 달라도 된다 (oidcc-ensure-other-scope-order-succeeds)", a.ok(), a.why())
    a = Authz(extra={"scope": "openid email"}, login=False)
    if not a.ok():
        note(f"내놓지 않는 scope(email 등)를 청하면 거절한다({a.why()}) — OIDC Core 3.1.2.1 은 모르는 scope 를 무시하라고 권한다(SHOULD). "
             "공식 시험의 scope 모듈은 scopes_supported 에 없는 것을 건너뛴다")

    # ── Basic OP: prompt · max_age ──────────────────────────────────────────
    print("prompt · max_age (Basic OP)")
    a = Authz(extra={"prompt": "none"}, login=False)
    check("prompt=none · 로그인된 브라우저 — 화면 없이 code (oidcc-prompt-none-logged-in)", a.ok(), a.why())
    a = Authz(extra={"prompt": "login"})
    check("prompt=login — 다시 인증을 받는다 (oidcc-prompt-login)", a.ok() and bool(a.screens), a.why() + (" · 화면 없이 지나갔다" if a.ok() and not a.screens else ""))
    before = m.jwt_part(a.tokens()[1].get("id_token", ""), 1).get("auth_time") if a.ok() else None
    time.sleep(2.2)
    a = Authz(extra={"max_age": "1"})
    after = m.jwt_part(a.tokens()[1].get("id_token", ""), 1).get("auth_time") if a.ok() else None
    check("max_age=1 — 다시 인증을 받고 auth_time 이 새 값이다 (oidcc-max-age-1)", a.ok() and bool(a.screens) and isinstance(after, int) and isinstance(before, int) and after > before,
          a.why() + (" · 화면 없이 지나갔다" if a.ok() and not a.screens else ""))
    a = Authz(extra={"max_age": "10000"})
    kept = m.jwt_part(a.tokens()[1].get("id_token", ""), 1).get("auth_time") if a.ok() else None
    check("max_age=10000 — 화면 없이, auth_time 은 그대로 (oidcc-max-age-10000)", a.ok() and not a.screens and kept == after, a.why())
    m.cookies.clear()
    a = Authz(extra={"prompt": "none"}, login=False)
    check("prompt=none · 로그인 안 된 브라우저 — login_required 를 돌려보낸다 (oidcc-prompt-none-not-logged-in)",
          a.returned and a.state_ok and a.error in ("login_required", "interaction_required", "account_selection_required", "consent_required"), a.why())

    # ── Basic OP: 거절해야 하는 요청 ────────────────────────────────────────
    print("거절해야 하는 요청 (Basic OP)")
    a = Authz(extra={"redirect_uri": RU + "/not-registered"}, login=False)
    check("등록되지 않은 redirect_uri 로는 돌려보내지 않는다 (oidcc-ensure-registered-redirect-uri)", a.status in (400, 401, 403) and not a.url.startswith(RU + "/not-registered"), a.why())
    a = Authz(drop=("response_type",), login=False)
    check("response_type 없는 요청을 거절한다 (oidcc-response-type-missing)",
          (a.returned and a.error in ("invalid_request", "unsupported_response_type")) or (not a.returned and a.status == 400), a.why())
    unsigned = (base64.urlsafe_b64encode(b'{"alg":"none"}').rstrip(b"=").decode() + "."
                + base64.urlsafe_b64encode(json.dumps({"client_id": CID, "response_type": "code", "redirect_uri": RU, "scope": "openid"}).encode()).rstrip(b"=").decode() + ".")
    a = Authz(extra={"request": unsigned}, login=False)
    check("request 객체는 request_not_supported (oidcc-unsigned-request-object-supported-correctly-or-rejected-as-unsupported)",
          a.returned and a.error == "request_not_supported", a.why())
    a = Authz(extra={"request_uri": "https://rp.example.org/request.jwt"}, login=False)
    if not (a.returned and a.error == "request_uri_not_supported"):
        note(f"request_uri 는 오류 화면으로 거절한다({a.why()}) — RP 로 request_uri_not_supported 를 돌려보내지 않는다. Discovery 는 request_uri_parameter_supported=false 다")
    a = Authz(with_pkce=False, login=False)
    if a.returned and a.error:
        note(f"이 서비스는 PKCE 없는 인가 요청을 거절한다({a.why()}) — S256 이 기본으로 필수다(설계). 공식 시험의 Basic OP 모듈은 PKCE 를 보내지 않는다 — "
             "그 시험은 PKCE 를 끈 서비스(protocol.oidc.requirePkce=false)로 돌린다")
    else:
        note("이 서비스는 PKCE 없는 인가 요청을 받는다 — 프로파일이 PKCE 를 껐다(protocol.oidc.requirePkce=false)")
    if NOPKCE_CID and NOPKCE_SEC:
        pkce_off_service(jwks)

    # ── Basic OP: 토큰 엔드포인트 ───────────────────────────────────────────
    print("토큰 엔드포인트 (Basic OP)")
    m.cookies.clear()
    a = Authz()
    st1, t1, _ = a.tokens()
    st2, t2, _ = a.tokens()
    check("code 를 두 번 쓰면 invalid_grant (oidcc-codereuse)", st1 == 200 and st2 == 400 and t2.get("error") == "invalid_grant", f"첫째 HTTP {st1} · 둘째 HTTP {st2} {t2.get('error', '')}")
    check("code 를 다시 쓰면 먼저 내준 access token 도 폐기한다 (oidcc-codereuse 의 권고)", st1 == 200 and userinfo("GET", t1.get("access_token", ""))[0] == 401)
    a = Authz()
    st, t, h = token_request({"grant_type": "authorization_code", "code": a.code, "redirect_uri": RU, "code_verifier": a.verifier}, secret="wrong-" + secrets.token_urlsafe(8))
    check("틀린 client secret — 401 invalid_client + WWW-Authenticate: Basic (RFC 6749 §5.2)", st == 401 and t.get("error") == "invalid_client"
          and header(h, "WWW-Authenticate").startswith("Basic"), f"HTTP {st} {t.get('error', '')} · WWW-Authenticate: {header(h, 'WWW-Authenticate') or '없음'}")
    st, t, _ = token_request({"grant_type": "authorization_code", "code": a.code, "redirect_uri": RU + "/other", "code_verifier": a.verifier})
    check("redirect_uri 가 인가 요청과 다르면 invalid_grant", st == 400 and t.get("error") == "invalid_grant", f"HTTP {st} {t.get('error', '')}")
    a = Authz()
    st, t, _ = a.tokens()
    if t.get("refresh_token"):
        st, r, h = token_request({"grant_type": "refresh_token", "refresh_token": t["refresh_token"]})
        c1, c2 = m.jwt_part(t.get("id_token", ""), 1), m.jwt_part(r.get("id_token", ""), 1)
        check("refresh — 새 토큰의 iss · sub · aud · auth_time 이 같고 iat 는 줄지 않는다 (oidcc-refresh-token)",
              st == 200 and bool(r.get("access_token")) and all(c1.get(k) == c2.get(k) for k in ("iss", "sub", "aud", "auth_time")) and c2.get("iat", 0) >= c1.get("iat", 0)
              and not id_token_problems(r.get("id_token", ""), jwks, None), f"HTTP {st}")
        check("refresh 로 받은 access token 으로 userinfo 가 된다", st == 200 and userinfo("GET", r.get("access_token", ""))[0] == 200)
    else:
        note("refresh token 을 내주지 않았다 — oidcc-refresh-token 은 건너뛴다")

    # ── RP-Initiated Logout ─────────────────────────────────────────────────
    end = disc.get("end_session_endpoint")
    if end:
        print("로그아웃 (RP-Initiated Logout)")
        st, url, _ = m.browse(end + "?" + urllib.parse.urlencode({"id_token_hint": t.get("id_token", ""), "post_logout_redirect_uri": "https://not-registered.example.org/", "state": "s"}))
        check("등록되지 않은 post_logout_redirect_uri 로는 돌려보내지 않는다 (oidcc-rp-initiated-logout-bad-post-logout-redirect-uri)",
              not url.startswith("https://not-registered.example.org/"), f"HTTP {st} {url.split('?')[0]}")
        st, url, _ = m.browse(end)
        check("파라미터 없는 로그아웃 요청을 받는다 (oidcc-rp-initiated-logout-no-params)", st == 200, f"HTTP {st} {url.split('?')[0]}")
    else:
        note("Discovery 에 end_session_endpoint 가 없다 — RP-Initiated Logout 은 보지 않았다")

    failed = [n for n, ok in results if not ok]
    print(f"결과: {len(results) - len(failed)}/{len(results)} 통과 · 참고 {len(notes)}건" + (f" — 실패: {' / '.join(failed)}" if failed else ""))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
