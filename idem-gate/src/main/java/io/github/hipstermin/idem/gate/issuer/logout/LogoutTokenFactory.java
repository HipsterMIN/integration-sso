package io.github.hipstermin.idem.gate.issuer.logout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

/**
 * 로그아웃 토큰을 만든다(OpenID Connect Back-Channel Logout 1.0 §2.4, 2.0 PR-2.0-2e-2).
 *
 * <p>ID 토큰과 같은 키로 서명한다 — RP 는 같은 JWKS 로 검증한다. {@code typ} 은 {@code logout+jwt} 다(ID 토큰으로 잘못 쓰이지 않게).
 * {@code nonce} 는 넣지 않는다(명세가 금한다 — 같은 까닭이다). {@code sub} 는 그 client 에 내준 값이고, {@code jti} 는 배달 줄의 id 라
 * 다시 보낼 때도 같다. 토큰은 저장하지 않고 보낼 때마다 만든다 — 수명이 짧다.
 */
public class LogoutTokenFactory {

    public static final String EVENT = "http://schemas.openid.net/event/backchannel-logout";
    public static final String TYPE = "logout+jwt";

    private final JwtEncoder encoder;
    private final String issuer;
    private final Duration ttl;
    private final Clock clock;

    public LogoutTokenFactory(JwtEncoder encoder, String issuer, Duration ttl, Clock clock) {
        this.encoder = encoder;
        this.issuer = issuer;
        this.ttl = ttl;
        this.clock = clock;
    }

    public String mint(BackchannelLogoutStore.Delivery delivery) {
        Instant now = clock.instant();
        // alg · kid 는 인코더가 서명 키의 것으로 쓴다
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).type(TYPE).build();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(delivery.subject())
                .audience(List.of(delivery.clientId()))
                .issuedAt(now)
                .expiresAt(now.plus(ttl))
                .id(delivery.id())
                .claim("sid", delivery.sid())
                .claim("events", Map.of(EVENT, Map.of()))
                .build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
