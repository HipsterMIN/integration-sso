-- ═══════════════════════════════════════════════════════════════════════════
-- V36: 이용자용 아이디 · 비밀번호 계정 (2.0 PR-2.0-2f-1 — docs/oidc-issuer-design.md §6.6)
--
--   local_account                  : 이용자의 계정. 비밀번호는 PBKDF2 해시, TOTP 비밀은 AES-GCM 으로 봉인해 둔다.
--                                    account_id 가 registry 와 잇는 열쇠다(인증 수단 LOCAL_PASSWORD 의 subjectKey).
--   local_account_password_history : 최근 N개 비밀번호 해시(재사용 금지)
--
--   관리자 계정(admin_user, V25)과 표를 나누지 않는 것은 비밀번호 · 잠금 · TOTP 의 규칙뿐이다. 역할 · 범위 · 세션은 다르다.
-- ═══════════════════════════════════════════════════════════════════════════
CREATE TABLE IF NOT EXISTS idem_hub.local_account (
    account_id            VARCHAR(36)   NOT NULL,
    username              VARCHAR(64)   NOT NULL,
    display_name          VARCHAR(100),
    password_hash         VARCHAR(400)  NOT NULL,
    status                VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    totp_secret_enc       VARCHAR(400),                 -- AES-GCM 봉인, NULL = 미등록
    totp_enrolled         BOOLEAN       NOT NULL DEFAULT FALSE,
    must_change_password  BOOLEAN       NOT NULL DEFAULT TRUE,
    failed_attempts       SMALLINT      NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ,
    password_changed_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    last_login_at         TIMESTAMPTZ,
    last_login_ip         VARCHAR(45),
    created_by            VARCHAR(64),
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_local_account PRIMARY KEY (account_id),
    CONSTRAINT uq_local_account_username UNIQUE (username),
    CONSTRAINT chk_local_account_status CHECK (status IN ('ACTIVE','LOCKED','DISABLED'))
);
COMMENT ON TABLE idem_hub.local_account IS '이용자용 아이디 · 비밀번호 계정 (2.0) — 관리자가 만든다. account_id 가 인증 수단 LOCAL_PASSWORD 의 subjectKey';

CREATE TABLE IF NOT EXISTS idem_hub.local_account_password_history (
    id            BIGSERIAL     NOT NULL,
    account_id    VARCHAR(36)   NOT NULL,
    password_hash VARCHAR(400)  NOT NULL,
    changed_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_local_account_password_history PRIMARY KEY (id),
    CONSTRAINT fk_local_account_password_history_account FOREIGN KEY (account_id)
        REFERENCES idem_hub.local_account (account_id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_local_account_password_history_account
    ON idem_hub.local_account_password_history (account_id, changed_at DESC);
