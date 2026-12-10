package io.github.hipstermin.idem.gate.issuer.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import io.github.hipstermin.idem.gate.issuer.token.AccessDeniedByHub;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.web.OAuth2ClientAuthenticationFilter;
import org.springframework.security.oauth2.server.authorization.web.OAuth2TokenRevocationEndpointFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

@DisplayName("토큰 엔드포인트의 감사 — 코드 교환 · 거절 · client 인증 실패 · 폐기를 적고, 응답은 프레임워크의 것 그대로다")
class TokenEndpointAuditTest {

    static final Instant T = Instant.parse("2026-12-06T08:30:15Z");
    static final UserLogin KIM = new UserLogin("user-kim", "pairwise-kim-svc-a", "svc-a", "L2", "LOCAL_PASSWORD", T.minusSeconds(20), "sid-1");
    static final RegisteredClient SVC_A = RegisteredClient.withId("svc-a").clientId("svc-a").clientSecret("{noop}x")
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
            .redirectUri("https://rp-a.example.org/callback").scope("openid").build();
    static final OAuth2ClientAuthenticationToken AS_SVC_A = new OAuth2ClientAuthenticationToken(SVC_A, ClientAuthenticationMethod.CLIENT_SECRET_BASIC, "x");

    /** 인가 상태의 대역 — 토큰으로 찾는 것만. 무엇으로 찾았는지 남긴다. */
    static final class FakeAuthorizations implements OAuth2AuthorizationService {
        final Map<String, OAuth2Authorization> byToken = new HashMap<>();
        final List<String> lookups = new ArrayList<>();
        boolean broken;

        @Override
        public void save(OAuth2Authorization authorization) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void remove(OAuth2Authorization authorization) {
            throw new UnsupportedOperationException();
        }

        @Override
        public OAuth2Authorization findById(String id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public OAuth2Authorization findByToken(String token, OAuth2TokenType type) {
            lookups.add((type == null ? "any" : type.getValue()) + ":" + token);
            if (broken) throw new IllegalStateException("대역: 읽지 못한다");
            return byToken.get(token);
        }
    }

    final RecordingIssuerAudit audit = new RecordingIssuerAudit();
    final FakeAuthorizations authorizations = new FakeAuthorizations();
    final TokenEndpointAudit sut = new TokenEndpointAudit(audit, authorizations);
    final AtomicInteger passedOn = new AtomicInteger();
    final AuthenticationFailureHandler nextFailure = (request, response, exception) -> passedOn.incrementAndGet();
    final AuthenticationSuccessHandler nextSuccess = (request, response, authentication) -> passedOn.incrementAndGet();
    final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** 인증을 마친 client 의 토큰 요청 — 프레임워크는 실패 처리기를 부르기 전에 보안 컨텍스트를 비운다. client 는 요청에 있다. */
    static MockHttpServletRequest tokenRequestAs(String client, String grant) {
        MockHttpServletRequest request = tokenRequest(grant);
        request.addHeader("Authorization", basic(client, "the-right-secret"));
        return request;
    }

    static MockHttpServletRequest tokenRequest(String grant) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.setRemoteAddr("203.0.113.7");
        if (grant != null) request.setParameter("grant_type", grant);
        return request;
    }

    /** @param codeUsed 그 코드로 이미 토큰이 나갔다(코드는 무효가 되고 액세스 토큰이 있다) */
    static OAuth2Authorization authorization(String id, UserLogin login, boolean codeUsed) {
        return authorization(id, login, codeUsed, codeUsed);
    }

    static OAuth2Authorization authorization(String id, UserLogin login, boolean codeInvalidated, boolean tokensIssued) {
        OAuth2AuthorizationCode code = new OAuth2AuthorizationCode("code-" + id, T, T.plusSeconds(300));
        OAuth2Authorization.Builder builder = OAuth2Authorization.withRegisteredClient(SVC_A).id(id).principalName(login.userId())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .attribute(Principal.class.getName(), new IdemUserAuthentication(login))
                .token(code, metadata -> metadata.put(OAuth2Authorization.Token.INVALIDATED_METADATA_NAME, codeInvalidated));
        if (tokensIssued) {
            builder.accessToken(new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "at-of-" + id, T, T.plusSeconds(300), Set.of("openid")));
        }
        return builder.build();
    }

    static String basic(String id, String secret) {
        return "Basic " + Base64.getEncoder().encodeToString((id + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    IssuerAuditEvent only() {
        assertThat(audit.events).hasSize(1);
        return audit.events.get(0);
    }

    // ── 거절 ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("거절: 인증을 마친 client 의 이름으로 한 줄 — 오류 코드와 요청 종류. 응답은 다음 처리기가 쓴다. refresh 토큰으로는 찾지 않는다"
            + "(그 조회는 재사용 탐지를 겸한다 — 두 번 부르면 두 번 적힌다)")
    void denied_recordsTheClientAndPassesOn() throws Exception {
        MockHttpServletRequest request = tokenRequestAs("svc-a", "refresh_token");
        request.setParameter("refresh_token", "rt-unknown");

        sut.denied(nextFailure).onAuthenticationFailure(request, response, new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));

        IssuerAuditEvent event = only();
        assertThat(event.action()).isEqualTo("OIDC_TOKEN_DENIED");
        assertThat(event.success()).isFalse();
        assertThat(event.actorType()).isEqualTo("AGENCY");
        assertThat(event.actorId()).isEqualTo("svc-a");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.detail()).isEqualTo("invalid_grant");
        assertThat(event.sourceIp()).isEqualTo("203.0.113.7");
        assertThat(event.metadata()).isEqualTo(Map.of("error", "invalid_grant", "grant", "refresh_token"));
        assertThat(passedOn).hasValue(1);
        assertThat(authorizations.lookups).isEmpty();
        assertThat(String.valueOf(event)).doesNotContain("rt-unknown", "the-right-secret");
    }

    @Test
    @DisplayName("거절: 이 client 에 내준 코드가 다시 오면 누구의 로그인인지 적는다 — 그 코드로 이미 토큰이 나갔으면 codeUsed(세션이 끝나 폐기된 코드는 아니다). "
            + "남의 코드 · 모르는 코드는 client 의 이름으로만")
    void denied_knownCodeNamesTheUser() throws Exception {
        authorizations.byToken.put("code-used", authorization("auth-1", KIM, true));
        authorizations.byToken.put("code-late", authorization("auth-2", KIM, false));
        authorizations.byToken.put("code-revoked", authorization("auth-4", KIM, true, false));         // 세션이 끝나 폐기됐다 — 쓰인 적은 없다
        authorizations.byToken.put("code-of-b", authorization("auth-3",
                new UserLogin("user-lee", "pairwise-lee-svc-b", "svc-b", "L2", "LOCAL_PASSWORD", T, "sid-9"), true));
        AuthenticationFailureHandler handler = sut.denied(nextFailure);

        for (String code : List.of("code-used", "code-late", "code-of-b", "code-nobody", "code-revoked")) {
            MockHttpServletRequest request = tokenRequestAs("svc-a", "authorization_code");
            request.setParameter("code", code);
            handler.onAuthenticationFailure(request, response, new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));
        }

        assertThat(audit.events).hasSize(5);
        IssuerAuditEvent used = audit.events.get(0);
        assertThat(used.actorType()).isEqualTo("USER");
        assertThat(used.actorId()).isEqualTo("user-kim");
        assertThat(used.clientId()).isEqualTo("svc-a");
        assertThat(used.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(used.resourceId()).isEqualTo("auth-1");
        assertThat(used.detail()).isEqualTo("invalid_grant");
        assertThat(used.metadata()).isEqualTo(Map.of("sid", "sid-1", "codeUsed", true, "error", "invalid_grant", "grant", "authorization_code"));
        IssuerAuditEvent late = audit.events.get(1);
        assertThat(late.actorId()).isEqualTo("user-kim");
        assertThat(late.resourceId()).isEqualTo("auth-2");
        assertThat(late.metadata()).doesNotContainKey("codeUsed");
        for (IssuerAuditEvent other : audit.events.subList(2, 4)) {
            assertThat(other.actorType()).isEqualTo("AGENCY");
            assertThat(other.actorId()).isEqualTo("svc-a");
            assertThat(other.resourceId()).isNull();
            assertThat(other.metadata()).isEqualTo(Map.of("error", "invalid_grant", "grant", "authorization_code"));
        }
        IssuerAuditEvent revoked = audit.events.get(4);
        assertThat(revoked.actorId()).isEqualTo("user-kim");
        assertThat(revoked.resourceId()).isEqualTo("auth-4");
        assertThat(revoked.metadata()).doesNotContainKey("codeUsed");
        assertThat(authorizations.lookups).containsExactly("code:code-used", "code:code-late", "code:code-of-b", "code:code-nobody", "code:code-revoked");
        assertThat(String.valueOf(audit.events)).doesNotContain("code-used", "code-late", "code-of-b", "code-nobody", "code-revoked", "user-lee",
                "at-of-");
        assertThat(passedOn).hasValue(5);
    }

    @Test
    @DisplayName("거절: hub 가 거부한 것은 누구의 어느 세션인지 적는다 — 까닭은 hub 의 오류 코드")
    void denied_byHub() throws Exception {
        sut.denied(nextFailure).onAuthenticationFailure(tokenRequestAs("svc-a", "refresh_token"), response,
                new AccessDeniedByHub(new OAuth2Error("invalid_grant", "E-HUB-120", null), KIM, "auth-1"));

        IssuerAuditEvent event = only();
        assertThat(event.actorType()).isEqualTo("USER");
        assertThat(event.actorId()).isEqualTo("user-kim");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceId()).isEqualTo("auth-1");
        assertThat(event.success()).isFalse();
        assertThat(event.detail()).isEqualTo("E-HUB-120");
        assertThat(event.metadata()).isEqualTo(Map.of("sid", "sid-1", "deniedBy", "hub", "error", "invalid_grant", "grant", "refresh_token"));
        assertThat(passedOn).hasValue(1);
    }

    @Test
    @DisplayName("거절이 아닌 것은 적지 않는다 — hub 에 닿지 못한 것(temporarily_unavailable), OAuth 오류가 아닌 것. 응답은 그대로 넘긴다")
    void denied_notADenial() throws Exception {
        AuthenticationFailureHandler handler = sut.denied(nextFailure);

        handler.onAuthenticationFailure(tokenRequest("refresh_token"), response,
                new OAuth2AuthenticationException(new OAuth2Error("temporarily_unavailable")));
        handler.onAuthenticationFailure(tokenRequest("refresh_token"), response, new BadCredentialsException("x"));

        assertThat(audit.events).isEmpty();
        assertThat(passedOn).hasValue(2);
    }

    @Test
    @DisplayName("거절: 요청 종류는 우리가 받는 둘만 그대로 적는다 — 그 밖은 other, 없으면 비운다. client 를 모르면 비운다. 찾다 실패해도 적고 넘긴다")
    void denied_edges() throws Exception {
        AuthenticationFailureHandler handler = sut.denied(nextFailure);
        OAuth2AuthenticationException unsupported = new OAuth2AuthenticationException(new OAuth2Error("unsupported_grant_type"));

        handler.onAuthenticationFailure(tokenRequest("client_credentials<script>"), response, unsupported);
        handler.onAuthenticationFailure(tokenRequest(null), response, new OAuth2AuthenticationException(new OAuth2Error("invalid_request")));
        authorizations.broken = true;
        MockHttpServletRequest request = tokenRequest("authorization_code");
        request.setParameter("code", "code-x");
        handler.onAuthenticationFailure(request, response, new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));

        assertThat(audit.events).hasSize(3);
        assertThat(audit.events.get(0).metadata()).isEqualTo(Map.of("error", "unsupported_grant_type", "grant", "other"));
        assertThat(audit.events.get(0).actorId()).isNull();           // 요청에 client 가 없다
        assertThat(audit.events.get(0).clientId()).isNull();
        assertThat(audit.events.get(1).metadata()).isEqualTo(Map.of("error", "invalid_request"));
        assertThat(audit.events.get(2).actorType()).isEqualTo("AGENCY");
        assertThat(audit.events.get(2).detail()).isEqualTo("invalid_grant");
        assertThat(passedOn).hasValue(3);
    }

    // ── client 인증 실패 ────────────────────────────────────────────────────

    @Test
    @DisplayName("client 인증 실패: 적고, 프레임워크의 기본과 같게 답한다 — invalid_client 는 401, 그 밖은 400, 본문은 오류 코드뿐(설명을 내보내지 않는다). "
            + "Basic 으로 시도한 실패의 401 에는 WWW-Authenticate 를 단다(RFC 6749 §5.2)")
    void clientRejected_answersLikeTheFramework() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("someone", "x"));
        MockHttpServletRequest request = tokenRequest("refresh_token");
        request.addHeader("Authorization", basic("svc-a", "wrong-secret"));

        sut.clientRejected().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_client", "Client authentication failed: client_secret", "https://example/err")));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Basic realm=\"idem\"");
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString()).isEqualTo("{\"error\":\"invalid_client\"}");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        IssuerAuditEvent event = only();
        assertThat(event.action()).isEqualTo("OIDC_CLIENT_AUTH_FAILED");
        assertThat(event.success()).isFalse();
        assertThat(event.actorType()).isEqualTo("AGENCY");
        assertThat(event.actorId()).isEqualTo("svc-a");
        assertThat(event.detail()).isEqualTo("invalid_client");
        assertThat(event.sourceIp()).isEqualTo("203.0.113.7");
        assertThat(event.metadata()).isEqualTo(Map.of("error", "invalid_client", "grant", "refresh_token", "endpoint", "/oauth2/token"));
        assertThat(String.valueOf(event)).doesNotContain("wrong-secret");
        assertThat(authorizations.lookups).isEmpty();

        // 다른 엔드포인트의 것도 같다 — 어디서 났는지 남는다
        MockHttpServletResponse second = new MockHttpServletResponse();
        MockHttpServletRequest introspect = new MockHttpServletRequest("POST", "/oauth2/introspect");
        introspect.setRemoteAddr("203.0.113.8");
        introspect.setParameter("client_id", "svc-b");
        sut.clientRejected().onAuthenticationFailure(introspect, second, new OAuth2AuthenticationException(new OAuth2Error("invalid_client")));
        assertThat(second.getStatus()).isEqualTo(401);
        assertThat(second.getHeader("WWW-Authenticate")).as("폼으로 보낸 인증의 실패에는 달지 않는다").isNull();
        assertThat(audit.events.get(1).action()).isEqualTo("OIDC_CLIENT_AUTH_FAILED");
        assertThat(audit.events.get(1).actorId()).isEqualTo("svc-b");
        assertThat(audit.events.get(1).metadata()).isEqualTo(Map.of("error", "invalid_client", "endpoint", "/oauth2/introspect"));

        // OAuth 오류가 아니어도 invalid_client 로 닫는다
        MockHttpServletResponse third = new MockHttpServletResponse();
        sut.clientRejected().onAuthenticationFailure(tokenRequest(null), third, new BadCredentialsException("x"));
        assertThat(third.getStatus()).isEqualTo(401);
        assertThat(third.getContentAsString()).isEqualTo("{\"error\":\"invalid_client\"}");
        assertThat(audit.events.get(2).action()).isEqualTo("OIDC_CLIENT_AUTH_FAILED");
        assertThat(audit.events.get(2).actorId()).isNull();
    }

    @Test
    @DisplayName("client 인증 단계의 invalid_grant 는 토큰 요청의 거절이다(프레임워크가 코드 교환의 PKCE 검사를 여기서 한다) — 400 이고, "
            + "이 client 에 내준 코드면 누구의 로그인인지 적는다(verifier 가 틀렸다 = 코드가 새어 나갔을 수 있다). 모르는 코드는 client 의 이름으로")
    void clientRejected_invalidGrantIsATokenDenial() throws Exception {
        authorizations.byToken.put("code-real", authorization("auth-1", KIM, false));

        MockHttpServletRequest wrongVerifier = tokenRequest("authorization_code");
        wrongVerifier.addHeader("Authorization", basic("svc-a", "the-right-secret"));
        wrongVerifier.setParameter("code", "code-real");
        sut.clientRejected().onAuthenticationFailure(wrongVerifier, response, new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString()).isEqualTo("{\"error\":\"invalid_grant\"}");
        IssuerAuditEvent event = only();
        assertThat(event.action()).isEqualTo("OIDC_TOKEN_DENIED");
        assertThat(event.actorType()).isEqualTo("USER");
        assertThat(event.actorId()).isEqualTo("user-kim");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceId()).isEqualTo("auth-1");
        assertThat(event.detail()).isEqualTo("invalid_grant");
        assertThat(event.metadata()).isEqualTo(Map.of("sid", "sid-1", "error", "invalid_grant", "grant", "authorization_code", "endpoint", "/oauth2/token"));
        assertThat(String.valueOf(event)).doesNotContain("code-real", "the-right-secret");

        MockHttpServletRequest unknownCode = tokenRequest("authorization_code");
        unknownCode.addHeader("Authorization", basic("svc-a", "the-right-secret"));
        unknownCode.setParameter("code", "code-nobody");
        sut.clientRejected().onAuthenticationFailure(unknownCode, new MockHttpServletResponse(),
                new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));
        assertThat(audit.events.get(1).action()).isEqualTo("OIDC_TOKEN_DENIED");
        assertThat(audit.events.get(1).actorType()).isEqualTo("AGENCY");
        assertThat(audit.events.get(1).actorId()).isEqualTo("svc-a");
        assertThat(audit.events.get(1).resourceId()).isNull();

        // 다른 client 가 그 코드를 들고 왔다 — 그 client 의 이름으로만(남의 로그인을 그 client 의 사건에 붙이지 않는다)
        MockHttpServletRequest byOther = tokenRequest("authorization_code");
        byOther.setParameter("client_id", "svc-b");
        byOther.setParameter("code", "code-real");
        sut.clientRejected().onAuthenticationFailure(byOther, new MockHttpServletResponse(),
                new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));
        assertThat(audit.events.get(2).actorType()).isEqualTo("AGENCY");
        assertThat(audit.events.get(2).actorId()).isEqualTo("svc-b");
        assertThat(String.valueOf(audit.events.get(2))).doesNotContain("user-kim");
    }

    @Test
    @DisplayName("client 인증 실패의 답은 프레임워크의 기본 처리와 글자까지 같다 — 프레임워크의 필터를 그대로 돌려 견준다(판이 올라 기본이 바뀌면 여기서 드러난다)")
    void clientRejected_sameAsTheFrameworkDefault() throws Exception {
        for (OAuth2Error error : List.of(new OAuth2Error("invalid_client"), new OAuth2Error("invalid_client", "설명", "https://example.org/err"),
                new OAuth2Error("invalid_grant"), new OAuth2Error("invalid_request", "client_id", null))) {
            OAuth2AuthenticationException exception = new OAuth2AuthenticationException(error);
            MockHttpServletResponse byFramework = new MockHttpServletResponse();
            OAuth2ClientAuthenticationFilter filter = new OAuth2ClientAuthenticationFilter(authentication -> {
                throw exception;
            }, request -> true);
            filter.setAuthenticationConverter(request -> new TestingAuthenticationToken("svc-a", "s"));
            filter.doFilter(tokenRequest("refresh_token"), byFramework, new MockFilterChain());

            MockHttpServletResponse byUs = new MockHttpServletResponse();
            sut.clientRejected().onAuthenticationFailure(tokenRequest("refresh_token"), byUs, exception);

            assertThat(byFramework.getContentAsString()).as("프레임워크의 답").isNotBlank();
            assertThat(byUs.getStatus()).as(error.toString()).isEqualTo(byFramework.getStatus());
            assertThat(byUs.getContentAsString()).isEqualTo(byFramework.getContentAsString());
            assertThat(byUs.getContentType()).isEqualTo(byFramework.getContentType());
            assertThat(byUs.getHeaderNames()).containsExactlyInAnyOrderElementsOf(byFramework.getHeaderNames());
        }
    }

    @Test
    @DisplayName("폐기의 답도 프레임워크의 기본 처리와 같다 — 프레임워크의 필터를 그대로 돌려 견준다")
    void revoked_sameAsTheFrameworkDefault() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(AS_SVC_A);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/revoke");
        request.setServletPath("/oauth2/revoke");
        request.setParameter("token", "rt-unknown");
        MockHttpServletResponse byFramework = new MockHttpServletResponse();
        OAuth2TokenRevocationEndpointFilter filter = new OAuth2TokenRevocationEndpointFilter(authentication -> authentication);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, byFramework, chain);
        assertThat(chain.getRequest()).as("필터가 요청을 받아 답했다(넘기지 않았다)").isNull();

        MockHttpServletResponse byUs = new MockHttpServletResponse();
        sut.revoked().onAuthenticationSuccess(request, byUs, new OAuth2TokenRevocationAuthenticationToken("rt-unknown", AS_SVC_A, null));

        assertThat(byUs.getStatus()).isEqualTo(byFramework.getStatus()).isEqualTo(200);
        assertThat(byUs.getContentAsString()).isEqualTo(byFramework.getContentAsString()).isEmpty();
        assertThat(byUs.getHeaderNames()).containsExactlyInAnyOrderElementsOf(byFramework.getHeaderNames());
    }

    @Test
    @DisplayName("요청이 대는 client — Basic 헤더의 이름(없으면 client_id). 서비스 코드의 꼴이 아니면 적지 않는다: 요청이 준 아무 글자가 감사에 들어가지 않는다")
    void claimedClient() {
        assertThat(claimed(basic("svc-a", "s"), null)).isEqualTo("svc-a");
        assertThat(claimed("basic " + Base64.getEncoder().encodeToString("svc_b-2:s".getBytes(StandardCharsets.UTF_8)), null)).isEqualTo("svc_b-2");
        assertThat(claimed(basic("svc%2Da", "s"), null)).isEqualTo("svc-a");                 // 헤더의 이름은 폼 부호화돼 온다(RFC 6749 §2.3.1)
        assertThat(claimed(null, "svc-b")).isEqualTo("svc-b");
        assertThat(claimed(basic("svc-a", "s"), "svc-b")).isEqualTo("svc-a");                // 헤더가 먼저다
        assertThat(claimed("Basic !!!not-base64!!!", "svc-b")).isEqualTo("svc-b");
        assertThat(claimed("Basic " + Base64.getEncoder().encodeToString("no-colon".getBytes(StandardCharsets.UTF_8)), "svc-b")).isEqualTo("svc-b");
        assertThat(claimed("Bearer abc", "svc-b")).isEqualTo("svc-b");
        assertThat(claimed(null, null)).isNull();
        // 꼴이 아닌 것 — 빈칸 · 한글 · 꺾쇠 · 줄바꿈 · 너무 길거나 짧은 것
        for (String odd : Set.of("svc a", "서비스", "<script>", "svc-a\nINFO forged", "a", "x".repeat(51), "svc/a", "")) {
            assertThat(claimed(null, odd)).as(odd).isNull();
            assertThat(claimed(basic(odd, "s"), null)).as("basic %s", odd).isNull();
        }
        assertThat(claimed(null, "x".repeat(50))).hasSize(50);
    }

    static String claimed(String authorizationHeader, String clientIdParameter) {
        MockHttpServletRequest request = tokenRequest(null);
        if (authorizationHeader != null) request.addHeader("Authorization", authorizationHeader);
        if (clientIdParameter != null) request.setParameter("client_id", clientIdParameter);
        return TokenEndpointAudit.claimedClient(request);
    }

    // ── 발급 · 폐기 ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("발급: 코드 교환이면 한 줄 — 누가 · 어느 서비스에 · 어느 인가 상태로. refresh 로 다시 받은 것은 적지 않는다. 응답은 다음 처리기가 쓴다")
    void issued() throws Exception {
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "at-1", T, T.plusSeconds(300), Set.of("openid"));
        authorizations.byToken.put("at-1", authorization("auth-1", KIM, true));
        OAuth2AccessTokenAuthenticationToken token = new OAuth2AccessTokenAuthenticationToken(SVC_A, AS_SVC_A, access);
        AuthenticationSuccessHandler handler = sut.issued(nextSuccess);

        handler.onAuthenticationSuccess(tokenRequest("refresh_token"), response, token);
        assertThat(audit.events).isEmpty();
        handler.onAuthenticationSuccess(tokenRequest("authorization_code"), response, new TestingAuthenticationToken("x", "y"));
        assertThat(audit.events).isEmpty();

        handler.onAuthenticationSuccess(tokenRequest("authorization_code"), response, token);

        IssuerAuditEvent event = only();
        assertThat(event.action()).isEqualTo("OIDC_TOKEN_ISSUED");
        assertThat(event.success()).isTrue();
        assertThat(event.actorType()).isEqualTo("USER");
        assertThat(event.actorId()).isEqualTo("user-kim");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceType()).isEqualTo("OIDC_AUTHORIZATION");
        assertThat(event.resourceId()).isEqualTo("auth-1");
        assertThat(event.sourceIp()).isEqualTo("203.0.113.7");
        assertThat(event.metadata()).isEqualTo(Map.of("sid", "sid-1", "grant", "authorization_code", "scope", "openid"));
        assertThat(String.valueOf(event)).doesNotContain("at-1");
        assertThat(authorizations.lookups).containsExactly("access_token:at-1");
        assertThat(passedOn).hasValue(3);

        // 인가 상태를 읽지 못해도 적고 넘긴다 — 누구인지는 빠진다
        authorizations.broken = true;
        handler.onAuthenticationSuccess(tokenRequest("authorization_code"), response, token);
        assertThat(audit.events).hasSize(2);
        assertThat(audit.events.get(1).actorType()).isEqualTo("AGENCY");
        assertThat(audit.events.get(1).actorId()).isEqualTo("svc-a");
        assertThat(passedOn).hasValue(4);
    }

    @Test
    @DisplayName("폐기: 우리가 내준 토큰이면 한 줄(누구의 어느 서비스 토큰인가) — 모르는 토큰의 폐기 요청은 적지 않는다. 답은 어느 쪽이든 200 이다")
    void revoked() throws Exception {
        authorizations.byToken.put("rt-1", authorization("auth-1", KIM, true));
        AuthenticationSuccessHandler handler = sut.revoked();

        handler.onAuthenticationSuccess(new MockHttpServletRequest("POST", "/oauth2/revoke"), response,
                new OAuth2TokenRevocationAuthenticationToken("rt-unknown", AS_SVC_A, null));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(audit.events).isEmpty();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/revoke");
        request.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse answered = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request, answered, new OAuth2TokenRevocationAuthenticationToken("rt-1", AS_SVC_A, null));

        assertThat(answered.getStatus()).isEqualTo(200);
        assertThat(answered.getContentAsString()).isEmpty();
        IssuerAuditEvent event = only();
        assertThat(event.action()).isEqualTo("OIDC_TOKEN_REVOKED");
        assertThat(event.actorId()).isEqualTo("user-kim");
        assertThat(event.clientId()).isEqualTo("svc-a");
        assertThat(event.resourceId()).isEqualTo("auth-1");
        assertThat(event.sourceIp()).isEqualTo("203.0.113.7");
        assertThat(event.metadata()).isEqualTo(Map.of("sid", "sid-1", "requestedBy", "client"));
        assertThat(String.valueOf(event)).doesNotContain("rt-1");
        assertThat(authorizations.lookups).containsExactly("any:rt-unknown", "any:rt-1");
    }
}
