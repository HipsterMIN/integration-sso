package io.github.hipstermin.idem.gate.issuer.key;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 우리가 낸 JWT 의 검증 — userinfo 가 액세스 토큰을 받을 때 쓴다. {@link IdemJwtEncoder} 의 짝이다.
 *
 * <p>프레임워크의 기본 디코더(Nimbus)를 쓰지 않는 이유는 인코더와 같다: 서명 검증도 암호 연산이고, 암호 연산이 지나는 곳은
 * {@code CryptoProvider} 하나다(설계 문서 §6.4). 키는 레지스트리의 것만 받는다 — 머리의 {@code kid} 로 고르고, 머리의 {@code alg} 가
 * 그 키의 알고리즘과 같아야 한다. 서명 다음에 만료·사용 시작 시각과 {@code iss} 를 본다.
 */
public class IdemJwtDecoder implements JwtDecoder {

    private static final TypeReference<LinkedHashMap<String, Object>> JSON_OBJECT = new TypeReference<>() { };

    private final JsonMapper json = JsonMappers.strict();
    private final SigningKeyRegistry keys;
    private final OAuth2TokenValidator<Jwt> validator;

    public IdemJwtDecoder(SigningKeyRegistry keys, String issuer) {
        this(keys, JwtValidators.createDefaultWithIssuer(issuer));
    }

    private IdemJwtDecoder(SigningKeyRegistry keys, OAuth2TokenValidator<Jwt> validator) {
        this.keys = keys;
        this.validator = validator;
    }

    /**
     * 로그아웃 요청의 {@code id_token_hint} 를 읽는 디코더 — <b>만료된 것도 받는다</b>(RP 는 오래전에 받은 ID 토큰을 낸다.
     * 명세도 그렇게 하라고 한다). 서명과 {@code iss} 는 그대로 본다. 다른 데에는 쓰지 않는다.
     */
    public static IdemJwtDecoder forIdTokenHint(SigningKeyRegistry keys, String issuer) {
        return new IdemJwtDecoder(keys, new JwtIssuerValidator(issuer));
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        String[] parts = token == null ? new String[0] : token.split("\\.", -1);
        if (parts.length != 3) throw new BadJwtException("JWT 의 모양이 아니다");
        Map<String, Object> header;
        Map<String, Object> claims;
        byte[] signature;
        try {
            Base64.Decoder b64 = Base64.getUrlDecoder();
            header = json.readValue(b64.decode(parts[0]), JSON_OBJECT);
            claims = json.readValue(b64.decode(parts[1]), JSON_OBJECT);
            signature = b64.decode(parts[2]);
        } catch (IllegalArgumentException | JacksonException e) {
            throw new BadJwtException("JWT 를 읽을 수 없다");
        }
        if (!(header.get("kid") instanceof String kid) || !(header.get("alg") instanceof String alg) || claims.isEmpty()) {
            throw new BadJwtException("JWT 의 머리에 kid·alg 가 없거나 claim 이 비었다");
        }
        if (!keys.verify(kid, alg, (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII), signature)) {
            throw new BadJwtException("서명이 맞지 않는다");
        }
        for (String name : new String[] {"iat", "exp", "nbf"}) {
            if (claims.get(name) instanceof Number seconds) claims.put(name, Instant.ofEpochSecond(seconds.longValue()));
            else if (claims.containsKey(name)) throw new BadJwtException("시각 claim 이 숫자가 아니다: " + name);
        }
        Jwt jwt;
        try {
            jwt = new Jwt(token, (Instant) claims.get("iat"), (Instant) claims.get("exp"), header, claims);
        } catch (IllegalArgumentException e) {
            throw new BadJwtException("JWT 의 시각이 맞지 않는다");
        }
        OAuth2TokenValidatorResult result = validator.validate(jwt);
        if (result.hasErrors()) {
            throw new JwtValidationException("JWT 가 유효하지 않다: " + result.getErrors().iterator().next().getDescription(), result.getErrors());
        }
        return jwt;
    }
}
