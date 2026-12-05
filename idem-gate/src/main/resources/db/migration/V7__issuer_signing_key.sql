-- V7 (2.0 PR-2.0-2c-2): 자체 발급 엔진의 서명 키 레지스트리 (docs/oidc-issuer-design.md §6.4, ADR-016)
--
-- gate 가 ID 토큰·액세스 토큰·로그아웃 토큰을 서명하는 키. 개인키는 KMS 로 봉인한 값만 둔다(private_key_sealed —
-- KmsClient.encrypt(PKCS#8 DER)). 공개키(X.509 DER, base64)는 JWKS 로 나간다.
--
--   PENDING  예고 — JWKS 에만 올라 있다(RP 가 미리 받아 간다). 아직 서명하지 않는다
--   ACTIVE   서명에 쓰는 키. 언제나 하나다
--   RETIRED  서명은 끝났고 검증용으로 JWKS 에 남아 있다. 그 키로 서명한 토큰이 다 만료되면 지운다
--
-- 여러 gate 인스턴스가 같은 표를 본다. "ACTIVE 는 하나, PENDING 도 하나" 를 부분 유일 인덱스로 지켜, 동시에 뜬 인스턴스가
-- 저마다 키를 만들어 넣는 일을 DB 가 막는다(진 쪽은 유일성 위반을 받고 다시 읽는다).
CREATE TABLE idem_gate.signing_key (
    kid                VARCHAR(64)  PRIMARY KEY,
    algorithm          VARCHAR(16)  NOT NULL,
    public_key         TEXT         NOT NULL,
    private_key_sealed TEXT         NOT NULL,
    status             VARCHAR(16)  NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    activated_at       TIMESTAMPTZ,
    retired_at         TIMESTAMPTZ,
    CONSTRAINT ck_signing_key_status CHECK (status IN ('PENDING', 'ACTIVE', 'RETIRED'))
);

CREATE UNIQUE INDEX uq_signing_key_one_active  ON idem_gate.signing_key (status) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX uq_signing_key_one_pending ON idem_gate.signing_key (status) WHERE status = 'PENDING';
