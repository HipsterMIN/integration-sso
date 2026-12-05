-- ═══════════════════════════════════════════════════════════════════════════
-- 2.0 PR-2.0-2d-1 (플랜 §6 #2, docs/oidc-issuer-design.md §6.5): 표준 OIDC client 의 secret 해시.
--   자체 발급 엔진(gate)에서 client 는 서비스 프로파일 그 자체다. secret 은 hub 가 해시로만 둔다
--   (SHA-256 hex — 값이 무작위 고엔트로피라 느린 해시가 필요 없다). 원문은 회전 응답에서 한 번만 보인다.
--   expires_at 이 NULL 인 행이 지금의 secret 이다 — 서비스마다 하나뿐이다(부분 유일 인덱스).
--   회전하면 바로 앞의 secret 에 expires_at 이 찍히고 그때까지 함께 받는다(겹침 기간. 0 이면 바로 지운다).
--   겹치는 옛 secret 은 하나뿐이다 — 더 오래된 것은 회전할 때 지운다.
-- 되돌림: DROP TABLE idem_hub.oidc_client_secret;
-- ═══════════════════════════════════════════════════════════════════════════
CREATE TABLE idem_hub.oidc_client_secret (
    secret_id     VARCHAR(36)  NOT NULL,
    service_code  VARCHAR(50)  NOT NULL,
    secret_hash   VARCHAR(64)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,
    created_by    VARCHAR(100),
    expires_at    TIMESTAMPTZ,
    CONSTRAINT pk_oidc_client_secret PRIMARY KEY (secret_id),
    CONSTRAINT fk_oidc_client_secret_service FOREIGN KEY (service_code)
        REFERENCES idem_hub.agency_meta (agency_code) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_oidc_client_secret_current
    ON idem_hub.oidc_client_secret (service_code) WHERE expires_at IS NULL;
