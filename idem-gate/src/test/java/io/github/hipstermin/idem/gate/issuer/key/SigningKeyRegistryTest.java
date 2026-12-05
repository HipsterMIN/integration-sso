package io.github.hipstermin.idem.gate.issuer.key;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.MemoryStore;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.ReversingKms;
import io.github.hipstermin.idem.gate.issuer.key.IssuerKeyTestSupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("서명 키 레지스트리 — 첫 기동의 키 생성, KMS 봉인, 회전(예고 → 전환 → 물림 → 삭제), 여러 인스턴스")
class SigningKeyRegistryTest {

    MemoryStore store;
    ReversingKms kms;
    TestClock clock;
    SigningKeyRegistry registry;

    @BeforeEach
    void setUp() {
        store = new MemoryStore();
        kms = new ReversingKms();
        clock = new TestClock(Instant.parse("2027-01-01T00:00:00Z"));
        registry = newRegistry();
    }

    SigningKeyRegistry newRegistry() {
        return new SigningKeyRegistry(store, kms, CryptoProviders.current(), IssuerKeyTestSupport.POLICY, clock);
    }

    static boolean verifies(List<JWK> jwks, String kid, byte[] input, byte[] signature) throws Exception {
        RSAKey key = (RSAKey) jwks.stream().filter(j -> j.getKeyID().equals(kid)).findFirst().orElseThrow();
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(key.toRSAPublicKey());
        s.update(input);
        return s.verify(signature);
    }

    @Test
    @DisplayName("첫 기동 — 서명 키 하나를 만든다. kid 는 공개키의 JWK thumbprint(RFC 7638)이고 서명은 JWKS 의 공개키로 검증된다")
    void firstStartCreatesTheSigningKey() throws Exception {
        registry.start();

        assertThat(store.rows).hasSize(1);
        SigningKey row = store.rows.get(0);
        assertThat(row.status()).isEqualTo(SigningKey.Status.ACTIVE);
        assertThat(row.algorithm()).isEqualTo("RS256");
        assertThat(row.activatedAt()).isEqualTo(clock.instant());

        SigningKeyRegistry.Signer signer = registry.current();
        RSAKey published = (RSAKey) registry.publicJwks().get(0);
        assertThat(signer.kid()).isEqualTo(row.kid()).isEqualTo(published.computeThumbprint().toString()).hasSize(43);
        assertThat(published.getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(published.getKeyUse().identifier()).isEqualTo("sig");

        byte[] input = "header.payload".getBytes(StandardCharsets.US_ASCII);
        assertThat(verifies(registry.publicJwks(), signer.kid(), input, registry.sign(signer, input))).isTrue();
    }

    @Test
    @DisplayName("개인키는 봉인한 값만 저장한다 — 행에 평문 PKCS#8 이 없고, JWKS 에 개인키 성분이 없다")
    void privateKeyIsSealedAtRestAndNeverPublished() {
        registry.start();

        SigningKey row = store.rows.get(0);
        String plainPkcs8 = Base64.getEncoder().encodeToString(registry.current().privateKey().getEncoded());
        assertThat(row.privateKeySealed()).startsWith("sealed:").doesNotContain(plainPkcs8.substring(0, 40));
        assertThat(row.publicKey()).doesNotContain(plainPkcs8.substring(0, 40));
        assertThat(registry.publicJwks()).allSatisfy(jwk -> {
            assertThat(jwk.isPrivate()).isFalse();
            assertThat(jwk.toJSONString()).doesNotContain("\"d\"").doesNotContain("\"p\"").doesNotContain("\"q\"");
        });
    }

    @Test
    @DisplayName("다시 기동 — 있는 키를 쓴다(새로 만들지 않는다). 개인키는 한 번만 푼다")
    void restartReusesTheStoredKey() {
        registry.start();
        String kid = registry.current().kid();

        SigningKeyRegistry restarted = newRegistry();
        restarted.start();
        restarted.current();
        restarted.current();

        assertThat(store.rows).hasSize(1);
        assertThat(restarted.current().kid()).isEqualTo(kid);
        assertThat(kms.decrypts).isEqualTo(2);      // 인스턴스마다 한 번(처음 기동 1 + 다시 기동 1)
    }

    @Test
    @DisplayName("회전 — rotation 뒤 예고(JWKS 에만), announce 뒤 전환, 물린 키는 retire 동안 JWKS 에 남았다가 지워진다")
    void rotationTimeline() throws Exception {
        registry.start();
        String first = registry.current().kid();
        byte[] input = "a.b".getBytes(StandardCharsets.US_ASCII);
        byte[] signedByFirst = registry.sign(registry.current(), input);

        clock.advance(Duration.ofDays(89));
        registry.tick();
        assertThat(store.rows).hasSize(1);                                              // 아직 아니다

        clock.advance(Duration.ofDays(1));                                              // +90일
        registry.tick();
        assertThat(store.rows).extracting(SigningKey::status).containsExactlyInAnyOrder(SigningKey.Status.ACTIVE, SigningKey.Status.PENDING);
        assertThat(registry.publicJwks()).hasSize(2);                                   // 예고 — JWKS 에 올랐다
        assertThat(registry.current().kid()).isEqualTo(first);                          // 서명은 아직 종전 키

        clock.advance(Duration.ofHours(23));
        registry.tick();
        assertThat(registry.current().kid()).isEqualTo(first);

        clock.advance(Duration.ofHours(1));                                             // 예고 +24시간
        registry.tick();
        String second = registry.current().kid();
        assertThat(second).isNotEqualTo(first);
        assertThat(store.rows).extracting(SigningKey::status).containsExactlyInAnyOrder(SigningKey.Status.ACTIVE, SigningKey.Status.RETIRED);
        assertThat(verifies(registry.publicJwks(), first, input, signedByFirst)).isTrue();   // 종전 키로 서명한 토큰은 계속 검증된다

        clock.advance(Duration.ofHours(23));
        registry.tick();
        assertThat(registry.publicJwks()).hasSize(2);

        clock.advance(Duration.ofHours(1).plusSeconds(1));                              // 물린 지 24시간 넘음
        registry.tick();
        assertThat(store.rows).hasSize(1);
        assertThat(registry.publicJwks()).extracting(JWK::getKeyID).containsExactly(second);
    }

    @Test
    @DisplayName("여러 인스턴스 — 한쪽이 전환해도 다른 쪽은 다음 tick 까지 종전 키로 서명하고, 그 서명은 JWKS 로 검증된다")
    void otherInstanceCatchesUpOnNextTick() throws Exception {
        SigningKeyRegistry a = registry;
        SigningKeyRegistry b = newRegistry();
        a.start();
        b.start();
        String first = a.current().kid();
        assertThat(b.current().kid()).isEqualTo(first);

        clock.advance(Duration.ofDays(90));
        a.tick();                                   // a 가 예고
        b.tick();                                   // b 는 예고를 본다 — 또 만들지 않는다
        assertThat(store.rows).hasSize(2);
        clock.advance(Duration.ofHours(24));
        a.tick();                                   // a 가 전환
        String second = a.current().kid();

        byte[] input = "x.y".getBytes(StandardCharsets.US_ASCII);
        SigningKeyRegistry.Signer stale = b.current();
        assertThat(stale.kid()).isEqualTo(first);                                               // b 는 아직 모른다
        assertThat(verifies(a.publicJwks(), first, input, b.sign(stale, input))).isTrue();        // 그래도 검증된다(물린 키가 JWKS 에 있다)

        b.tick();
        assertThat(b.current().kid()).isEqualTo(second);
        assertThat(store.rows).extracting(SigningKey::status).containsExactlyInAnyOrder(SigningKey.Status.ACTIVE, SigningKey.Status.RETIRED);
    }

    @Test
    @DisplayName("동시에 첫 기동 — 다른 인스턴스가 먼저 넣으면 제 키를 버리고 그 키를 쓴다")
    void losingTheBootstrapRaceAdoptsTheWinner() {
        SigningKeyRegistry winner = newRegistry();
        store.beforeInsert = winner::start;          // 이 인스턴스가 넣기 직전에 다른 인스턴스가 먼저 넣는다

        registry.start();

        assertThat(store.rows).hasSize(1);
        assertThat(registry.current().kid()).isEqualTo(winner.current().kid()).isEqualTo(store.rows.get(0).kid());
    }

    @Test
    @DisplayName("표가 비워지면(복구 리허설 등) 다음 tick 에서 서명 키를 다시 만든다")
    void emptiedTableIsRebuiltOnTick() {
        registry.start();
        String first = registry.current().kid();
        store.rows.clear();

        registry.tick();

        assertThat(store.rows).hasSize(1);
        assertThat(registry.current().kid()).isNotEqualTo(first);
    }

    @Test
    @DisplayName("start() 전에는 서명하지 않는다 — 키 없이 조용히 넘어가지 않는다")
    void noSigningBeforeStart() {
        assertThatThrownBy(() -> registry.current()).isInstanceOf(IllegalStateException.class);
    }
}
