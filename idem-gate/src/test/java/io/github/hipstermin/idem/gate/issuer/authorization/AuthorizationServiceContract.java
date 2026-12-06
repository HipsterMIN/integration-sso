package io.github.hipstermin.idem.gate.issuer.authorization;

import static io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.REDIRECT;
import static io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.claimsOf;
import static io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.login;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.gate.issuer.authorization.AuthorizationTestSupport.Flow;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenIntrospection;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;

/**
 * 인가 상태 저장소의 약속 — <b>실제 프레임워크 코드</b>로 흐름을 돌려 본다({@link Flow}).
 * 같은 테스트를 메모리 대역({@link IdemAuthorizationServiceTest})과 실제 PostgreSQL({@code AuthorizationStorePostgresIntegrationTest})에 돌린다.
 */
abstract class AuthorizationServiceContract {

    static final OAuth2TokenType CODE = new OAuth2TokenType("code");
    static final String VERIFIER = "verifier-0123456789-0123456789-0123456789-01";

    abstract AuthorizationStore store();

    /** 저장된 것 전부(두 표)를 글자로. */
    abstract String dump();

    Flow flow;
    IdemAuthorizationService service;

    @BeforeEach
    void bind() {
        AuthorizationTestSupport.bindIssuer();
        flow = new Flow(store());
        service = flow.service;
    }

    @AfterEach
    void unbind() {
        AuthorizationTestSupport.unbindIssuer();
    }

    record Issued(String code, String access, String refresh, String idToken, String authorizationId) { }

    Issued issue(RegisteredClient client, UserLogin login, String nonce) {
        String code = flow.authorize(client, login, nonce, VERIFIER);
        return issued(code, flow.exchange(client, code, VERIFIER));
    }

    Issued issued(String code, OAuth2AccessTokenAuthenticationToken tokens) {
        String access = tokens.getAccessToken().getTokenValue();
        return new Issued(code, access, tokens.getRefreshToken().getTokenValue(), (String) tokens.getAdditionalParameters().get("id_token"),
                service.findByToken(access, OAuth2TokenType.ACCESS_TOKEN).getId());
    }

    static void assertOAuthError(String errorCode, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                e -> assertThat(e.getError().getErrorCode()).isEqualTo(errorCode));
    }

    @Test
    @DisplayName("코드 교환 — 토큰 넷이 나가고, 저장된 것에는 그 글자가 하나도 없다(해시뿐이다)")
    void codeExchangeLeavesNoTokenTextAtRest() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        String code = flow.authorize(flow.clientA, login, "nonce-1", VERIFIER);
        assertThat(dump()).doesNotContain(code);

        Issued t = issued(code, flow.exchange(flow.clientA, code, VERIFIER));

        String stored = dump();
        assertThat(stored).doesNotContain(t.code(), t.access(), t.refresh(), t.idToken());
        for (String jwt : List.of(t.access(), t.idToken())) {                    // JWT 의 토막(claim·서명)으로도 없다
            String[] parts = jwt.split("\\.");
            assertThat(stored).doesNotContain(parts[1], parts[2]);
        }
        AuthorizationRow row = store().findById(t.authorizationId());
        assertThat(row.code().hash()).isEqualTo(AuthorizationMapping.hash(t.code())).hasSize(43);
        assertThat(row.access().hash()).isEqualTo(AuthorizationMapping.hash(t.access()));
        assertThat(row.refresh().hash()).isEqualTo(AuthorizationMapping.hash(t.refresh()));
        assertThat(row.idToken().hash()).isEqualTo(AuthorizationMapping.hash(t.idToken()));
        assertThat(row.code().invalidated()).isTrue();                           // 쓴 코드
        assertThat(row.version()).isEqualTo(2);                                  // 인가(1) → 교환(2)
        assertThat(row.login()).isEqualTo(login);                                // 주체는 열로
        assertThat(row.expiresAt()).isEqualTo(row.refresh().expiresAt());        // 가장 늦게 끝나는 토큰

        Map<String, Object> id = claimsOf(t.idToken());
        assertThat(id).containsEntry("iss", AuthorizationTestSupport.ISSUER).containsEntry("sub", login.subject())
                .containsEntry("azp", "svc-a").containsEntry("nonce", "nonce-1").containsEntry("sid", "sid-1")
                .containsEntry("acr", "L2").containsEntry("amr", List.of("LOCAL_PASSWORD")).containsEntry("idem_service", "svc-a");
        assertThat(id.get("aud")).isEqualTo(List.of("svc-a"));
        assertThat(((Number) id.get("auth_time")).longValue()).isEqualTo(login.authTime().getEpochSecond());
    }

    @Test
    @DisplayName("인가 요청에서 남기는 것은 뒤에 쓰는 것뿐이다 — redirect_uri·scope·nonce·PKCE. state 와 그 밖의 매개변수는 저장하지 않는다")
    void keepsOnlyWhatIsUsedLaterFromTheRequest() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        String code = flow.authorize(flow.clientA, login, "nonce-1", VERIFIER);

        OAuth2Authorization found = service.findByToken(code, CODE);
        OAuth2AuthorizationRequest request = found.getAttribute(OAuth2AuthorizationRequest.class.getName());
        assertThat(request.getClientId()).isEqualTo("svc-a");
        assertThat(request.getRedirectUri()).isEqualTo(REDIRECT);
        assertThat(request.getScopes()).containsExactlyInAnyOrder("openid", "profile");
        assertThat(request.getAuthorizationUri()).isEqualTo(AuthorizationTestSupport.ISSUER + "/oauth2/authorize");
        assertThat(request.getAdditionalParameters()).containsOnlyKeys("nonce", "code_challenge", "code_challenge_method")
                .containsEntry("nonce", "nonce-1").containsEntry("code_challenge", AuthorizationTestSupport.s256(VERIFIER));
        assertThat(request.getState()).isNull();
        assertThat(dump()).doesNotContain("state-from-rp", "ko-KR");

        // 주체는 로그인 사실에서 되살린다. 인증 시각은 권한에 실린다(프레임워크가 auth_time 을 여기서 읽는다)
        IdemUserAuthentication principal = found.getAttribute(Principal.class.getName());
        assertThat(principal.login()).isEqualTo(login);
        assertThat(principal.getName()).isEqualTo(login.subject()).isEqualTo(found.getPrincipalName());
        assertThat(principal.getAuthorities()).singleElement().isInstanceOfSatisfying(FactorGrantedAuthority.class,
                factor -> assertThat(factor.getIssuedAt()).isEqualTo(login.authTime()));
        // 찾을 때 낸 토큰만 값을 갖는다
        assertThat(found.getToken(OAuth2AuthorizationCode.class).getToken().getTokenValue()).isEqualTo(code);
        assertThat(service.findById(found.getId()).getToken(OAuth2AuthorizationCode.class).getToken().getTokenValue())
                .startsWith(AuthorizationMapping.HASHED_PREFIX).doesNotContain(code);
    }

    @Test
    @DisplayName("쓴 코드가 다시 오면 거절하고, 그 코드로 나간 토큰을 폐기한다(프레임워크의 재사용 처리가 저장소 위에서 돈다)")
    void usedCodeIsRejectedAndItsTokensRevoked() {
        Issued t = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");
        assertThat(flow.introspect(flow.clientA, t.access()).isActive()).isTrue();

        assertOAuthError("invalid_grant", () -> flow.exchange(flow.clientA, t.code(), VERIFIER));

        assertThat(flow.introspect(flow.clientA, t.access()).isActive()).isFalse();
        assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, t.refresh()));
    }

    @Test
    @DisplayName("PKCE — 줄에 둔 code_challenge 로 검증한다. 틀린 verifier 는 거절하고 코드는 그대로 남는다")
    void pkceIsVerifiedFromTheRow() {
        String code = flow.authorize(flow.clientA, login("kim", "svc-a", "sid-1"), "n", VERIFIER);

        assertOAuthError("invalid_grant", () -> flow.exchange(flow.clientA, code, "wrong-verifier-0123456789-0123456789-012345678"));

        assertThat(flow.exchange(flow.clientA, code, VERIFIER).getAccessToken()).isNotNull();
    }

    @Test
    @DisplayName("다른 client 가 코드를 내면 거절하고 그 코드를 못 쓰게 한다")
    void anotherClientCannotRedeemTheCode() {
        String code = flow.authorize(flow.clientA, login("kim", "svc-a", "sid-1"), "n", VERIFIER);

        assertOAuthError("invalid_grant", () -> flow.exchange(flow.clientB, code, VERIFIER));

        assertOAuthError("invalid_grant", () -> flow.exchange(flow.clientA, code, VERIFIER));
        AuthorizationRow row = store().findByTokenHash(AuthorizationMapping.hash(code), TokenKind.CODE);
        assertThat(row.code().invalidated()).isTrue();
        assertThat(row.access()).isNull();
    }

    @Test
    @DisplayName("물러난 refresh 토큰이 토큰 요청에 다시 오면 그 인가 상태 전체가 끝난다(탈취 신호) — 지금의 refresh 토큰도 액세스 토큰도. "
            + "몇 세대 전 것이어도 같다. 다른 인가 상태는 그대로이고, introspect 로 물은 것은 재사용이 아니다")
    void reusedRefreshTokenRevokesTheWholeAuthorization() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        Issued stolen = issue(flow.clientA, login, "n1");
        Issued other = issue(flow.clientA, login, "n2");                    // 같은 세션 · 같은 client 의 다른 로그인
        OAuth2AccessTokenAuthenticationToken second = flow.refresh(flow.clientA, stolen.refresh());
        OAuth2AccessTokenAuthenticationToken third = flow.refresh(flow.clientA, second.getRefreshToken().getTokenValue());
        String liveRefresh = third.getRefreshToken().getTokenValue();
        String liveAccess = third.getAccessToken().getTokenValue();
        assertThat(flow.introspect(flow.clientA, liveAccess).isActive()).isTrue();

        // introspect 는 종류 없이 찾는다 — 물러난 토큰을 물어도 "살아 있지 않다" 일 뿐 인가 상태를 건드리지 않는다
        assertThat(flow.introspect(flow.clientA, stolen.refresh()).isActive()).isFalse();
        assertThat(service.findByToken(stolen.refresh(), null)).isNull();
        assertThat(flow.introspect(flow.clientA, liveAccess).isActive()).isTrue();

        // 두 세대 전의 토큰이 토큰 요청에 왔다
        assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, stolen.refresh()));

        assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, liveRefresh));
        assertThat(flow.introspect(flow.clientA, liveAccess).isActive()).isFalse();
        OAuth2Authorization revoked = service.findById(stolen.authorizationId());
        assertThat(revoked.getRefreshToken().isInvalidated()).isTrue();
        assertThat(revoked.getAccessToken().isInvalidated()).isTrue();
        // 다시 와도 같다(이미 폐기됐다) — 그리고 다른 인가 상태는 그대로다
        assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, stolen.refresh()));
        assertThat(flow.introspect(flow.clientA, other.access()).isActive()).isTrue();
        assertThat(flow.refresh(flow.clientA, other.refresh()).getAccessToken()).isNotNull();
    }

    @Test
    @DisplayName("refresh — 토큰이 바뀌고(회전) sid·auth_time 이 이어진다. 물러난 토큰은 몇 세대 전 것이든 물러난 것으로 알아본다")
    void refreshRotatesAndRemembersEveryConsumedToken() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        Issued first = issue(flow.clientA, login, "n");

        OAuth2AccessTokenAuthenticationToken second = flow.refresh(flow.clientA, first.refresh());
        String refresh2 = second.getRefreshToken().getTokenValue();
        assertThat(refresh2).isNotEqualTo(first.refresh());
        Map<String, Object> id1 = claimsOf(first.idToken());
        Map<String, Object> id2 = claimsOf((String) second.getAdditionalParameters().get("id_token"));
        assertThat(id2).containsEntry("sub", login.subject()).containsEntry("sid", "sid-1").containsEntry("acr", "L2")
                .containsEntry("auth_time", id1.get("auth_time"));               // 앞선 ID 토큰에서 Date 로 꺼내 이은 것
        assertThat(id2.get("jti")).isNotEqualTo(id1.get("jti"));

        assertThat(service.findAuthorizationIdByConsumedRefreshToken(first.refresh())).contains(first.authorizationId());
        assertThat(service.findAuthorizationIdByConsumedRefreshToken(refresh2)).isEmpty();
        assertThat(dump()).doesNotContain(first.refresh(), refresh2);

        OAuth2AccessTokenAuthenticationToken third = flow.refresh(flow.clientA, refresh2);
        assertThat(service.findAuthorizationIdByConsumedRefreshToken(refresh2)).contains(first.authorizationId());
        assertThat(service.findAuthorizationIdByConsumedRefreshToken(first.refresh())).contains(first.authorizationId());   // 두 세대 전
        assertThat(flow.introspect(flow.clientA, first.access()).isActive()).isFalse();        // 바뀐 액세스 토큰은 저장소에 없다
        assertThat(flow.introspect(flow.clientA, third.getAccessToken().getTokenValue()).isActive()).isTrue();
        assertThat(store().findById(first.authorizationId()).version()).isEqualTo(4);          // 인가 → 교환 → refresh 두 번
    }

    @Test
    @DisplayName("introspect — 줄의 claim 으로 답한다(시각의 타입을 되돌려야 프레임워크가 받는다). refresh 토큰을 폐기하면 액세스 토큰도 죽는다")
    void introspectionReadsStoredClaimsAndSeesRevocation() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        Issued t = issue(flow.clientA, login, "n");

        OAuth2TokenIntrospection access = flow.introspect(flow.clientA, t.access());
        assertThat(access.isActive()).isTrue();
        assertThat(access.getSubject()).isEqualTo(login.subject());
        assertThat(access.getAudience()).containsExactly("svc-a");
        assertThat(access.getScopes()).containsExactlyInAnyOrder("openid", "profile");
        assertThat(access.getIssuer()).hasToString(AuthorizationTestSupport.ISSUER);
        assertThat(access.getClientId()).isEqualTo("svc-a");
        assertThat(access.getExpiresAt()).isAfter(Instant.now());
        assertThat(access.getNotBefore()).isBeforeOrEqualTo(Instant.now());
        assertThat(access.<String>getClaim("sid")).isEqualTo("sid-1");
        assertThat(flow.introspect(flow.clientA, t.refresh()).isActive()).isTrue();            // 종류를 대지 않고 찾는다

        flow.revoke(flow.clientA, t.refresh());

        assertThat(flow.introspect(flow.clientA, t.refresh()).isActive()).isFalse();
        assertThat(flow.introspect(flow.clientA, t.access()).isActive()).isFalse();
        AuthorizationRow row = store().findById(t.authorizationId());
        assertThat(row.refresh().invalidated()).isTrue();
        assertThat(row.access().invalidated()).isTrue();
        assertThat(row.idToken().invalidated()).isFalse();
    }

    @Test
    @DisplayName("userinfo 와 로그아웃 — 줄의 ID 토큰 claim 을 읽는다. 액세스 토큰을 폐기하면 userinfo 는 거절한다")
    void userInfoAndLogoutReadTheStoredIdToken() {
        UserLogin login = login("kim", "svc-a", "sid-1");
        Issued t = issue(flow.clientA, login, "n");

        OidcUserInfo info = flow.userInfo(t.access());
        assertThat(info.getSubject()).isEqualTo(login.subject());

        OidcLogoutAuthenticationToken logout = flow.logout(t.idToken());
        assertThat(logout.getIdToken().getAudience()).containsExactly("svc-a");
        assertThat(logout.getIdToken().getClaimAsString("sid")).isEqualTo("sid-1");
        assertOAuthError("invalid_token", () -> flow.logout(t.idToken() + "x"));

        flow.revoke(flow.clientA, t.access());
        assertOAuthError("invalid_token", () -> flow.userInfo(t.access()));
    }

    @Test
    @DisplayName("같은 인가 상태를 둘이 읽어 가면 먼저 저장한 쪽만 이긴다 — 늦은 쪽은 invalid_grant 이고 줄은 그대로다")
    void laterWriterOfTheSameReadLoses() {
        String code = flow.authorize(flow.clientA, login("kim", "svc-a", "sid-1"), "n", VERIFIER);
        OAuth2Authorization one = service.findByToken(code, CODE);
        OAuth2Authorization two = service.findByToken(code, CODE);

        service.save(OAuth2Authorization.from(one).invalidate(one.getToken(OAuth2AuthorizationCode.class).getToken()).build());

        assertThatThrownBy(() -> service.save(OAuth2Authorization.from(two).build()))
                .isInstanceOfSatisfying(StaleAuthorizationException.class, e -> {
                    assertThat(e.getError().getErrorCode()).isEqualTo("invalid_grant");
                    assertThat(e.authorizationId()).isEqualTo(one.getId());
                });
        AuthorizationRow row = store().findById(one.getId());
        assertThat(row.version()).isEqualTo(2);
        assertThat(row.code().invalidated()).isTrue();                           // 먼저 쓴 것이 남아 있다
        // 저장한 객체는 옛 버전을 들고 있다 — 다시 저장하려면 다시 읽는다
        assertThatThrownBy(() -> service.save(OAuth2Authorization.from(one).build())).isInstanceOf(StaleAuthorizationException.class);
        // 지워진 줄에 쓰는 것도 같다
        service.remove(one);
        assertThat(service.findById(one.getId())).isNull();
        assertThatThrownBy(() -> service.save(OAuth2Authorization.from(two).build())).isInstanceOf(StaleAuthorizationException.class);
    }

    @Test
    @DisplayName("세션 종료 — 그 sid 의 코드·액세스 토큰·refresh 토큰이 전부 죽는다. 그 전에 읽어 간 요청의 저장은 폐기를 덮어쓰지 못한다")
    void sessionRevocationKillsEverythingAndBeatsStaleWriters() {
        Issued a = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");
        Issued b = issue(flow.clientB, login("kim", "svc-b", "sid-1"), "n");                 // 같은 세션, 다른 서비스
        Issued other = issue(flow.clientA, login("lee", "svc-a", "sid-2"), "n");             // 다른 세션
        String pendingCode = flow.authorize(flow.clientA, login("kim", "svc-a", "sid-1"), "n", VERIFIER);   // 아직 교환하지 않은 코드
        String burntCode = flow.authorize(flow.clientA, login("kim", "svc-a", "sid-1"), "n", VERIFIER);
        assertOAuthError("invalid_grant", () -> flow.exchange(flow.clientB, burntCode, VERIFIER));         // 이미 못 쓰게 된 코드뿐인 줄
        OAuth2Authorization readBefore = service.findByToken(a.refresh(), OAuth2TokenType.REFRESH_TOKEN);

        assertThat(service.revokeSession("sid-1")).isEqualTo(3);                 // a · b · 교환 전 코드. 살아 있는 자격이 없는 줄은 세지 않는다
        assertThat(service.revokeSession("sid-1")).isZero();                     // 두 번 불러도 된다

        assertThat(flow.introspect(flow.clientA, a.access()).isActive()).isFalse();
        assertThat(flow.introspect(flow.clientB, b.access()).isActive()).isFalse();
        assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, a.refresh()));
        assertOAuthError("invalid_grant", () -> flow.exchange(flow.clientA, pendingCode, VERIFIER));
        assertOAuthError("invalid_token", () -> flow.userInfo(a.access()));
        assertThat(flow.introspect(flow.clientA, other.access()).isActive()).isTrue();
        assertThat(flow.refresh(flow.clientA, other.refresh()).getRefreshToken()).isNotNull();

        // 세션이 끝나기 전에 줄을 읽어 간 refresh 요청이 이제 저장하려 한다 — 살아 있는 토큰으로 덮어쓰지 못한다
        assertThatThrownBy(() -> service.save(OAuth2Authorization.from(readBefore).build())).isInstanceOf(StaleAuthorizationException.class);
        AuthorizationRow row = store().findById(a.authorizationId());
        assertThat(row.refresh().invalidated()).isTrue();
        assertThat(row.access().invalidated()).isTrue();
        // ID 토큰은 자격이 아니다 — 끝난 세션의 RP 가 id_token_hint 로 로그아웃을 불러도 받는다
        assertThat(row.idToken().invalidated()).isFalse();
        assertThat(flow.logout(a.idToken()).getIdToken().getClaimAsString("sid")).isEqualTo("sid-1");
    }

    @Test
    @DisplayName("세션의 client — 그 세션으로 토큰을 받아 간 client 마다 하나, 거기에 내준 sub 와 함께(세션이 끝난 것을 알릴 곳이다). "
            + "코드만 받은 client 는 없다. 토큰이 폐기된 뒤에도 남는다")
    void sessionClientsAreThoseThatGotTokens() {
        Issued first = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");
        issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");                            // 같은 client 의 둘째 로그인 — 하나로 센다
        issue(flow.clientB, login("kim", "svc-b", "sid-1"), "n");
        issue(flow.clientA, login("lee", "svc-a", "sid-2"), "n");                            // 다른 세션
        flow.authorize(flow.clientB, login("kim", "svc-b", "sid-3"), "n", VERIFIER);         // 코드만 — RP 에는 아직 세션이 없다

        assertThat(service.sessionClients("sid-1")).containsExactly(new SessionClient("svc-a", "pw-kim-svc-a"), new SessionClient("svc-b", "pw-kim-svc-b"));
        assertThat(service.sessionClients("sid-2")).containsExactly(new SessionClient("svc-a", "pw-lee-svc-a"));
        assertThat(service.sessionClients("sid-3")).isEmpty();
        assertThat(service.sessionClients("no-such-sid")).isEmpty();

        // 토큰이 끊겼어도(세션 종료 · 재사용 탐지) 알릴 곳은 그대로다 — RP 의 세션은 남아 있을 수 있다
        service.revoke(first.authorizationId());
        service.revokeSession("sid-1");
        assertThat(service.sessionClients("sid-1")).hasSize(2);
    }

    @Test
    @DisplayName("인가 상태 하나의 폐기 — 물러난 refresh 토큰이 다시 왔을 때 부르는 쪽이 쓴다")
    void revokesOneAuthorization() {
        Issued t = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");
        Issued same = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");              // 같은 세션의 다른 인가 상태

        assertThat(service.revoke(t.authorizationId())).isTrue();
        assertThat(service.revoke(t.authorizationId())).isFalse();
        assertThat(service.revoke("no-such-id")).isFalse();

        assertThat(flow.introspect(flow.clientA, t.access()).isActive()).isFalse();
        assertOAuthError("invalid_grant", () -> flow.refresh(flow.clientA, t.refresh()));
        assertThat(flow.introspect(flow.clientA, same.access()).isActive()).isTrue();
    }

    @Test
    @DisplayName("토큰이 아닌 것으로는 찾지 못한다 — 자리표시, 모르는 토큰, 우리가 두지 않는 종류(state)")
    void findsNothingForWhatIsNotAToken() {
        Issued t = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");
        String hash = store().findById(t.authorizationId()).access().hash();

        assertThat(service.findByToken(AuthorizationMapping.HASHED_PREFIX + hash, null)).isNull();      // 해시를 안다고 토큰이 되지 않는다
        assertThat(service.findByToken(hash, null)).isNull();
        assertThat(service.findByToken("no-such-token", null)).isNull();
        assertThat(service.findByToken(t.access(), OAuth2TokenType.REFRESH_TOKEN)).isNull();            // 종류가 다르다
        assertThat(service.findByToken(t.access(), new OAuth2TokenType("state"))).isNull();
        assertThat(service.findByToken(t.access(), new OAuth2TokenType("id_token"))).isNull();
        assertThat(service.findByToken(t.idToken(), new OAuth2TokenType("id_token")).getId()).isEqualTo(t.authorizationId());
        assertThat(service.findById("no-such-id")).isNull();
        assertThat(service.findAuthorizationIdByConsumedRefreshToken(t.refresh())).isEmpty();           // 지금 쓰는 토큰은 물러난 것이 아니다
    }

    @Test
    @DisplayName("정리 — 가장 늦게 끝나는 토큰까지 만료된 줄만 지운다. 물러난 refresh 해시도 함께 지워진다")
    void cleanupDeletesOnlyExpiredRows() {
        Issued kept = issue(flow.clientA, login("kim", "svc-a", "sid-1"), "n");
        flow.refresh(flow.clientA, kept.refresh());                              // 물러난 refresh 해시 하나
        String abandoned = flow.authorize(flow.clientA, login("lee", "svc-a", "sid-2"), "n", VERIFIER);   // 교환하지 않은 코드(60초)
        Instant now = Instant.now();

        assertThat(store().deleteExpired(now, 100)).isZero();
        assertThat(store().deleteExpired(now.plus(Duration.ofMinutes(2)), 100)).isEqualTo(1);

        assertThat(service.findByToken(abandoned, CODE)).isNull();
        assertThat(service.findById(kept.authorizationId())).isNotNull();
        assertThat(service.findAuthorizationIdByConsumedRefreshToken(kept.refresh())).contains(kept.authorizationId());

        // refresh 토큰(8시간)까지 지나면 지운다 — 물러난 해시도 함께
        Clock later = Clock.fixed(now.plus(Duration.ofHours(9)), ZoneOffset.UTC);
        assertThat(new AuthorizationCleanup(store(), later).run()).isEqualTo(1);
        assertThat(service.findById(kept.authorizationId())).isNull();
        assertThat(service.findAuthorizationIdByConsumedRefreshToken(kept.refresh())).isEmpty();
    }

    @Test
    @DisplayName("정리는 묶음으로 지운다 — 묶음보다 많으면 여러 번 돈다")
    void cleanupRunsInBatches() {
        for (int i = 0; i < 5; i++) {
            flow.authorize(flow.clientA, login("u" + i, "svc-a", "sid-" + i), "n", VERIFIER);
        }
        Clock later = Clock.fixed(Instant.now().plus(Duration.ofMinutes(2)), ZoneOffset.UTC);

        assertThat(new AuthorizationCleanup(store(), later, 2).run()).isEqualTo(5);
        assertThat(new AuthorizationCleanup(store(), later, 2).run()).isZero();
    }
}
