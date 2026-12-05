package io.github.hipstermin.idem.gate.issuer.key;

/**
 * 서명 알고리즘 — JOSE 이름, 키 종류, {@code CryptoProvider.sign} 에 넘기는 JCA 이름.
 *
 * <p>RS256 하나로 시작한다(OIDC 가 요구하는 기본값). 키마다 알고리즘을 적어 두므로 여기에 값을 더하면 다음 회전부터 쓸 수 있다 —
 * KCMVP 검증 대상과의 관계는 ADR-016 의 질의 대상이다. (EC 는 서명을 DER 에서 JOSE 형식으로 바꾸는 일이 더 필요하다)
 */
public enum SigningAlgorithm {

    RS256("RSA", "SHA256withRSA");

    private final String keyAlgorithm;
    private final String jcaSignature;

    SigningAlgorithm(String keyAlgorithm, String jcaSignature) {
        this.keyAlgorithm = keyAlgorithm;
        this.jcaSignature = jcaSignature;
    }

    public String keyAlgorithm() { return keyAlgorithm; }

    public String jcaSignature() { return jcaSignature; }
}
