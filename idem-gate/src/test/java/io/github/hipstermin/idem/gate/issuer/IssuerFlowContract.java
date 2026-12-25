package io.github.hipstermin.idem.gate.issuer;

import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.ISSUER;
import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.enc;
import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.jwtClaims;
import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.jwtHeader;
import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.post;
import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.s256;
import static io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.secretHash;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Browser;
import io.github.hipstermin.idem.gate.issuer.IssuerFlowSupport.Resp;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import io.github.hipstermin.idem.gate.issuer.hub.LoginStart;
import io.github.hipstermin.idem.gate.issuer.hub.LogoutStart;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 발급 엔진의 약속 — <b>실제 HTTP</b> 로 한 걸음씩 간다(리다이렉트를 따라가지 않는다). hub 는 대역({@link HubStub})이고 테스트가 hub 노릇을 한다.
 * 같은 테스트를 DB 없는 작은 구성({@code IssuerFlowTest} — PR 게이트)과 gate 전체 + 실제 PostgreSQL({@code IssuerFlowPostgresIntegrationTest})에 돌린다.
 */
abstract class IssuerFlowContract {

    static final String RP_A = "https://rp-a.example.org/callback";
    static final String RP_B = "https://rp-b.example.org/cb?tenant=b";       // 등록된 주소에 이미 매개변수가 있는 경우
    /** svc-a 가 로그아웃 뒤 돌아갈 곳 — 등록된 주소에 이미 매개변수가 있다 */
    static final String AFTER_A = "https://rp-a.example.org/logged-out?from=idem";
    static final String SECRET_A = "secret-a-0123456789abcdef0123456789abcdef";
    static final String SECRET_B = "secret-b-0123456789abcdef0123456789abcdef";
    static final String VERIFIER = "verifier-0123456789-0123456789-0123456789-01";

    /** {@code http://localhost:포트} */
    abstract String base();

    abstract HubStub hub();

    /** 저장된 인가 상태 전부를 글자로. */
    abstract String storedAuthorizations();

    /** 이 테스트가 도는 동안 만들어진 HTTP 세션의 수. */
    abstract int httpSessionsCreated();

    /** 이 구성의 내부 서명 비밀({@code idem.gate.hub.internal-sig-secret}) — hub 노릇을 하는 테스트가 통지에 서명한다. */
    abstract String sigSecret();

    /** 지금까지 감사에 적힌 사건 — 밀린 것이 다 닿은 뒤의 것이다. 순서는 정해져 있지 않다. */
    abstract List<IssuerAuditEvent> audited();

    /** 감사에 적힌 것을 잊는다(밀린 것이 닿기를 기다린 뒤). */
    abstract void forgetAudited();

    /** svc-a 가 세션 종료를 받는 경로(Back-Channel Logout) — 테스트마다 다르다. svc-b 는 받을 주소가 없다. */
    String rpALogoutPath;

    @BeforeEach
    void registerClients() {
        forgetAudited();
        hub().reset();
        rpALogoutPath = "/rp-a/backchannel-logout/" + java.util.UUID.randomUUID();
        hub().clients.put("svc-a", new OidcClient("svc-a", true, List.of(secretHash(SECRET_A)), Set.of(RP_A), OidcClient.BASIC,
                IssuerFlowSupport.INBOX.url(rpALogoutPath), Set.of(AFTER_A)));
        hub().clients.put("svc-b", new OidcClient("svc-b", true, List.of(secretHash(SECRET_B)), Set.of(RP_B), OidcClient.POST));
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────

    static UserLogin kim(String service, String sid) {
        return new UserLogin("user-kim", "pairwise-kim-" + service, service, "L2", "LOCAL_PASSWORD", Instant.now().minusSeconds(20), sid);
    }

    static String authorizeUrl(String clientId, String redirectUri, String state, String... extra) {
        StringBuilder url = new StringBuilder("/oauth2/authorize?response_type=code&client_id=").append(enc(clientId))
                .append("&redirect_uri=").append(enc(redirectUri)).append("&scope=openid%20profile&state=").append(enc(state))
                .append("&code_challenge=").append(s256(VERIFIER)).append("&code_challenge_method=S256");
        for (String pair : extra) url.append('&').append(pair);
        return url.toString();
    }

    /** 인가 요청을 보내 hub 로 가는 응답을 받는다. 그 응답의 {@code oidc_tx} 가 이 왕복의 id 다. */
    static String startLogin(Browser browser, String authorizeUrl) throws Exception {
        Resp toHub = browser.get(authorizeUrl);
        assertThat(toHub.status()).as("hub 로: %s", toHub.body()).isEqualTo(302);
        assertThat(toHub.location()).startsWith(HubStub.LOGIN_FRONT);
        return toHub.query().get("oidc_tx");
    }

    /** hub 가 로그인을 마치고 브라우저를 돌려보낸다 → 콜백 → 다시 인가 요청. 마지막 응답(RP 로 가는 것)을 준다. */
    Resp finishLogin(Browser browser, String tx, LoginOutcome outcome) throws Exception {
        Resp back = browser.get("/oidc/login/callback?tx=" + enc(tx) + "&code=" + enc(hub().finish(tx, outcome)));
        assertThat(back.status()).isEqualTo(302);
        assertThat(back.location()).startsWith(ISSUER + "/oauth2/authorize?");
        return browser.get(back.location());
    }

    Resp signIn(Browser browser, String authorizeUrl, LoginOutcome outcome) throws Exception {
        return finishLogin(browser, startLogin(browser, authorizeUrl), outcome);
    }

    Resp exchange(String clientId, String secret, String code, String redirectUri) throws Exception {
        return post(base(), "/oauth2/token", clientId, secret, Map.of("grant_type", "authorization_code", "code", code,
                "redirect_uri", redirectUri, "code_verifier", VERIFIER));
    }

    Resp refresh(String refreshToken) throws Exception {
        return post(base(), "/oauth2/token", "svc-a", SECRET_A, Map.of("grant_type", "refresh_token", "refresh_token", refreshToken));
    }

    /** svc-a 로 로그인해 토큰까지 받는다. */
    Map<String, Object> tokensForA(String sid) throws Exception {
        Resp toRp = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, "st", "nonce=n-1"), LoginOutcome.success(kim("svc-a", sid)));
        assertThat(toRp.query()).containsKey("code");
        Resp tokens = exchange("svc-a", SECRET_A, toRp.query().get("code"), RP_A);
        assertThat(tokens.status()).as(tokens.body()).isEqualTo(200);
        return tokens.json();
    }

    // ── 문서와 약속 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("Discovery 문서는 우리가 하는 것 그대로다 — 하나라도 더 있거나 덜 있으면 실패한다")
    void discoveryDocumentIsExactlyWhatWeOffer() throws Exception {
        Resp discovery = IssuerFlowSupport.get(base(), "/.well-known/openid-configuration", null);

        assertThat(discovery.status()).isEqualTo(200);
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("issuer", ISSUER);
        expected.put("authorization_endpoint", ISSUER + "/oauth2/authorize");
        expected.put("token_endpoint", ISSUER + "/oauth2/token");
        expected.put("jwks_uri", ISSUER + "/oauth2/jwks");
        expected.put("userinfo_endpoint", ISSUER + "/userinfo");
        expected.put("introspection_endpoint", ISSUER + "/oauth2/introspect");
        expected.put("revocation_endpoint", ISSUER + "/oauth2/revoke");
        expected.put("end_session_endpoint", ISSUER + "/connect/logout");
        expected.put("response_types_supported", List.of("code"));
        expected.put("response_modes_supported", List.of("query"));
        expected.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        expected.put("code_challenge_methods_supported", List.of("S256"));
        expected.put("token_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
        expected.put("introspection_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
        expected.put("revocation_endpoint_auth_methods_supported", List.of("client_secret_basic", "client_secret_post"));
        expected.put("id_token_signing_alg_values_supported", List.of("RS256"));
        expected.put("subject_types_supported", List.of("pairwise", "public"));
        expected.put("scopes_supported", List.of("openid", "profile"));
        expected.put("claims_supported", List.of("sub", "iss", "aud", "exp", "iat", "auth_time", "nonce", "acr", "amr", "azp", "sid", "idem_service"));
        expected.put("backchannel_logout_supported", true);
        expected.put("backchannel_logout_session_supported", true);
        expected.put("request_parameter_supported", false);
        expected.put("request_uri_parameter_supported", false);
        expected.put("claims_parameter_supported", false);
        assertThat(discovery.json()).isEqualTo(expected);
    }

    @Test
    @DisplayName("문서에 없는 것은 실제로도 안 된다 — client_credentials · private_key_jwt · RFC 8414 메타데이터 · implicit")
    void whatIsNotInTheDocumentIsRejected() throws Exception {
        Resp machine = post(base(), "/oauth2/token", "svc-a", SECRET_A, Map.of("grant_type", "client_credentials"));
        assertThat(machine.status()).isEqualTo(400);
        assertThat(machine.json()).containsEntry("error", "unsupported_grant_type");

        Resp assertion = post(base(), "/oauth2/token", null, null, Map.of("grant_type", "refresh_token", "refresh_token", "x",
                "client_id", "svc-a", "client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer", "client_assertion", "a.b.c"));
        assertThat(assertion.status()).isEqualTo(401);

        Resp publicClient = post(base(), "/oauth2/token", null, null, Map.of("grant_type", "authorization_code", "code", "x",
                "client_id", "svc-a", "code_verifier", VERIFIER));
        assertThat(publicClient.status()).isEqualTo(401);                   // secret 없는 client 는 없다

        assertThat(IssuerFlowSupport.get(base(), "/.well-known/oauth-authorization-server", null).status()).isEqualTo(404);

        Resp implicit = new Browser(base()).get(authorizeUrl("svc-a", RP_A, "st").replace("response_type=code", "response_type=token"));
        assertThat(implicit.status()).isEqualTo(400);
        assertThat(implicit.location()).isNull();
        assertThat(hub().starts).isEmpty();
    }

    @Test
    @DisplayName("잘못된 인가 요청은 hub 에 가지 않고 오류로 RP 에 돌아간다 — openid 없음 · PKCE 없음/plain · request 객체 · form_post · nonce 두 번 · max_age · prompt")
    void malformedRequestsGoBackToTheRpWithoutReachingHub() throws Exception {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put(authorizeUrl("svc-a", RP_A, "st").replace("scope=openid%20profile", "scope=profile"), "invalid_scope");
        cases.put(authorizeUrl("svc-a", RP_A, "st").replace("&code_challenge=" + s256(VERIFIER), ""), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st").replace("code_challenge_method=S256", "code_challenge_method=plain"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "request=eyJhbGciOiJub25lIn0.e30."), "request_not_supported");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "response_mode=form_post"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "nonce=a", "nonce=b"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "nonce=" + "n".repeat(513)), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "nonce=a%00b"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "max_age=soon"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "prompt=weird"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st", "prompt=none%20login"), "invalid_request");
        cases.put(authorizeUrl("svc-a", RP_A, "st").replace("scope=openid%20profile", "scope=openid%20email"), "invalid_scope");

        for (Map.Entry<String, String> c : cases.entrySet()) {
            Resp response = new Browser(base()).get(c.getKey());
            assertThat(response.status()).as(c.getKey()).isEqualTo(302);
            assertThat(response.location()).as(c.getKey()).startsWith(RP_A + "?");
            assertThat(response.query()).as(c.getKey()).containsEntry("error", c.getValue()).containsEntry("state", "st").doesNotContainKey("code");
            assertThat(response.setCookies()).as(c.getKey()).isEmpty();
        }
        assertThat(hub().starts).isEmpty();
    }

    @Test
    @DisplayName("모르는 client 와 등록되지 않은 redirect_uri 는 400 이다 — 어디로도 돌려보내지 않고, hub 에도 가지 않는다")
    void unknownClientOrRedirectUriNeverLeavesGate() throws Exception {
        hub().clients.put("svc-off", new OidcClient("svc-off", false, List.of(secretHash("x")), Set.of(RP_A), OidcClient.BASIC));
        for (String url : List.of(authorizeUrl("no-such-client", RP_A, "st"), authorizeUrl("svc-off", RP_A, "st"),
                authorizeUrl("svc-a", "https://evil.example.org/callback", "st"), authorizeUrl("svc-a", RP_A + "/more", "st"),
                authorizeUrl("svc-a", RP_B, "st"))) {
            Resp response = new Browser(base()).get(url);
            assertThat(response.status()).as(url).isEqualTo(400);
            assertThat(response.location()).as(url).isNull();
            assertThat(response.setCookies()).as(url).isEmpty();
        }
        assertThat(hub().starts).isEmpty();
    }

    // ── 끝-끝 ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("인가 코드 + PKCE 끝-끝 — hub 왕복, 토큰, JWKS 로 서명 검증, userinfo, refresh 회전, introspect, revoke. gate 는 세션을 만들지 않고 토큰을 저장하지 않는다")
    @SuppressWarnings("unchecked")
    void codeFlowEndToEnd() throws Exception {
        int sessionsBefore = httpSessionsCreated();
        Browser browser = new Browser(base());
        UserLogin login = kim("svc-a", "sid-1");

        // ① 인가 요청 → hub 로. 이 브라우저에 왕복 쿠키 하나
        Resp toHub = browser.get(authorizeUrl("svc-a", RP_A, "st-1", "nonce=n-1"));
        assertThat(toHub.status()).isEqualTo(302);
        assertThat(toHub.location()).startsWith(HubStub.LOGIN_FRONT);
        String tx = toHub.query().get("oidc_tx");
        assertThat(toHub.setCookies()).singleElement().satisfies(cookie -> assertThat(cookie)
                .startsWith("__Host-idem_oidc_tx_" + tx + "=").contains("HttpOnly").contains("Secure").contains("SameSite=Lax")
                .contains("Path=/").contains("Max-Age=600").doesNotContain("Domain"));
        assertThat(hub().starts).singleElement().isEqualTo(new LoginStart(tx, "svc-a", Set.of(), null, List.of()));

        // ② hub 가 로그인을 마쳤다 → 콜백 → 인가 요청으로 → RP 로(코드)
        Resp toRp = finishLogin(browser, tx, LoginOutcome.success(login));
        assertThat(toRp.status()).isEqualTo(302);
        assertThat(toRp.location()).startsWith(RP_A + "?");
        assertThat(toRp.query()).containsOnlyKeys("code", "state").containsEntry("state", "st-1");
        assertThat(browser.cookies).isEmpty();                              // 쓴 왕복의 쿠키는 치운다

        // ③ 토큰
        Resp tokenResponse = exchange("svc-a", SECRET_A, toRp.query().get("code"), RP_A);
        assertThat(tokenResponse.status()).as(tokenResponse.body()).isEqualTo(200);
        Map<String, Object> tokens = tokenResponse.json();
        assertThat(tokens).containsOnlyKeys("access_token", "refresh_token", "id_token", "token_type", "expires_in", "scope")
                .containsEntry("token_type", "Bearer").containsEntry("scope", "openid profile");
        String access = (String) tokens.get("access_token");
        String refresh = (String) tokens.get("refresh_token");
        String idToken = (String) tokens.get("id_token");

        // ④ ID 토큰 — JWKS 의 공개키로 검증된다. JWKS 에 개인키 성분은 없다
        Map<String, Object> jwks = IssuerFlowSupport.get(base(), "/oauth2/jwks", null).json();
        for (Map<String, Object> key : (List<Map<String, Object>>) jwks.get("keys")) {
            assertThat(key).containsKeys("kid", "n", "e").doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");
        }
        assertThat(jwtHeader(idToken)).containsEntry("alg", "RS256");
        assertThat(IssuerFlowSupport.verifiedByJwks(idToken, jwks)).isTrue();
        assertThat(IssuerFlowSupport.verifiedByJwks(access, jwks)).isTrue();
        Map<String, Object> id = jwtClaims(idToken);
        assertThat(id).containsEntry("iss", ISSUER).containsEntry("sub", login.subject()).containsEntry("aud", List.of("svc-a"))
                .containsEntry("azp", "svc-a").containsEntry("nonce", "n-1").containsEntry("sid", "sid-1").containsEntry("acr", "L2")
                .containsEntry("amr", List.of("LOCAL_PASSWORD")).containsEntry("idem_service", "svc-a");
        assertThat(((Number) id.get("auth_time")).longValue()).isEqualTo(login.authTime().getEpochSecond());
        assertThat(((Number) id.get("exp")).longValue() - ((Number) id.get("iat")).longValue()).isEqualTo(1800);
        assertThat(id).doesNotContainKey("idem_user_id");                    // 플랫폼 ID 는 토큰에 싣지 않는다
        Map<String, Object> at = jwtClaims(access);
        assertThat(at).containsEntry("iss", ISSUER).containsEntry("sub", login.subject()).containsEntry("aud", List.of("svc-a"))
                .containsEntry("sid", "sid-1").containsEntry("idem_service", "svc-a");
        assertThat(((Number) at.get("exp")).longValue() - ((Number) at.get("iat")).longValue()).isEqualTo(300);

        // ⑤ userinfo — hub 에 다시 물은 값. hub 의 답이 sub 를 덮어쓰지 못한다
        Resp userInfo = IssuerFlowSupport.get(base(), "/userinfo", access);
        assertThat(userInfo.status()).as(userInfo.body()).isEqualTo(200);
        assertThat(userInfo.json()).containsEntry("sub", login.subject()).containsEntry("idem_service", "svc-a")
                .containsEntry("idem_user_id", "user-kim").containsEntry("idem_roles", List.of("USER"));
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", null).status()).isEqualTo(401);
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", idToken).status()).isEqualTo(401);      // ID 토큰은 액세스 토큰이 아니다

        // ⑥ refresh — 토큰이 바뀌고 sid · auth_time 이 이어진다(물러난 토큰이 다시 오는 경우는 따로 본다)
        Resp refreshed = refresh(refresh);
        assertThat(refreshed.status()).as(refreshed.body()).isEqualTo(200);
        String refresh2 = (String) refreshed.json().get("refresh_token");
        String access2 = (String) refreshed.json().get("access_token");
        assertThat(refresh2).isNotEqualTo(refresh);
        assertThat(jwtClaims((String) refreshed.json().get("id_token"))).containsEntry("sid", "sid-1").containsEntry("auth_time", id.get("auth_time"))
                .containsEntry("sub", login.subject());

        // ⑦ introspect · revoke
        Resp active = post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", access2));
        assertThat(active.json()).containsEntry("active", true).containsEntry("sub", login.subject()).containsEntry("client_id", "svc-a");
        assertThat(post(base(), "/oauth2/revoke", "svc-a", SECRET_A, Map.of("token", refresh2)).status()).isEqualTo(200);
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", access2)).json()).isEqualTo(Map.of("active", false));
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", access2).status()).isEqualTo(401);
        assertThat(refresh(refresh2).status()).isEqualTo(400);

        // ⑧ 쉬는 데이터에 토큰 글자가 없다. HTTP 세션도 만들지 않았다
        assertThat(storedAuthorizations()).doesNotContain(toRp.query().get("code"), access, refresh, idToken, access2, refresh2);
        assertThat(httpSessionsCreated()).isEqualTo(sessionsBefore);
        for (Resp response : List.of(toHub, toRp, tokenResponse, userInfo, refreshed)) {
            assertThat(String.join(";", response.setCookies())).doesNotContainIgnoringCase("JSESSIONID");
        }
    }

    @Test
    @DisplayName("인가 요청은 POST(폼)로도 온다 — hub 를 다녀온 뒤에는 같은 매개변수의 GET 으로 이어진다")
    void postedAuthorizationRequest() throws Exception {
        Browser browser = new Browser(base());
        String url = authorizeUrl("svc-a", RP_A, "st-post", "nonce=n-post");

        Resp toHub = browser.postForm("/oauth2/authorize", url.substring(url.indexOf('?') + 1));
        assertThat(toHub.status()).as(toHub.body()).isEqualTo(302);
        assertThat(toHub.location()).startsWith(HubStub.LOGIN_FRONT);
        Resp toRp = finishLogin(browser, toHub.query().get("oidc_tx"), LoginOutcome.success(kim("svc-a", "sid-1")));

        assertThat(toRp.query()).containsKey("code").containsEntry("state", "st-post");
        Resp tokens = exchange("svc-a", SECRET_A, toRp.query().get("code"), RP_A);
        assertThat(jwtClaims((String) tokens.json().get("id_token"))).containsEntry("nonce", "n-post");
    }

    @Test
    @DisplayName("PKCE 를 끈 서비스 — code_challenge 없는 인가 코드 흐름이 끝까지 돈다. 그 서비스에서도 보낸 PKCE 는 검증하고, challenge 없는 verifier 와 plain 은 받지 않는다")
    void pkceCanBeTurnedOffPerService() throws Exception {
        hub().clients.put("svc-nopkce", new OidcClient("svc-nopkce", true, List.of(secretHash(SECRET_A)), Set.of(RP_A), OidcClient.BASIC,
                null, Set.of(), false));
        String withPkce = authorizeUrl("svc-nopkce", RP_A, "st", "nonce=n-1");
        String noPkce = withPkce.replace("&code_challenge=" + s256(VERIFIER) + "&code_challenge_method=S256", "");
        assertThat(noPkce).doesNotContain("code_challenge");
        String wrong = "wrong-verifier-0123456789-0123456789-012345678";

        // ① PKCE 없이 — 인가 요청이 hub 로 가고, verifier 없는 코드 교환이 토큰을 준다
        String code = signIn(new Browser(base()), noPkce, LoginOutcome.success(kim("svc-nopkce", "sid-np-1"))).query().get("code");
        assertThat(code).isNotBlank();
        Resp tokens = post(base(), "/oauth2/token", "svc-nopkce", SECRET_A, Map.of("grant_type", "authorization_code", "code", code,
                "redirect_uri", RP_A));
        assertThat(tokens.status()).as(tokens.body()).isEqualTo(200);
        assertThat(tokens.json()).containsKeys("id_token", "access_token", "refresh_token");

        // ② challenge 없이 받은 코드에 verifier 를 붙이면 거절한다 — verifier 를 보내는 RP 가 PKCE 없는 흐름을 모르고 타지 않게
        code = signIn(new Browser(base()), noPkce, LoginOutcome.success(kim("svc-nopkce", "sid-np-2"))).query().get("code");
        Resp verifierOnly = exchange("svc-nopkce", SECRET_A, code, RP_A);
        assertThat(verifierOnly.status()).as(verifierOnly.body()).isEqualTo(400);
        assertThat(verifierOnly.json()).containsEntry("error", "invalid_grant");

        // ③ 끈 서비스에서도 RP 가 PKCE 를 보냈으면 그대로 검증한다 — verifier 가 없거나 틀리면 거절, 맞으면 토큰
        code = signIn(new Browser(base()), withPkce, LoginOutcome.success(kim("svc-nopkce", "sid-np-3"))).query().get("code");
        Resp missing = post(base(), "/oauth2/token", "svc-nopkce", SECRET_A, Map.of("grant_type", "authorization_code", "code", code,
                "redirect_uri", RP_A));
        assertThat(missing.status()).as(missing.body()).isEqualTo(400);
        assertThat(missing.json()).containsEntry("error", "invalid_grant");
        Resp wrongVerifier = post(base(), "/oauth2/token", "svc-nopkce", SECRET_A, Map.of("grant_type", "authorization_code", "code", code,
                "redirect_uri", RP_A, "code_verifier", wrong));
        assertThat(wrongVerifier.status()).isEqualTo(400);
        assertThat(wrongVerifier.json()).containsEntry("error", "invalid_grant");
        Resp right = exchange("svc-nopkce", SECRET_A, code, RP_A);
        assertThat(right.status()).as(right.body()).isEqualTo(200);

        // ④ plain 은 끈 서비스에서도 받지 않는다 — hub 에 가지 않고 RP 로 오류가 돌아간다
        int starts = hub().starts.size();
        Resp plain = new Browser(base()).get(withPkce.replace("code_challenge_method=S256", "code_challenge_method=plain"));
        assertThat(plain.status()).isEqualTo(302);
        assertThat(plain.location()).startsWith(RP_A + "?");
        assertThat(plain.query()).containsEntry("error", "invalid_request").doesNotContainKey("code");
        assertThat(hub().starts).hasSize(starts);

        // ⑤ 끄지 않은 서비스는 그대로다 — PKCE 없는 요청은 hub 에 가지 않는다
        Resp required = new Browser(base()).get(authorizeUrl("svc-a", RP_A, "st")
                .replace("&code_challenge=" + s256(VERIFIER) + "&code_challenge_method=S256", ""));
        assertThat(required.query()).containsEntry("error", "invalid_request").doesNotContainKey("code");
        assertThat(hub().starts).hasSize(starts);
    }

    @Test
    @DisplayName("쓴 코드는 다시 못 쓴다. 틀린 verifier · 다른 redirect_uri 로도 못 바꾼다")
    void codeIsSingleUseAndBoundToPkceAndRedirectUri() throws Exception {
        Browser browser = new Browser(base());
        String code1 = signIn(browser, authorizeUrl("svc-a", RP_A, "st"), LoginOutcome.success(kim("svc-a", "sid-1"))).query().get("code");
        Resp wrongVerifier = post(base(), "/oauth2/token", "svc-a", SECRET_A, Map.of("grant_type", "authorization_code", "code", code1,
                "redirect_uri", RP_A, "code_verifier", "wrong-verifier-0123456789-0123456789-012345678"));
        assertThat(wrongVerifier.status()).isEqualTo(400);
        assertThat(wrongVerifier.json()).containsEntry("error", "invalid_grant");
        Resp otherRedirect = exchange("svc-a", SECRET_A, code1, RP_A + "/other");
        assertThat(otherRedirect.json()).containsEntry("error", "invalid_grant");

        Resp first = exchange("svc-a", SECRET_A, code1, RP_A);
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        Resp again = exchange("svc-a", SECRET_A, code1, RP_A);
        assertThat(again.status()).isEqualTo(400);
        assertThat(again.json()).containsEntry("error", "invalid_grant");
        // 코드가 두 번 쓰였다 — 그 코드로 나간 토큰은 폐기된다
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) first.json().get("access_token"))).json())
                .isEqualTo(Map.of("active", false));
    }

    // ── hub 의 판정 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("hub 가 거절하면 코드 없이 그 오류가 RP 에 간다 — error_description 의 첫 낱말이 Idem 오류 코드다. 모르는 오류 코드는 server_error 로")
    void hubDenialGoesToTheRpWithoutACode() throws Exception {
        String storedBefore = storedAuthorizations();
        Resp denied = signIn(new Browser(base()), authorizeUrl("svc-b", RP_B, "st 2", "nonce=n"),
                LoginOutcome.error("access_denied", "E-HUB-120 인증 수준이 모자란다"));
        assertThat(denied.status()).isEqualTo(302);
        assertThat(denied.location()).startsWith(RP_B + "&");               // 등록된 주소의 매개변수는 그대로, 뒤에 붙인다
        assertThat(denied.query()).containsOnlyKeys("tenant", "error", "error_description", "state").containsEntry("tenant", "b")
                .containsEntry("error", "access_denied").containsEntry("error_description", "E-HUB-120 인증 수준이 모자란다")
                .containsEntry("state", "st 2");

        Resp odd = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, "st"), LoginOutcome.error("made_up_by_hub", "E-HUB-199 x"));
        assertThat(odd.query()).containsEntry("error", "server_error").doesNotContainKey("code");
        assertThat(storedAuthorizations()).isEqualTo(storedBefore);          // 인가 상태가 생기지 않았다
    }

    @Test
    @DisplayName("prompt=none · max_age · acr_values 는 hub 에 넘긴다 — 세션은 hub 가 안다. 세션이 없으면 login_required, 있으면 코드")
    void promptNoneAndMaxAgeAreDecidedByHub() throws Exception {
        Browser browser = new Browser(base());
        String tx = startLogin(browser, authorizeUrl("svc-a", RP_A, "st", "prompt=none", "max_age=300", "acr_values=L2%20L3"));
        assertThat(hub().starts).singleElement().isEqualTo(new LoginStart(tx, "svc-a", Set.of("none"), 300L, List.of("L2", "L3")));

        Resp noSession = finishLogin(browser, tx, LoginOutcome.error("login_required", "E-HUB-130 세션이 없다"));
        assertThat(noSession.query()).containsEntry("error", "login_required").containsEntry("state", "st").doesNotContainKey("code");

        Resp withSession = signIn(browser, authorizeUrl("svc-a", RP_A, "st", "prompt=none"), LoginOutcome.success(kim("svc-a", "sid-1")));
        assertThat(withSession.query()).containsKey("code").doesNotContainKey("error");

        // acr_values 는 선호 순이다 — 앞의 16개만 넘긴다(hub 가 받는 수. 더 넘기면 등록이 거절된다). 같은 값은 한 번만
        hub().starts.clear();
        List<String> many = new ArrayList<>();
        for (int i = 1; i <= 20; i++) many.add("urn:acr:" + i);
        startLogin(new Browser(base()), authorizeUrl("svc-a", RP_A, "st", "acr_values=" + enc("L3 L3 " + String.join(" ", many))));
        List<String> passed = new ArrayList<>(List.of("L3"));
        passed.addAll(many.subList(0, 15));
        assertThat(hub().starts).singleElement().extracting(LoginStart::acrValues).isEqualTo(passed);
    }

    @Test
    @DisplayName("로그인 결과는 그 브라우저의, 그 요청에, 그 서비스에만, 한 번만 쓰인다")
    void loginResultIsBoundToBrowserRequestServiceAndUsedOnce() throws Exception {
        String url = authorizeUrl("svc-a", RP_A, "st-1");

        // 다른 브라우저가 콜백을 받는다(주소를 가로챘다) — 쿠키가 없다
        Browser victim = new Browser(base());
        String tx = startLogin(victim, url);
        String code = hub().finish(tx, LoginOutcome.success(kim("svc-a", "sid-1")));
        assertThat(new Browser(base()).get("/oidc/login/callback?tx=" + tx + "&code=" + code).status()).isEqualTo(400);
        // 쿠키 이름은 맞고 값이 다르다
        Browser forged = new Browser(base());
        forged.cookies.put("__Host-idem_oidc_tx_" + tx, "not-the-binding-value");
        assertThat(forged.get("/oidc/login/callback?tx=" + tx + "&code=" + code).status()).isEqualTo(400);
        assertThat(new Browser(base()).get("/oidc/login/callback?tx=no-such-tx&code=x").status()).isEqualTo(400);
        // 정작 그 브라우저는 된다(위의 실패가 왕복을 망가뜨리지 않았다)
        Resp back = victim.get("/oidc/login/callback?tx=" + tx + "&code=" + code);
        assertThat(back.status()).isEqualTo(302);

        // 돌아온 요청이 떠날 때의 요청과 다르면(state 를 바꿨다) 로그인 결과를 쓰지 않는다 — 다시 hub 로
        Resp changed = victim.get(back.location().replace("state=st-1", "state=st-2"));
        assertThat(changed.location()).startsWith(HubStub.LOGIN_FRONT);
        // 같은 요청은 코드를 받는다. 한 번만 — 같은 주소를 다시 열면 hub 로 간다
        Resp toRp = victim.get(back.location());
        assertThat(toRp.query()).containsKey("code").containsEntry("state", "st-1");
        assertThat(victim.get(back.location()).location()).startsWith(HubStub.LOGIN_FRONT);
        // 끝난 왕복의 콜백은 없다
        assertThat(victim.get("/oidc/login/callback?tx=" + tx + "&code=" + code).status()).isEqualTo(400);

        // 다른 서비스의 로그인 결과는 쓰지 않는다
        Resp wrongService = signIn(new Browser(base()), url, LoginOutcome.success(kim("svc-b", "sid-1")));
        assertThat(wrongService.query()).containsEntry("error", "access_denied").doesNotContainKey("code");
        // 주소로 온 오류 · 결과는 믿지 않는다 — 코드 없는 콜백은 400 이고(모르는 코드와 같다) 왕복은 그대로다.
        // 2.0 fix-9: 종전에는 그 로그인을 server_error 로 끝냈다 — 주소만 고친 요청이 진행 중인 로그인을 끝낼 수 있었다
        Browser noCode = new Browser(base());
        String tx2 = startLogin(noCode, url);
        Resp back2 = noCode.get("/oidc/login/callback?tx=" + tx2 + "&error=access_denied&error_description=" + enc("<script>x</script>"));
        assertThat(back2.status()).isEqualTo(400);
        assertThat(back2.location()).isNull();
        assertThat(noCode.get("/oidc/login/callback?tx=" + tx2 + "&code=").status()).isEqualTo(400);
        Resp result2 = finishLogin(noCode, tx2, LoginOutcome.success(kim("svc-a", "sid-2")));
        assertThat(result2.query()).as("진짜 코드를 든 콜백은 그 뒤에도 된다").containsKey("code").doesNotContainKey("error");
    }

    @Test
    @DisplayName("한 브라우저의 로그인 둘이 서로를 망가뜨리지 않는다(탭 둘) — 왕복마다 쿠키가 따로다. 다섯을 넘으면 오래된 것부터 버린다")
    void concurrentLoginsInOneBrowserDoNotCollide() throws Exception {
        Browser browser = new Browser(base());
        String txA = startLogin(browser, authorizeUrl("svc-a", RP_A, "st-a"));
        String txB = startLogin(browser, authorizeUrl("svc-b", RP_B, "st-b"));
        assertThat(browser.cookies).hasSize(2);

        Resp toB = finishLogin(browser, txB, LoginOutcome.success(kim("svc-b", "sid-1")));       // 나중 것부터 끝낸다
        Resp toA = finishLogin(browser, txA, LoginOutcome.success(kim("svc-a", "sid-1")));

        assertThat(toA.location()).startsWith(RP_A);
        assertThat(toB.location()).startsWith(RP_B);
        assertThat(jwtClaims((String) exchange("svc-a", SECRET_A, toA.query().get("code"), RP_A).json().get("id_token")))
                .containsEntry("sub", "pairwise-kim-svc-a").containsEntry("sid", "sid-1");
        Resp tokensB = post(base(), "/oauth2/token", null, null, Map.of("grant_type", "authorization_code", "code", toB.query().get("code"),
                "redirect_uri", RP_B, "code_verifier", VERIFIER, "client_id", "svc-b", "client_secret", SECRET_B));
        assertThat(jwtClaims((String) tokensB.json().get("id_token"))).containsEntry("sub", "pairwise-kim-svc-b").containsEntry("sid", "sid-1");
        assertThat(browser.cookies).isEmpty();

        // 끝내지 않은 왕복이 쌓이지 않는다
        String first = startLogin(browser, authorizeUrl("svc-a", RP_A, "st-0"));
        for (int i = 1; i < 8; i++) startLogin(browser, authorizeUrl("svc-a", RP_A, "st-" + i));
        assertThat(browser.cookies).hasSize(5);
        assertThat(browser.cookies).doesNotContainKey("__Host-idem_oidc_tx_" + first);
    }

    @Test
    @DisplayName("hub 가 모르는 코드로 온 콜백은 400 이고 왕복을 망가뜨리지 않는다 — 진짜 코드를 든 콜백은 그 뒤에도 된다")
    void unknownLoginCodeDoesNotSpoilTheRoundTrip() throws Exception {
        Browser browser = new Browser(base());
        String tx = startLogin(browser, authorizeUrl("svc-a", RP_A, "st-1"));
        String code = hub().finish(tx, LoginOutcome.success(kim("svc-a", "sid-1")));

        // 쿠키는 맞고(그 브라우저다) 코드만 지어냈다 — 몇 번을 해도 400 이고, RP 로 가는 것은 없다
        for (int i = 0; i < 2; i++) {
            Resp made = browser.get("/oidc/login/callback?tx=" + tx + "&code=made-up-" + i);
            assertThat(made.status()).isEqualTo(400);
            assertThat(made.location()).isNull();
        }
        // 진짜 코드는 그 뒤에도 된다 — 지어낸 코드가 왕복에 결과(거절)를 붙이지 못했다
        Resp back = browser.get("/oidc/login/callback?tx=" + tx + "&code=" + code);
        assertThat(back.status()).isEqualTo(302);
        assertThat(browser.get(back.location()).query()).containsKey("code").containsEntry("state", "st-1");
    }

    @Test
    @DisplayName("물러난 refresh 토큰이 다시 오면 invalid_grant 이고, 그 로그인의 토큰이 전부 끝난다(탈취 신호) — 지금의 refresh 토큰도 액세스 토큰도. "
            + "같은 세션의 다른 로그인은 그대로다")
    void reusedRefreshTokenEndsThatLogin() throws Exception {
        Map<String, Object> first = tokensForA("sid-1");
        Map<String, Object> other = tokensForA("sid-1");
        Resp rotated = refresh((String) first.get("refresh_token"));
        assertThat(rotated.status()).as(rotated.body()).isEqualTo(200);
        String refresh2 = (String) rotated.json().get("refresh_token");
        String access2 = (String) rotated.json().get("access_token");
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", access2).status()).isEqualTo(200);

        Resp reused = refresh((String) first.get("refresh_token"));
        assertThat(reused.status()).isEqualTo(400);
        assertThat(reused.json()).containsEntry("error", "invalid_grant");

        Resp afterReuse = refresh(refresh2);
        assertThat(afterReuse.status()).isEqualTo(400);
        assertThat(afterReuse.json()).containsEntry("error", "invalid_grant");
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", access2)).json()).isEqualTo(Map.of("active", false));
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", access2).status()).isEqualTo(401);
        // 다른 로그인은 그대로다
        assertThat(refresh((String) other.get("refresh_token")).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("hub 가 세션이 끝났다고 알리면 그 sid 의 토큰이 전부 끝난다 — 서비스가 달라도, hub 에 다시 묻지 않는 introspect 에서도. "
            + "다른 세션은 그대로이고, 몇 번을 알려도 같다. 서명이 없거나 sid 의 꼴이 다르면 받지 않는다")
    void sessionEndRevokesEverythingIssuedForThatSid() throws Exception {
        String ended = "sid-ended-0123456789abcdef";
        String alive = "sid-alive-0123456789abcdef";
        Map<String, Object> a = tokensForA(ended);
        Resp toRpB = signIn(new Browser(base()), authorizeUrl("svc-b", RP_B, "st"), LoginOutcome.success(new UserLogin("user-kim", "pairwise-kim-svc-b",
                "svc-b", "L2", "LOCAL_PASSWORD", Instant.now().minusSeconds(20), ended)));
        Resp b = post(base(), "/oauth2/token", null, null, Map.of("grant_type", "authorization_code", "code", toRpB.query().get("code"),
                "redirect_uri", RP_B, "code_verifier", VERIFIER, "client_id", "svc-b", "client_secret", SECRET_B));
        assertThat(b.status()).as(b.body()).isEqualTo(200);
        Map<String, Object> other = tokensForA(alive);
        // 아직 교환하지 않은 코드도 그 세션의 것이면 끝난다
        Resp pending = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, "st"), LoginOutcome.success(kim("svc-a", ended)));

        // 서명이 없거나 틀리면 401, sid 가 없거나 꼴이 다르면 400 — 아무것도 끝나지 않는다
        assertThat(sessionEnd("{\"sid\":\"" + ended + "\"}", false).status()).isEqualTo(401);
        assertThat(sessionEnd("{}", true).status()).isEqualTo(400);
        assertThat(sessionEnd("{\"sid\":\"short\"}", true).status()).isEqualTo(400);
        assertThat(sessionEnd("{\"sid\":\"" + ended + "' OR '1'='1\"}", true).status()).isEqualTo(400);
        assertThat(sessionEnd("{\"sid\":17}", true).status()).isEqualTo(400);
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) a.get("access_token"))).json())
                .containsEntry("active", true);

        hub().checks.clear();
        Resp first = sessionEnd("{\"sid\":\"" + ended + "\",\"reason\":\"LOGOUT\"}", true);
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        assertThat(first.json()).isEqualTo(Map.of("revoked", 3));            // svc-a 의 토큰 · svc-b 의 토큰 · 교환 전의 코드
        assertThat(first.headers().get("cache-control")).containsExactly("no-store");

        // hub 에 다시 묻지 않고도 끝나 있다
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) a.get("access_token"))).json())
                .isEqualTo(Map.of("active", false));
        assertThat(post(base(), "/oauth2/introspect", null, null, Map.of("token", (String) b.json().get("access_token"), "client_id", "svc-b",
                "client_secret", SECRET_B)).json()).isEqualTo(Map.of("active", false));
        assertThat(hub().checks).isEmpty();
        Resp refreshEnded = refresh((String) a.get("refresh_token"));
        assertThat(refreshEnded.status()).isEqualTo(400);
        assertThat(refreshEnded.json()).containsEntry("error", "invalid_grant");
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", (String) a.get("access_token")).status()).isEqualTo(401);
        Resp exchangeEnded = exchange("svc-a", SECRET_A, pending.query().get("code"), RP_A);
        assertThat(exchangeEnded.status()).isEqualTo(400);
        assertThat(exchangeEnded.json()).containsEntry("error", "invalid_grant");

        // 다른 세션은 그대로다. 다시 알려도 같다(더 끝낼 것이 없다)
        assertThat(refresh((String) other.get("refresh_token")).status()).isEqualTo(200);
        assertThat(sessionEnd("{\"sid\":\"" + ended + "\"}", true).json()).isEqualTo(Map.of("revoked", 0));
        // 까닭은 참고일 뿐이다 — 꼴이 이상해도 통지는 받는다(로그에는 그대로 찍지 않는다)
        assertThat(sessionEnd("{\"sid\":\"" + ended + "\",\"reason\":\"LOGOUT\\n지어낸 줄\"}", true).json()).isEqualTo(Map.of("revoked", 0));
        assertThat(sessionEnd("{\"sid\":\"" + ended + "\",\"reason\":{\"a\":1}}", true).json()).isEqualTo(Map.of("revoked", 0));
        assertThat(sessionEnd("{\"sid\":\"sid-nobody-0123456789abcdef\"}", true).json()).isEqualTo(Map.of("revoked", 0));
    }

    @Test
    @DisplayName("세션이 끝나면 그 세션으로 토큰을 받아 간 RP 에 알린다(Back-Channel Logout) — 받을 주소가 있는 client 에만, 그 client 에 내준 sub 로, 한 번만. "
            + "로그아웃 토큰은 ID 토큰과 같은 키로 서명돼 같은 JWKS 로 검증된다")
    void sessionEndTellsTheRpsThatGotTokens() throws Exception {
        String ended = "sid-bcl-0123456789abcdef";
        Map<String, Object> a = tokensForA(ended);
        tokensForA("sid-alive-0123456789abcdef");                            // 다른 세션 — 끝나지 않았다
        // svc-b 도 같은 세션으로 토큰을 받았다 — 받을 주소가 없으므로 알릴 곳이 아니다
        Resp toRpB = signIn(new Browser(base()), authorizeUrl("svc-b", RP_B, "st"), LoginOutcome.success(new UserLogin("user-kim", "pairwise-kim-svc-b",
                "svc-b", "L2", "LOCAL_PASSWORD", Instant.now().minusSeconds(20), ended)));
        assertThat(post(base(), "/oauth2/token", null, null, Map.of("grant_type", "authorization_code", "code", toRpB.query().get("code"),
                "redirect_uri", RP_B, "code_verifier", VERIFIER, "client_id", "svc-b", "client_secret", SECRET_B)).status()).isEqualTo(200);
        assertThat(IssuerFlowSupport.INBOX.at(rpALogoutPath)).isEmpty();

        Resp told = sessionEnd("{\"sid\":\"" + ended + "\",\"reason\":\"LOGOUT\"}", true);
        assertThat(told.status()).as(told.body()).isEqualTo(200);

        List<String> received = IssuerFlowSupport.INBOX.await(rpALogoutPath, 1);
        assertThat(received).hasSize(1);
        String logoutToken = IssuerFlowSupport.logoutToken(received.get(0));
        String idToken = (String) a.get("id_token");
        assertThat(IssuerFlowSupport.verifiedByJwks(logoutToken, IssuerFlowSupport.get(base(), "/oauth2/jwks", null).json())).isTrue();
        assertThat(jwtHeader(logoutToken)).containsEntry("typ", "logout+jwt").containsEntry("alg", "RS256")
                .containsEntry("kid", jwtHeader(idToken).get("kid"));
        Map<String, Object> claims = jwtClaims(logoutToken);
        assertThat(claims.keySet()).containsExactlyInAnyOrder("iss", "sub", "aud", "iat", "exp", "jti", "sid", "events");
        assertThat(claims).containsEntry("iss", ISSUER).containsEntry("aud", List.of("svc-a")).containsEntry("sid", ended)
                .containsEntry("sub", jwtClaims(idToken).get("sub"))
                .containsEntry("events", Map.of("http://schemas.openid.net/event/backchannel-logout", Map.of()));
        assertThat(((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue()).isEqualTo(120);
        assertThat((String) claims.get("jti")).isNotBlank();

        // hub 는 세션 종료를 "적어도 한 번" 알린다 — 같은 것이 다시 와도 RP 는 한 번만 듣는다
        assertThat(sessionEnd("{\"sid\":\"" + ended + "\"}", true).json()).isEqualTo(Map.of("revoked", 0));
        Thread.sleep(500);
        assertThat(IssuerFlowSupport.INBOX.at(rpALogoutPath)).hasSize(1);
    }

    static final String SESSION_END = "/api/v1/internal/oidc/session-end";

    /** hub 가 보내는 세션 종료 통지 — 내부 서명(v2: 받는 쪽 · 메서드 · 경로 · 시각 · 1회용 값 · 본문의 해시)을 달거나 달지 않고. */
    Resp sessionEnd(String body, boolean signed) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Correlation-Id", java.util.UUID.randomUUID().toString());
        if (signed) headers.putAll(hubSignature(SESSION_END, body));
        else headers.put("X-Internal-Caller", "idem-hub");
        return IssuerFlowSupport.postJson(base(), SESSION_END, body, headers);
    }

    /** hub 가 gate 에 보내는 요청의 서명 헤더. */
    Map<String, String> hubSignature(String path, String body) {
        return io.github.hipstermin.idem.common.internal.InternalSignature.headers(sigSecret().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "idem-hub", "idem-gate", "POST", path, body.getBytes(java.nio.charset.StandardCharsets.UTF_8), Instant.now());
    }

    @Test
    @DisplayName("2.0 fix-12(4차 점검 M5): 내부 서명은 그 요청의 것이다 — 같은 요청을 다시 보내도, 본문을 바꿔도, hub 로 가는 서명을 되돌려 보내도, "
            + "종전 꼴의 서명으로도 세션을 끝내지 못한다")
    void internalSignatureBindsTheRequest() throws Exception {
        String sid = "sid-bound-0123456789abcdef";
        Map<String, Object> tokens = tokensForA(sid);
        String body = "{\"sid\":\"" + sid + "\",\"reason\":\"LOGOUT\"}";
        byte[] secret = sigSecret().getBytes(java.nio.charset.StandardCharsets.UTF_8);

        // 다른 세션의 통지에 달린 서명을 이 세션의 본문에 붙인다 — 종전의 서명은 본문을 묶지 않아 통했다
        Map<String, String> forOther = hubSignature(SESSION_END, "{\"sid\":\"sid-other-0123456789abcdef\",\"reason\":\"LOGOUT\"}");
        assertThat(IssuerFlowSupport.postJson(base(), SESSION_END, body, forOther).status()).as("다른 본문의 서명").isEqualTo(401);
        // gate 가 hub 에 보내는 서명(받는 쪽이 hub 다) — 두 방향의 비밀이 같다
        Map<String, String> towardHub = io.github.hipstermin.idem.common.internal.InternalSignature.headers(secret, "idem-gate", "idem-hub", "POST",
                SESSION_END, body.getBytes(java.nio.charset.StandardCharsets.UTF_8), Instant.now());
        assertThat(IssuerFlowSupport.postJson(base(), SESSION_END, body, towardHub).status()).as("hub 로 가는 서명").isEqualTo(401);
        // 종전 꼴: HMAC(상관관계 ID:시각)
        String cid = java.util.UUID.randomUUID().toString();
        Map<String, String> v1 = new LinkedHashMap<>();
        v1.put("X-Correlation-Id", cid);
        v1.put("X-Internal-Caller", "idem-hub");
        v1.put("X-Internal-Sig", CryptoProviders.current().hmacSha256Hex(secret, cid + ":" + Instant.now().getEpochSecond()));
        assertThat(IssuerFlowSupport.postJson(base(), SESSION_END, body, v1).status()).as("종전 꼴의 서명").isEqualTo(401);
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) tokens.get("access_token"))).json())
                .as("아직 아무것도 폐기되지 않았다").containsEntry("active", true);

        // 제 서명으로는 끝난다 — 그리고 그 요청을 그대로 다시 보내면 받지 않는다(1회용 값)
        Map<String, String> good = hubSignature(SESSION_END, body);
        assertThat(IssuerFlowSupport.postJson(base(), SESSION_END, body, good).json()).isEqualTo(Map.of("revoked", 1));
        assertThat(IssuerFlowSupport.postJson(base(), SESSION_END, body, good).status()).as("같은 요청을 다시").isEqualTo(401);
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) tokens.get("access_token"))).json())
                .containsEntry("active", false);
    }

    @Test
    @DisplayName("refresh 와 userinfo 는 hub 에 다시 묻는다 — 그사이 막힌 사용자는 invalid_grant · 401. hub 에 닿지 않으면 503 이고 토큰은 그대로 살아 있다")
    void refreshAndUserInfoAskHubAgain() throws Exception {
        Map<String, Object> tokens = tokensForA("sid-1");
        String refreshToken = (String) tokens.get("refresh_token");
        String access = (String) tokens.get("access_token");

        hub().down = true;
        Resp unavailable = refresh(refreshToken);
        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(unavailable.json()).isEqualTo(Map.of("error", "temporarily_unavailable"));
        assertThat(unavailable.headers().get("retry-after")).containsExactly("5");
        Resp userInfoUnavailable = IssuerFlowSupport.get(base(), "/userinfo", access);
        assertThat(userInfoUnavailable.status()).isEqualTo(503);
        assertThat(userInfoUnavailable.json()).isEqualTo(Map.of("error", "temporarily_unavailable"));

        hub().down = false;
        hub().blocked.add("user-kim");
        Resp denied = refresh(refreshToken);
        assertThat(denied.status()).isEqualTo(400);
        assertThat(denied.json()).containsEntry("error", "invalid_grant").containsEntry("error_description", "E-HUB-120");
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", access).status()).isEqualTo(401);

        hub().blocked.clear();                                               // 거절과 503 은 토큰을 쓰지 않았다
        hub().checks.clear();
        Resp ok = refresh(refreshToken);
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", (String) ok.json().get("access_token")).status()).isEqualTo(200);
        // 묻는 것은 그 사람의 그 세션이다. refresh 는 활동이라 세션의 유휴 시간을 미루고(touch), userinfo 는 미루지 않는다 — 요청 하나에 한 번씩
        assertThat(hub().checks).containsExactly(new HubStub.Check("svc-a", "user-kim", "sid-1", true),
                new HubStub.Check("svc-a", "user-kim", "sid-1", false));
    }

    @Test
    @DisplayName("hub 에 닿지 않으면 닫힌 쪽으로 — 로그인 시작 · 결과 수령은 RP 에 temporarily_unavailable, client 조회는 503(모르는 client 로 답하지 않는다)")
    void hubOutageFailsClosed() throws Exception {
        hub().down = true;
        Resp atStart = new Browser(base()).get(authorizeUrl("svc-a", RP_A, "st-1"));
        assertThat(atStart.status()).isEqualTo(302);
        assertThat(atStart.location()).startsWith(RP_A + "?");
        assertThat(atStart.query()).containsOnlyKeys("error", "state").containsEntry("error", "temporarily_unavailable").containsEntry("state", "st-1");
        assertThat(atStart.setCookies()).isEmpty();

        hub().down = false;
        Browser browser = new Browser(base());
        String tx = startLogin(browser, authorizeUrl("svc-a", RP_A, "st-2"));
        String code = hub().finish(tx, LoginOutcome.success(kim("svc-a", "sid-1")));
        hub().down = true;
        Resp back = browser.get("/oidc/login/callback?tx=" + tx + "&code=" + code);
        Resp atConsume = browser.get(back.location());
        assertThat(atConsume.query()).containsEntry("error", "temporarily_unavailable").containsEntry("state", "st-2").doesNotContainKey("code");

        hub().down = false;
        hub().clientsDown = true;
        Resp authorize = new Browser(base()).get(authorizeUrl("svc-a", RP_A, "st-3"));
        assertThat(authorize.status()).isEqualTo(503);
        assertThat(authorize.location()).isNull();
        Resp token = post(base(), "/oauth2/token", "svc-a", SECRET_A, Map.of("grant_type", "refresh_token", "refresh_token", "x"));
        assertThat(token.status()).isEqualTo(503);
        assertThat(token.json()).isEqualTo(Map.of("error", "temporarily_unavailable"));
    }

    @Test
    @DisplayName("코드를 토큰으로 바꿀 때도 hub 에 다시 묻는다 — 로그인 승인 뒤에 세션이 끝났으면 토큰이 나가지 않는다. 거절과 503 은 코드를 쓰지 않는다")
    void codeExchangeAsksHubAgain() throws Exception {
        Resp toRp = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, "st", "nonce=n-1"), LoginOutcome.success(kim("svc-a", "sid-1")));
        String code = toRp.query().get("code");
        hub().checks.clear();

        hub().blocked.add("user-kim");                     // 그사이 세션이 끝났다(또는 막혔다) — hub 가 거부한다
        Resp denied = exchange("svc-a", SECRET_A, code, RP_A);
        assertThat(denied.status()).isEqualTo(400);
        assertThat(denied.json()).containsEntry("error", "invalid_grant").containsEntry("error_description", "E-HUB-120");

        hub().blocked.clear();
        hub().down = true;                                 // hub 에 닿지 않는다 — 로그인이 끝났다고 답하지 않는다
        Resp unavailable = exchange("svc-a", SECRET_A, code, RP_A);
        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(unavailable.json()).isEqualTo(Map.of("error", "temporarily_unavailable"));

        hub().down = false;
        Resp ok = exchange("svc-a", SECRET_A, code, RP_A);
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        // 묻는 것은 그 사람의 그 세션이다. 코드 교환은 활동이 아니다 — 세션의 유휴 시간을 미루지 않는다. 요청 하나에 한 번씩
        HubStub.Check asked = new HubStub.Check("svc-a", "user-kim", "sid-1", false);
        assertThat(hub().checks).containsExactly(asked, asked);
    }

    // ── 로그아웃(RP 가 시작) ────────────────────────────────────────────────

    @Test
    @DisplayName("RP 가 시작한 로그아웃 — gate 는 검증한 것(ID 토큰의 세션 · 등록된 돌아갈 곳 · state)을 hub 에 넘기고 브라우저를 hub 로 보낸다. "
            + "스스로는 아무것도 끝내지 않는다. refresh 로 ID 토큰이 바뀐 뒤에도 처음 받은 ID 토큰을 받는다")
    void rpInitiatedLogoutIsHandedToHub() throws Exception {
        Map<String, Object> tokens = tokensForA("sid-1");
        String idToken = (String) tokens.get("id_token");
        assertThat(jwtClaims(idToken)).containsEntry("azp", "svc-a");       // 로그아웃이 ID 토큰을 알아보는 표시다

        Resp out = IssuerFlowSupport.get(base(), "/connect/logout?id_token_hint=" + enc(idToken) + "&post_logout_redirect_uri=" + enc(AFTER_A)
                + "&state=" + enc("st 1&x"), null);

        assertThat(out.status()).as(out.body()).isEqualTo(302);
        assertThat(out.location()).isEqualTo(HubStub.LOGOUT_FRONT + "?req=1");
        assertThat(out.headers().get("cache-control")).containsExactly("no-store");
        assertThat(hub().logouts).containsExactly(new LogoutStart("svc-a", "sid-1", AFTER_A, "st 1&x"));
        // 세션을 끝내는 것은 hub 다. 그 통지가 와야 토큰이 끊긴다 — 여기서는 아직 살아 있다
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) tokens.get("access_token"))).json())
                .containsEntry("active", true);

        Resp refreshed = refresh((String) tokens.get("refresh_token"));
        assertThat(refreshed.json().get("id_token")).isNotEqualTo(idToken);
        Resp posted = post(base(), "/connect/logout", null, null, Map.of("id_token_hint", idToken));
        assertThat(posted.status()).isEqualTo(303);                         // POST 로 와도 된다 — 다음 주소는 GET 으로 열린다
        assertThat(posted.location()).isEqualTo(HubStub.LOGOUT_FRONT + "?req=2");
        assertThat(hub().logouts).hasSize(2).last().isEqualTo(new LogoutStart("svc-a", "sid-1", null, null));
        assertThat(httpSessionsCreated()).isZero();
    }

    @Test
    @DisplayName("ID 토큰 없는 로그아웃 요청도 hub 로 간다 — 물을지는 hub 의 화면이 정한다. 서비스를 모르면 돌아갈 곳을 넘기지 않는다")
    void logoutWithoutIdTokenHintGoesToHubToo() throws Exception {
        assertThat(IssuerFlowSupport.get(base(), "/connect/logout", null).status()).isEqualTo(302);
        assertThat(IssuerFlowSupport.get(base(), "/connect/logout?post_logout_redirect_uri=" + enc(AFTER_A) + "&state=s", null).status()).isEqualTo(302);
        assertThat(IssuerFlowSupport.get(base(), "/connect/logout?client_id=svc-a&post_logout_redirect_uri=" + enc(AFTER_A) + "&state=s", null).status())
                .isEqualTo(302);

        assertThat(hub().logouts).containsExactly(new LogoutStart(null, null, null, null), new LogoutStart(null, null, null, null),
                new LogoutStart("svc-a", null, AFTER_A, "s"));
    }

    @Test
    @DisplayName("로그아웃 요청의 검증 — 틀리면 그 자리에서 400 이다. hub 로 넘기지 않고 어디로도 보내지 않는다(고친 ID 토큰 · 액세스 토큰 · "
            + "다른 client · 등록되지 않은 돌아갈 곳 · 매개변수를 더한 돌아갈 곳)")
    void badLogoutRequestsEndAtTheGate() throws Exception {
        Map<String, Object> tokens = tokensForA("sid-1");
        String idToken = (String) tokens.get("id_token");
        int middle = idToken.length() - 40;                                  // 서명 한가운데의 글자 하나를 바꾼다
        String tampered = idToken.substring(0, middle) + (idToken.charAt(middle) == 'A' ? 'B' : 'A') + idToken.substring(middle + 1);

        List<String> bad = List.of(
                "id_token_hint=" + enc(tampered) + "&post_logout_redirect_uri=" + enc(AFTER_A),
                "id_token_hint=" + enc((String) tokens.get("access_token")) + "&post_logout_redirect_uri=" + enc(AFTER_A),
                "id_token_hint=" + enc(idToken) + "&client_id=svc-b",
                "client_id=svc-none",
                "id_token_hint=" + enc(idToken) + "&post_logout_redirect_uri=" + enc("https://evil.example/after"),
                "id_token_hint=" + enc(idToken) + "&post_logout_redirect_uri=" + enc(AFTER_A + "&next=x"),
                "client_id=svc-b&post_logout_redirect_uri=" + enc(AFTER_A),
                "id_token_hint=" + enc(idToken) + "&id_token_hint=" + enc(idToken));
        for (String query : bad) {
            Resp refused = IssuerFlowSupport.get(base(), "/connect/logout?" + query, null);
            assertThat(refused.status()).as(query).isEqualTo(400);
            assertThat(refused.location()).as(query).isNull();
            assertThat(refused.body()).as(query).contains("로그아웃을 진행할 수 없습니다");
            assertThat(refused.headers().get("content-type")).as(query).containsExactly("text/html;charset=UTF-8");
        }
        assertThat(hub().logouts).isEmpty();
    }

    @Test
    @DisplayName("hub 에 닿지 않으면 로그아웃도 503 이다 — 반쯤 끝난 로그아웃이 없다(gate 는 먼저 폐기하지 않는다). hub 가 받아들이지 않으면 400")
    void logoutFailsClosedWithoutHub() throws Exception {
        Map<String, Object> tokens = tokensForA("sid-1");
        String query = "/connect/logout?id_token_hint=" + enc((String) tokens.get("id_token")) + "&post_logout_redirect_uri=" + enc(AFTER_A);

        hub().down = true;
        Resp unavailable = IssuerFlowSupport.get(base(), query, null);
        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(unavailable.headers().get("retry-after")).containsExactly("5");
        assertThat(unavailable.location()).isNull();

        hub().down = false;
        hub().refusesLogout = true;
        assertThat(IssuerFlowSupport.get(base(), query, null).status()).isEqualTo(400);

        assertThat(hub().logouts).isEmpty();
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", (String) tokens.get("access_token"))).json())
                .containsEntry("active", true);
    }

    // ── client ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("introspect 는 호출한 client 의 토큰에만 답한다. 남의 토큰은 폐기하지도 못한다")
    void introspectionAndRevocationAreForOwnTokensOnly() throws Exception {
        String access = (String) tokensForA("sid-1").get("access_token");
        Map<String, String> asB = Map.of("token", access, "client_id", "svc-b", "client_secret", SECRET_B);

        assertThat(post(base(), "/oauth2/introspect", null, null, asB).json()).isEqualTo(Map.of("active", false));
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", "no-such-token")).json()).isEqualTo(Map.of("active", false));
        assertThat(post(base(), "/oauth2/revoke", null, null, asB).status()).isEqualTo(400);
        assertThat(post(base(), "/oauth2/introspect", "svc-a", SECRET_A, Map.of("token", access)).json()).containsEntry("active", true);
    }

    @Test
    @DisplayName("client 인증 — 틀린 secret 은 401. 회전 중에는 옛 secret 과 새 secret 을 함께 받는다. 인증 방식은 프로파일이 고른 하나뿐이다")
    void clientAuthentication() throws Exception {
        String refreshToken = (String) tokensForA("sid-1").get("refresh_token");
        Map<String, String> form = Map.of("grant_type", "refresh_token", "refresh_token", refreshToken);

        Resp wrong = post(base(), "/oauth2/token", "svc-a", "not-the-secret", form);
        assertThat(wrong.status()).isEqualTo(401);
        assertThat(wrong.json()).containsEntry("error", "invalid_client");
        assertThat(wrong.headers().get("www-authenticate")).as("RFC 6749 §5.2").containsExactly("Basic realm=\"idem\"");
        // svc-a 는 basic 이다 — 폼에 실어 보내면 받지 않는다
        Map<String, String> posted = new LinkedHashMap<>(form);
        posted.put("client_id", "svc-a");
        posted.put("client_secret", SECRET_A);
        assertThat(post(base(), "/oauth2/token", null, null, posted).status()).isEqualTo(401);
        // svc-b 는 post 다 — basic 으로는 받지 않는다
        assertThat(post(base(), "/oauth2/introspect", "svc-b", SECRET_B, Map.of("token", "x")).status()).isEqualTo(401);
        // gate 가 받은 것은 해시다 — 해시를 secret 으로 내도 통하지 않는다
        assertThat(post(base(), "/oauth2/token", "svc-a", secretHash(SECRET_A), form).status()).isEqualTo(401);

        // 회전: 옛 것과 새 것 둘 다
        String rotated = "new-secret-a-0123456789abcdef0123456789";
        hub().clients.put("svc-a", new OidcClient("svc-a", true, List.of(secretHash(rotated), secretHash(SECRET_A)), Set.of(RP_A), OidcClient.BASIC));
        Resp withOld = post(base(), "/oauth2/token", "svc-a", SECRET_A, form);
        assertThat(withOld.status()).as(withOld.body()).isEqualTo(200);
        Resp withNew = post(base(), "/oauth2/token", "svc-a", rotated,
                Map.of("grant_type", "refresh_token", "refresh_token", (String) withOld.json().get("refresh_token")));
        assertThat(withNew.status()).as(withNew.body()).isEqualTo(200);
        // 겹침 기간이 끝났다 — 옛 것은 안 된다
        hub().clients.put("svc-a", new OidcClient("svc-a", true, List.of(secretHash(rotated)), Set.of(RP_A), OidcClient.BASIC));
        assertThat(post(base(), "/oauth2/token", "svc-a", SECRET_A, form).status()).isEqualTo(401);
    }

    // ── 감사 ────────────────────────────────────────────────────────────────

    List<IssuerAuditEvent> audited(String action) {
        return audited().stream().filter(event -> event.action().equals(action)).toList();
    }

    /**
     * 요청 안에서 적힌 사건 — Back-Channel 배달의 결과는 뺀다. 그것은 요청 밖에서 늦게 적혀, 앞선 테스트가 남긴 배달의 것이
     * 이 테스트의 사건들 사이에 낄 수 있다.
     */
    List<IssuerAuditEvent> auditedInRequests() {
        return audited().stream().filter(event -> !IssuerAuditEvent.BACKCHANNEL_LOGOUT.equals(event.action())).toList();
    }

    /** 그 세션을 RP 에 알린 결과 — 적힐 때까지 기다린다(배달은 요청 밖에서 한다). */
    List<IssuerAuditEvent> awaitBackchannelAudit(String sid) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            List<IssuerAuditEvent> found = audited(IssuerAuditEvent.BACKCHANNEL_LOGOUT).stream()
                    .filter(event -> sid.equals(event.resourceId())).toList();
            if (!found.isEmpty()) return found;
            Thread.sleep(50);
        }
        return List.of();
    }

    static IssuerAuditEvent single(List<IssuerAuditEvent> events) {
        assertThat(events).hasSize(1);
        return events.get(0);
    }

    @Test
    @DisplayName("토큰 요청은 감사에 남는다 — 코드 교환은 누가 · 어느 서비스에 · 어느 세션으로 받았는지 한 줄이고, refresh 로 다시 받은 것은 적지 않는다. "
            + "client 인증 실패는 댄 이름으로(서비스 코드의 꼴일 때만), 거절은 까닭과 함께 한 줄씩. 답은 종전과 같다. 어느 줄에도 토큰 · 코드 · secret 이 없다")
    void tokenRequestsLeaveAnAuditTrail() throws Exception {
        String sid = "sid-audit-0123456789abcdef";
        Resp toRp = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, "st", "nonce=n-1"), LoginOutcome.success(kim("svc-a", sid)));
        String code = toRp.query().get("code");
        assertThat(auditedInRequests()).as("로그인 왕복은 hub 의 감사에 남는다 — gate 는 토큰이 나갈 때 적는다").isEmpty();

        // ① 코드 교환 — 한 줄
        Resp tokens = exchange("svc-a", SECRET_A, code, RP_A);
        assertThat(tokens.status()).as(tokens.body()).isEqualTo(200);
        IssuerAuditEvent issued = single(auditedInRequests());
        assertThat(issued.action()).isEqualTo(IssuerAuditEvent.TOKEN_ISSUED);
        assertThat(issued.success()).isTrue();
        assertThat(issued.actorType()).isEqualTo("USER");
        assertThat(issued.actorId()).isEqualTo("user-kim");
        assertThat(issued.clientId()).isEqualTo("svc-a");
        assertThat(issued.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(issued.resourceId()).isNotBlank();
        assertThat(issued.sourceIp()).isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
        assertThat(issued.metadata()).containsEntry("sid", sid).containsEntry("grant", "authorization_code");
        assertThat((String) issued.metadata().get("scope")).contains("openid");
        assertThat(java.time.Duration.between(issued.occurredAt(), Instant.now()).abs()).isLessThan(java.time.Duration.ofMinutes(1));
        // id 는 난 시각으로 만든 UUID v7 이다 — hub 의 감사 행은 id 가 시간 순서다
        assertThat(io.github.hipstermin.idem.common.util.UuidV7.epochMillisOf(issued.id())).isEqualTo(issued.occurredAt().toEpochMilli());
        String authorizationId = issued.resourceId();

        // ② refresh 로 다시 받은 것은 적지 않는다
        Resp refreshed = refresh((String) tokens.json().get("refresh_token"));
        assertThat(refreshed.status()).as(refreshed.body()).isEqualTo(200);
        assertThat(auditedInRequests()).hasSize(1);

        // ③ client 인증 실패 — 답은 종전과 같고(401, 오류 코드뿐), 댄 이름으로 한 줄. 모르는 이름도 서비스 코드의 꼴이면 적고, 꼴이 아니면 비운다
        Map<String, String> anyRefresh = Map.of("grant_type", "refresh_token", "refresh_token", "no-such-refresh-token");
        Resp wrongSecret = post(base(), "/oauth2/token", "svc-a", "wrong-secret-0123456789abcdef", anyRefresh);
        Resp unknownClient = post(base(), "/oauth2/token", "svc-nobody", "x-0123456789abcdef", anyRefresh);
        Resp oddName = post(base(), "/oauth2/introspect", "svc a<script>", "x-0123456789abcdef", Map.of("token", "x"));
        for (Resp rejected : List.of(wrongSecret, unknownClient, oddName)) {
            assertThat(rejected.status()).isEqualTo(401);
            assertThat(rejected.json()).isEqualTo(Map.of("error", "invalid_client"));
        }
        List<IssuerAuditEvent> authFailures = audited(IssuerAuditEvent.CLIENT_AUTH_FAILED);
        assertThat(authFailures).hasSize(3).allSatisfy(event -> {
            assertThat(event.success()).isFalse();
            assertThat(event.actorType()).isEqualTo("AGENCY");
            assertThat(event.detail()).isEqualTo("invalid_client");
            assertThat(event.clientId()).isEqualTo(event.actorId());
            assertThat(event.metadata()).containsEntry("error", "invalid_client");
        });
        assertThat(authFailures).extracting(IssuerAuditEvent::actorId).containsExactlyInAnyOrder("svc-a", "svc-nobody", null);
        assertThat(authFailures).extracting(event -> event.metadata().get("endpoint"))
                .containsExactlyInAnyOrder("/oauth2/token", "/oauth2/token", "/oauth2/introspect");

        // ④ 토큰 요청의 거절 — 모르는 refresh 토큰 · 모르는 코드는 client 의 이름으로
        Resp unknownRefresh = post(base(), "/oauth2/token", "svc-a", SECRET_A, anyRefresh);
        Resp unknownCode = exchange("svc-a", SECRET_A, "no-such-code", RP_A);
        for (Resp denied : List.of(unknownRefresh, unknownCode)) {
            assertThat(denied.status()).isEqualTo(400);
            assertThat(denied.json()).containsEntry("error", "invalid_grant");
        }
        List<IssuerAuditEvent> byClient = audited(IssuerAuditEvent.TOKEN_DENIED);
        assertThat(byClient).hasSize(2).allSatisfy(event -> {
            assertThat(event.success()).isFalse();
            assertThat(event.actorType()).isEqualTo("AGENCY");
            assertThat(event.actorId()).isEqualTo("svc-a");
            assertThat(event.detail()).isEqualTo("invalid_grant");
            assertThat(event.resourceId()).isNull();
        });
        assertThat(byClient).extracting(event -> event.metadata().get("grant")).containsExactlyInAnyOrder("refresh_token", "authorization_code");

        // ⑤ 쓴 코드가 다시 왔다 — 그 코드로 나간 토큰이 폐기된다. 누구의 어느 로그인이 끊겼는지 남는다
        Resp replayed = exchange("svc-a", SECRET_A, code, RP_A);
        assertThat(replayed.status()).isEqualTo(400);
        assertThat(replayed.json()).containsEntry("error", "invalid_grant");
        IssuerAuditEvent replay = single(audited(IssuerAuditEvent.TOKEN_DENIED).stream().filter(event -> "USER".equals(event.actorType())).toList());
        assertThat(replay.actorId()).isEqualTo("user-kim");
        assertThat(replay.clientId()).isEqualTo("svc-a");
        assertThat(replay.resourceId()).isEqualTo(authorizationId);
        assertThat(replay.detail()).isEqualTo("invalid_grant");
        assertThat(replay.metadata()).containsEntry("sid", sid).containsEntry("codeUsed", true).containsEntry("grant", "authorization_code");

        // ⑥ 다른 로그인의 코드를 틀린 verifier 로 — 코드가 새어 나갔다는 신호다. 누구의 로그인인지 남고, 코드는 쓰이지 않았다
        String sid2 = "sid-audit-2-0123456789abcdef";
        String code2 = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, "st"), LoginOutcome.success(kim("svc-a", sid2))).query().get("code");
        Resp wrongVerifier = post(base(), "/oauth2/token", "svc-a", SECRET_A, Map.of("grant_type", "authorization_code", "code", code2,
                "redirect_uri", RP_A, "code_verifier", "wrong-verifier-0123456789-0123456789-012345678"));
        assertThat(wrongVerifier.status()).isEqualTo(400);
        assertThat(wrongVerifier.json()).isEqualTo(Map.of("error", "invalid_grant"));
        IssuerAuditEvent leaked = single(audited(IssuerAuditEvent.TOKEN_DENIED).stream().filter(event -> sid2.equals(event.metadata().get("sid"))).toList());
        assertThat(leaked.actorId()).isEqualTo("user-kim");
        assertThat(leaked.detail()).isEqualTo("invalid_grant");
        assertThat(leaked.metadata()).doesNotContainKey("codeUsed").containsEntry("endpoint", "/oauth2/token");
        assertThat(exchange("svc-a", SECRET_A, code2, RP_A).status()).isEqualTo(200);

        // ⑦ 어느 줄에도 토큰 · 코드 · secret · 서비스별 가명이 없다
        List<IssuerAuditEvent> all = auditedInRequests();
        assertThat(all).hasSize(1 + 3 + 2 + 1 + 1 + 1);
        String everything = String.valueOf(all);
        List<String> secrets = new ArrayList<>(List.of(code, code2, SECRET_A, "wrong-secret-0123456789abcdef", "no-such-refresh-token", "no-such-code",
                VERIFIER, "wrong-verifier-0123456789-0123456789-012345678", "x-0123456789abcdef", "<script>"));
        for (Map<String, Object> answer : List.of(tokens.json(), refreshed.json())) {
            for (String name : List.of("access_token", "refresh_token", "id_token")) secrets.add((String) answer.get(name));
        }
        assertThat(secrets).allSatisfy(secret -> assertThat(everything).doesNotContain(secret));
        assertThat(everything).doesNotContain("pairwise-kim");
    }

    @Test
    @DisplayName("hub 의 재판정이 거부한 요청은 누구의 어느 세션인지와 hub 의 오류 코드로 남는다. hub 에 닿지 못한 것(503)은 거절이 아니다 — 적지 않는다")
    void hubDenialsAreAuditedButOutagesAreNot() throws Exception {
        String sid = "sid-audit-hub-0123456789abcdef";
        Map<String, Object> tokens = tokensForA(sid);
        forgetAudited();

        hub().down = true;
        assertThat(refresh((String) tokens.get("refresh_token")).status()).isEqualTo(503);
        assertThat(auditedInRequests()).isEmpty();

        hub().down = false;
        hub().blocked.add("user-kim");
        Resp denied = refresh((String) tokens.get("refresh_token"));
        assertThat(denied.status()).isEqualTo(400);
        assertThat(denied.json()).containsEntry("error", "invalid_grant").containsEntry("error_description", "E-HUB-120");

        IssuerAuditEvent event = single(auditedInRequests());
        assertThat(event.action()).isEqualTo(IssuerAuditEvent.TOKEN_DENIED);
        assertThat(event.success()).isFalse();
        assertThat(event.actorType()).isEqualTo("USER");
        assertThat(event.actorId()).isEqualTo("user-kim");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(event.resourceId()).isNotBlank();
        assertThat(event.detail()).isEqualTo("E-HUB-120");
        assertThat(event.metadata()).containsEntry("sid", sid).containsEntry("deniedBy", "hub").containsEntry("error", "invalid_grant")
                .containsEntry("grant", "refresh_token");
    }

    @Test
    @DisplayName("물러난 refresh 토큰이 다시 온 것은 따로 남는다 — 누구의 어느 서비스 토큰이 새어 나갔는가, 그래서 그 인가 상태를 폐기했는가. 그 요청의 거절도 한 줄")
    void refreshReuseIsAudited() throws Exception {
        String sid = "sid-audit-reuse-0123456789abcdef";
        Map<String, Object> first = tokensForA(sid);
        assertThat(refresh((String) first.get("refresh_token")).status()).isEqualTo(200);
        String authorizationId = single(audited(IssuerAuditEvent.TOKEN_ISSUED)).resourceId();
        forgetAudited();

        Resp reused = refresh((String) first.get("refresh_token"));
        assertThat(reused.status()).isEqualTo(400);

        IssuerAuditEvent reuse = single(audited(IssuerAuditEvent.REFRESH_TOKEN_REUSED));
        assertThat(reuse.success()).isFalse();
        assertThat(reuse.actorType()).isEqualTo("USER");
        assertThat(reuse.actorId()).isEqualTo("user-kim");
        assertThat(reuse.clientId()).isEqualTo("svc-a");
        assertThat(reuse.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(reuse.resourceId()).isEqualTo(authorizationId);
        assertThat(reuse.metadata()).containsEntry("sid", sid).containsEntry("revoked", true);
        IssuerAuditEvent denial = single(audited(IssuerAuditEvent.TOKEN_DENIED));
        assertThat(denial.actorId()).isEqualTo("svc-a");
        assertThat(denial.metadata()).containsEntry("error", "invalid_grant").containsEntry("grant", "refresh_token");
        assertThat(auditedInRequests()).hasSize(2);

        // 또 오면 또 남는다 — 이번에는 폐기할 것이 없었다
        assertThat(refresh((String) first.get("refresh_token")).status()).isEqualTo(400);
        assertThat(audited(IssuerAuditEvent.REFRESH_TOKEN_REUSED)).extracting(event -> event.metadata().get("revoked"))
                .containsExactlyInAnyOrder(true, false);
        assertThat(String.valueOf(audited())).doesNotContain((String) first.get("refresh_token"));
    }

    @Test
    @DisplayName("폐기는 감사에 남는다 — RP 가 청한 폐기(누구의 어느 서비스 토큰인가), 세션이 끝나 한 폐기(어느 세션 · 몇 건 · 까닭), RP 에 알린 것. "
            + "모르는 토큰의 폐기 요청과 두 번째 종료 통지는 적지 않는다")
    void revocationsAndSessionEndAreAudited() throws Exception {
        String sid = "sid-audit-end-0123456789abcdef";
        Map<String, Object> a = tokensForA(sid);
        String firstAuthorization = single(audited(IssuerAuditEvent.TOKEN_ISSUED)).resourceId();
        Map<String, Object> other = tokensForA(sid);
        forgetAudited();

        // ① RP 가 청한 폐기
        assertThat(post(base(), "/oauth2/revoke", "svc-a", SECRET_A, Map.of("token", "no-such-token")).status()).isEqualTo(200);
        assertThat(auditedInRequests()).isEmpty();
        Resp revoked = post(base(), "/oauth2/revoke", "svc-a", SECRET_A, Map.of("token", (String) a.get("refresh_token")));
        assertThat(revoked.status()).isEqualTo(200);
        assertThat(revoked.body()).isEmpty();
        IssuerAuditEvent byRp = single(auditedInRequests());
        assertThat(byRp.action()).isEqualTo(IssuerAuditEvent.TOKEN_REVOKED);
        assertThat(byRp.success()).isTrue();
        assertThat(byRp.actorType()).isEqualTo("USER");
        assertThat(byRp.actorId()).isEqualTo("user-kim");
        assertThat(byRp.clientId()).isEqualTo("svc-a");
        assertThat(byRp.resourceId()).isEqualTo(firstAuthorization);
        assertThat(byRp.metadata()).containsEntry("sid", sid).containsEntry("requestedBy", "client");

        // ② 세션이 끝났다 — 남은 인가 상태를 폐기하고 RP 에 알린다
        forgetAudited();
        assertThat(sessionEnd("{\"sid\":\"" + sid + "\",\"reason\":\"LOGOUT\"}", true).json()).isEqualTo(Map.of("revoked", 1));
        assertThat(IssuerFlowSupport.INBOX.await(rpALogoutPath, 1)).hasSize(1);
        IssuerAuditEvent ended = single(audited(IssuerAuditEvent.SESSION_TOKENS_REVOKED));
        assertThat(ended.success()).isTrue();
        assertThat(ended.actorType()).isEqualTo("SYSTEM");
        assertThat(ended.actorId()).isEqualTo("idem-gate");
        assertThat(ended.resourceType()).isEqualTo("SESSION");
        assertThat(ended.resourceId()).isEqualTo(sid);
        assertThat(ended.sourceIp()).isNull();
        assertThat(ended.metadata()).containsEntry("reason", "LOGOUT").containsEntry("revoked", 1).containsEntry("backchannelLogoutQueued", 1);
        IssuerAuditEvent told = single(awaitBackchannelAudit(sid));
        assertThat(told.success()).isTrue();
        assertThat(told.actorType()).isEqualTo("SYSTEM");
        assertThat(told.clientId()).isEqualTo("svc-a");
        assertThat(told.resourceType()).isEqualTo("SESSION");
        assertThat(told.resourceId()).isEqualTo(sid);
        assertThat(told.metadata()).containsEntry("attempts", 1).containsKey("jti");

        // ③ hub 는 같은 종료를 다시 알릴 수 있다 — 두 번째부터는 폐기할 것이 없고 적을 것도 없다
        assertThat(sessionEnd("{\"sid\":\"" + sid + "\",\"reason\":\"LOGOUT\"}", true).json()).isEqualTo(Map.of("revoked", 0));
        Thread.sleep(300);
        assertThat(auditedInRequests()).hasSize(1);
        assertThat(awaitBackchannelAudit(sid)).hasSize(1);
        assertThat(String.valueOf(audited())).doesNotContain((String) other.get("refresh_token"), (String) a.get("access_token"));
    }

    // ── 2.0 fix-9: 4차 점검 H3 · M1 · M2 ───────────────────────────────────────────────────

    @Test
    @DisplayName("너무 큰 인가 요청은 받지 않는다(400) — hub 에 가지 않고 아무것도 저장하지 않는다. 상한 안의 요청은 그대로 된다")
    void oversizedAuthorizationRequestsAreRefused() throws Exception {
        // GET — 요청 줄에는 실리지만 상한(6,000자)을 넘는다
        Resp get = new Browser(base()).get(authorizeUrl("svc-a", RP_A, "s".repeat(6500)));
        assertThat(get.status()).isEqualTo(400);
        assertThat(get.location()).isNull();
        assertThat(get.setCookies()).isEmpty();

        // POST(폼) — 모르는 매개변수가 크다 · 퍼센트 인코딩하면 넘는다(저장되는 것은 인코딩한 글이다) · 작은 값이 많다
        String query = authorizeUrl("svc-a", RP_A, "st");
        String form = query.substring(query.indexOf('?') + 1);
        for (String extra : List.of("&junk=" + "x".repeat(8000), "&junk=" + "(".repeat(2500), "&a=1".repeat(2000))) {
            Resp post = new Browser(base()).postForm("/oauth2/authorize", form + extra);
            assertThat(post.status()).as(extra.substring(0, 12)).isEqualTo(400);
            assertThat(post.location()).isNull();
            assertThat(post.setCookies()).isEmpty();
        }
        // 폼 본문의 상한(32KB)을 넘으면 읽지도 않는다
        Resp huge = new Browser(base()).postForm("/oauth2/authorize", form + "&junk=" + "x".repeat(40_000));
        assertThat(huge.status()).isIn(400, 413);
        assertThat(hub().starts).as("hub 에 등록된 로그인이 없다 — 왕복도 저장되지 않았다").isEmpty();

        // 상한 안의 요청은 그대로다 — state 3,000자
        String state = "s".repeat(3000);
        Resp toRp = signIn(new Browser(base()), authorizeUrl("svc-a", RP_A, state), LoginOutcome.success(kim("svc-a", "sid-big")));
        assertThat(toRp.query()).containsKey("code").containsEntry("state", state);
    }

    @Test
    @DisplayName("같은 매개변수를 '빈 값 + 값' 으로 두 번 보내도 500 이 아니다 — RP 로 invalid_request. code_challenge 의 꼴과 acr_values 의 길이도 본다. request_uri 는 있기만 하면 400")
    void repeatedParametersAreRejectedNotCrashed() throws Exception {
        String ok = authorizeUrl("svc-a", RP_A, "st");
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put(ok.replace("&code_challenge=" + s256(VERIFIER), "&code_challenge=&code_challenge=" + s256(VERIFIER)), "code_challenge 두 번");
        cases.put(ok.replace("&code_challenge_method=S256", "&code_challenge_method=&code_challenge_method=S256"), "code_challenge_method 두 번");
        cases.put(ok + "&prompt=&prompt=none", "prompt 두 번");
        cases.put(ok + "&acr_values=&acr_values=L1", "acr_values 두 번");
        cases.put(ok.replace("&code_challenge=" + s256(VERIFIER), "&code_challenge=too-short"), "code_challenge 의 꼴");
        cases.put(ok.replace("&code_challenge=" + s256(VERIFIER), "&code_challenge=" + "c".repeat(129)), "code_challenge 의 길이");
        cases.put(ok + "&acr_values=" + "L".repeat(300), "acr_values 의 길이");
        for (Map.Entry<String, String> c : cases.entrySet()) {
            Resp response = new Browser(base()).get(c.getKey());
            assertThat(response.status()).as(c.getValue()).isEqualTo(302);
            assertThat(response.location()).as(c.getValue()).startsWith(RP_A + "?");
            assertThat(response.query()).as(c.getValue()).containsEntry("error", "invalid_request").containsEntry("state", "st").doesNotContainKey("code");
        }
        for (String url : List.of(ok + "&request_uri=urn%3Ax", ok + "&request_uri=&request_uri=urn%3Ax")) {
            Resp response = new Browser(base()).get(url);
            assertThat(response.status()).as(url).isEqualTo(400);
            assertThat(response.location()).as(url).isNull();
        }
        assertThat(hub().starts).isEmpty();
    }

    @Test
    @DisplayName("내놓지 않는 엔드포인트는 발급 체인에 없다 — /oauth2/par · /oauth2/device_authorization 은 secret 이 맞든 틀리든 404 이고 감사에 남지 않는다")
    void endpointsNotOfferedAreNotInTheChain() throws Exception {
        for (String path : List.of("/oauth2/par", "/oauth2/device_authorization", "/oauth2/device_verification", "/connect/register")) {
            assertThat(post(base(), path, "svc-a", "wrong-secret", Map.of("x", "1")).status()).as(path + " — 틀린 secret").isEqualTo(404);
            assertThat(post(base(), path, "svc-a", SECRET_A, Map.of("x", "1")).status()).as(path + " — 맞는 secret").isEqualTo(404);
        }
        assertThat(auditedInRequests()).as("client 인증에 닿지 않았다 — 감사에 적힌 것이 없다").isEmpty();
    }

    @Test
    @DisplayName("인증을 마치지 못한 요청은 '토큰 요청의 거절' 로 적히지 않는다 — 깨진 Basic 헤더는 client 인증 실패로(400 invalid_request), bearer 토큰을 단 토큰 요청은 401 이고 적히지 않는다")
    void requestsThatNeverAuthenticatedAreNotTokenDenials() throws Exception {
        // 깨진 Basic 헤더 + 폼의 client_id — 프레임워크는 secret 을 보기 전에 invalid_request 를 낸다
        Resp broken = postWith("Basic !!!!", "grant_type=refresh_token&refresh_token=x&client_id=svc-a");
        assertThat(broken.status()).isEqualTo(400);
        assertThat(broken.json()).containsEntry("error", "invalid_request");
        IssuerAuditEvent failed = single(auditedInRequests());
        assertThat(failed.action()).as("인증한 적 없는 요청이다 — svc-a 의 토큰 요청 거절이 아니다").isEqualTo(IssuerAuditEvent.CLIENT_AUTH_FAILED);
        assertThat(failed.success()).isFalse();

        // 유효한 JWT(제 ID 토큰)를 bearer 로 단 토큰 요청 — bearer 는 userinfo 에서만 읽는다
        Map<String, Object> tokens = tokensForA("sid-bearer-0123456789abcdef");
        forgetAudited();
        Resp bearer = postWith("Bearer " + tokens.get("id_token"), "grant_type=refresh_token&refresh_token=x&client_id=svc-b");
        assertThat(bearer.status()).isEqualTo(401);
        assertThat(auditedInRequests()).as("svc-b 의 이름으로 적히는 것이 없다").isEmpty();
        assertThat(IssuerFlowSupport.get(base(), "/userinfo", (String) tokens.get("access_token")).status()).as("userinfo 는 그대로 액세스 토큰을 받는다").isEqualTo(200);
    }

    /** 토큰 엔드포인트에 Authorization 헤더를 그대로 실어 보낸다 */
    private Resp postWith(String authorization, String form) throws Exception {
        java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(base() + "/oauth2/token"))
                        .header("Content-Type", "application/x-www-form-urlencoded").header("Authorization", authorization)
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(form)).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        return new Resp(response.statusCode(), response.headers().firstValue("location").orElse(null), response.body(), response.headers().map());
    }

    @Test
    @DisplayName("남의 왕복은 이름(id)만 아는 쿠키로 치우지 못한다 — 값이 맞는 쿠키의 왕복만 이 브라우저의 것으로 센다")
    void foreignRoundTripsAreNotEvicted() throws Exception {
        Browser victim = new Browser(base());
        String victimTx = startLogin(victim, authorizeUrl("svc-a", RP_A, "st-victim"));
        String cookieName = victim.cookies.keySet().iterator().next();

        Browser attacker = new Browser(base());
        attacker.cookies.put(cookieName, "not-the-value");                   // 피해자의 왕복 id 를 이름으로, 값은 지어낸 쿠키
        for (int i = 0; i < 6; i++) startLogin(attacker, authorizeUrl("svc-a", RP_A, "st-" + i));       // 다섯을 넘겨 오래된 것을 치우게 한다

        Resp toRp = finishLogin(victim, victimTx, LoginOutcome.success(kim("svc-a", "sid-victim")));
        assertThat(toRp.query()).as("피해자의 왕복은 그대로 끝난다").containsKey("code").containsEntry("state", "st-victim");
    }
}
