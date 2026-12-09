-- ============================================================================
-- V38 (2.0): SLO IdP(Keycloak) 세션 종료 재시도 큐를 지운다
--   · V28 이 만든 표다. 쓰던 코드(SloIdpLogoutRetryQueue · Relay)는 PR-2.0-2h-2 에서 Keycloak 과 함께 없어졌다.
--   · 단일 로그아웃의 전파는 gate 의 발급 엔진이 한다(Back-Channel Logout — idem_gate.backchannel_logout_delivery).
-- ============================================================================

DROP TABLE IF EXISTS idem_hub.slo_idp_logout_retry;
