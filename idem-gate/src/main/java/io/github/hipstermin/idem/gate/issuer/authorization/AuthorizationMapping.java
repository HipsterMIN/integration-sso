package io.github.hipstermin.idem.gate.issuer.authorization;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.json.JsonMappers;
import io.github.hipstermin.idem.gate.issuer.login.IdemUserAuthentication;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 프레임워크의 {@link OAuth2Authorization} 과 표의 한 줄({@link AuthorizationRow}) 사이.
 *
 * <p><b>값을 모르는 토큰</b>: 줄에는 해시뿐이라, 줄에서 되살린 인가 상태의 토큰에는 값 대신 자리표시({@code {h}} + 해시)를 넣는다.
 * 찾을 때 낸 그 토큰만 진짜 값을 갖는다. 프레임워크는 그것 말고는 값을 요구하지 않는다(코드 교환·refresh 회전·introspect·revoke·
 * logout·userinfo — 테스트가 실제 프레임워크 코드로 확인한다). 다시 저장할 때 자리표시는 해시로 되돌리고, 새로 발급된 토큰은 값을 해시한다.
 * 자리표시를 토큰의 메타데이터가 아니라 값에 두는 이유: 프레임워크는 같은 종류의 토큰을 바꿔 끼울 때 앞 토큰의 메타데이터를 물려준다
 * ({@code OAuth2Authorization.Builder#token}). 메타데이터에 둔 해시는 새 토큰에 따라붙는다.
 *
 * <p><b>claim 의 타입</b>: JSON 으로 쓰면 시각은 숫자가 된다. 프레임워크가 타입으로 꺼내는 것만 되돌린다 —
 * {@code iat}·{@code exp}·{@code nbf} 는 {@link Instant}({@code Token#isBeforeUse} 가 캐스팅한다),
 * {@code auth_time} 은 {@link Date}({@code JwtGenerator} 가 refresh 때 캐스팅한다).
 */
final class AuthorizationMapping {

    /** 값을 모르는 토큰의 자리표시. 프레임워크가 만드는 토큰 값(base64url, JWT)은 이 글자로 시작하지 않는다. */
    static final String HASHED_PREFIX = "{h}";

    private static final JsonMapper JSON = JsonMappers.strict();

    private static final TypeReference<LinkedHashMap<String, Object>> CLAIMS = new TypeReference<>() { };

    private static final Set<String> INSTANT_CLAIMS = Set.of("iat", "exp", "nbf");

    private static final String AUTH_TIME = "auth_time";

    private AuthorizationMapping() { }

    static String hash(String tokenValue) {
        return CryptoProviders.current().sha256Base64Url(tokenValue.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param fresh 처음 저장하는 인가 상태다. 값을 모르는 토큰이 있을 수 없다
     * @throws IllegalStateException 줄에 담을 수 없는 것 — 다른 흐름의 인가 상태, 자리가 없는 속성, 모르는 주체, 모르는 타입의 claim.
     *                               조용히 버리지 않는다: 발급 엔진의 구성이 설계를 벗어났다는 뜻이다
     */
    static AuthorizationRow toRow(OAuth2Authorization authorization, boolean fresh) {
        if (!AuthorizationGrantType.AUTHORIZATION_CODE.equals(authorization.getAuthorizationGrantType())) {
            throw new IllegalStateException("인가 코드 흐름의 인가 상태만 저장한다: " + authorization.getAuthorizationGrantType().getValue());
        }
        Map<String, Object> attributes = new LinkedHashMap<>(authorization.getAttributes());
        Object request = attributes.remove(OAuth2AuthorizationRequest.class.getName());
        Object principal = attributes.remove(Principal.class.getName());
        attributes.remove(IdemAuthorizationService.LOADED);
        if (!attributes.isEmpty()) {
            throw new IllegalStateException("줄에 자리가 없는 속성: " + attributes.keySet());
        }
        if (!(request instanceof OAuth2AuthorizationRequest authorizationRequest)) {
            throw new IllegalStateException("인가 요청이 없는 인가 상태");
        }
        if (!(principal instanceof IdemUserAuthentication user)) {
            throw new IllegalStateException("모르는 주체: " + (principal == null ? "없음" : principal.getClass().getName()));
        }
        UserLogin login = user.login();
        if (!login.subject().equals(authorization.getPrincipalName())) {
            throw new IllegalStateException("주체의 sub 와 인가 상태의 principal name 이 다르다");
        }

        OAuth2Authorization.Token<OAuth2AccessToken> accessToken = authorization.getAccessToken();
        AuthorizationRow.Token code = token(authorization.getToken(OAuth2AuthorizationCode.class), fresh, null, false);
        AuthorizationRow.Token access = token(accessToken, fresh, accessToken == null ? null : accessToken.getToken().getScopes(), true);
        AuthorizationRow.Token refresh = token(authorization.getRefreshToken(), fresh, null, false);
        AuthorizationRow.Token idToken = token(authorization.getToken(OidcIdToken.class), fresh, null, true);
        if (idToken != null && idToken.claims() == null) {
            throw new IllegalStateException("claim 이 없는 ID 토큰");
        }
        Instant expiresAt = null;
        for (AuthorizationRow.Token t : new AuthorizationRow.Token[] {code, access, refresh, idToken}) {
            if (t != null && (expiresAt == null || t.expiresAt().isAfter(expiresAt))) expiresAt = t.expiresAt();
        }
        if (expiresAt == null) {
            throw new IllegalStateException("토큰이 하나도 없는 인가 상태");
        }

        Map<String, Object> extra = authorizationRequest.getAdditionalParameters();
        return new AuthorizationRow(authorization.getId(), 0, authorization.getRegisteredClientId(), authorizationRequest.getClientId(), login,
                authorizationRequest.getAuthorizationUri(), authorizationRequest.getRedirectUri(), sorted(authorizationRequest.getScopes()),
                text(extra.get(OidcParameterNames.NONCE)), text(extra.get(PkceParameterNames.CODE_CHALLENGE)),
                text(extra.get(PkceParameterNames.CODE_CHALLENGE_METHOD)), sorted(authorization.getAuthorizedScopes()),
                code, access, refresh, idToken, expiresAt);
    }

    /**
     * @param presentedKind  찾을 때 낸 토큰의 종류. 없으면(id 로 찾았다) 모든 토큰이 자리표시다
     * @param presentedValue 찾을 때 낸 토큰의 값
     */
    static OAuth2Authorization toAuthorization(AuthorizationRow row, TokenKind presentedKind, String presentedValue) {
        Map<String, Object> extra = new LinkedHashMap<>();
        if (row.nonce() != null) extra.put(OidcParameterNames.NONCE, row.nonce());
        if (row.codeChallenge() != null) extra.put(PkceParameterNames.CODE_CHALLENGE, row.codeChallenge());
        if (row.codeChallengeMethod() != null) extra.put(PkceParameterNames.CODE_CHALLENGE_METHOD, row.codeChallengeMethod());
        OAuth2AuthorizationRequest request = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(row.authorizationUri()).clientId(row.clientId()).redirectUri(row.redirectUri())
                .scopes(row.requestScopes()).additionalParameters(extra).build();

        OAuth2Authorization.Builder builder = new RowBuilder(row.registeredClientId()).id(row.id())
                .principalName(row.login().subject())
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizedScopes(row.authorizedScopes())
                .attribute(Principal.class.getName(), new IdemUserAuthentication(row.login()))
                .attribute(OAuth2AuthorizationRequest.class.getName(), request)
                .attribute(IdemAuthorizationService.LOADED,
                        new IdemAuthorizationService.Loaded(row.version(), row.refresh() == null ? null : row.refresh().hash()));

        for (TokenKind kind : TokenKind.values()) {
            AuthorizationRow.Token t = row.token(kind);
            if (t == null) continue;
            String value = kind == presentedKind ? presentedValue : HASHED_PREFIX + t.hash();
            Map<String, Object> claims = t.claims() == null ? null : typed(JSON.readValue(t.claims(), CLAIMS));
            OAuth2Token token = switch (kind) {
                case CODE -> new OAuth2AuthorizationCode(value, t.issuedAt(), t.expiresAt());
                case ACCESS -> new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, value, t.issuedAt(), t.expiresAt(), t.scopes());
                case REFRESH -> new OAuth2RefreshToken(value, t.issuedAt(), t.expiresAt());
                case ID_TOKEN -> new OidcIdToken(value, t.issuedAt(), t.expiresAt(), claims);
            };
            builder.token(token, metadata -> {
                metadata.put(OAuth2Authorization.Token.INVALIDATED_METADATA_NAME, t.invalidated());
                if (claims != null) metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims);
            });
        }
        return builder.build();
    }

    private static AuthorizationRow.Token token(OAuth2Authorization.Token<? extends OAuth2Token> held, boolean fresh, Set<String> scopes,
                                                boolean withClaims) {
        if (held == null) return null;
        OAuth2Token token = held.getToken();
        if (token.getIssuedAt() == null || token.getExpiresAt() == null) {
            throw new IllegalStateException("발급·만료 시각이 없는 토큰: " + token.getClass().getSimpleName());
        }
        String value = token.getTokenValue();
        String hash;
        if (value.startsWith(HASHED_PREFIX)) {
            if (fresh) throw new IllegalStateException("처음 저장하는 인가 상태에 값을 모르는 토큰이 있다");
            hash = value.substring(HASHED_PREFIX.length());
        } else {
            hash = hash(value);
        }
        String claims = withClaims && held.getClaims() != null ? JSON.writeValueAsString(plain(held.getClaims())) : null;
        return new AuthorizationRow.Token(hash, token.getIssuedAt(), token.getExpiresAt(), held.isInvalidated(),
                scopes == null ? null : sorted(scopes), claims);
    }

    /**
     * 인가 요청의 매개변수 값 — 글자 하나짜리만 남긴다. PKCE 값이 여러 번 온 요청은 프레임워크가 앞에서 막는다.
     * {@code nonce} 는 막지 않는다: 여러 번 오면 배열로 들어오고, 프레임워크는 토큰을 만들 때 그것을 글자로 캐스팅하다 500 을 낸다.
     * NUL 글자가 든 값은 PostgreSQL 이 받지 않는다(저장에서 500 이 된다). 둘 다 여기서는 버린다 — ID 토큰에 nonce 가 실리지 않고,
     * PKCE 값이 버려지면 코드 교환이 거절된다(닫힌 쪽). 요청 자체를 거절하는 것은 인가 요청 검증의 몫이다(설계 문서 §11).
     */
    private static String text(Object value) {
        return value instanceof String s && !s.isEmpty() && s.indexOf('\0') < 0 ? s : null;
    }

    private static Set<String> sorted(Set<String> scopes) {
        return scopes == null ? new TreeSet<>() : new TreeSet<>(scopes);
    }

    /** claim 을 JSON 값으로 — 시각은 초 단위 숫자, 주소는 글자. 모르는 타입은 쓰지 않는다(되살릴 수 없는 것을 넣지 않는다). */
    private static Map<String, Object> plain(Map<String, Object> claims) {
        Map<String, Object> out = new LinkedHashMap<>();
        claims.forEach((name, value) -> {
            if (value != null) out.put(name, plain(name, value));
        });
        return out;
    }

    private static Object plain(String name, Object value) {
        if (value instanceof String || value instanceof Boolean || value instanceof Number) return value;
        if (value instanceof Instant instant) return instant.getEpochSecond();
        if (value instanceof Date date) return date.toInstant().getEpochSecond();
        if (value instanceof URL || value instanceof URI) return value.toString();
        if (value instanceof Collection<?> collection) {
            List<Object> list = new ArrayList<>(collection.size());
            for (Object element : collection) list.add(plain(name, element));
            return list;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((key, element) -> {
                if (element != null) out.put(String.valueOf(key), plain(name, element));
            });
            return out;
        }
        throw new IllegalStateException("저장할 수 없는 claim 값: " + name + " (" + value.getClass().getName() + ")");
    }

    private static Map<String, Object> typed(Map<String, Object> claims) {
        for (String name : INSTANT_CLAIMS) {
            if (claims.get(name) instanceof Number seconds) claims.put(name, Instant.ofEpochSecond(seconds.longValue()));
        }
        if (claims.get(AUTH_TIME) instanceof Number seconds) claims.put(AUTH_TIME, Date.from(Instant.ofEpochSecond(seconds.longValue())));
        return claims;
    }

    /**
     * 등록된 client 를 찾아보지 않고 인가 상태를 되살린다. 프레임워크의 공개 생성 길({@code withRegisteredClient})은 client 객체를 요구하는데,
     * 쓰는 것은 그 id 하나다 — 줄을 읽을 때마다 client 를 조회(= hub 호출)할 이유가 없다. client 가 그사이 없어졌는지는 엔드포인트의 client 인증이 본다.
     */
    private static final class RowBuilder extends OAuth2Authorization.Builder {
        RowBuilder(String registeredClientId) {
            super(registeredClientId);
        }
    }
}
