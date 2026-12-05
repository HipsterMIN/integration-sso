package io.github.hipstermin.idem.gate.issuer.key;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import io.github.hipstermin.idem.common.crypto.CryptoProvider;
import io.github.hipstermin.idem.common.crypto.kms.KmsClient;
import io.github.hipstermin.idem.gate.issuer.IssuerProperties;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;

/**
 * 서명 키 레지스트리 — gate 가 토큰을 서명하는 키의 생애({@code docs/oidc-issuer-design.md} §6.4).
 *
 * <pre>
 *   (기동, 키 없음) ──▶ ACTIVE
 *   ACTIVE 를 rotation 만큼 썼다 ──▶ 다음 키를 PENDING 으로(JWKS 에 예고)
 *   PENDING 이 announce 만큼 지났다 ──▶ PENDING → ACTIVE, 종전 ACTIVE → RETIRED
 *   RETIRED 가 retire 만큼 지났다 ──▶ 지운다
 * </pre>
 *
 * <ul>
 *   <li>개인키는 KMS 로 봉인한 값만 DB 에 있다. 메모리에는 서명에 쓰는 키만 풀어 둔다.</li>
 *   <li>서명 연산은 {@link CryptoProvider} 가 한다 — 암호 모듈을 바꾸는 지점이 하나다.</li>
 *   <li>여러 인스턴스가 같은 표를 본다. 저마다 {@link #tick()} 을 돌려도 DB 의 유일 인덱스와 승격의 행 잠금이 하나만 이기게 한다.
 *       진 쪽은 다시 읽는다. 다른 인스턴스의 회전은 다음 {@code tick} 에서 보인다 — 예고 기간이 그 지연을 덮는다.</li>
 * </ul>
 */
@Slf4j
public class SigningKeyRegistry {

    /** 서명에 쓰는 키 — 풀어 둔 개인키는 이 객체 밖으로 나가지 않는다. */
    public record Signer(String kid, SigningAlgorithm algorithm, PrivateKey privateKey) { }

    private final SigningKeyStore store;
    private final KmsClient kms;
    private final CryptoProvider crypto;
    private final IssuerProperties.Keys policy;
    private final Clock clock;
    private final SigningAlgorithm newKeyAlgorithm = SigningAlgorithm.RS256;

    private volatile List<SigningKey> keys = List.of();
    private final Map<String, Signer> unsealed = new ConcurrentHashMap<>();

    public SigningKeyRegistry(SigningKeyStore store, KmsClient kms, CryptoProvider crypto, IssuerProperties.Keys policy, Clock clock) {
        this.store = store;
        this.kms = kms;
        this.crypto = crypto;
        this.policy = policy;
        this.clock = clock;
    }

    /** 기동할 때 — 서명 키가 없으면 만든다(첫 기동). */
    public void start() {
        refresh();
        if (find(SigningKey.Status.ACTIVE) == null) {
            SigningKey created = generate(SigningKey.Status.ACTIVE);
            boolean won = store.insert(created);
            refresh();
            log.info("[issuer-keys] 서명 키 {} — kid={} ({})", won ? "생성" : "다른 인스턴스가 먼저 만들었다", find(SigningKey.Status.ACTIVE).kid(), kms.providerName());
        }
        current();   // 서명 키를 지금 풀어 본다 — KMS 가 틀렸으면 첫 토큰이 아니라 기동에서 실패한다
    }

    /** 주기적으로 — 표를 다시 읽고 회전을 한 걸음 나아간다. */
    public void tick() {
        refresh();
        Instant now = clock.instant();
        SigningKey active = find(SigningKey.Status.ACTIVE);
        SigningKey pending = find(SigningKey.Status.PENDING);
        if (active == null) {            // 표가 비워졌다(복구 리허설 등) — 기동 때와 같게
            start();
            return;
        }
        if (pending == null && !now.isBefore(active.activatedAt().plus(policy.rotation()))) {
            SigningKey next = generate(SigningKey.Status.PENDING);
            if (store.insert(next)) log.info("[issuer-keys] 다음 서명 키 예고 — kid={} (서명 전환은 {} 뒤)", next.kid(), policy.announce());
        } else if (pending != null && !now.isBefore(pending.createdAt().plus(policy.announce()))) {
            if (store.promote(pending.kid(), now)) log.info("[issuer-keys] 서명 키 전환 — {} → {}", active.kid(), pending.kid());
        }
        int removed = store.deleteRetiredBefore(now.minus(policy.retire()));
        if (removed > 0) log.info("[issuer-keys] 물린 서명 키 {}개 삭제", removed);
        refresh();
    }

    /** 지금 서명에 쓰는 키. */
    public Signer current() {
        SigningKey active = find(SigningKey.Status.ACTIVE);
        if (active == null) throw new IllegalStateException("서명 키가 없다 — SigningKeyRegistry.start() 가 돌지 않았다");
        return unsealed.computeIfAbsent(active.kid(), kid -> {
            SigningAlgorithm alg = SigningAlgorithm.valueOf(active.algorithm());
            return new Signer(kid, alg, crypto.decodePrivateKey(alg.keyAlgorithm(), kms.decrypt(active.privateKeySealed())));
        });
    }

    public byte[] sign(Signer signer, byte[] signingInput) {
        return crypto.sign(signer.algorithm().jcaSignature(), signer.privateKey(), signingInput);
    }

    /**
     * 우리 키로 한 서명인가 — 표에 있는 키(예고·서명·물린 키)의 공개키로 검증한다. 검증도 {@code CryptoProvider} 를 지난다.
     * 모르는 kid 거나, 머리의 알고리즘이 그 키의 것과 다르면 false 다({@code none}·대칭 알고리즘으로 바꿔치기한 토큰은 여기서 걸린다).
     */
    public boolean verify(String kid, String algorithm, byte[] signingInput, byte[] signature) {
        for (SigningKey k : keys) {
            if (k.kid().equals(kid) && k.algorithm().equals(algorithm)) {
                return crypto.verify(SigningAlgorithm.valueOf(k.algorithm()).jcaSignature(), decodePublic(k), signingInput, signature);
            }
        }
        return false;
    }

    /** JWKS 에 내는 공개키 — 예고·서명·물린 키 전부. 개인키 성분은 없다. */
    public List<JWK> publicJwks() {
        List<JWK> out = new ArrayList<>();
        for (SigningKey k : keys) out.add(toPublicJwk(k.kid(), SigningAlgorithm.valueOf(k.algorithm()), decodePublic(k)));
        return out;
    }

    /** 지금 표에 있는 키(상태 확인·시험용). */
    public List<SigningKey> snapshot() { return keys; }

    // ── 내부 ────────────────────────────────────────────────────────────────

    private void refresh() {
        List<SigningKey> loaded = store.findAll();
        keys = List.copyOf(loaded);
        unsealed.keySet().removeIf(kid -> loaded.stream().noneMatch(k -> k.kid().equals(kid) && k.status() == SigningKey.Status.ACTIVE));
    }

    private SigningKey find(SigningKey.Status status) {
        return keys.stream().filter(k -> k.status() == status).findFirst().orElse(null);
    }

    private SigningKey generate(SigningKey.Status status) {
        KeyPair pair = crypto.generateKeyPair(newKeyAlgorithm.keyAlgorithm());
        Instant now = clock.instant();
        String kid = thumbprint(newKeyAlgorithm, pair.getPublic());
        return new SigningKey(kid, newKeyAlgorithm.name(), Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                kms.encrypt(pair.getPrivate().getEncoded()), status, now, status == SigningKey.Status.ACTIVE ? now : null, null);
    }

    private PublicKey decodePublic(SigningKey k) {
        return crypto.decodePublicKey(SigningAlgorithm.valueOf(k.algorithm()).keyAlgorithm(), Base64.getDecoder().decode(k.publicKey()));
    }

    private static JWK toPublicJwk(String kid, SigningAlgorithm alg, PublicKey publicKey) {
        return new RSAKey.Builder((RSAPublicKey) publicKey).keyID(kid).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.parse(alg.name())).build();
    }

    /** kid = JWK thumbprint(RFC 7638) — 공개키에서 정해지므로 인스턴스마다 같다. */
    private static String thumbprint(SigningAlgorithm alg, PublicKey publicKey) {
        try {
            return new RSAKey.Builder((RSAPublicKey) publicKey).build().computeThumbprint().toString();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException("kid 계산 실패", e);
        }
    }
}
