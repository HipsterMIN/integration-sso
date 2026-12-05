package io.github.hipstermin.idem.gate.issuer.key;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import tools.jackson.databind.json.JsonMapper;

/**
 * JWT 를 직접 조립하고 서명만 {@link SigningKeyRegistry}({@code CryptoProvider})에 맡긴다.
 *
 * <p>프레임워크의 기본 인코더(Nimbus)는 개인키를 JWK 로 받아 제 손으로 서명한다. 여기서는 Nimbus 가 개인키를 보지 않는다 —
 * 암호 연산이 지나는 곳이 {@code CryptoProvider} 하나다({@code docs/oidc-issuer-design.md} §6.4).
 *
 * <p>머리의 {@code alg}·{@code kid} 는 호출자가 준 값이 아니라 서명 키의 것이다. 시각({@link Instant}·{@link Date})은 초 단위 숫자로 쓴다
 * (프레임워크는 {@code auth_time} 을 {@code Date} 로 넣는다).
 */
public class IdemJwtEncoder implements JwtEncoder {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private final JsonMapper json = JsonMappers.strict();
    private final SigningKeyRegistry keys;

    public IdemJwtEncoder(SigningKeyRegistry keys) { this.keys = keys; }

    @Override
    public Jwt encode(JwtEncoderParameters parameters) {
        try {
            SigningKeyRegistry.Signer signer = keys.current();
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", signer.algorithm().name());
            header.put("kid", signer.kid());
            JwsHeader given = parameters.getJwsHeader();
            if (given != null) given.getHeaders().forEach((k, v) -> { if (!"alg".equals(k) && !"kid".equals(k)) header.put(k, plain(v)); });
            header.putIfAbsent("typ", "JWT");

            JwtClaimsSet claimsSet = parameters.getClaims();
            Map<String, Object> claims = new LinkedHashMap<>();
            claimsSet.getClaims().forEach((k, v) -> claims.put(k, plain(v)));

            String signingInput = B64.encodeToString(json.writeValueAsBytes(header)) + "." + B64.encodeToString(json.writeValueAsBytes(claims));
            String token = signingInput + "." + B64.encodeToString(keys.sign(signer, signingInput.getBytes(StandardCharsets.US_ASCII)));
            return new Jwt(token, claimsSet.getIssuedAt(), claimsSet.getExpiresAt(), header, claimsSet.getClaims());
        } catch (RuntimeException e) {
            throw new JwtEncodingException("JWT 서명 실패: " + e.getMessage(), e);
        }
    }

    private static Object plain(Object v) {
        if (v instanceof Instant i) return i.getEpochSecond();
        if (v instanceof Date d) return d.getTime() / 1000;
        if (v instanceof URL u) return u.toString();
        if (v instanceof Collection<?> c) return c.stream().map(IdemJwtEncoder::plain).toList();
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> o = new LinkedHashMap<>();
            m.forEach((k, x) -> o.put(String.valueOf(k), plain(x)));
            return o;
        }
        if (v == null || v instanceof String || v instanceof Number || v instanceof Boolean) return v;
        return String.valueOf(v);
    }
}
