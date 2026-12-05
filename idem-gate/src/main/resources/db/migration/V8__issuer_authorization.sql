-- V8 (2.0 PR-2.0-2c-3): 자체 발급 엔진의 인가 상태 (docs/oidc-issuer-design.md §6.1, ADR-016)
--
-- 인가 코드 하나에서 시작해 액세스 토큰·refresh 토큰·ID 토큰이 붙는 한 줄이다(Spring Security 의 OAuth2Authorization).
--
--   * 토큰 값은 없다. 해시(SHA-256, base64url 43자)만 둔다 — DB 나 백업이 새도 쓸 수 있는 토큰이 나오지 않는다.
--     프레임워크의 JDBC 구현은 값을 평문으로 둔다. 그래서 쓰지 않는다.
--   * 주체는 직렬화한 객체가 아니라 열이다 — 로그인 사실(누가·어느 서비스에·어떤 수단으로·언제·어느 세션).
--   * version 은 낙관적 잠금이다. 같은 코드나 refresh 토큰이 동시에 두 번 와도 한쪽만 저장되고,
--     세션 종료(sid 로 일괄 폐기)를 뒤늦은 저장이 덮어쓰지 못한다.
--   * 인가 요청에서는 뒤에 쓰는 것만 남긴다(redirect_uri·scope·nonce·PKCE). state 와 그 밖의 매개변수는 저장하지 않는다.
--   * expires_at 은 가장 늦게 끝나는 토큰의 만료다. 지나면 정리 작업이 지운다.
CREATE TABLE idem_gate.oidc_authorization (
    id                     VARCHAR(64)   PRIMARY KEY,
    version                BIGINT        NOT NULL,
    registered_client_id   VARCHAR(128)  NOT NULL,
    client_id              VARCHAR(128)  NOT NULL,

    -- 주체: 로그인 사실
    principal_name         VARCHAR(255)  NOT NULL,      -- 이 서비스에 내준 sub
    user_id                VARCHAR(128)  NOT NULL,      -- 플랫폼 ID. 토큰에는 싣지 않는다 — refresh·userinfo 때 hub 에 다시 묻는 키
    service_code           VARCHAR(128)  NOT NULL,
    sid                    VARCHAR(128)  NOT NULL,      -- hub FE 세션에 붙은 세션 식별자(세션 쿠키의 값이 아니다)
    auth_level             VARCHAR(10)   NOT NULL,      -- L1 / L2 / L3 → acr
    provider_code          VARCHAR(80)   NOT NULL,      -- 인증 수단 → amr
    auth_time              TIMESTAMPTZ   NOT NULL,

    -- 인가 요청에서 남기는 것
    authorization_uri      TEXT          NOT NULL,
    redirect_uri           TEXT,
    request_scopes         TEXT          NOT NULL,      -- 공백으로 구분
    nonce                  TEXT,
    code_challenge         TEXT,
    code_challenge_method  TEXT,
    authorized_scopes      TEXT          NOT NULL,

    -- 인가 코드
    code_hash              VARCHAR(43),
    code_issued_at         TIMESTAMPTZ,
    code_expires_at        TIMESTAMPTZ,
    code_invalidated       BOOLEAN       NOT NULL DEFAULT FALSE,

    -- 액세스 토큰(JWT). claim 은 introspect 응답과 nbf 판정에 쓴다
    access_hash            VARCHAR(43),
    access_issued_at       TIMESTAMPTZ,
    access_expires_at      TIMESTAMPTZ,
    access_invalidated     BOOLEAN       NOT NULL DEFAULT FALSE,
    access_scopes          TEXT,
    access_claims          JSONB,

    -- refresh 토큰(불투명 문자열). 쓸 때마다 바뀐다 — 물러난 것의 해시는 oidc_refresh_consumed 로 간다
    refresh_hash           VARCHAR(43),
    refresh_issued_at      TIMESTAMPTZ,
    refresh_expires_at     TIMESTAMPTZ,
    refresh_invalidated    BOOLEAN       NOT NULL DEFAULT FALSE,

    -- ID 토큰. claim 은 refresh 때(sid·auth_time 을 잇는다)와 로그아웃 때(aud·sub·sid) 쓴다
    id_token_hash          VARCHAR(43),
    id_token_issued_at     TIMESTAMPTZ,
    id_token_expires_at    TIMESTAMPTZ,
    id_token_invalidated   BOOLEAN       NOT NULL DEFAULT FALSE,
    id_token_claims        JSONB,

    expires_at             TIMESTAMPTZ   NOT NULL,
    created_at             TIMESTAMPTZ   NOT NULL,
    updated_at             TIMESTAMPTZ   NOT NULL
);

-- 토큰으로 찾는 길은 해시 넷뿐이다. 같은 해시가 두 줄에 있을 수 없다
CREATE UNIQUE INDEX uq_oidc_authorization_code     ON idem_gate.oidc_authorization (code_hash)     WHERE code_hash IS NOT NULL;
CREATE UNIQUE INDEX uq_oidc_authorization_access   ON idem_gate.oidc_authorization (access_hash)   WHERE access_hash IS NOT NULL;
CREATE UNIQUE INDEX uq_oidc_authorization_refresh  ON idem_gate.oidc_authorization (refresh_hash)  WHERE refresh_hash IS NOT NULL;
CREATE UNIQUE INDEX uq_oidc_authorization_id_token ON idem_gate.oidc_authorization (id_token_hash) WHERE id_token_hash IS NOT NULL;
-- 세션 종료: 그 sid 의 인가 상태를 한 번에 폐기한다
CREATE INDEX idx_oidc_authorization_sid     ON idem_gate.oidc_authorization (sid);
-- 정리 작업
CREATE INDEX idx_oidc_authorization_expires ON idem_gate.oidc_authorization (expires_at);

-- 회전으로 물러난 refresh 토큰의 해시. 물러난 토큰이 다시 오면 탈취 신호다 — 공격자와 정당한 client 가운데 한쪽은
-- 반드시 물러난 토큰을 내게 된다(OAuth 2.0 Security BCP, RFC 9700 의 refresh 토큰 회전). 직전 것 하나만 두면
-- 한쪽이 두 번 앞서간 뒤에는 알아채지 못하므로 물러난 것을 전부 둔다. 인가 상태가 지워지면 함께 지워진다.
CREATE TABLE idem_gate.oidc_refresh_consumed (
    token_hash         VARCHAR(43)   PRIMARY KEY,
    authorization_id   VARCHAR(64)   NOT NULL REFERENCES idem_gate.oidc_authorization (id) ON DELETE CASCADE,
    consumed_at        TIMESTAMPTZ   NOT NULL
);

CREATE INDEX idx_oidc_refresh_consumed_authorization ON idem_gate.oidc_refresh_consumed (authorization_id);
