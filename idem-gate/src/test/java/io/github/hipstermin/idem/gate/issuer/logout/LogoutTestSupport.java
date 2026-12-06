package io.github.hipstermin.idem.gate.issuer.logout;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import io.github.hipstermin.idem.common.json.JsonMappers;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.type.TypeReference;

/** 로그아웃 테스트의 도우미 — 손으로 돌리는 시계, JWT 읽기, JWKS 의 공개키로 서명 검증(JDK 만으로). */
final class LogoutTestSupport {

    private static final TypeReference<LinkedHashMap<String, Object>> JSON_OBJECT = new TypeReference<>() { };

    private LogoutTestSupport() { }

    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) { this.now = start; }

        void advance(Duration d) { now = now.plus(d); }

        @Override public Instant instant() { return now; }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    static Map<String, Object> header(String jwt) {
        return part(jwt, 0);
    }

    static Map<String, Object> claims(String jwt) {
        return part(jwt, 1);
    }

    private static Map<String, Object> part(String jwt, int index) {
        return JsonMappers.strict().readValue(Base64.getUrlDecoder().decode(jwt.split("\\.")[index]), JSON_OBJECT);
    }

    static boolean verifies(String jwt, List<JWK> publicKeys) throws Exception {
        String[] p = jwt.split("\\.");
        String kid = (String) header(jwt).get("kid");
        RSAKey key = (RSAKey) publicKeys.stream().filter(j -> j.getKeyID().equals(kid)).findFirst().orElseThrow();
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(key.toRSAPublicKey());
        s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        return s.verify(Base64.getUrlDecoder().decode(p[2]));
    }
}
