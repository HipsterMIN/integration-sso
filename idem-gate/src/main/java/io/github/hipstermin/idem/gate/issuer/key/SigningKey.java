package io.github.hipstermin.idem.gate.issuer.key;

import java.time.Instant;

/**
 * 서명 키 한 줄({@code idem_gate.signing_key}).
 *
 * @param publicKey        X.509 DER, base64
 * @param privateKeySealed KMS 로 봉인한 PKCS#8 DER — 평문 개인키는 어디에도 저장하지 않는다
 */
public record SigningKey(String kid, String algorithm, String publicKey, String privateKeySealed, Status status,
                         Instant createdAt, Instant activatedAt, Instant retiredAt) {

    public enum Status {
        /** 예고 — JWKS 에만 올라 있다. */
        PENDING,
        /** 서명에 쓴다. 언제나 하나. */
        ACTIVE,
        /** 검증용으로만 JWKS 에 남아 있다. */
        RETIRED
    }
}
