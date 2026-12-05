package io.github.hipstermin.idem.hub.oidc.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

@DisplayName("OidcClientSecretStore — 해시 계산과 겹침 기간의 범위 (2.0 PR-2.0-2d-1)")
class OidcClientSecretStoreTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OidcClientSecretStore store = new OidcClientSecretStore(jdbc);

    @Test
    @DisplayName("해시는 SHA-256 의 소문자 hex 다 — gate 의 ClientSecretHashes 가 같은 계산으로 대조한다")
    void hashIsSha256Hex() {
        // FIPS 180-2 의 시험 벡터
        assertThat(OidcClientSecretStore.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    @DisplayName("빈 secret 은 해시하지 않는다")
    void emptySecretIsRejected() {
        assertThatThrownBy(() -> OidcClientSecretStore.hash("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OidcClientSecretStore.hash(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("겹침 기간이 범위(0 ~ 7일) 밖이면 DB 를 건드리지 않고 거절한다")
    void overlapOutOfRangeTouchesNothing() {
        Instant now = Instant.parse("2026-12-05T00:00:00Z");
        assertThatThrownBy(() -> store.replace("AG1", "aa", Duration.ofSeconds(-1), "admin", now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.replace("AG1", "aa", OidcClientSecretStore.MAX_OVERLAP.plusSeconds(1), "admin", now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.replace("AG1", "aa", null, "admin", now)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc);
    }
}
