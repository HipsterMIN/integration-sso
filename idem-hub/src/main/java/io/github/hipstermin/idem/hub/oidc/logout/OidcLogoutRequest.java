package io.github.hipstermin.idem.hub.oidc.logout;

import java.time.Instant;

/**
 * gate 가 등록한 로그아웃 요청 — RP 가 시작한 로그아웃({@code docs/oidc-issuer-design.md} §3.5).
 * 브라우저에 오가는 것은 {@code requestId} 뿐이다. 돌아갈 곳도 서비스도 여기 있는 것을 쓴다 — 주소를 고쳐 바꿀 수 없다.
 *
 * @param clientId 로그아웃을 청한 서비스. 모르면 null — {@code id_token_hint} 도 {@code client_id} 도 없이 왔다
 * @param sid      RP 가 낸 ID 토큰의 세션. ID 토큰 없이 왔으면 null
 * @param returnTo 로그아웃 뒤 브라우저를 보낼 곳 — 프로파일에 등록된 {@code post_logout_redirect_uri} 에 {@code state} 를 붙인 것. 없으면 null
 * @param askedOf  확인 화면을 보여 준 세션(세션 id 의 해시). 아직 묻지 않았으면 null — 답은 그 세션의 브라우저에서 온 것만 받는다
 */
public record OidcLogoutRequest(String requestId, String clientId, String sid, String returnTo, String correlationId, Instant createdAt,
                                String askedOf) {
}
