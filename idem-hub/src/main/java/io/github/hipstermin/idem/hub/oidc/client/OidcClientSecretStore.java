package io.github.hipstermin.idem.hub.oidc.client;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 표준 OIDC client 의 secret — <b>해시만</b> 둔다({@code idem_hub.oidc_client_secret}, 설계 문서 §6.5).
 *
 * <p>secret 은 무작위 고엔트로피 값이라 느린 해시가 필요 없다 — SHA-256(hex) 이고, 대조는 gate 가 상수 시간으로 한다.
 * 원문은 hub 가 만들어({@link OidcClientAdminService}) 발급 응답에서 한 번 보이고 어디에도 남지 않는다.
 *
 * <p><b>겹침</b>: 회전할 때 바로 앞의 secret 을 {@code overlap} 동안 함께 받는다(0 이면 바로 끝낸다). 겹치는 옛 secret 은 하나뿐이다 —
 * 그보다 오래된 것은 회전하는 순간 지운다. 그래서 한 client 가 받는 secret 은 많아야 둘이다.
 */
@Component
@RequiredArgsConstructor
public class OidcClientSecretStore {

    /** 겹침 기간의 상한 — 옛 secret 을 이보다 오래 살려 두지 않는다. */
    public static final Duration MAX_OVERLAP = Duration.ofDays(7);

    private final JdbcTemplate jdbc;

    /** secret 원문의 해시 — gate 의 {@code ClientSecretHashes} 와 같은 계산이어야 한다(SHA-256, 소문자 hex). */
    public static String hash(String secret) {
        if (secret == null || secret.isEmpty()) throw new IllegalArgumentException("빈 client secret 은 둘 수 없다");
        return CryptoProviders.current().sha256Hex(secret);
    }

    /**
     * {@code secretHash} 를 이 서비스의 지금 secret 으로 둔다.
     *
     * <p>같은 서비스의 회전은 서비스 행을 잠가 한 줄로 세운다 — 동시에 둘이 회전해도 "지금의 secret 은 하나" 가 깨지지 않는다.
     *
     * @param overlap 바로 앞의 secret 을 더 받을 기간. 0 이면 옛 secret 은 이 순간 끝난다
     * @throws IllegalArgumentException 등록되지 않은 서비스이거나 {@code overlap} 이 범위 밖일 때
     */
    @Transactional
    public void replace(String serviceCode, String secretHash, Duration overlap, String adminId, Instant now) {
        if (overlap == null || overlap.isNegative() || overlap.compareTo(MAX_OVERLAP) > 0) {
            throw new IllegalArgumentException("겹침 기간은 0 이상 " + MAX_OVERLAP.toDays() + "일 이하여야 한다: " + overlap);
        }
        List<String> locked = jdbc.queryForList(
                "SELECT agency_code FROM idem_hub.agency_meta WHERE agency_code = ? FOR UPDATE", String.class, serviceCode);
        if (locked.isEmpty()) throw new IllegalArgumentException("등록되지 않은 서비스: " + serviceCode);

        // 이미 물러난 것(겹침 중이든 끝났든)은 지운다 — 겹치는 옛 secret 은 바로 앞의 하나뿐이다
        jdbc.update("DELETE FROM idem_hub.oidc_client_secret WHERE service_code = ? AND expires_at IS NOT NULL", serviceCode);
        if (overlap.isZero()) {
            jdbc.update("DELETE FROM idem_hub.oidc_client_secret WHERE service_code = ?", serviceCode);
        } else {
            jdbc.update("UPDATE idem_hub.oidc_client_secret SET expires_at = ? WHERE service_code = ? AND expires_at IS NULL",
                    Timestamp.from(now.plus(overlap)), serviceCode);
        }
        jdbc.update("""
                INSERT INTO idem_hub.oidc_client_secret (secret_id, service_code, secret_hash, created_at, created_by, expires_at)
                VALUES (?, ?, ?, ?, ?, NULL)
                """, UUID.randomUUID().toString(), serviceCode, secretHash, Timestamp.from(now), adminId);
    }

    /** 지금 받는 secret 의 해시 — 지금의 것이 먼저, 겹침 중인 옛 것이 뒤. 없으면 빈 목록(secret 을 아직 발급하지 않은 client). */
    @Transactional(readOnly = true)
    public List<String> liveHashes(String serviceCode, Instant now) {
        return jdbc.queryForList("""
                SELECT secret_hash FROM idem_hub.oidc_client_secret
                 WHERE service_code = ? AND (expires_at IS NULL OR expires_at > ?)
                 ORDER BY (expires_at IS NULL) DESC, created_at DESC
                """, String.class, serviceCode, Timestamp.from(now));
    }

    /** 지금의 secret(겹침으로 물러나지 않은 것)을 발급한 때 — 발급 전이면 비어 있다. 관리 화면이 "발급했는가 · 언제" 를 보여 준다. */
    @Transactional(readOnly = true)
    public Optional<Instant> currentIssuedAt(String serviceCode) {
        List<Timestamp> rows = jdbc.queryForList("""
                SELECT created_at FROM idem_hub.oidc_client_secret
                 WHERE service_code = ? AND expires_at IS NULL
                 ORDER BY created_at DESC LIMIT 1
                """, Timestamp.class, serviceCode);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0).toInstant());
    }

    /** 이 서비스의 secret 을 전부 지운다 — 표준 OIDC 를 그만 쓰는 서비스의 옛 secret 이 뒤에 되살아나지 않게. */
    @Transactional
    public int deleteAll(String serviceCode) {
        return jdbc.update("DELETE FROM idem_hub.oidc_client_secret WHERE service_code = ?", serviceCode);
    }
}
