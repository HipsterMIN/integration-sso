-- ═══════════════════════════════════════════════════════════════════════════
-- V37: 이용자 계정과 registry 사용자의 연결 (2.0 PR-2.0-2f-2 — docs/oidc-issuer-design.md §6.6)
--
--   local_account.member_id : registry 의 사용자 ID. 이 계정으로 처음 로그인할 때 정해진다.
--                             계정을 끄거나 비밀번호 · 2단계를 다시 낼 때 그 사람의 세션을 끝내는 데 쓴다.
-- ═══════════════════════════════════════════════════════════════════════════
ALTER TABLE idem_hub.local_account ADD COLUMN IF NOT EXISTS member_id VARCHAR(64);
COMMENT ON COLUMN idem_hub.local_account.member_id IS 'registry 의 사용자 ID — 이 계정으로 처음 로그인할 때 정해진다(그 전에는 NULL)';
