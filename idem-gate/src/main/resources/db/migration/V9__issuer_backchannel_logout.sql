-- V9 (2.0 PR-2.0-2e-2): Back-Channel Logout 의 배달 (docs/oidc-issuer-design.md §3.5, OpenID Connect Back-Channel Logout 1.0)
--
-- 세션(sid)이 끝나면 그 세션으로 토큰을 받아 간 client 마다 한 줄이 생긴다. 보내는 쪽(BackchannelLogoutSender)이 한 줄씩 집어
-- 로그아웃 토큰을 만들어 RP 의 backchannelLogoutUri 로 POST 한다.
--
--   * id 는 로그아웃 토큰의 jti 다. 다시 보낼 때도 같은 값이라 RP 가 같은 통지임을 안다.
--   * (sid, client_id) 는 하나뿐이다. hub 는 세션 종료를 "적어도 한 번" 알린다 — 같은 세션이 두 번 와도 줄은 한 번만 생긴다.
--     그래서 보낸 줄(DELIVERED)을 바로 지우지 않는다. 보관 기간이 지나면 지운다.
--   * 로그아웃 토큰은 저장하지 않는다. 보낼 때마다 만든다(수명 2분).
--   * subject 는 그 client 에 내준 sub 다(서비스마다 다르다).
--   * 집은 줄은 next_attempt_at 을 잠깐 뒤로 미뤄 둔다(임대). 보내다 죽으면 그 시간이 지나 다시 집힌다 — RP 를 부르는 동안
--     DB 트랜잭션을 잡고 있지 않는다.
--   * 보낼 곳이 없는 줄(backchannelLogoutUri 가 없는 client)은 남기지 않고 지운다.
CREATE TABLE idem_gate.backchannel_logout_delivery (
    id               VARCHAR(36)   PRIMARY KEY,
    sid              VARCHAR(128)  NOT NULL,
    client_id        VARCHAR(128)  NOT NULL,
    subject          VARCHAR(255)  NOT NULL,
    status           VARCHAR(16)   NOT NULL,      -- PENDING → DELIVERED | FAILED(포기)
    attempts         INTEGER       NOT NULL DEFAULT 0,      -- RP 에 실제로 보내 본 횟수
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL,
    updated_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_backchannel_logout_delivery UNIQUE (sid, client_id),
    CONSTRAINT ck_backchannel_logout_delivery_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED'))
);

-- 보낼 줄: 때가 된 PENDING
CREATE INDEX idx_backchannel_logout_delivery_due  ON idem_gate.backchannel_logout_delivery (next_attempt_at) WHERE status = 'PENDING';
-- 정리: 끝난 줄을 보관 기간 뒤에 지운다
CREATE INDEX idx_backchannel_logout_delivery_done ON idem_gate.backchannel_logout_delivery (updated_at) WHERE status <> 'PENDING';
