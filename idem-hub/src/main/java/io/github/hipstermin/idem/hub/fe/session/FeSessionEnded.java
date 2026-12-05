package io.github.hipstermin.idem.hub.fe.session;

/**
 * FE 세션이 끝났다(2.0 PR-2.0-2e-1) — {@link FeSessionService} 가 세션을 지울 때 낸다. 수명이 다해 Redis 가 지운 세션에는 나지 않는다.
 *
 * @param sid       세션 식별자(토큰의 {@code sid}). 2.0 전에 만든 세션이면 null
 * @param qimUserId 플랫폼 ID
 * @param reason    끝난 까닭 — 아래 상수이거나 부른 쪽이 준 값(일괄 무효화의 사유)
 * @param oidcLogin 이 세션으로 표준 OIDC 로그인이 나갔는가({@link FeSessionService#markOidcLogin}) — gate 에 알릴 세션인가
 */
public record FeSessionEnded(String sid, String qimUserId, String reason, boolean oidcLogin) {

    /** 이용자가 로그아웃했다 */
    public static final String LOGOUT = "LOGOUT";
    /** 수명이 다한 세션을 읽다가 치웠다 — 알릴 일이 아니다(RP 는 다음 갱신에서 안다) */
    public static final String EXPIRED = "EXPIRED";
    /** 같은 브라우저에서 다른 사람이 인증했다 */
    public static final String REAUTH_OTHER_USER = "REAUTH_OTHER_USER";
    /** 동시 세션 상한을 넘어 오래된 세션을 끝냈다 */
    public static final String CONCURRENT_LIMIT = "CONCURRENT_LIMIT";
    /** 외부 IdP(Keycloak)가 세션 종료를 알려 왔다 */
    public static final String IDP_LOGOUT = "IDP_LOGOUT";
}
