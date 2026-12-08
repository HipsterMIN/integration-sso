-- V35 (2.0 PR-2.0-2e-4a): 감사 분류 'OIDC' — gate 의 발급 엔진에서 난 사건 (docs/oidc-issuer-design.md §7)
--
-- gate 는 토큰 발급 · 거절 · refresh 재사용 · 폐기 · Back-Channel Logout 의 결과를 hub 의 내부 API 로 넘긴다
-- (POST /api/internal/v1/oidc/audit-events). hub 는 그것을 이 표에 적는다 — 감사 기록은 한 곳이다.
-- 분류가 CHECK 에 없으면 INSERT 가 실패한다(1.1 의 'AUTHZ' 가 그랬다 — V29).
ALTER TABLE idem_hub.audit_log DROP CONSTRAINT IF EXISTS chk_audit_event_category;
ALTER TABLE idem_hub.audit_log ADD CONSTRAINT chk_audit_event_category
    CHECK (event_category IN ('AUTH','HANDOFF','MEMBER','SESSION','WEBHOOK','SYSTEM','ADMIN','AUTHZ','SCIM','OIDC'));
