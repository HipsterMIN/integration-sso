package io.github.hipstermin.idem.gate.issuer.authorization;

import static io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.REDIRECT;
import static io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.login;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.Flow;
import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.MemoryStore;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.net.URI;
import java.security.Principal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;

@DisplayName("인가 상태와 줄 사이 — 담을 수 없는 것은 거절하고(조용히 버리지 않는다), claim 의 타입을 프레임워크가 꺼내는 대로 되돌린다")
class AuthorizationMappingTest {

    static final String VERIFIER = AuthorizationServiceContract.VERIFIER;

    MemoryStore store = new MemoryStore();
    Flow flow;
    IdemAuthorizationService service;
    UserLogin login = login("kim", "svc-a", "sid-1");

    @BeforeEach
    void bind() {
        AuthorizationTestSupport.bindIssuer();
        flow = new Flow(store);
        service = flow.service;
    }

    @AfterEach
    void unbind() {
        AuthorizationTestSupport.unbindIssuer();
    }

    /** 인가 엔드포인트를 지난, 코드만 있는 인가 상태를 저장소에서 읽은 것. */
    private OAuth2Authorization pending() {
        return service.findByToken(flow.authorize(flow.clientA, login, "nonce-1", VERIFIER), AuthorizationServiceContract.CODE);
    }

    @Test
    @DisplayName("줄에 자리가 없는 속성이 붙은 인가 상태는 저장하지 않는다 — 동의 화면(state)·기기 흐름은 쓰지 않는다")
    void rejectsAttributesWithoutAColumn() {
        OAuth2Authorization withState = OAuth2Authorization.from(pending()).attribute("state", "consent-state").build();

        assertThatThrownBy(() -> service.save(withState)).isInstanceOf(IllegalStateException.class).hasMessageContaining("state");
    }

    @Test
    @DisplayName("우리 주체가 아니면 저장하지 않는다 — 메시지에 주체의 내용은 싣지 않는다(클래스 이름만)")
    void rejectsForeignPrincipal() {
        OAuth2Authorization foreign = OAuth2Authorization.from(pending())
                .attribute(Principal.class.getName(), new TestingAuthenticationToken("hong-gildong", "secret-pw")).build();

        assertThatThrownBy(() -> service.save(foreign)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TestingAuthenticationToken").hasMessageNotContaining("hong-gildong").hasMessageNotContaining("secret-pw");
    }

    @Test
    @DisplayName("주체의 sub 와 principal name 이 다르면 저장하지 않는다")
    void rejectsPrincipalNameMismatch() {
        OAuth2Authorization renamed = OAuth2Authorization.from(pending()).principalName("someone-else").build();

        assertThatThrownBy(() -> service.save(renamed)).isInstanceOf(IllegalStateException.class).hasMessageContaining("principal name");
    }

    @Test
    @DisplayName("인가 코드 흐름이 아닌 인가 상태는 저장하지 않는다 — client_credentials 를 실수로 켜도 줄이 생기지 않는다")
    void rejectsOtherGrantTypes() {
        OAuth2Authorization machine = OAuth2Authorization.from(pending()).authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS).build();

        assertThatThrownBy(() -> service.save(machine)).isInstanceOf(IllegalStateException.class).hasMessageContaining("client_credentials");
    }

    @Test
    @DisplayName("처음 저장하는 인가 상태에 값을 모르는 토큰(자리표시)이 있으면 저장하지 않는다 — 해시를 안다고 줄을 만들 수 없다")
    void rejectsPlaceholderTokensOnFirstSave() {
        OAuth2Authorization read = pending();
        OAuth2Authorization disguisedAsNew = OAuth2Authorization.from(service.findById(read.getId()))
                .id("brand-new-id").attributes(attributes -> attributes.remove(IdemAuthorizationService.LOADED)).build();

        assertThatThrownBy(() -> service.save(disguisedAsNew)).isInstanceOf(IllegalStateException.class).hasMessageContaining("값을 모르는 토큰");
        assertThat(store.findById("brand-new-id")).isNull();
    }

    @Test
    @DisplayName("되살릴 수 없는 타입의 claim 은 저장하지 않는다 — 어느 claim 인지 말한다")
    void rejectsClaimsThatCannotBeRestored() {
        OAuth2Authorization read = pending();
        Instant now = Instant.now();
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-value", now, now.plusSeconds(300), Set.of("openid"));
        OAuth2Authorization odd = OAuth2Authorization.from(read).token(access, metadata ->
                metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, Map.of("sub", "x", "weird", Optional.of(1)))).build();

        assertThatThrownBy(() -> service.save(odd)).isInstanceOf(IllegalStateException.class).hasMessageContaining("weird").hasMessageContaining("Optional");
    }

    @Test
    @DisplayName("claim 을 JSON 으로 썼다가 읽어도 프레임워크가 꺼내는 타입이다 — iat·exp·nbf 는 Instant, auth_time 은 Date, 나머지는 JSON 값")
    void restoresClaimTypesTheFrameworkCasts() throws Exception {
        OAuth2Authorization read = pending();
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Map<String, Object> accessClaims = new LinkedHashMap<>();
        accessClaims.put("iss", URI.create("https://gate.example.org").toURL());
        accessClaims.put("sub", login.subject());
        accessClaims.put("aud", List.of("svc-a"));
        accessClaims.put("iat", now);
        accessClaims.put("nbf", now);
        accessClaims.put("exp", now.plusSeconds(300));
        accessClaims.put("scope", Set.of("openid"));
        accessClaims.put("cnf", Map.of("jkt", "thumb", "nested", List.of(1, 2)));
        accessClaims.put("idem_flag", true);
        accessClaims.put("none", null);
        Map<String, Object> idClaims = new LinkedHashMap<>(Map.of("sub", login.subject(), "aud", List.of("svc-a"), "iat", now,
                "exp", now.plusSeconds(1800), "auth_time", Date.from(login.authTime()), "sid", "sid-1", "updated_at", 1_700_000_000L));
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-value", now, now.plusSeconds(300), Set.of("openid"));
        OidcIdToken idToken = new OidcIdToken("id-token-value", now, now.plusSeconds(1800), idClaims);
        service.save(OAuth2Authorization.from(read)
                .token(access, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, accessClaims))
                .token(idToken, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, idClaims)).build());

        OAuth2Authorization back = service.findByToken("access-value", OAuth2TokenType.ACCESS_TOKEN);

        Map<String, Object> a = back.getAccessToken().getClaims();
        assertThat(a.get("iat")).isEqualTo(now);
        assertThat(a.get("nbf")).isEqualTo(now);
        assertThat(a.get("exp")).isEqualTo(now.plusSeconds(300));
        assertThat(back.getAccessToken().isBeforeUse()).isFalse();               // 프레임워크가 nbf 를 Instant 로 캐스팅한다
        assertThat(back.getAccessToken().isActive()).isTrue();
        assertThat(a).containsEntry("iss", "https://gate.example.org").containsEntry("aud", List.of("svc-a"))
                .containsEntry("scope", List.of("openid")).containsEntry("idem_flag", true).doesNotContainKey("none");
        assertThat(a.get("cnf")).isEqualTo(Map.of("jkt", "thumb", "nested", List.of(1, 2)));
        OidcIdToken id = back.getToken(OidcIdToken.class).getToken();
        Date authTime = id.getClaim("auth_time");                                 // JwtGenerator 가 refresh 때 이렇게 꺼낸다
        assertThat(authTime).isEqualTo(Date.from(login.authTime()));
        assertThat(id.getAuthenticatedAt()).isEqualTo(login.authTime());
        assertThat(id.<String>getClaim("sid")).isEqualTo("sid-1");
        assertThat(id.getAudience()).containsExactly("svc-a");
        assertThat(((Number) id.getClaim("updated_at")).longValue()).isEqualTo(1_700_000_000L);   // 우리가 모르는 시각 claim 은 숫자 그대로
        // 줄에 쓴 것은 초 단위 숫자다
        assertThat(store.findById(read.getId()).access().claims()).contains("\"exp\":" + now.plusSeconds(300).getEpochSecond());
        assertThat(store.findById(read.getId()).access().scopes()).containsExactly("openid");
    }

    @Test
    @DisplayName("인가 요청의 nonce 가 배열이거나(같은 이름이 두 번 왔다) NUL 글자가 들었으면 남기지 않는다 — 저장도 토큰 발급도 500 이 되지 않는다")
    void dropsMalformedRequestParameters() {
        OAuth2Authorization read = pending();
        OAuth2AuthorizationRequest original = read.getAttribute(OAuth2AuthorizationRequest.class.getName());
        for (Object badNonce : new Object[] {new String[] {"a", "b"}, "with\0nul", ""}) {
            Map<String, Object> extra = new LinkedHashMap<>(original.getAdditionalParameters());
            extra.put("nonce", badNonce);
            OAuth2AuthorizationRequest request = OAuth2AuthorizationRequest.from(original).additionalParameters(extra).build();
            OAuth2Authorization fresh = OAuth2Authorization.withRegisteredClient(flow.clientA).principalName(login.subject())
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(Set.of("openid"))
                    .attribute(Principal.class.getName(), new IdemUserAuthentication(login))
                    .attribute(OAuth2AuthorizationRequest.class.getName(), request)
                    .token(new OAuth2AuthorizationCode("code-" + System.nanoTime(), Instant.now(), Instant.now().plusSeconds(60))).build();

            service.save(fresh);

            AuthorizationRow row = store.findById(fresh.getId());
            assertThat(row.nonce()).isNull();
            assertThat(row.codeChallenge()).isEqualTo(AuthorizationTestSupport.s256(VERIFIER));
            assertThat(row.redirectUri()).isEqualTo(REDIRECT);
        }
    }

    @Test
    @DisplayName("줄의 만료는 가장 늦게 끝나는 토큰의 만료다. scope 는 정렬해서 쓴다")
    void rowExpiryIsTheLatestTokenExpiry() {
        OAuth2Authorization read = pending();
        AuthorizationRow codeOnly = store.findById(read.getId());
        assertThat(codeOnly.expiresAt()).isEqualTo(codeOnly.code().expiresAt());
        assertThat(codeOnly.requestScopes()).containsExactly("openid", "profile");

        Instant now = Instant.now();
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-value", now, now.plusSeconds(300),
                Set.of("profile", "openid"));
        service.save(OAuth2Authorization.from(read).token(access).build());

        AuthorizationRow withAccess = store.findById(read.getId());
        assertThat(withAccess.expiresAt()).isEqualTo(withAccess.access().expiresAt()).isAfter(codeOnly.expiresAt());
        assertThat(withAccess.access().scopes()).containsExactly("openid", "profile");
        assertThat(withAccess.access().claims()).isNull();                       // claim 메타데이터 없이 온 토큰
    }
}
