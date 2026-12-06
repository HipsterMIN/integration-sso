package io.github.hipstermin.idem.gate.issuer.authorization;

/**
 * 한 세션으로 토큰을 받아 간 client 하나 — 세션이 끝난 것을 알릴 곳이다(Back-Channel Logout, 2.0 PR-2.0-2e-2).
 *
 * @param clientId 서비스 코드
 * @param subject  그 client 에 내준 {@code sub}(서비스마다 다르다)
 */
public record SessionClient(String clientId, String subject) {
}
