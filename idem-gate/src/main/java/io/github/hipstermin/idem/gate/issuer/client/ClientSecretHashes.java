package io.github.hipstermin.idem.gate.issuer.client;

import io.github.hipstermin.idem.common.crypto.CryptoProvider;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * client secret 의 대조(설계 문서 §6.5). secret 은 hub 가 만든 무작위 32바이트라 느린 해시가 필요 없다 —
 * SHA-256 을 상수 시간으로 비교한다. gate 가 가진 것은 해시뿐이다.
 *
 * <p>회전 중에는 옛 secret 과 새 secret 을 함께 받는다. 그래서 "저장된 값" 은 해시 여럿을 쉼표로 이은 것이다.
 */
public class ClientSecretHashes implements PasswordEncoder {

    private final CryptoProvider crypto;

    public ClientSecretHashes(CryptoProvider crypto) {
        this.crypto = crypto;
    }

    /** {@code RegisteredClient} 의 client secret 자리에 넣는 값. */
    public static String join(List<String> hashes) {
        return String.join(",", hashes);
    }

    @Override
    public String encode(CharSequence rawSecret) {
        return crypto.sha256Hex(rawSecret.toString());
    }

    @Override
    public boolean matches(CharSequence rawSecret, String joinedHashes) {
        if (rawSecret == null || joinedHashes == null || joinedHashes.isEmpty()) return false;
        String presented = encode(rawSecret);
        boolean matched = false;
        for (String hash : joinedHashes.split(",")) {        // 맞은 뒤에도 끝까지 본다
            matched |= crypto.constantTimeEquals(presented, hash);
        }
        return matched;
    }
}
