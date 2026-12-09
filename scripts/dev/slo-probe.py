#!/usr/bin/env python3
"""표준 OIDC(OIDC_RP) 기관의 단일 로그아웃(시험 항목 D-8 "SLO")을 브라우저 없이 끝까지 밟고 결과를 판정한다 — 자체 발급 엔진(2.0, gate)용.

    ① 이 스크립트가 기관 RP 의 Back-Channel Logout 수신기(BC_LISTEN)를 띄운다 — 프로파일의 backchannelLogoutUri 가 여기로 와야 한다
    ② RP1: 인가 요청(PKCE S256) → hub 로그인 프런트 → 인증 수단(LOGIN_PROVIDER) → redirect_uri?code=
    ③ RP1: 토큰 교환 → ID 토큰의 서명(JWKS) · iss · aud · sid · sub, userinfo 200
    ③′ RP2(OIDC_CLIENT_ID_2 가 있으면): 같은 브라우저(쿠키)로 인가 요청 → 화면 없이 code → 토큰 → 같은 sid (SSO)
    ④ RP1 이 end_session_endpoint 에 id_token_hint 로 로그아웃 → hub 의 로그아웃 프런트가 그 브라우저의 세션을 끝낸다 → post_logout_redirect_uri 로 복귀
    ⑤ RP2 의 수신기(BC_PATH_2)에 logout_token 이 오는지(BC_WAIT_SECONDS 안) → 서명 · typ=logout+jwt · events · aud=RP2 · sid 가 같은지.
       판정은 RP2 로 한다(SLO 의 뜻 — 다른 RP 의 세션이 끝나는가). 로그아웃을 시작한 RP1 에도 오는지는 참고로만 적는다. RP2 가 없으면 건너뛴다.
    ⑥ 옛 access token(RP1 · RP2)으로 userinfo 가 401 인지, RP2 의 refresh token 이 invalid_grant 인지

준비(관리 콘솔이나 관리 API 로):
    · 서비스 둘을 OIDC_RP 로 저장한다 — redirectUris, postLogoutRedirectUris(RP1), backchannelLogoutUri(이 수신기의 주소 + BC_PATH / BC_PATH_2).
      hub 는 루프백 · 사설망 주소의 글자를 받지 않는다 — 수신기의 주소는 이름으로 적는다(샌드박스는 /etc/hosts 로 127.0.0.1 에 맵).
      수신기가 내부 주소로 풀리면 gate 를 IDEM_GATE_ISSUER_BACKCHANNEL_ALLOW_PRIVATE_HOSTS=true 로 띄운다(docs/install-inputs.md §4).
    · 서비스마다 client secret 을 낸다(…/oidc-client/secret). client_id 는 서비스 코드다.
    · 인증 수단: MOCK(설치 검증용 — IDEM_PLUGINS_MOCK_AUTH_ENABLED=true) 이거나, LOCAL_PASSWORD(이용자 계정 — 첫 로그인 변경을 마친 계정)

환경변수: GATE_URL(http://localhost:8081) HUB_URL(http://localhost:8083)
          OIDC_CLIENT_ID(SLO_RP) OIDC_CLIENT_SECRET(필수) OIDC_REDIRECT_URI(프로파일 redirectUris 중 하나)
          OIDC_CLIENT_ID_2 OIDC_CLIENT_SECRET_2 OIDC_REDIRECT_URI_2(기본 OIDC_REDIRECT_URI) — 두 번째 RP(Back-Channel 수신 확인용)
          POST_LOGOUT_REDIRECT_URI(RP1 프로파일의 postLogoutRedirectUris 중 하나. 없으면 로그아웃은 hub 의 화면에서 끝난다)
          LOGIN_PROVIDER(MOCK | LOCAL_PASSWORD) — LOCAL_PASSWORD 면 OIDC_USER · OIDC_PASSWORD, 2단계를 등록한 계정이면 OIDC_TOTP_SECRET
          BC_LISTEN(0.0.0.0:9099) BC_PATH(/bc, RP1) BC_PATH_2(/bc2, RP2) BC_WAIT_SECONDS(15)
표준 라이브러리만 쓴다. 비밀 · 토큰은 출력하지 않는다. 모든 필수 단계가 통과하면 종료 코드 0.
"""
from __future__ import annotations
import base64, hashlib, hmac, html, http.server, json, os, re, secrets, struct, sys, threading, time, urllib.error, urllib.parse, urllib.request

GATE = os.environ.get("GATE_URL", "http://localhost:8081").rstrip("/")
HUB = os.environ.get("HUB_URL", "http://localhost:8083").rstrip("/")
CLIENT_ID = os.environ.get("OIDC_CLIENT_ID", "SLO_RP")
CLIENT_SECRET = os.environ.get("OIDC_CLIENT_SECRET", "")
REDIRECT_URI = os.environ.get("OIDC_REDIRECT_URI", "https://rp.example.org/callback")
CLIENT_ID_2 = os.environ.get("OIDC_CLIENT_ID_2", "")
CLIENT_SECRET_2 = os.environ.get("OIDC_CLIENT_SECRET_2", "")
REDIRECT_URI_2 = os.environ.get("OIDC_REDIRECT_URI_2", REDIRECT_URI)
POST_LOGOUT = os.environ.get("POST_LOGOUT_REDIRECT_URI", "")
PROVIDER = os.environ.get("LOGIN_PROVIDER", "MOCK")
USER = os.environ.get("OIDC_USER", "")
PASSWORD = os.environ.get("OIDC_PASSWORD", "")
TOTP_SECRET = os.environ.get("OIDC_TOTP_SECRET", "")
BC_LISTEN = os.environ.get("BC_LISTEN", "0.0.0.0:9099")
BC_PATH = os.environ.get("BC_PATH", "/bc")
BC_PATH_2 = os.environ.get("BC_PATH_2", "/bc2")
BC_WAIT = float(os.environ.get("BC_WAIT_SECONDS", "15"))
LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout"

results: list[tuple[str, bool, str]] = []


def step(name: str, ok: bool, detail: str = "") -> bool:
    results.append((name, ok, detail))
    print(f"  [{'OK' if ok else 'FAIL'}] {name}{(' — ' + detail) if detail else ''}")
    return ok


# ── Back-Channel Logout 수신기 (기관 RP 역할) ──────────────────────────────────
received: list[dict] = []
received_cond = threading.Condition()


def wait_for(path: str, seconds: float) -> dict | None:
    """path 로 온 첫 POST 를 seconds 안에 기다린다"""
    deadline = time.monotonic() + seconds
    with received_cond:
        while True:
            for r in received:
                if r["path"] == path:
                    return r
            left = deadline - time.monotonic()
            if left <= 0:
                return None
            received_cond.wait(left)


class Receiver(http.server.BaseHTTPRequestHandler):
    def do_POST(self):  # noqa: N802
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n).decode("utf-8", "replace")
        tok = (urllib.parse.parse_qs(body).get("logout_token") or [""])[0]
        received.append({"path": self.path.split("?")[0], "token": tok, "content_type": self.headers.get("Content-Type", "")})
        with received_cond:
            received_cond.notify_all()
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()

    def log_message(self, *_):  # 조용히
        pass


def start_receiver():
    host, port = BC_LISTEN.rsplit(":", 1)
    srv = http.server.ThreadingHTTPServer((host, int(port)), Receiver)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


# ── HTTP 도우미 (리다이렉트는 손으로 따라간다, 쿠키는 단순 병합) ──────────────────
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


opener = urllib.request.build_opener(NoRedirect)
cookies: dict[str, str] = {}


def remember(headers):
    for v in headers.get_all("Set-Cookie") or []:
        nv = v.split(";", 1)[0]
        if "=" in nv:
            n, val = nv.split("=", 1)
            if val:
                cookies[n.strip()] = val
            else:
                cookies.pop(n.strip(), None)


def call(method: str, url: str, data: bytes | None = None, headers: dict | None = None, use_cookies=True):
    h = dict(headers or {})
    if use_cookies and cookies:
        h["Cookie"] = "; ".join(f"{k}={v}" for k, v in cookies.items())
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with opener.open(req, timeout=20) as r:
            remember(r.headers)
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        remember(e.headers)
        return e.code, dict(e.headers), e.read()


def browse(url: str):
    """gate · hub 안의 302 를 따라가다가 화면(200 등)이나 바깥 주소에서 멈춘다 → (상태, 멈춘 주소, 본문)"""
    for _ in range(12):
        st, h, body = call("GET", url)
        loc = h.get("Location", "")
        if st in (302, 303) and loc:
            loc = urllib.parse.urljoin(url, loc)
            if loc.startswith(GATE + "/") or loc.startswith(HUB + "/"):
                url = loc
                continue
            return st, loc, b""
        return st, url, body
    return 0, url, b""


def form(d: dict) -> bytes:
    return urllib.parse.urlencode(d).encode()


def b64d(s: str) -> bytes:
    return base64.urlsafe_b64decode(s + "=" * (-len(s) % 4))


def jwt_part(tok: str, i: int) -> dict:
    try:
        return json.loads(b64d(tok.split(".")[i]))
    except Exception:
        return {}


def rs256_ok(tok: str, jwks: dict) -> bool:
    """RS256 서명 확인 — 표준 라이브러리만으로(RSASSA-PKCS1-v1_5, SHA-256)"""
    try:
        h, p, s = tok.split(".")
        header = json.loads(b64d(h))
        key = next((k for k in jwks.get("keys", []) if k.get("kid") == header.get("kid")), None)
        if not key or key.get("kty") != "RSA" or header.get("alg") != "RS256":
            return False
        n = int.from_bytes(b64d(key["n"]), "big")
        e = int.from_bytes(b64d(key["e"]), "big")
        k = (n.bit_length() + 7) // 8
        em = pow(int.from_bytes(b64d(s), "big"), e, n).to_bytes(k, "big")
        digest = hashlib.sha256(f"{h}.{p}".encode()).digest()
        prefix = bytes.fromhex("3031300d060960864801650304020105000420")
        expected = b"\x00\x01" + b"\xff" * (k - len(prefix) - len(digest) - 3) + b"\x00" + prefix + digest
        return hmac.compare_digest(em, expected)
    except Exception:
        return False


def totp(secret_b32: str) -> str:
    key = base64.b32decode(secret_b32.strip().upper() + "=" * (-len(secret_b32.strip()) % 8))
    mac = hmac.new(key, struct.pack(">Q", int(time.time()) // 30), hashlib.sha1).digest()
    o = mac[-1] & 0x0F
    return str((struct.unpack(">I", mac[o:o + 4])[0] & 0x7FFFFFFF) % 1000000).zfill(6)


def basic(client_id: str, client_secret: str) -> str:
    return "Basic " + base64.b64encode(f"{urllib.parse.quote(client_id, safe='')}:{urllib.parse.quote(client_secret, safe='')}".encode()).decode()


def proceed_url(body: bytes) -> str:
    """form POST 뒤의 "이어 가기" 화면(meta refresh)에서 다음 주소를 꺼낸다"""
    m = re.search(r'http-equiv="refresh" content="0;url=([^"]+)"', body.decode("utf-8", "replace"))
    return html.unescape(m.group(1)) if m else ""


# ── 흐름 ─────────────────────────────────────────────────────────────────────
disc: dict = {}


def local_password(page_url: str):
    """hub 의 아이디 · 비밀번호 화면을 밟는다 → browse() 와 같은 모양으로 돌려준다"""
    tx = urllib.parse.parse_qs(urllib.parse.urlsplit(page_url).query).get("tx", [""])[0]
    base = HUB + "/api/v1/handoff/login/local"
    hdr = {"Content-Type": "application/x-www-form-urlencoded"}
    st, _, body = call("POST", base + "/password", form({"tx": tx, "username": USER, "password": PASSWORD}), hdr)
    text = body.decode("utf-8", "replace")
    if 'name="newPassword"' in text:
        return st, page_url + "#change-password", body      # 첫 로그인 변경이 남은 계정 — 이 프로브는 바꾸지 않는다
    if 'name="code"' in text:
        if not TOTP_SECRET:
            return st, page_url + "#totp", body
        st, _, body = call("POST", base + "/totp", form({"tx": tx, "code": totp(TOTP_SECRET)}), hdr)
    nxt = proceed_url(body)
    if not nxt:
        return st, page_url + "#rejected", body
    return browse(nxt)


def authorize(client_id: str, redirect_uri: str):
    """인가 요청에서 RP 의 콜백까지 → (code, verifier, nonce, 보인 화면들, 멈춘 주소)"""
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    state, nonce = secrets.token_urlsafe(12), secrets.token_urlsafe(12)
    q = urllib.parse.urlencode({"response_type": "code", "client_id": client_id, "redirect_uri": redirect_uri, "scope": "openid",
                                "state": state, "nonce": nonce, "code_challenge": challenge, "code_challenge_method": "S256"})
    screens: list[str] = []
    st, url, body = browse(disc["authorization_endpoint"] + "?" + q)
    if url.startswith(HUB + "/api/v1/handoff/login/oidc?") and st == 200:      # 인증 수단이 둘 이상이면 선택 화면
        screens.append("선택")
        req = urllib.parse.parse_qs(urllib.parse.urlsplit(url).query).get("req", [""])[0]
        st, url, body = browse(HUB + "/api/v1/handoff/login/start?" + urllib.parse.urlencode({"req": req, "provider": PROVIDER}))
    if url.startswith(HUB + "/api/v1/handoff/login/local?") and st == 200:
        screens.append("아이디 · 비밀번호")
        st, url, body = local_password(url)
    if not url.startswith(redirect_uri):
        return None, verifier, nonce, screens, f"{st} {url.split('?')[0]}{('#' + url.split('#')[1]) if '#' in url else ''}"
    got = urllib.parse.parse_qs(urllib.parse.urlsplit(url).query)
    if got.get("state", [""])[0] != state:
        return None, verifier, nonce, screens, "state 가 다르다"
    return got.get("code", [""])[0] or None, verifier, nonce, screens, url.split("?")[0]


def exchange(client_id: str, client_secret: str, redirect_uri: str, code: str, verifier: str):
    st, _, body = call("POST", disc["token_endpoint"],
                       form({"grant_type": "authorization_code", "code": code, "redirect_uri": redirect_uri, "code_verifier": verifier}),
                       {"Content-Type": "application/x-www-form-urlencoded", "Authorization": basic(client_id, client_secret)}, use_cookies=False)
    try:
        return st, json.loads(body or b"{}")
    except ValueError:
        return st, {}


def userinfo(access_token: str) -> int:
    return call("GET", disc["userinfo_endpoint"], headers={"Authorization": "Bearer " + access_token}, use_cookies=False)[0]


def check_logout_token(tok: str, jwks: dict, aud: str, sid: str) -> tuple[bool, str]:
    header, claims = jwt_part(tok, 0), jwt_part(tok, 1)
    auds = claims.get("aud") if isinstance(claims.get("aud"), list) else [claims.get("aud")]
    checks = {
        "서명": rs256_ok(tok, jwks),
        "typ": header.get("typ") == "logout+jwt",
        "iss": claims.get("iss") == disc.get("issuer"),
        "aud": aud in auds,
        "sid": claims.get("sid") == sid,
        "events": LOGOUT_EVENT in (claims.get("events") or {}),
        "nonce 없음": "nonce" not in claims,
        "jti": bool(claims.get("jti")),
    }
    bad = [k for k, v in checks.items() if not v]
    return not bad, "이상: " + ", ".join(bad) if bad else "서명 · typ · iss · aud · sid · events · jti"


def main() -> int:
    if not CLIENT_SECRET:
        print("OIDC_CLIENT_SECRET 이 필요하다", file=sys.stderr)
        return 2
    if PROVIDER == "LOCAL_PASSWORD" and not (USER and PASSWORD):
        print("LOGIN_PROVIDER=LOCAL_PASSWORD 면 OIDC_USER · OIDC_PASSWORD 가 필요하다", file=sys.stderr)
        return 2
    print(f"SLO 프로브 — gate={GATE} hub={HUB} RP1={CLIENT_ID} RP2={CLIENT_ID_2 or '(없음)'} 인증 수단={PROVIDER}")
    global disc
    st, _, body = call("GET", GATE + "/.well-known/openid-configuration", use_cookies=False)
    try:
        disc = json.loads(body)
    except ValueError:
        disc = {}
    if not step("Discovery (자체 발급 엔진)", st == 200 and disc.get("issuer") == GATE and disc.get("backchannel_logout_supported") is True,
                f"issuer={disc.get('issuer')}" if disc else f"HTTP {st}"):
        return 1
    jwks = json.loads(call("GET", disc["jwks_uri"], use_cookies=False)[2] or b"{}")
    start_receiver()

    # ② ③ RP1
    code, verifier, nonce, screens, where = authorize(CLIENT_ID, REDIRECT_URI)
    if not step("RP1 로그인 → code", bool(code), f"화면: {' → '.join(screens) or '없음'}" if code else f"멈춘 곳: {where}"):
        return 1
    st, tok1 = exchange(CLIENT_ID, CLIENT_SECRET, REDIRECT_URI, code, verifier)
    id1 = tok1.get("id_token", "")
    c1 = jwt_part(id1, 1)
    auds = c1.get("aud") if isinstance(c1.get("aud"), list) else [c1.get("aud")]
    if not step("RP1 토큰 교환", st == 200 and rs256_ok(id1, jwks) and c1.get("iss") == disc["issuer"] and CLIENT_ID in auds
                and c1.get("nonce") == nonce and bool(c1.get("sid")),
                "ID 토큰의 서명 · iss · aud · nonce · sid" if st == 200 else f"HTTP {st} {tok1.get('error', '')}"):
        return 1
    sid = c1["sid"]
    step("RP1 userinfo", userinfo(tok1.get("access_token", "")) == 200)

    # ③′ RP2 — 같은 브라우저
    tok2: dict = {}
    if CLIENT_ID_2:
        code2, verifier2, _, screens2, where2 = authorize(CLIENT_ID_2, REDIRECT_URI_2)
        if step("RP2 SSO → code (화면 없이)", bool(code2) and not screens2, "" if code2 and not screens2 else f"화면: {screens2} 멈춘 곳: {where2}") and code2:
            st, tok2 = exchange(CLIENT_ID_2, CLIENT_SECRET_2, REDIRECT_URI_2, code2, verifier2)
            c2 = jwt_part(tok2.get("id_token", ""), 1)
            step("RP2 토큰 교환 — 같은 sid", st == 200 and c2.get("sid") == sid and rs256_ok(tok2.get("id_token", ""), jwks),
                 "" if st == 200 else f"HTTP {st} {tok2.get('error', '')}")

    # ④ RP1 이 로그아웃을 시작한다
    q = {"id_token_hint": id1, "state": "slo-probe"}
    if POST_LOGOUT:
        q["post_logout_redirect_uri"] = POST_LOGOUT
    st, url, body = browse(disc["end_session_endpoint"] + "?" + urllib.parse.urlencode(q))
    if POST_LOGOUT:
        step("RP1 로그아웃 → post_logout_redirect_uri", url.startswith(POST_LOGOUT) and "state=slo-probe" in url, "" if url.startswith(POST_LOGOUT) else f"멈춘 곳: {st} {url.split('?')[0]}")
    else:
        step("RP1 로그아웃 → hub 의 화면", st == 200 and url.startswith(HUB + "/"), f"{st} {url.split('?')[0]}")

    # ⑤ 다른 RP 가 통지를 받는가
    if CLIENT_ID_2:
        got = wait_for(BC_PATH_2, BC_WAIT)
        if step("RP2 가 logout_token 을 받았다", got is not None, f"{BC_WAIT:.0f}초 안" if got else f"{BC_WAIT:.0f}초 동안 오지 않았다 — backchannelLogoutUri · gate 의 allow-private-hosts 를 본다"):
            ok, detail = check_logout_token(got["token"], jwks, CLIENT_ID_2, sid)
            step("RP2 의 logout_token", ok, detail)
        got1 = wait_for(BC_PATH, 3)
        print(f"  [참고] 로그아웃을 시작한 RP1 에는 {'왔다' if got1 else '오지 않았다'}")
    else:
        print("  [건너뜀] RP2 가 없다 — Back-Channel 수신은 보지 않는다")

    # ⑥ 옛 토큰
    def dead(access_token: str) -> bool:
        for _ in range(15):
            if userinfo(access_token) == 401:
                return True
            time.sleep(1)
        return False
    step("RP1 의 옛 access token 은 401", dead(tok1.get("access_token", "")))
    if tok2:
        step("RP2 의 옛 access token 은 401", dead(tok2.get("access_token", "")))
        if tok2.get("refresh_token"):
            st, _, body = call("POST", disc["token_endpoint"], form({"grant_type": "refresh_token", "refresh_token": tok2["refresh_token"]}),
                               {"Content-Type": "application/x-www-form-urlencoded", "Authorization": basic(CLIENT_ID_2, CLIENT_SECRET_2)}, use_cookies=False)
            try:
                error = json.loads(body or b"{}").get("error", "")
            except ValueError:
                error = ""
            step("RP2 의 refresh token 은 invalid_grant", st == 400 and error == "invalid_grant", f"HTTP {st} {error}")

    failed = [n for n, ok, _ in results if not ok]
    print(f"결과: {len(results) - len(failed)}/{len(results)} 통과" + (f" — 실패: {', '.join(failed)}" if failed else ""))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
