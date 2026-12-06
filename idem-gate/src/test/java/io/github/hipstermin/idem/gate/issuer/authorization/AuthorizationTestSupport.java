package io.github.hipstermin.idem.gate.issuer.authorization;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenIntrospection;
import org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenIntrospectionAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenIntrospectionAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcUserInfoAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcUserInfoAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2AccessTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2RefreshTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * 인가 상태 저장소 테스트의 도구.
 * <ul>
 *   <li>{@link MemoryStore} — DB 없이 표의 약속(해시의 유일성·버전 대조·물러난 refresh 해시·폐기·만료 삭제)을 흉내 낸다.</li>
 *   <li>{@link Flow} — <b>실제 프레임워크 코드</b>(Spring Security 의 인가·토큰·폐기·introspect·userinfo·logout 처리기)로 흐름을 돈다.
 *       HTTP 와 필터만 없다. 저장소가 프레임워크의 기대(되살린 값의 타입, 찾을 때 낸 토큰)를 지키는지를 본다.</li>
 * </ul>
 */
final class AuthorizationTestSupport {

    static final String ISSUER = "https://gate.example.org";
    static final String REDIRECT = "https://rp.example.org/callback";

    /** 서명 키 하나(RSA 생성)를 테스트 전체가 같이 쓴다. */
    private static final org.springframework.security.oauth2.jwt.JwtEncoder ENCODER = IssuerKeyTestSupport.newEncoder();

    private AuthorizationTestSupport() { }

    static UserLogin login(String user, String service, String sid) {
        return new UserLogin("user-" + user, "pw-" + user + "-" + service, service, "L2", "LOCAL_PASSWORD",
                Instant.now().minusSeconds(30), sid);
    }

    /** 프레임워크는 issuer 를 스레드에 묶인 문맥에서 읽는다(요청마다 필터가 넣는다). 테스트는 스레드마다 직접 넣는다. */
    static void bindIssuer() {
        AuthorizationServerSettings settings = AuthorizationServerSettings.builder().issuer(ISSUER).build();
        AuthorizationServerContextHolder.setContext(new AuthorizationServerContext() {
            @Override public String getIssuer() { return ISSUER; }

            @Override public AuthorizationServerSettings getAuthorizationServerSettings() { return settings; }
        });
    }

    static void unbindIssuer() {
        AuthorizationServerContextHolder.resetContext();
    }

    /** JWT 의 가운데 토막(claim)을 읽는다 — 서명은 2c-2 의 테스트가 본다. */
    static Map<String, Object> claimsOf(String jwt) {
        String payload = new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
        return io.github.hipstermin.idem.common.json.JsonMappers.strict()
                .readValue(payload, new tools.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() { });
    }

    static String s256(String verifier) {
        return CryptoProviders.current().sha256Base64Url(verifier.getBytes(StandardCharsets.US_ASCII));
    }

    /** 표의 약속을 메모리로. 동시성은 synchronized 로 흉내 낸다(실제 경합은 PostgreSQL 통합 테스트가 본다). */
    static class MemoryStore extends AuthorizationStore {

        final Map<String, AuthorizationRow> rows = new LinkedHashMap<>();
        final Map<String, String> consumed = new LinkedHashMap<>();      // 물러난 refresh 해시 → 인가 상태 id

        MemoryStore() { super(null, null); }

        @Override synchronized boolean insert(AuthorizationRow row, Instant now) {
            if (rows.containsKey(row.id())) return false;
            for (TokenKind kind : TokenKind.values()) {
                AuthorizationRow.Token t = row.token(kind);
                if (t != null && findByTokenHash(t.hash(), kind) != null) return false;
            }
            rows.put(row.id(), row.withVersion(1));
            return true;
        }

        @Override synchronized boolean update(AuthorizationRow row, long expectedVersion, String consumedRefreshHash, Instant now) {
            AuthorizationRow current = rows.get(row.id());
            if (current == null || current.version() != expectedVersion) return false;
            // 주체와 인가 요청은 그대로 두고 토큰과 scope 만 쓴다(실제 UPDATE 와 같다)
            rows.put(row.id(), new AuthorizationRow(current.id(), expectedVersion + 1, current.registeredClientId(), current.clientId(),
                    current.login(), current.authorizationUri(), current.redirectUri(), current.requestScopes(), current.nonce(),
                    current.codeChallenge(), current.codeChallengeMethod(), row.authorizedScopes(), row.code(), row.access(), row.refresh(),
                    row.idToken(), row.expiresAt()));
            if (consumedRefreshHash != null) consumed.putIfAbsent(consumedRefreshHash, row.id());
            return true;
        }

        @Override synchronized AuthorizationRow findById(String id) {
            return rows.get(id);
        }

        @Override synchronized AuthorizationRow findByTokenHash(String hash, TokenKind kind) {
            for (AuthorizationRow row : rows.values()) {
                if (kind == null ? row.kindOf(hash) != null : row.token(kind) != null && row.token(kind).hash().equals(hash)) return row;
            }
            return null;
        }

        @Override synchronized String findAuthorizationIdByConsumedRefreshHash(String hash) {
            return consumed.get(hash);
        }

        @Override synchronized boolean delete(String id) {
            consumed.values().removeIf(id::equals);
            return rows.remove(id) != null;
        }

        @Override synchronized int revokeBySid(String sid, Instant now) {
            return revoke(rows.values().stream().filter(r -> r.login().sid().equals(sid)).toList());
        }

        @Override synchronized List<SessionClient> clientsOfSession(String sid) {
            Map<String, String> subjectByClient = new java.util.TreeMap<>();
            for (AuthorizationRow r : rows.values()) {
                if (!r.login().sid().equals(sid) || r.idToken() == null) continue;      // 코드만 받은 줄은 RP 에 아직 세션이 없다
                subjectByClient.merge(r.clientId(), r.login().subject(), (a, b) -> a.compareTo(b) <= 0 ? a : b);
            }
            return subjectByClient.entrySet().stream().map(e -> new SessionClient(e.getKey(), e.getValue())).toList();
        }

        @Override synchronized int revokeById(String id, Instant now) {
            AuthorizationRow row = rows.get(id);
            return row == null ? 0 : revoke(List.of(row));
        }

        private int revoke(List<AuthorizationRow> targets) {
            int revoked = 0;
            for (AuthorizationRow r : targets) {
                if (!live(r.code()) && !live(r.access()) && !live(r.refresh())) continue;      // 살아 있는 자격이 없다 — 이미 폐기됐다
                rows.put(r.id(), new AuthorizationRow(r.id(), r.version() + 1, r.registeredClientId(), r.clientId(), r.login(),
                        r.authorizationUri(), r.redirectUri(), r.requestScopes(), r.nonce(), r.codeChallenge(), r.codeChallengeMethod(),
                        r.authorizedScopes(), dead(r.code()), dead(r.access()), dead(r.refresh()), r.idToken(), r.expiresAt()));
                revoked++;
            }
            return revoked;
        }

        private static boolean live(AuthorizationRow.Token t) { return t != null && !t.invalidated(); }

        private static AuthorizationRow.Token dead(AuthorizationRow.Token t) { return t == null ? null : t.invalidate(); }

        @Override synchronized int deleteExpired(Instant cutoff, int limit) {
            List<String> ids = rows.values().stream().filter(r -> r.expiresAt().isBefore(cutoff))
                    .sorted(Comparator.comparing(AuthorizationRow::expiresAt)).limit(limit).map(AuthorizationRow::id).toList();
            ids.forEach(this::delete);
            return ids.size();
        }

        /** 저장된 것 전부를 글자로 — "토큰 글자가 없다" 를 볼 때 쓴다. */
        synchronized String dump() {
            return new ArrayList<>(rows.values()) + " " + consumed;
        }
    }

    /** 인가 → 코드 교환 → refresh → 폐기·introspect·userinfo·logout. 처리기는 전부 프레임워크의 것이다. */
    static final class Flow {

        final IdemAuthorizationService service;
        final RegisteredClient clientA = client("svc-a");
        final RegisteredClient clientB = client("svc-b");

        private final OAuth2AuthorizationCodeRequestAuthenticationProvider authorizeProvider;
        private final ClientSecretAuthenticationProvider clientAuthentication;
        private final OAuth2AuthorizationCodeAuthenticationProvider codeProvider;
        private final OAuth2RefreshTokenAuthenticationProvider refreshProvider;
        private final OAuth2TokenRevocationAuthenticationProvider revocationProvider;
        private final OAuth2TokenIntrospectionAuthenticationProvider introspectionProvider;
        private final OidcUserInfoAuthenticationProvider userInfoProvider;
        private final OidcLogoutAuthenticationProvider logoutProvider;

        Flow(AuthorizationStore store) {
            this.service = new IdemAuthorizationService(store, Clock.systemUTC());
            RegisteredClientRepository clients = new InMemoryRegisteredClientRepository(clientA, clientB);
            OAuth2TokenGenerator<? extends OAuth2Token> generator = generator();
            this.authorizeProvider = new OAuth2AuthorizationCodeRequestAuthenticationProvider(clients, service,
                    new InMemoryOAuth2AuthorizationConsentService());
            this.clientAuthentication = new ClientSecretAuthenticationProvider(clients, service);
            this.clientAuthentication.setPasswordEncoder(new PlainSecrets());
            this.codeProvider = new OAuth2AuthorizationCodeAuthenticationProvider(service, generator);
            this.refreshProvider = new OAuth2RefreshTokenAuthenticationProvider(service, generator);
            this.revocationProvider = new OAuth2TokenRevocationAuthenticationProvider(service);
            this.introspectionProvider = new OAuth2TokenIntrospectionAuthenticationProvider(clients, service);
            this.userInfoProvider = new OidcUserInfoAuthenticationProvider(service);
            this.logoutProvider = new OidcLogoutAuthenticationProvider(clients, service, new SessionRegistryImpl());
        }

        /** 인가 엔드포인트가 하는 일 — 로그인을 마친 주체로 인가 요청을 처리해 코드를 낸다. */
        String authorize(RegisteredClient client, UserLogin login, String nonce, String verifier) {
            Map<String, Object> extra = new LinkedHashMap<>();
            if (nonce != null) extra.put("nonce", nonce);
            extra.put("code_challenge", s256(verifier));
            extra.put("code_challenge_method", "S256");
            extra.put("ui_locales", "ko-KR");        // 뒤에 쓰지 않는 매개변수 — 줄에 남지 않아야 한다
            Authentication result = authorizeProvider.authenticate(new OAuth2AuthorizationCodeRequestAuthenticationToken(
                    ISSUER + "/oauth2/authorize", client.getClientId(), new IdemUserAuthentication(login), REDIRECT, "state-from-rp",
                    Set.of(OidcScopes.OPENID, OidcScopes.PROFILE), extra));
            return ((OAuth2AuthorizationCodeRequestAuthenticationToken) result).getAuthorizationCode().getTokenValue();
        }

        /** 토큰 엔드포인트의 코드 교환 — client 인증(PKCE 검증 포함) 다음에 코드 처리기. */
        OAuth2AccessTokenAuthenticationToken exchange(RegisteredClient client, String code, String verifier) {
            Authentication clientPrincipal = authenticateClient(client,
                    Map.of("grant_type", "authorization_code", "code", code, "code_verifier", verifier));
            return (OAuth2AccessTokenAuthenticationToken) codeProvider.authenticate(
                    new OAuth2AuthorizationCodeAuthenticationToken(code, clientPrincipal, REDIRECT, null));
        }

        OAuth2AccessTokenAuthenticationToken refresh(RegisteredClient client, String refreshToken) {
            Authentication clientPrincipal = authenticateClient(client, Map.of("grant_type", "refresh_token"));
            return (OAuth2AccessTokenAuthenticationToken) refreshProvider.authenticate(
                    new OAuth2RefreshTokenAuthenticationToken(refreshToken, clientPrincipal, null, null));
        }

        void revoke(RegisteredClient client, String token) {
            revocationProvider.authenticate(new OAuth2TokenRevocationAuthenticationToken(token, authenticateClient(client, Map.of()), null));
        }

        OAuth2TokenIntrospection introspect(RegisteredClient client, String token) {
            return ((OAuth2TokenIntrospectionAuthenticationToken) introspectionProvider.authenticate(
                    new OAuth2TokenIntrospectionAuthenticationToken(token, authenticateClient(client, Map.of()), null, null))).getTokenClaims();
        }

        /** userinfo — 액세스 토큰의 서명 검증(자원 서버 쪽)은 지났다고 보고, 저장소에서 찾는 데서부터. */
        OidcUserInfo userInfo(String accessToken) {
            Jwt jwt = Jwt.withTokenValue(accessToken).header("alg", "RS256").claim("sub", "unused").build();
            return ((OidcUserInfoAuthenticationToken) userInfoProvider.authenticate(
                    new OidcUserInfoAuthenticationToken(new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES)))).getUserInfo();
        }

        /** RP 가 시작하는 로그아웃의 {@code id_token_hint} 검증. */
        OidcLogoutAuthenticationToken logout(String idTokenHint) {
            Authentication anonymous = new AnonymousAuthenticationToken("anonymous", "anonymousUser",
                    AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
            return (OidcLogoutAuthenticationToken) logoutProvider.authenticate(
                    new OidcLogoutAuthenticationToken(idTokenHint, anonymous, null, null, null, null));
        }

        static String secret(RegisteredClient client) {
            return "secret-of-" + client.getClientId();
        }

        private Authentication authenticateClient(RegisteredClient client, Map<String, Object> parameters) {
            return clientAuthentication.authenticate(new OAuth2ClientAuthenticationToken(client.getClientId(),
                    ClientAuthenticationMethod.CLIENT_SECRET_BASIC, secret(client), new LinkedHashMap<>(parameters)));
        }

        private static RegisteredClient client(String serviceCode) {
            return RegisteredClient.withId(serviceCode).clientId(serviceCode).clientSecret("secret-of-" + serviceCode)
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                    .redirectUri(REDIRECT).scope(OidcScopes.OPENID).scope(OidcScopes.PROFILE)
                    .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(false).build())
                    .tokenSettings(TokenSettings.builder().authorizationCodeTimeToLive(Duration.ofSeconds(60))
                            .accessTokenTimeToLive(Duration.ofMinutes(5)).refreshTokenTimeToLive(Duration.ofHours(8))
                            .reuseRefreshTokens(false).build())
                    .build();
        }

        /**
         * 발급 체인(2c-4)의 토큰 생성기와 같은 모양 — JWT 는 우리 서명기({@code IdemJwtEncoder}), claim 은 주체의 로그인 사실에서.
         * refresh 때 주체는 저장소가 되살린 것이다. {@code auth_time} 은 코드 교환 때만 넣는다 — refresh 때는 프레임워크가
         * 앞선 ID 토큰에서 {@code Date} 로 꺼내 잇는다(저장소가 타입을 되돌리지 못하면 여기서 깨진다).
         */
        private static OAuth2TokenGenerator<? extends OAuth2Token> generator() {
            JwtGenerator jwt = new JwtGenerator(ENCODER);
            jwt.setJwtCustomizer(context -> {
                UserLogin login = ((IdemUserAuthentication) context.getPrincipal()).login();
                context.getClaims().claim("sid", login.sid()).claim("idem_service", login.serviceCode());
                if ("id_token".equals(context.getTokenType().getValue())) {
                    context.getClaims().claim("acr", login.authLevel()).claim("amr", List.of(login.providerCode()));
                    if (AuthorizationGrantType.AUTHORIZATION_CODE.equals(context.getAuthorizationGrantType())) {
                        context.getClaims().claim("auth_time", Date.from(login.authTime()));
                    }
                }
            });
            return new DelegatingOAuth2TokenGenerator(jwt, new OAuth2AccessTokenGenerator(), new OAuth2RefreshTokenGenerator());
        }
    }

    /** 시험용 client secret 대조 — 해시하지 않는다(secret 의 보관은 hub 의 일이고 2d 다). */
    private static final class PlainSecrets implements PasswordEncoder {
        @Override public String encode(CharSequence raw) { return raw.toString(); }

        @Override public boolean matches(CharSequence raw, String encoded) { return raw.toString().equals(encoded); }
    }
}
