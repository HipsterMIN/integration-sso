package io.github.hipstermin.idem.gate.issuer.key;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.RSAKey;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.json.JsonMappers;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.MemoryStore;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.ReversingKms;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import tools.jackson.databind.JsonNode;

@DisplayName("IdemJwtEncoder — JWT 를 직접 조립하고 서명은 서명 키 레지스트리(CryptoProvider)에 맡긴다")
class IdemJwtEncoderTest {

    TestClock clock;
    SigningKeyRegistry registry;
    IdemJwtEncoder encoder;

    @BeforeEach
    void setUp() {
        clock = new TestClock(Instant.parse("2027-01-01T00:00:00Z"));
        registry = new SigningKeyRegistry(new MemoryStore(), new ReversingKms(), CryptoProviders.current(), IssuerKeyTestSupport.POLICY, clock);
        registry.start();
        encoder = new IdemJwtEncoder(registry);
    }

    static JsonNode part(String jwt, int i) {
        return JsonMappers.strict().readTree(new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[i]), StandardCharsets.UTF_8));
    }

    boolean verifies(String jwt) throws Exception {
        String[] p = jwt.split("\\.");
        RSAKey key = (RSAKey) registry.publicJwks().stream().filter(j -> j.getKeyID().equals(part(jwt, 0).get("kid").asString())).findFirst().orElseThrow();
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(key.toRSAPublicKey());
        s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        return s.verify(Base64.getUrlDecoder().decode(p[2]));
    }

    @Test
    @DisplayName("서명이 JWKS 의 공개키로 검증된다(JDK 만으로) — 머리의 alg·kid 는 서명 키의 것, 세 토막은 패딩 없는 base64url")
    void signatureVerifiesAgainstPublishedKey() throws Exception {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder().issuer("http://gate.example.org").subject("pw-abc")
                .audience(List.of("svc-rp")).issuedAt(now).expiresAt(now.plusSeconds(300)).id("jti-1").claim("sid", "S-1").build()));

        String token = jwt.getTokenValue();
        assertThat(token.split("\\.")).hasSize(3);
        assertThat(token).doesNotContain("=").doesNotContain("+").doesNotContain("/");
        assertThat(verifies(token)).isTrue();
        assertThat(part(token, 0).get("alg").asString()).isEqualTo("RS256");
        assertThat(part(token, 0).get("kid").asString()).isEqualTo(registry.current().kid());
        assertThat(part(token, 0).get("typ").asString()).isEqualTo("JWT");
        assertThat(jwt.getHeaders()).containsEntry("kid", registry.current().kid());
        assertThat(jwt.getIssuedAt()).isEqualTo(now);
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plusSeconds(300));
    }

    @Test
    @DisplayName("claim 의 모양 — 시각(Instant·Date)은 초 단위 숫자, aud 는 배열, 중첩 객체는 그대로")
    void claimShapes() {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder().issuer("http://gate.example.org").subject("s")
                .audience(List.of("a", "b")).issuedAt(now).expiresAt(now.plusSeconds(60)).notBefore(now)
                .claim("auth_time", Date.from(now.minusSeconds(10)))                       // 프레임워크가 넣는 모양
                .claim("events", Map.of("http://schemas.openid.net/event/backchannel-logout", Map.of()))
                .claim("amr", List.of("MOCK")).claim("flag", true).build()));

        JsonNode c = part(jwt.getTokenValue(), 1);
        assertThat(c.get("iat").isIntegralNumber()).isTrue();
        assertThat(c.get("iat").asLong()).isEqualTo(now.getEpochSecond());
        assertThat(c.get("exp").asLong()).isEqualTo(now.getEpochSecond() + 60);
        assertThat(c.get("nbf").asLong()).isEqualTo(now.getEpochSecond());
        assertThat(c.get("auth_time").isIntegralNumber()).isTrue();
        assertThat(c.get("auth_time").asLong()).isEqualTo(now.getEpochSecond() - 10);
        assertThat(c.get("aud").toString()).isEqualTo("[\"a\",\"b\"]");
        assertThat(c.get("iss").asString()).isEqualTo("http://gate.example.org");
        assertThat(c.get("events").get("http://schemas.openid.net/event/backchannel-logout").isObject()).isTrue();
        assertThat(c.get("amr").toString()).isEqualTo("[\"MOCK\"]");
        assertThat(c.get("flag").isBoolean()).isTrue();
    }

    @Test
    @DisplayName("호출자가 준 머리 — typ 은 받고(logout+jwt), alg·kid 는 받지 않는다")
    void callerHeaderCannotOverrideAlgOrKid() {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        JwsHeader given = JwsHeader.with(SignatureAlgorithm.RS512).keyId("someone-elses-key").type("logout+jwt").build();
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(given,
                JwtClaimsSet.builder().issuer("i").subject("s").issuedAt(now).expiresAt(now.plusSeconds(60)).build()));

        JsonNode h = part(jwt.getTokenValue(), 0);
        assertThat(h.get("typ").asString()).isEqualTo("logout+jwt");
        assertThat(h.get("alg").asString()).isEqualTo("RS256");
        assertThat(h.get("kid").asString()).isEqualTo(registry.current().kid());
    }

    @Test
    @DisplayName("회전 뒤에는 새 키로 서명한다 — 인코더는 키를 붙들고 있지 않다")
    void usesTheCurrentKeyAfterRotation() throws Exception {
        Instant now = clock.instant();
        JwtEncoderParameters params = JwtEncoderParameters.from(JwtClaimsSet.builder().issuer("i").subject("s").issuedAt(now).expiresAt(now.plusSeconds(60)).build());
        String before = encoder.encode(params).getTokenValue();

        clock.advance(Duration.ofDays(90));
        registry.tick();
        clock.advance(Duration.ofHours(24));
        registry.tick();
        String after = encoder.encode(params).getTokenValue();

        assertThat(part(after, 0).get("kid").asString()).isNotEqualTo(part(before, 0).get("kid").asString());
        assertThat(verifies(before)).isTrue();          // 종전 키는 JWKS 에 남아 있다
        assertThat(verifies(after)).isTrue();
    }
}
