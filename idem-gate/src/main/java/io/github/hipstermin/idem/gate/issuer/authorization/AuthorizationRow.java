package io.github.hipstermin.idem.gate.issuer.authorization;

import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.time.Instant;
import java.util.Set;

/**
 * {@code idem_gate.oidc_authorization} 한 줄. <b>토큰 값은 어디에도 없다</b> — 해시뿐이다.
 *
 * @param version   낙관적 잠금. 저장할 때마다 1 오른다
 * @param login     주체(로그인 사실). {@code subject} 가 principal name 이다
 * @param expiresAt 가장 늦게 끝나는 토큰의 만료 — 지나면 정리 작업이 지운다
 */
record AuthorizationRow(String id, long version, String registeredClientId, String clientId, UserLogin login,
                        String authorizationUri, String redirectUri, Set<String> requestScopes, String nonce,
                        String codeChallenge, String codeChallengeMethod, Set<String> authorizedScopes,
                        Token code, Token access, Token refresh, Token idToken, Instant expiresAt) {

    /**
     * 토큰 하나.
     *
     * @param hash   토큰 값의 SHA-256(base64url)
     * @param scopes 액세스 토큰에만 있다
     * @param claims JSON 글자. 액세스 토큰과 ID 토큰에만 있다
     */
    record Token(String hash, Instant issuedAt, Instant expiresAt, boolean invalidated, Set<String> scopes, String claims) {

        Token invalidate() {
            return new Token(hash, issuedAt, expiresAt, true, scopes, claims);
        }
    }

    Token token(TokenKind kind) {
        return switch (kind) {
            case CODE -> code;
            case ACCESS -> access;
            case REFRESH -> refresh;
            case ID_TOKEN -> idToken;
        };
    }

    /** 이 해시를 가진 토큰의 종류. 없으면 null. */
    TokenKind kindOf(String hash) {
        for (TokenKind kind : TokenKind.values()) {
            Token token = token(kind);
            if (token != null && token.hash().equals(hash)) return kind;
        }
        return null;
    }

    AuthorizationRow withVersion(long newVersion) {
        return new AuthorizationRow(id, newVersion, registeredClientId, clientId, login, authorizationUri, redirectUri, requestScopes,
                nonce, codeChallenge, codeChallengeMethod, authorizedScopes, code, access, refresh, idToken, expiresAt);
    }
}
