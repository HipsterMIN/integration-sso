package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Discovery 문서({@code docs/oidc-issuer-design.md} §6.8) — <b>문서에 나온 것은 전부 되고, 안 되는 것은 문서에 없다.</b>
 *
 * <p>프레임워크의 기본 문서는 쓰지 않는 것까지 광고한다(private_key_jwt · mTLS · DPoP · client_credentials · token exchange).
 * 지우는 목록을 두지 않는다 — 남길 것만 남긴다. 프레임워크가 판을 올리며 무엇을 더 광고해도 우리 문서에는 들어오지 않는다.
 * 문서 전체는 흐름 테스트({@code IssuerFlowContract}) 가 고정한다.
 */
final class IssuerDiscovery {

    /** 프레임워크가 계산한 값을 그대로 쓰는 것 — issuer 와 엔드포인트 주소. */
    private static final Set<String> FROM_FRAMEWORK = Set.of("issuer", "authorization_endpoint", "token_endpoint", "jwks_uri",
            "userinfo_endpoint", "introspection_endpoint", "revocation_endpoint", "end_session_endpoint");

    private static final List<String> CLIENT_AUTH_METHODS = List.of(OidcClient.BASIC, OidcClient.POST);

    private IssuerDiscovery() { }

    static void offered(Map<String, Object> claims) {
        claims.keySet().retainAll(FROM_FRAMEWORK);
        claims.put("response_types_supported", List.of("code"));
        claims.put("response_modes_supported", List.of("query"));
        claims.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        claims.put("code_challenge_methods_supported", List.of("S256"));
        claims.put("token_endpoint_auth_methods_supported", CLIENT_AUTH_METHODS);
        claims.put("introspection_endpoint_auth_methods_supported", CLIENT_AUTH_METHODS);
        claims.put("revocation_endpoint_auth_methods_supported", CLIENT_AUTH_METHODS);
        claims.put("id_token_signing_alg_values_supported", List.of("RS256"));
        claims.put("subject_types_supported", List.of("pairwise", "public"));
        claims.put("scopes_supported", List.of("openid", "profile"));
        claims.put("claims_supported", List.of("sub", "iss", "aud", "exp", "iat", "auth_time", "nonce", "acr", "amr", "azp", "sid",
                "idem_service"));
        // 세션이 끝나면 RP 에 알린다(2e-2). 로그아웃 토큰에 sid 를 싣는다
        claims.put("backchannel_logout_supported", true);
        claims.put("backchannel_logout_session_supported", true);
        claims.put("request_parameter_supported", false);
        claims.put("request_uri_parameter_supported", false);
        claims.put("claims_parameter_supported", false);
    }
}
