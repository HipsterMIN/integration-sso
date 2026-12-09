package io.github.hipstermin.idem.hub.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("비밀의 봉인 — 쓰임새마다 따로 열린다. 관리자 계정과 이용자 계정의 TOTP 비밀이 같이 쓴다")
class SecretSealerTest {

    final byte[] key = CryptoProviders.current().randomBytes(32);

    @Test
    @DisplayName("봉인한 것은 같은 키 · 같은 쓰임새로 열린다 — 봉인할 때마다 값이 다르고(무작위 IV), 원문은 들어 있지 않다")
    void sealsAndOpens() {
        SecretSealer sealer = new SecretSealer(key, "idem-admin-totp");

        String sealed = sealer.seal("JBSWY3DPEHPK3PXP");

        assertThat(sealed).startsWith("v1:").doesNotContain("JBSWY3DPEHPK3PXP");
        assertThat(sealer.open(sealed)).isEqualTo("JBSWY3DPEHPK3PXP");
        assertThat(sealer.seal("JBSWY3DPEHPK3PXP")).isNotEqualTo(sealed);
        assertThat(new SecretSealer(key.clone(), "idem-admin-totp").open(sealed)).isEqualTo("JBSWY3DPEHPK3PXP");
    }

    @Test
    @DisplayName("다른 쓰임새 · 다른 키 · 손댄 값으로는 열리지 않는다 — 같은 키를 나눠 써도 한쪽의 봉인이 다른 쪽에서 통하지 않는다")
    void doesNotOpenAcrossPurposesOrKeys() {
        String sealed = new SecretSealer(key, "idem-admin-totp").seal("secret");

        assertThatThrownBy(() -> new SecretSealer(key, "idem-local-totp").open(sealed)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecretSealer(CryptoProviders.current().randomBytes(32), "idem-admin-totp").open(sealed))
                .isInstanceOf(RuntimeException.class);
        String tampered = sealed.substring(0, sealed.length() - 4) + (sealed.endsWith("AAAA") ? "BBBB" : "AAAA");
        assertThatThrownBy(() -> new SecretSealer(key, "idem-admin-totp").open(tampered)).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("키는 32바이트여야 하고 쓰임새의 이름이 있어야 한다. 형식이 아닌 값은 열지 않는다")
    void rejectsBadInput() {
        assertThatThrownBy(() -> new SecretSealer(new byte[16], "p")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SecretSealer(null, "p")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SecretSealer(key, " ")).isInstanceOf(IllegalArgumentException.class);
        SecretSealer sealer = new SecretSealer(key, "p");
        assertThatThrownBy(() -> sealer.open("plain")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sealer.open("v2:AAAA:BBBB")).isInstanceOf(IllegalArgumentException.class);
    }
}
