package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.HubStub;
import io.github.hipstermin.idem.gate.issuer.IssuerProperties;
import io.github.hipstermin.idem.gate.issuer.hub.LogoutStart;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtEncoder;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

@DisplayName("RP 가 시작하는 로그아웃(RP-Initiated Logout 1.0) — gate 는 검증하고 hub 로 넘긴다. 틀린 요청은 그 자리에서 끝나고 어디로도 가지 않는다")
class RpInitiatedLogoutControllerTest {

    static final String ISSUER = "https://gate.example.org";
    static final String AFTER = "https://rp-a.example.org/logged-out?from=idem";
    static final String SID = "sid-0123456789abcdef";

    final SigningKeyRegistry registry = IssuerKeyTestSupport.newRegistry();
    final IdemJwtEncoder encoder = new IdemJwtEncoder(registry);
    final HubStub hub = new HubStub();
    final RpInitiatedLogoutController sut = new RpInitiatedLogoutController(hub, registry, new IssuerProperties(true, ISSUER, null, null, null, null, null));

    @BeforeEach
    void clients() {
        hub.clients.put("svc-a", new OidcClient("svc-a", true, List.of(), Set.of("https://rp-a.example.org/cb"), OidcClient.BASIC, null, Set.of(AFTER)));
        hub.clients.put("svc-b", new OidcClient("svc-b", true, List.of(), Set.of("https://rp-b.example.org/cb"), OidcClient.BASIC, null,
                Set.of("https://rp-b.example.org/bye")));
        hub.clients.put("svc-off", new OidcClient("svc-off", false, List.of(), Set.of("https://rp-off.example.org/cb"), OidcClient.BASIC, null,
                Set.of("https://rp-off.example.org/bye")));
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────

    /** 우리가 내는 ID 토큰의 모양. */
    static JwtClaimsSet.Builder idTokenClaims(String client) {
        Instant now = Instant.now();
        return JwtClaimsSet.builder().issuer(ISSUER).subject("pairwise-kim-" + client).audience(List.of(client))
                .issuedAt(now.minusSeconds(60)).expiresAt(now.plusSeconds(1740))
                .claim("azp", client).claim("sid", SID).claim("auth_time", now.minusSeconds(80).getEpochSecond())
                .claim("acr", "L2").claim("amr", List.of("LOCAL_PASSWORD")).claim("idem_service", client);
    }

    String signed(IdemJwtEncoder with, String typ, JwtClaimsSet claims) {
        JwsHeader.Builder header = JwsHeader.with(SignatureAlgorithm.RS256);
        if (typ != null) header.type(typ);
        return with.encode(JwtEncoderParameters.from(header.build(), claims)).getTokenValue();
    }

    String idToken(String client) {
        return signed(encoder, null, idTokenClaims(client).build());
    }

    String idToken(Consumer<JwtClaimsSet.Builder> change) {
        JwtClaimsSet.Builder claims = idTokenClaims("svc-a");
        change.accept(claims);
        return signed(encoder, null, claims.build());
    }

    ResponseEntity<String> call(String method, Map<String, String> params) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, RpInitiatedLogoutController.PATH);
        params.forEach(request::addParameter);
        return sut.logout(request);
    }

    ResponseEntity<String> get(String... pairs) {
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) params.put(pairs[i], pairs[i + 1]);
        return call("GET", params);
    }

    void assertRefused(String why, ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).as(why).isEqualTo(400);
        assertThat(response.getHeaders().getLocation()).as(why).isNull();
        assertThat(response.getBody()).as(why).contains("로그아웃을 진행할 수 없습니다").contains("invalid_request");
        assertThat(hub.logouts).as(why).isEmpty();
    }

    // ── 넘기는 것 ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("ID 토큰 · 등록된 돌아갈 곳 · state — 검증한 것을 hub 에 등록하고 브라우저를 hub 의 로그아웃 프런트로 보낸다(302)")
    void handsAValidRequestToHub() {
        ResponseEntity<String> response = get("id_token_hint", idToken("svc-a"), "post_logout_redirect_uri", AFTER, "state", "st 1&x=<y>");

        assertThat(response.getStatusCode().value()).isEqualTo(302);
        assertThat(response.getHeaders().getLocation()).hasToString(HubStub.LOGOUT_FRONT + "?req=1");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(response.getBody()).isNull();
        assertThat(hub.logouts).containsExactly(new LogoutStart("svc-a", SID, AFTER, "st 1&x=<y>"));
    }

    @Test
    @DisplayName("POST 로 와도 같다 — 303 으로 답해 브라우저가 다음 주소를 GET 으로 열게 한다")
    void postAnswersWithSeeOther() {
        ResponseEntity<String> response = call("POST", Map.of("id_token_hint", idToken("svc-a"), "post_logout_redirect_uri", AFTER));

        assertThat(response.getStatusCode().value()).isEqualTo(303);
        assertThat(response.getHeaders().getLocation()).hasToString(HubStub.LOGOUT_FRONT + "?req=1");
        assertThat(hub.logouts).containsExactly(new LogoutStart("svc-a", SID, AFTER, null));
    }

    @Test
    @DisplayName("만료된 ID 토큰도 받는다 — RP 는 오래전에 받은 것을 낸다. 서명과 iss 는 그대로 본다")
    void acceptsAnExpiredIdToken() {
        Instant longAgo = Instant.now().minusSeconds(3 * 24 * 3600);
        String expired = idToken(c -> c.issuedAt(longAgo).expiresAt(longAgo.plusSeconds(1800)));

        assertThat(get("id_token_hint", expired).getStatusCode().value()).isEqualTo(302);
        assertThat(hub.logouts).containsExactly(new LogoutStart("svc-a", SID, null, null));
    }

    @Test
    @DisplayName("ID 토큰 없이 와도 hub 로 간다 — 물을지는 hub 의 화면이 정한다. client_id 만 있으면 그 서비스의 돌아갈 곳을 대조한다")
    void withoutAnIdTokenHint() {
        assertThat(get().getStatusCode().value()).isEqualTo(302);
        assertThat(get("client_id", "svc-a").getStatusCode().value()).isEqualTo(302);
        assertThat(get("client_id", "svc-a", "post_logout_redirect_uri", AFTER, "state", "s").getStatusCode().value()).isEqualTo(302);

        assertThat(hub.logouts).containsExactly(new LogoutStart(null, null, null, null), new LogoutStart("svc-a", null, null, null),
                new LogoutStart("svc-a", null, AFTER, "s"));
    }

    @Test
    @DisplayName("서비스를 모르면(ID 토큰도 client_id 도 없다) 돌아갈 곳을 넘기지 않는다 — 대조할 것이 없다. state 도 같이 버린다")
    void withoutAClientTheReturnAddressIsDropped() {
        assertThat(get("post_logout_redirect_uri", AFTER, "state", "s").getStatusCode().value()).isEqualTo(302);
        assertThat(get("post_logout_redirect_uri", "https://evil.example/after").getStatusCode().value()).isEqualTo(302);

        assertThat(hub.logouts).containsExactly(new LogoutStart(null, null, null, null), new LogoutStart(null, null, null, null));
    }

    @Test
    @DisplayName("state 는 돌아갈 곳이 있을 때만 넘긴다")
    void stateOnlyTravelsWithAReturnAddress() {
        get("id_token_hint", idToken("svc-a"), "state", "s");

        assertThat(hub.logouts).containsExactly(new LogoutStart("svc-a", SID, null, null));
    }

    @Test
    @DisplayName("ID 토큰의 서비스가 꺼졌어도 로그아웃은 된다 — 서비스 이름과 돌아갈 곳 없이 세션만 넘긴다")
    void aRetiredClientCanStillLogOut() {
        assertThat(get("id_token_hint", idToken("svc-off")).getStatusCode().value()).isEqualTo(302);
        assertThat(get("id_token_hint", idToken("svc-gone")).getStatusCode().value()).isEqualTo(302);

        assertThat(hub.logouts).containsExactly(new LogoutStart(null, SID, null, null), new LogoutStart(null, SID, null, null));
    }

    // ── 거절 ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("우리가 낸 ID 토큰이 아니면 거절한다 — 고친 것 · 다른 키 · 다른 iss · 액세스 토큰 · 로그아웃 토큰 · sid 없음 · aud 둘 · 글자 뭉치")
    void refusesWhatIsNotOurIdToken() {
        String good = idToken("svc-a");
        String[] parts = good.split("\\.");
        String otherSession = Base64.getUrlEncoder().withoutPadding().encodeToString(
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8).replace(SID, "sid-of-someone-else-01").getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();

        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("본문을 고쳤다(다른 세션으로)", parts[0] + "." + otherSession + "." + parts[2]);
        bad.put("다른 키로 서명했다", signed(IssuerKeyTestSupport.newEncoder(), null, idTokenClaims("svc-a").build()));
        bad.put("iss 가 다르다", idToken(c -> c.issuer("https://other.example.org")));
        bad.put("액세스 토큰이다(azp 가 없다)", signed(encoder, null, JwtClaimsSet.builder().issuer(ISSUER).subject("pairwise-kim-svc-a")
                .audience(List.of("svc-a")).issuedAt(now).notBefore(now).expiresAt(now.plusSeconds(300)).claim("scope", List.of("openid", "profile"))
                .claim("sid", SID).claim("idem_service", "svc-a").build()));
        bad.put("로그아웃 토큰이다", signed(encoder, LogoutTokenFactory.TYPE, JwtClaimsSet.builder().issuer(ISSUER).subject("pairwise-kim-svc-a")
                .audience(List.of("svc-a")).issuedAt(now).expiresAt(now.plusSeconds(120)).id("j-1").claim("sid", SID)
                .claim("events", Map.of(LogoutTokenFactory.EVENT, Map.of())).build()));
        bad.put("로그아웃 토큰에 azp 를 넣어도", signed(encoder, null, idTokenClaims("svc-a").claim("events", Map.of(LogoutTokenFactory.EVENT, Map.of())).build()));
        bad.put("typ 이 logout+jwt 다", signed(encoder, LogoutTokenFactory.TYPE, idTokenClaims("svc-a").build()));
        bad.put("sid 가 없다", idToken(c -> c.claims(claims -> claims.remove("sid"))));
        bad.put("sid 가 글자가 아니다", idToken(c -> c.claim("sid", 17)));
        bad.put("aud 가 둘이다", idToken(c -> c.audience(List.of("svc-a", "svc-b"))));
        bad.put("aud 가 서비스 코드의 꼴이 아니다", idToken(c -> c.audience(List.of("https://rp-a.example.org/"))));
        bad.put("JWT 가 아니다", "not-a-jwt");
        bad.put("서명이 비었다", parts[0] + "." + parts[1] + ".");

        bad.forEach((why, hint) -> assertRefused(why, get("id_token_hint", hint, "post_logout_redirect_uri", AFTER)));
    }

    @Test
    @DisplayName("client_id — 등록된(켜진) client 여야 하고, ID 토큰과 같이 오면 그 aud 와 같아야 한다")
    void clientIdMustBeKnownAndMatch() {
        assertRefused("ID 토큰의 것과 다르다", get("id_token_hint", idToken("svc-a"), "client_id", "svc-b"));
        assertRefused("없는 client", get("client_id", "svc-none"));
        assertRefused("꺼진 client", get("client_id", "svc-off"));
        assertRefused("꼴이 다르다", get("client_id", "svc a<script>"));

        assertThat(get("id_token_hint", idToken("svc-a"), "client_id", "svc-a").getStatusCode().value()).isEqualTo(302);
    }

    @Test
    @DisplayName("post_logout_redirect_uri — 그 서비스에 등록된 값과 글자까지 같아야 한다. 아니면 어디로도 보내지 않는다")
    void postLogoutRedirectUriMustBeRegisteredExactly() {
        String hint = idToken("svc-a");
        assertRefused("등록되지 않은 주소", get("id_token_hint", hint, "post_logout_redirect_uri", "https://evil.example/after"));
        assertRefused("매개변수를 더했다", get("id_token_hint", hint, "post_logout_redirect_uri", AFTER + "&next=https://evil.example"));
        assertRefused("매개변수를 뺐다", get("id_token_hint", hint, "post_logout_redirect_uri", "https://rp-a.example.org/logged-out"));
        assertRefused("대소문자가 다르다", get("id_token_hint", hint, "post_logout_redirect_uri", AFTER.replace("logged-out", "Logged-Out")));
        assertRefused("다른 서비스에 등록된 주소", get("id_token_hint", hint, "post_logout_redirect_uri", "https://rp-b.example.org/bye"));
        assertRefused("client_id 로 와도 같다", get("client_id", "svc-b", "post_logout_redirect_uri", AFTER));
        assertRefused("꺼진 서비스의 주소로는 보내지 않는다", get("id_token_hint", idToken("svc-off"), "post_logout_redirect_uri", "https://rp-off.example.org/bye"));
    }

    @Test
    @DisplayName("같은 매개변수가 두 번 오거나 너무 길면 거절한다")
    void repeatedOrOversizedParametersAreRefused() {
        String hint = idToken("svc-a");
        for (String name : List.of("id_token_hint", "client_id", "post_logout_redirect_uri", "state")) {
            MockHttpServletRequest twice = new MockHttpServletRequest("GET", RpInitiatedLogoutController.PATH);
            twice.addParameter("id_token_hint", hint);
            twice.addParameter("client_id", "svc-a");
            twice.addParameter("post_logout_redirect_uri", AFTER);
            twice.addParameter("state", "s");
            twice.addParameter(name, twice.getParameter(name));
            assertRefused(name + " 두 번", sut.logout(twice));
        }
        assertRefused("state 가 길다", get("id_token_hint", hint, "post_logout_redirect_uri", AFTER, "state", "s".repeat(RpInitiatedLogoutController.MAX_STATE + 1)));
        assertRefused("주소가 길다", get("id_token_hint", hint, "post_logout_redirect_uri", AFTER + "&p=" + "x".repeat(RpInitiatedLogoutController.MAX_URI)));
        assertRefused("ID 토큰이 길다", get("id_token_hint", "a".repeat(RpInitiatedLogoutController.MAX_HINT + 1)));

        assertThat(get("id_token_hint", hint, "post_logout_redirect_uri", AFTER, "state", "s".repeat(RpInitiatedLogoutController.MAX_STATE))
                .getStatusCode().value()).isEqualTo(302);
    }

    @Test
    @DisplayName("오류 화면에는 요청의 값을 그리지 않는다")
    void theErrorPageDrawsNothingFromTheRequest() {
        ResponseEntity<String> response = get("client_id", "<script>alert(1)</script>", "state", "<img src=x>", "post_logout_redirect_uri", "javascript:alert(1)");

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getHeaders().getContentType()).hasToString("text/html;charset=UTF-8");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(response.getBody()).doesNotContain("script").doesNotContain("alert").doesNotContain("img");
    }

    // ── hub ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("hub 에 닿지 않으면 503 이다 — 아무것도 끝나지 않았다. 다시 하면 된다(Retry-After)")
    void hubDownMeans503() {
        hub.down = true;
        ResponseEntity<String> registering = get("id_token_hint", idToken("svc-a"));
        hub.down = false;
        hub.clientsDown = true;
        ResponseEntity<String> lookingUp = get("id_token_hint", idToken("svc-a"), "post_logout_redirect_uri", AFTER);

        for (ResponseEntity<String> response : List.of(registering, lookingUp)) {
            assertThat(response.getStatusCode().value()).isEqualTo(503);
            assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
            assertThat(response.getHeaders().getLocation()).isNull();
            assertThat(response.getBody()).contains("temporarily_unavailable");
        }
        assertThat(hub.logouts).isEmpty();
    }

    @Test
    @DisplayName("hub 가 받아들이지 않으면 400 이다 — gate 가 기억하는 프로파일과 hub 의 것이 그사이 달라졌다")
    void hubRefusalMeans400() {
        hub.refusesLogout = true;

        ResponseEntity<String> response = get("id_token_hint", idToken("svc-a"), "post_logout_redirect_uri", AFTER);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getHeaders().getLocation()).isNull();
    }
}
