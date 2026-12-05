package io.github.hipstermin.idem.gate.issuer.key;

import io.github.hipstermin.idem.common.crypto.kms.KmsClient;
import io.github.hipstermin.idem.gate.issuer.IssuerProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;

/** 서명 키 테스트의 대역 — 메모리 저장소(유일 인덱스를 흉내 낸다), 되돌릴 수 있는 봉인, 손으로 돌리는 시계. */
public final class IssuerKeyTestSupport {

    private IssuerKeyTestSupport() { }

    /** 다른 패키지의 테스트가 쓰는 서명기 — 메모리 레지스트리에 키 하나를 만들어 둔 실제 {@link IdemJwtEncoder}. */
    public static IdemJwtEncoder newEncoder() {
        return new IdemJwtEncoder(newRegistry());
    }

    /** DB 없이 쓰는 키 레지스트리 — 메모리 저장소에 서명 키 하나를 만들어 둔다. */
    public static SigningKeyRegistry newRegistry() {
        SigningKeyRegistry registry = new SigningKeyRegistry(new MemoryStore(), new ReversingKms(),
                io.github.hipstermin.idem.common.crypto.CryptoProviders.current(), POLICY, Clock.systemUTC());
        registry.start();
        return registry;
    }

    static final IssuerProperties.Keys POLICY = new IssuerProperties.Keys(Duration.ofDays(90), Duration.ofHours(24), Duration.ofHours(24), Duration.ofSeconds(60));

    /** 평문과 다른 글자가 되도록 뒤집어 "sealed:" 를 붙인다 — 봉인값이 평문이 아님을 볼 수 있게. */
    static final class ReversingKms implements KmsClient {
        int decrypts;

        @Override public String encrypt(byte[] plain) {
            byte[] r = new byte[plain.length];
            for (int i = 0; i < plain.length; i++) r[i] = (byte) (plain[plain.length - 1 - i] ^ 0x5A);
            return "sealed:" + Base64.getEncoder().encodeToString(r);
        }

        @Override public byte[] decrypt(String sealed) {
            decrypts++;
            byte[] r = Base64.getDecoder().decode(sealed.substring("sealed:".length()));
            byte[] plain = new byte[r.length];
            for (int i = 0; i < r.length; i++) plain[r.length - 1 - i] = (byte) (r[i] ^ 0x5A);
            return plain;
        }

        @Override public boolean isHealthy() { return true; }

        @Override public String providerName() { return "test-reversing"; }
    }

    static final class TestClock extends Clock {
        private Instant now;

        TestClock(Instant start) { this.now = start; }

        void advance(Duration d) { now = now.plus(d); }

        @Override public Instant instant() { return now; }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    /** DB 없이 — "ACTIVE 하나·PENDING 하나" 와 승격의 원자성을 synchronized 로 흉내 낸다. */
    static class MemoryStore extends SigningKeyStore {
        final List<SigningKey> rows = new ArrayList<>();
        /** insert 직전에 한 번 끼어든다(다른 인스턴스가 먼저 넣는 경합을 만든다). */
        Runnable beforeInsert;

        MemoryStore() { super(null, null); }

        @Override public synchronized List<SigningKey> findAll() {
            return rows.stream().sorted(Comparator.comparing(SigningKey::createdAt).thenComparing(SigningKey::kid)).toList();
        }

        @Override public boolean insert(SigningKey k) {
            Runnable hook = beforeInsert;
            if (hook != null) { beforeInsert = null; hook.run(); }
            synchronized (this) {
                if (k.status() != SigningKey.Status.RETIRED && rows.stream().anyMatch(r -> r.status() == k.status())) return false;
                rows.add(k);
                return true;
            }
        }

        @Override public synchronized boolean promote(String pendingKid, Instant now) {
            SigningKey pending = rows.stream().filter(r -> r.kid().equals(pendingKid) && r.status() == SigningKey.Status.PENDING).findFirst().orElse(null);
            if (pending == null) return false;
            rows.replaceAll(r -> r.status() == SigningKey.Status.ACTIVE
                    ? new SigningKey(r.kid(), r.algorithm(), r.publicKey(), r.privateKeySealed(), SigningKey.Status.RETIRED, r.createdAt(), r.activatedAt(), now) : r);
            rows.replaceAll(r -> r.kid().equals(pendingKid)
                    ? new SigningKey(r.kid(), r.algorithm(), r.publicKey(), r.privateKeySealed(), SigningKey.Status.ACTIVE, r.createdAt(), now, null) : r);
            return true;
        }

        @Override public synchronized int deleteRetiredBefore(Instant cutoff) {
            int before = rows.size();
            rows.removeIf(r -> r.status() == SigningKey.Status.RETIRED && r.retiredAt().isBefore(cutoff));
            return before - rows.size();
        }
    }
}
