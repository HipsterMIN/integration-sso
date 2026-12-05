-- 2.0 PR-2.0-2e-1: 표준 OIDC 로그인이 나간 세션이 끝난 것을 gate(발급 엔진)에 알리는 큐.
-- 세션이 끝나는 자리에서 줄 하나를 넣고 릴레이(OidcSessionEndRelay)가 gate 를 부른다. 성공한 줄은 지운다 — 남는 것은 보내는 중이거나
-- 포기한(FAILED) 줄이다. sid 는 hub 세션의 식별자(토큰의 sid)이고 세션 쿠키의 값이 아니다.
CREATE TABLE idem_hub.oidc_session_end (
    id              VARCHAR(36)  PRIMARY KEY,
    sid             VARCHAR(128) NOT NULL,
    qim_user_id     VARCHAR(64),
    reason          VARCHAR(40)  NOT NULL,
    correlation_id  VARCHAR(64),
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts        SMALLINT     NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    last_error      TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_oidc_session_end_status CHECK (status IN ('PENDING', 'FAILED'))
);

CREATE INDEX idx_oidc_session_end_due ON idem_hub.oidc_session_end (next_attempt_at) WHERE status = 'PENDING';

COMMENT ON TABLE idem_hub.oidc_session_end IS '2.0: gate 에 알릴 세션 종료의 큐 — 보낸 줄은 지운다';
