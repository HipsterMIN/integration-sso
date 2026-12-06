package io.github.hipstermin.idem.gate.issuer.hub;

/**
 * hub 에 등록하는 로그아웃 요청 — RP 가 시작한 로그아웃(설계 문서 §3.5). 세션은 hub 의 것이다. gate 는 검증한 것을 넘기고,
 * 끝낼지(그리고 먼저 물을지)는 hub 의 로그아웃 프런트가 그 브라우저의 세션을 보고 정한다.
 *
 * @param clientId              로그아웃을 청한 서비스. 모르면 null({@code id_token_hint} 도 {@code client_id} 도 없이 왔다)
 * @param sid                   {@code id_token_hint} 의 세션. ID 토큰 없이 왔으면 null
 * @param postLogoutRedirectUri 로그아웃 뒤 돌아갈 곳 — 그 client 에 등록된 값과 대조를 마친 것. 없으면 null
 * @param state                 돌아갈 때 그대로 붙여 줄 값. 없으면 null
 */
public record LogoutStart(String clientId, String sid, String postLogoutRedirectUri, String state) {
}
