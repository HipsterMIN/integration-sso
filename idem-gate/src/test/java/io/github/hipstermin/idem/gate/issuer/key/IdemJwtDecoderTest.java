package io.github.hipstermin.idem.gate.issuer.key;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

@DisplayName("우리가 낸 JWT 의 검증 — 레지스트리의 키로 한 서명만, 머리의 alg 는 그 키의 것이어야 하고, 만료와 iss 를 본다")
class IdemJwtDecoderTest {

    static final String ISSUER = "https://gate.example.org";

    final SigningKeyRegistry keys = IssuerKeyTestSupport.newRegistry();
    final IdemJwtEncoder encoder = new IdemJwtEncoder(keys);
    final IdemJwtDecoder decoder = new IdemJwtDecoder(keys, ISSUER);

    private String token(String issuer, Instant issuedAt, Instant expiresAt) {
        return encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder().issuer(issuer).subject("sub-1").audience(List.of("svc-a"))
                .issuedAt(issuedAt).notBefore(issuedAt).expiresAt(expiresAt).claim("sid", "sid-1").build())).getTokenValue();
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("우리 인코더가 낸 토큰을 읽는다 — 시각은 Instant 로")
    void decodesOurTokens() {
        Instant now = Instant.now().minusSeconds(5);

        Jwt jwt = decoder.decode(token(ISSUER, now, now.plusSeconds(300)));

        assertThat(jwt.getSubject()).isEqualTo("sub-1");
        assertThat(jwt.getAudience()).containsExactly("svc-a");
        assertThat(jwt.getExpiresAt()).isEqualTo(Instant.ofEpochSecond(now.plusSeconds(300).getEpochSecond()));
        assertThat(jwt.getClaimAsString("sid")).isEqualTo("sid-1");
        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsEntry("kid", keys.current().kid());
    }

    @Test
    @DisplayName("내용을 고친 토큰, 서명을 뗀 토큰, 다른 키로 서명한 토큰은 거절한다")
    void rejectsTamperedTokens() {
        Instant now = Instant.now().minusSeconds(5);
        String[] parts = token(ISSUER, now, now.plusSeconds(300)).split("\\.");
        String forgedClaims = b64("{\"iss\":\"" + ISSUER + "\",\"sub\":\"someone-else\",\"exp\":" + now.plusSeconds(300).getEpochSecond() + "}");
        String otherKeyToken = new IdemJwtEncoder(IssuerKeyTestSupport.newRegistry()).encode(JwtEncoderParameters.from(JwtClaimsSet.builder()
                .issuer(ISSUER).subject("sub-1").issuedAt(now).expiresAt(now.plusSeconds(300)).build())).getTokenValue();

        for (String bad : List.of(parts[0] + "." + forgedClaims + "." + parts[2], parts[0] + "." + parts[1] + ".", parts[0] + "." + parts[1],
                otherKeyToken, "not-a-jwt", "a.b.c", "")) {
            assertThatThrownBy(() -> decoder.decode(bad)).as(bad).isInstanceOf(BadJwtException.class);
        }
        assertThatThrownBy(() -> decoder.decode(null)).isInstanceOf(BadJwtException.class);
    }

    @Test
    @DisplayName("머리의 alg 를 바꾼 토큰은 거절한다 — none, 대칭 알고리즘(공개키를 비밀 삼아 서명하는 수법), kid 없음")
    void rejectsAlgorithmConfusion() {
        Instant now = Instant.now().minusSeconds(5);
        String[] parts = token(ISSUER, now, now.plusSeconds(300)).split("\\.");
        String kid = keys.current().kid();

        for (String header : List.of("{\"alg\":\"none\",\"kid\":\"" + kid + "\"}", "{\"alg\":\"HS256\",\"kid\":\"" + kid + "\"}",
                "{\"alg\":\"RS256\"}", "{\"alg\":\"RS256\",\"kid\":\"unknown-kid\"}", "{\"kid\":\"" + kid + "\"}")) {
            assertThatThrownBy(() -> decoder.decode(b64(header) + "." + parts[1] + "." + parts[2])).as(header).isInstanceOf(BadJwtException.class);
        }
    }

    @Test
    @DisplayName("서명이 맞아도 만료됐거나 다른 issuer 의 것이면 거절한다")
    void rejectsExpiredOrForeignIssuer() {
        Instant now = Instant.now();

        assertThatThrownBy(() -> decoder.decode(token(ISSUER, now.minusSeconds(900), now.minusSeconds(600))))
                .isInstanceOf(JwtValidationException.class);
        assertThatThrownBy(() -> decoder.decode(token("https://other.example.org", now.minusSeconds(5), now.plusSeconds(300))))
                .isInstanceOf(JwtValidationException.class);
        assertThatThrownBy(() -> decoder.decode(token(ISSUER, now.plusSeconds(600), now.plusSeconds(900))))      // 아직 쓸 수 없는 토큰(nbf)
                .isInstanceOf(JwtException.class);
    }
}
