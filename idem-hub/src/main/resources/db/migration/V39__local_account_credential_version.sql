-- ══════════════════════════════════════════════════════════════════
-- V39: 이용자 계정 — 자격 증명의 판 · 2단계를 스스로 등록할 수 있는 기간 (2.0 PR-2.0-fix-13 — 4차 적대적 점검 M10 · M12)
--
--   credential_version : 비밀번호 · 2단계가 바뀔 때마다 오른다(주인이 바꿨든 관리자가 다시 냈든).
--                        로그인은 비밀번호 걸음에서 본 판을 적어 두고 뒤 걸음과 끝에서 대조한다 — 비밀번호를 지난 뒤 세워 둔
--                        로그인이, 그사이 다시 낸 임시 비밀번호 · 초기화한 2단계 · 주인이 바꾼 비밀번호 뒤에도 끝까지 가지 못한다.
--   mfa_enroll_until   : 이 시각까지만 2단계(TOTP)를 스스로 등록할 수 있다. 관리자가 연다 — 계정을 만들 때 · 임시 비밀번호를 낼 때 ·
--                        2단계를 초기화할 때. 등록하면 닫힌다(NULL). 비밀번호만 아는 사람이 남의 계정에 제 TOTP 를 등록하지 못한다.
-- ══════════════════════════════════════════════════════════════════
ALTER TABLE idem_hub.local_account ADD COLUMN IF NOT EXISTS credential_version INTEGER NOT NULL DEFAULT 0;
ALTER TABLE idem_hub.local_account ADD COLUMN IF NOT EXISTS mfa_enroll_until TIMESTAMPTZ;

COMMENT ON COLUMN idem_hub.local_account.credential_version IS '자격 증명의 판 — 비밀번호 · 2단계가 바뀔 때마다 오른다. 세워 둔 로그인과 대조한다';
COMMENT ON COLUMN idem_hub.local_account.mfa_enroll_until IS '이 시각까지만 2단계를 스스로 등록할 수 있다(관리자가 연다 — 만들 때 · 임시 비밀번호 · 2단계 초기화). NULL = 닫힘';
