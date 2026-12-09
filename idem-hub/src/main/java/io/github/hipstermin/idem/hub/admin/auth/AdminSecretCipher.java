package io.github.hipstermin.idem.hub.admin.auth;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.hub.credential.SecretSealer;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 관리자 TOTP 비밀 봉인 — AES-256-GCM, 키는 {@code idem.hub.admin.secret-key}({@code IDEM_HUB_ADMIN_SECRET_KEY}).
 * 키가 비면 로컬·테스트에 한해 Handoff AES 키에서 HMAC 파생한다({@code idem.hub.admin.allow-derived-secret-key=true} 필요).
 * 봉인의 형식과 계산은 이용자 계정과 같이 쓰는 {@link SecretSealer} 에 있다(2.0 PR-2.0-2f-1).
 */
@Slf4j
@Component
public class AdminSecretCipher {

    private static final String PURPOSE = "idem-admin-totp";

    private final AdminProperties props;
    private final Environment environment;
    private byte[] key;
    private SecretSealer sealer;

    public AdminSecretCipher(AdminProperties props, Environment environment) {
        this.props = props;
        this.environment = environment;
    }

    @PostConstruct
    void init() {
        key = resolveKey();
        sealer = new SecretSealer(key, PURPOSE);
    }

    private byte[] resolveKey() {
        String configured = props.getSecretKey();
        if (configured != null && !configured.isBlank()) {
            byte[] key = Base64.getDecoder().decode(configured.trim());
            if (key.length != 32) throw new IllegalStateException("idem.hub.admin.secret-key 는 base64 32바이트여야 합니다 (현재 " + key.length + "바이트)");
            return key;
        }
        if (!props.isAllowDerivedSecretKey()) {
            throw new IllegalStateException("IDEM_HUB_ADMIN_SECRET_KEY(idem.hub.admin.secret-key) 가 비어 있습니다 — 관리자 TOTP 비밀을 봉인할 수 없습니다. "
                    + "openssl rand -base64 32 로 만들어 주입하십시오. 로컬·테스트에서만 idem.hub.admin.allow-derived-secret-key=true");
        }
        String handoffKey = environment.getProperty("idem.hub.ticket.aes-key", "");
        byte[] base = handoffKey.isBlank() ? "idem-local-admin-secret".getBytes(StandardCharsets.UTF_8) : Base64.getDecoder().decode(handoffKey);
        log.warn("[AdminSecretCipher] idem.hub.admin.secret-key 미설정 — 파생 키 사용 (로컬·테스트 한정, 운영 금지)");
        return CryptoProviders.current().hmacSha256(base, PURPOSE.getBytes(StandardCharsets.UTF_8));
    }

    public String seal(String plain) {
        return sealer.seal(plain);
    }

    public String open(String sealed) {
        return sealer.open(sealed);
    }

    /**
     * 같은 키로 다른 쓰임새의 봉인기를 만든다(2.0 PR-2.0-2f-2 — 이용자 계정의 TOTP 비밀). 쓰임새가 다르면 서로 열리지 않는다 —
     * 설치 입력값(키)을 늘리지 않고도 관리자의 봉인과 섞이지 않는다.
     */
    public SecretSealer sealerFor(String purpose) {
        if (PURPOSE.equals(purpose)) throw new IllegalArgumentException("관리자 TOTP 의 쓰임새 이름은 따로 쓸 수 없다");
        return new SecretSealer(key, purpose);
    }
}
