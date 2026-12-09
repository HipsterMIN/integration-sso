package io.github.hipstermin.idem.hub.credential;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 비밀의 봉인 — AES-256-GCM(2.0 PR-2.0-2f-1: 관리자 계정과 이용자 계정의 TOTP 비밀이 같이 쓴다).
 *
 * <p>형식은 {@code v1:<iv>:<암호문>}(base64)이다. 쓰임새의 이름이 덧붙이는 값(AAD)으로 들어간다 — 한 쓰임새로 봉인한 것은
 * 같은 키여도 다른 쓰임새로 열리지 않는다.
 */
public final class SecretSealer {

    private static final String PREFIX = "v1";

    private final byte[] key;
    private final byte[] aad;

    /**
     * @param key     AES-256 키(32바이트)
     * @param purpose 쓰임새의 이름 — 덧붙이는 값(AAD)이 된다
     */
    public SecretSealer(byte[] key, String purpose) {
        if (key == null || key.length != 32) throw new IllegalArgumentException("봉인 키는 32바이트여야 한다");
        if (purpose == null || purpose.isBlank()) throw new IllegalArgumentException("쓰임새의 이름이 있어야 한다");
        this.key = key.clone();
        this.aad = purpose.getBytes(StandardCharsets.UTF_8);
    }

    public String seal(String plain) {
        byte[] iv = CryptoProviders.current().randomBytes(12);
        byte[] ct = CryptoProviders.current().aesGcmEncrypt(key, iv, plain.getBytes(StandardCharsets.UTF_8), aad);
        return PREFIX + ":" + Base64.getEncoder().encodeToString(iv) + ":" + Base64.getEncoder().encodeToString(ct);
    }

    public String open(String sealed) {
        String[] p = sealed.split(":");
        if (p.length != 3 || !PREFIX.equals(p[0])) throw new IllegalArgumentException("봉인 형식 오류");
        byte[] pt = CryptoProviders.current().aesGcmDecrypt(key, Base64.getDecoder().decode(p[1]), Base64.getDecoder().decode(p[2]), aad);
        return new String(pt, StandardCharsets.UTF_8);
    }
}
