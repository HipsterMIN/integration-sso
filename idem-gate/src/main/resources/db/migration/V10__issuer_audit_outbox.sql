-- V10 (2.0 PR-2.0-2e-4a): 발급 엔진의 사건을 hub 의 감사로 보내는 줄 (docs/oidc-issuer-design.md §7)
--
-- 감사 기록은 한 곳(hub 의 idem_hub.audit_log)이다. gate 는 사건이 난 자리에서 이 표에 한 줄을 적고,
-- 보내는 쪽(IssuerAuditRelay)이 묶어서 hub 의 내부 API 로 넘긴다. hub 가 받았다고 답한 줄은 지운다.
--
--   * id 는 hub 감사 행의 audit_id 가 된다 — 같은 줄을 두 번 보내도 hub 에는 한 번만 들어간다(적어도 한 번 + 멱등).
--     사건이 난 시각으로 만든 UUID v7 이다: hub 의 감사 행은 id 가 시간 순서이고 이상 탐지가 그 순서로 읽는다.
--   * 칸의 길이는 hub 의 감사 표(idem_hub.audit_log)와 같다.
--   * occurred_at 은 사건이 난 시각이다. hub 는 받은 시각이 아니라 이 시각으로 적는다.
--   * 토큰도 토큰의 해시도 적지 않는다. metadata 는 JSON 글자다(sid · 요청 종류 · 오류 코드 같은 것).
--   * 집은 줄은 next_attempt_at 을 잠깐 뒤로 미뤄 둔다(임대). hub 를 부르는 동안 DB 트랜잭션을 잡고 있지 않는다.
--   * 포기하지 않는다. hub 가 돌아올 때까지 남는다 — 쌓이면 gate 가 ERROR 로 알린다.
CREATE TABLE idem_gate.issuer_audit_outbox (
    id               VARCHAR(36)   PRIMARY KEY,
    occurred_at      TIMESTAMPTZ   NOT NULL,
    action           VARCHAR(80)   NOT NULL,
    outcome          VARCHAR(20)   NOT NULL,
    actor_type       VARCHAR(20)   NOT NULL,
    actor_id         VARCHAR(100),
    resource_type    VARCHAR(50),
    resource_id      VARCHAR(100),
    client_id        VARCHAR(50),
    source_ip        VARCHAR(45),
    detail           VARCHAR(500),
    metadata         TEXT,
    attempts         INTEGER       NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL,
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_issuer_audit_outbox_outcome CHECK (outcome IN ('SUCCESS', 'FAILURE')),
    CONSTRAINT ck_issuer_audit_outbox_actor   CHECK (actor_type IN ('USER', 'AGENCY', 'SYSTEM'))
);

-- 보낼 줄: 때가 된 것부터, 난 순서대로
CREATE INDEX idx_issuer_audit_outbox_due ON idem_gate.issuer_audit_outbox (next_attempt_at, occurred_at);
