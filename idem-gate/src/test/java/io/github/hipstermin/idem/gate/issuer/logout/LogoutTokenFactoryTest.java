package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.key.IdemJwtEncoder;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutStore.Delivery;
import io.github.hipstermin.idem.gate.issuer.logout.LogoutTestSupport.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("로그아웃 토큰(Back-Channel Logout 1.0 §2.4) — ID 토큰과 같은 키로 서명하고, ID 토큰으로 잘못 쓰일 수 없게 만든다")
class LogoutTokenFactoryTest {

    static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    final SigningKeyRegistry registry = IssuerKeyTestSupport.newRegistry();
    final MutableClock clock = new MutableClock(NOW);
    final LogoutTokenFactory sut = new LogoutTokenFactory(new IdemJwtEncoder(registry), "https://gate.example.org", Duration.ofMinutes(2), clock);
    final Delivery delivery = new Delivery("3f6c1a9e-0000-4000-8000-000000000001", "sid-0123456789abcdef", "svc-a", "pairwise-kim-svc-a", 0, NOW);

    @Test
    @DisplayName("명세가 요구하는 것이 다 있고 금한 것은 없다 — iss · aud · iat · exp · jti · events · sid · sub, typ=logout+jwt, nonce 없음")
    void carriesWhatTheSpecRequires() throws Exception {
        String token = sut.mint(delivery);

        Map<String, Object> header = LogoutTestSupport.header(token);
        Map<String, Object> claims = LogoutTestSupport.claims(token);
        assertThat(header).containsEntry("typ", "logout+jwt").containsEntry("alg", "RS256").containsKey("kid");
        assertThat(header.keySet()).containsExactlyInAnyOrder("typ", "alg", "kid");
        assertThat(claims.keySet()).containsExactlyInAnyOrder("iss", "sub", "aud", "iat", "exp", "jti", "sid", "events");
        assertThat(claims).containsEntry("iss", "https://gate.example.org")
                .containsEntry("sub", "pairwise-kim-svc-a")
                .containsEntry("aud", List.of("svc-a"))
                .containsEntry("sid", "sid-0123456789abcdef")
                .containsEntry("jti", delivery.id())
                .containsEntry("iat", (int) NOW.getEpochSecond())
                .containsEntry("exp", (int) NOW.getEpochSecond() + 120)
                .containsEntry("events", Map.of("http://schemas.openid.net/event/backchannel-logout", Map.of()))
                .doesNotContainKey("nonce");
        // RP 는 ID 토큰을 검증하던 JWKS 로 검증한다
        assertThat(LogoutTestSupport.verifies(token, registry.publicJwks())).isTrue();
    }

    @Test
    @DisplayName("다시 보낼 때: jti 는 같고(같은 통지다) 시각은 새것이다 — 토큰은 보낼 때마다 만든다")
    void sameEventNewTimesOnRetry() {
        String first = sut.mint(delivery);
        clock.advance(Duration.ofMinutes(10));
        String again = sut.mint(new Delivery(delivery.id(), delivery.sid(), delivery.clientId(), delivery.subject(), 3, delivery.createdAt()));

        assertThat(again).isNotEqualTo(first);
        assertThat(LogoutTestSupport.claims(again)).containsEntry("jti", LogoutTestSupport.claims(first).get("jti"))
                .containsEntry("iat", (int) NOW.getEpochSecond() + 600)
                .containsEntry("exp", (int) NOW.getEpochSecond() + 720);
    }
}
