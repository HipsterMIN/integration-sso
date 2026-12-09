package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.admin.auth.AdminSecretCipher;
import io.github.hipstermin.idem.hub.credential.SecretSealer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 이용자 계정의 구성(2.0 PR-2.0-2f-2). */
@Configuration(proxyBeanMethods = false)
public class LocalAccountConfiguration {

    /** 이용자 계정의 TOTP 비밀을 봉인하는 쓰임새 이름 — 관리자의 것과 다르다. */
    static final String TOTP_PURPOSE = "idem-local-totp";

    /** 관리자 TOTP 와 같은 키({@code IDEM_HUB_ADMIN_SECRET_KEY}), 다른 쓰임새 — 서로 열리지 않는다. */
    @Bean
    SecretSealer localAccountTotpSealer(AdminSecretCipher cipher) {
        return cipher.sealerFor(TOTP_PURPOSE);
    }
}
