package io.github.hipstermin.idem.hub.fe.session;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

/**
 * FE 세션 관리 구현체 (Redis 기반)
 * 설계서 §12.3 / §12.4 / §12.5 / §12.6 참조
 *
 * <p>Redis 키 구조:
 * <ul>
 *   <li>{@code fe:session:{feSessionId}}  — 세션 본체 (sliding TTL)</li>
 *   <li>{@code fe:user-sessions:{qimUserId}}  — 사용자별 세션 ID Set (invalidateByQimUserId 용)</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeSessionServiceImpl implements FeSessionService {

    private static final String KEY_PREFIX      = "idem:fe:session:";
    private static final String USER_SET_PREFIX = "idem:fe:user-sessions:";
    /** S6 PR-2: Keycloak sid → feSessionId, Keycloak sub → feSessionId 집합 (SLO·Back-Channel Logout 역인덱스) */
    private static final String IDP_SID_PREFIX  = "idem:fe:idp-sid:";
    private static final String IDP_SUB_PREFIX  = "idem:fe:idp-sub:";
    /** 2.0: sid → feSessionId. 세션이 사는 동안만 있다 */
    private static final String SID_PREFIX      = "idem:fe:sid:";
    /**
     * 2.0 (PR-2.0-2e-1): 이 세션으로 표준 OIDC 로그인이 나갔다는 표시(feSessionId 마다 하나). 세션 값 안에 두지 않는다 — 세션 값은
     * 여러 요청이 읽고 고쳐 통째로 다시 쓴다(유휴 시간 갱신 · 재인증 · 정책). 그 안에 두면 동시에 온 요청이 표시를 지우거나,
     * 표시를 적는 쪽이 남의 변경을 덮어쓴다.
     */
    private static final String OIDC_MARK_PREFIX = "idem:fe:oidc:";

    private final RedisTemplate<String, Object> redisTemplate;
    /** 세션이 끝난 것을 알린다(2.0 PR-2.0-2e-1) — 듣는 쪽이 gate 에 전한다 */
    private final ApplicationEventPublisher events;

    @Value("${idem.hub.fe.session.sliding-ttl-minutes:30}")
    private long slidingTtlMinutes;

    @Value("${idem.hub.fe.session.absolute-timeout-minutes:480}")
    private long absoluteTimeoutMinutes;

    @Value("${idem.hub.fe.allowed-return-urls:}")
    private List<String> allowedReturnUrls;

    // ── 세션 생성 ─────────────────────────────────────────────────────────

    @Override
    public FeSession create(String qimUserId, String authResultId,
                            String authLevel, String returnUrl) {
        return create(qimUserId, authResultId, authLevel, returnUrl, null, null);
    }

    @Override
    public FeSession create(String qimUserId, String authResultId, String authLevel, String returnUrl,
                            String idpSub, String idpSid) {
        return create(qimUserId, authResultId, authLevel, returnUrl, idpSub, idpSid, null);
    }

    @Override
    public FeSession create(String qimUserId, String authResultId, String authLevel, String returnUrl,
                            String idpSub, String idpSid, String providerCode) {
        String sessionId = generateSessionId();
        String sid       = CryptoProviders.current().randomToken(24);   // 192비트 — 쿠키 값과는 다른 값이다
        Instant now      = Instant.now();

        FeSession session = FeSession.builder()
                .feSessionId(sessionId)
                .qimUserId(qimUserId)
                .authResultId(authResultId)
                .authLevel(authLevel)
                .createdAt(now)
                .lastActivityAt(now)
                .absoluteExpiresAt(now.plus(Duration.ofMinutes(absoluteTimeoutMinutes)))
                .returnUrl(returnUrl)
                .idpSub(idpSub)
                .idpSid(idpSid)
                .sid(sid)
                .providerCode(providerCode)
                .authTime(now)
                .advisoryFlag(false)
                .build();

        String key = KEY_PREFIX + sessionId;
        redisTemplate.opsForValue().set(key, session, Duration.ofMinutes(slidingTtlMinutes));

        // 사용자 → 세션 역인덱스 (invalidateByQimUserId 지원)
        String userSetKey = USER_SET_PREFIX + qimUserId;
        redisTemplate.opsForSet().add(userSetKey, sessionId);
        redisTemplate.expire(userSetKey, Duration.ofMinutes(absoluteTimeoutMinutes));

        // 2.0: sid 역인덱스 — 재판정·로그아웃이 sid 로 세션을 찾는다
        redisTemplate.opsForValue().set(SID_PREFIX + sid, sessionId, Duration.ofMinutes(absoluteTimeoutMinutes));

        // S6 PR-2: IdP 세션 역인덱스 — sid 는 1:1, sub 는 집합
        if (idpSid != null && !idpSid.isBlank()) {
            redisTemplate.opsForValue().set(IDP_SID_PREFIX + idpSid, sessionId, Duration.ofMinutes(absoluteTimeoutMinutes));
        }
        if (idpSub != null && !idpSub.isBlank()) {
            String subSetKey = IDP_SUB_PREFIX + idpSub;
            redisTemplate.opsForSet().add(subSetKey, sessionId);
            redisTemplate.expire(subSetKey, Duration.ofMinutes(absoluteTimeoutMinutes));
        }

        log.info("[FeSession] 세션 생성 feSessionId={} qimUserId={} authLevel={}",
                sessionId, qimUserId, authLevel);
        return session;
    }

    // ── 세션 조회 ─────────────────────────────────────────────────────────

    @Override
    public Optional<FeSession> findById(String feSessionId) {
        Object raw = redisTemplate.opsForValue().get(KEY_PREFIX + feSessionId);
        if (raw == null) return Optional.empty();

        FeSession session = castSession(raw);
        if (session.isAbsoluteExpired()) {
            expire(feSessionId, FeSessionEnded.EXPIRED);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    // ── Sliding TTL 갱신 ──────────────────────────────────────────────────

    @Override
    public FeSession refresh(String feSessionId) {
        String key = KEY_PREFIX + feSessionId;
        Object raw = redisTemplate.opsForValue().get(key);
        if (raw == null) {
            throw new NoSuchElementException("FE 세션 없음: " + feSessionId);
        }

        FeSession updated = castSession(raw).toBuilder().lastActivityAt(Instant.now()).build();

        redisTemplate.opsForValue().set(key, updated, Duration.ofMinutes(slidingTtlMinutes));
        return updated;
    }

    // ── 세션 만료 ─────────────────────────────────────────────────────────

    @Override
    public void expire(String feSessionId) {
        expire(feSessionId, FeSessionEnded.LOGOUT);
    }

    @Override
    public void expire(String feSessionId, String reason) {
        String key = KEY_PREFIX + feSessionId;
        Object raw = redisTemplate.opsForValue().get(key);
        FeSession session = null;
        if (raw != null) {
            session = castSession(raw);
            String userSetKey = USER_SET_PREFIX + session.getQimUserId();
            redisTemplate.opsForSet().remove(userSetKey, feSessionId);
            if (session.getIdpSid() != null) redisTemplate.delete(IDP_SID_PREFIX + session.getIdpSid());
            if (session.getSid() != null) redisTemplate.delete(SID_PREFIX + session.getSid());
            if (session.getIdpSub() != null) redisTemplate.opsForSet().remove(IDP_SUB_PREFIX + session.getIdpSub(), feSessionId);
        }
        redisTemplate.delete(key);
        log.info("[FeSession] 세션 만료 feSessionId={} reason={}", feSessionId, reason);
        if (session != null) ended(session, reason);
    }

    /** 세션을 지운 뒤에 알린다 — 듣는 쪽이 실패해도 세션은 끝난 것이다 */
    private void ended(FeSession session, String reason) {
        try {
            // 표시는 지우면서 읽는다 — 같은 세션을 둘이 동시에 끝내도 "표준 OIDC 로그인이 나간 세션" 으로 알리는 것은 한쪽뿐이다
            boolean oidcLogin = Boolean.TRUE.equals(redisTemplate.delete(OIDC_MARK_PREFIX + session.getFeSessionId()));
            events.publishEvent(new FeSessionEnded(session.getSid(), session.getQimUserId(), reason, oidcLogin));
        } catch (RuntimeException e) {
            log.error("[FeSession] 세션 종료를 알리지 못했다(세션은 끝났다): reason={} err={}", reason, e.getMessage());
        }
    }

    @Override
    public void markOidcLogin(String feSessionId) {
        Object raw = redisTemplate.opsForValue().get(KEY_PREFIX + feSessionId);
        if (raw == null) return;                                             // 없는 세션 · 그사이 끝난 세션에는 적지 않는다
        // 세션이 살 수 있는 가장 긴 시간(절대 만료까지)만큼 둔다 — 표시가 세션보다 먼저 사라지면 끝난 것을 알리지 못한다.
        // 세션이 먼저 끝나면 그때 같이 지운다(ended). 유휴로 사라진 세션의 표시는 이 시간이 지나면 없어진다.
        Instant absoluteExpiresAt = castSession(raw).getAbsoluteExpiresAt();
        long ttlSec = absoluteExpiresAt != null ? Duration.between(Instant.now(), absoluteExpiresAt).getSeconds() : absoluteTimeoutMinutes * 60;
        redisTemplate.opsForValue().set(OIDC_MARK_PREFIX + feSessionId, "1", Duration.ofSeconds(Math.max(1, ttlSec)));
    }

    // ── S6 PR-2: IdP(Keycloak) 세션 종료 통지 → FE 세션 만료 ─────────────────

    @Override
    public int invalidateByIdpSession(String idpSub, String idpSid, String reason) {
        int count = 0;
        if (idpSid != null && !idpSid.isBlank()) {
            Object feId = redisTemplate.opsForValue().get(IDP_SID_PREFIX + idpSid);
            if (feId != null) {
                expire(feId.toString(), FeSessionEnded.IDP_LOGOUT);
                count++;
            }
            redisTemplate.delete(IDP_SID_PREFIX + idpSid);
        } else if (idpSub != null && !idpSub.isBlank()) {
            Set<Object> ids = redisTemplate.opsForSet().members(IDP_SUB_PREFIX + idpSub);
            if (ids != null) {
                for (Object id : ids) {
                    expire(id.toString(), FeSessionEnded.IDP_LOGOUT);
                    count++;
                }
            }
            redisTemplate.delete(IDP_SUB_PREFIX + idpSub);
        }
        log.info("[FeSession] IdP 세션 종료 → FE 세션 만료 count={} sid={} sub={} reason={}", count,
                idpSid != null ? "set" : "none", idpSub != null ? "set" : "none", reason);
        return count;
    }

    // ── 2.0: 재인증 · sid 조회 ─────────────────────────────────────────────

    @Override
    public Optional<FeSession> reauthenticated(String feSessionId, String authResultId, String authLevel, String providerCode) {
        String key = KEY_PREFIX + feSessionId;
        Object raw = redisTemplate.opsForValue().get(key);
        if (raw == null) return Optional.empty();
        FeSession old = castSession(raw);
        if (old.isAbsoluteExpired()) {
            expire(feSessionId, FeSessionEnded.EXPIRED);
            return Optional.empty();
        }
        Instant now = Instant.now();
        FeSession updated = old.toBuilder()
                .authResultId(authResultId)
                .authLevel(authLevel)
                .providerCode(providerCode)
                .authTime(now)
                .lastActivityAt(now)
                .build();
        redisTemplate.opsForValue().set(key, updated, Duration.ofSeconds(slidingTtlSeconds(updated)));
        log.info("[FeSession] 재인증 feSessionId={} authLevel={} provider={}", feSessionId, authLevel, providerCode);
        return Optional.of(updated);
    }

    @Override
    public Optional<FeSession> findBySid(String sid) {
        if (sid == null || sid.isBlank()) return Optional.empty();
        Object feId = redisTemplate.opsForValue().get(SID_PREFIX + sid);
        if (feId == null) return Optional.empty();
        // 인덱스는 절대 만료까지 남는다 — 유휴로 끝난 세션은 여기서 걸러진다. 값의 sid 도 맞는지 본다(인덱스만 믿지 않는다)
        return findById(feId.toString()).filter(s -> sid.equals(s.getSid()));
    }

    /** 활동이 있었을 때의 TTL — 유휴 한도만큼, 다만 절대 만료를 넘지 않는다 */
    private long slidingTtlSeconds(FeSession session) {
        long ttl = slidingTtlMinutes * 60;
        if (session.getAbsoluteExpiresAt() != null) {
            ttl = Math.min(ttl, Duration.between(Instant.now(), session.getAbsoluteExpiresAt()).getSeconds());
        }
        return Math.max(1, ttl);
    }

    // ── returnUrl 화이트리스트 검증 (§12.6) ──────────────────────────────

    @Override
    public boolean isValidReturnUrl(String returnUrl) {
        if (returnUrl == null || returnUrl.isBlank()) return false;
        return allowedReturnUrls.stream()
                .filter(allowed -> allowed != null && !allowed.isBlank()) // 빈 항목이 모든 URL 을 통과시키지 않도록
                .anyMatch(allowed -> returnUrl.startsWith(allowed.trim()));
    }

    // ── D3: 프로파일 세션 정책 적용 ─────────────────────────────────────────

    @Override
    public Optional<FeSession> applySessionPolicy(String feSessionId, Integer idleMinutes, Integer absoluteMinutes, Integer concurrent) {
        String key = KEY_PREFIX + feSessionId;
        Object raw = redisTemplate.opsForValue().get(key);
        if (raw == null) return Optional.empty();
        FeSession old = castSession(raw);

        // 절대 만료 — 짧아질 때만
        Instant absoluteExpiresAt = old.getAbsoluteExpiresAt();
        if (absoluteMinutes != null && absoluteMinutes > 0) {
            Instant cap = old.getCreatedAt().plus(Duration.ofMinutes(absoluteMinutes));
            if (absoluteExpiresAt == null || cap.isBefore(absoluteExpiresAt)) absoluteExpiresAt = cap;
        }
        FeSession updated = old.toBuilder().absoluteExpiresAt(absoluteExpiresAt).build();

        // 유휴(sliding) TTL — 짧아질 때만
        Long currentTtlSec = redisTemplate.getExpire(key);
        long ttlSec = (currentTtlSec != null && currentTtlSec > 0) ? currentTtlSec : slidingTtlMinutes * 60;
        if (idleMinutes != null && idleMinutes > 0) ttlSec = Math.min(ttlSec, idleMinutes * 60L);
        // 절대 만료가 더 가까우면 그 이상 살지 않는다
        if (absoluteExpiresAt != null) {
            long untilAbsolute = Duration.between(Instant.now(), absoluteExpiresAt).getSeconds();
            ttlSec = Math.max(1, Math.min(ttlSec, untilAbsolute));
        }
        redisTemplate.opsForValue().set(key, updated, Duration.ofSeconds(ttlSec));

        // 동시 세션 상한 — 같은 사용자의 다른 세션 중 오래된 것부터 만료 (이 세션은 남긴다)
        if (concurrent != null && concurrent > 0) {
            Set<Object> ids = redisTemplate.opsForSet().members(USER_SET_PREFIX + old.getQimUserId());
            if (ids != null && ids.size() > concurrent) {
                List<FeSession> others = new ArrayList<>();
                for (Object id : ids) {
                    String sid = id.toString();
                    if (sid.equals(feSessionId)) continue;
                    Object r = redisTemplate.opsForValue().get(KEY_PREFIX + sid);
                    if (r == null) { redisTemplate.opsForSet().remove(USER_SET_PREFIX + old.getQimUserId(), sid); continue; }
                    others.add(castSession(r));
                }
                others.sort(Comparator.comparing(s -> s.getCreatedAt() != null ? s.getCreatedAt() : Instant.EPOCH));
                int toExpire = others.size() + 1 - concurrent;
                for (int i = 0; i < toExpire && i < others.size(); i++) {
                    expire(others.get(i).getFeSessionId(), FeSessionEnded.CONCURRENT_LIMIT);
                    log.warn("[FeSession] 동시 세션 상한 초과 → 오래된 세션 만료 qimUserId={} max={} expired={}",
                            old.getQimUserId(), concurrent, others.get(i).getFeSessionId());
                }
            }
        }
        return Optional.of(updated);
    }

    // ── 사용자별 세션 일괄 무효화 (MANDATORY_SECURITY) ────────────────────

    @Override
    public void invalidateByQimUserId(String qimUserId, String reason) {
        String userSetKey = USER_SET_PREFIX + qimUserId;
        Set<Object> sessionIds = redisTemplate.opsForSet().members(userSetKey);

        if (sessionIds == null || sessionIds.isEmpty()) {
            log.info("[FeSession] 무효화 대상 없음 qimUserId={}", qimUserId);
            return;
        }

        int count = 0;
        for (Object id : sessionIds) {
            Object raw = redisTemplate.opsForValue().get(KEY_PREFIX + id.toString());
            FeSession session = raw != null ? castSession(raw) : null;
            if (session != null && session.getSid() != null) {
                redisTemplate.delete(SID_PREFIX + session.getSid());           // 2.0: sid 로도 더는 찾아지지 않는다
            }
            redisTemplate.delete(KEY_PREFIX + id.toString());
            if (session != null) ended(session, reason);                       // 2.0 (2e-1): 표준 OIDC 로그인이 나간 세션이면 gate 에 전해진다
            count++;
        }
        redisTemplate.delete(userSetKey);

        log.warn("[FeSession] MANDATORY 일괄 무효화 qimUserId={} count={} reason={}",
                qimUserId, count, reason);
    }

    // ── Advisory 플래그 설정 ──────────────────────────────────────────────

    @Override
    public void markAdvisoryFlag(String qimUserId, String reason) {
        String userSetKey = USER_SET_PREFIX + qimUserId;
        Set<Object> sessionIds = redisTemplate.opsForSet().members(userSetKey);

        if (sessionIds == null || sessionIds.isEmpty()) {
            log.debug("[FeSession] Advisory 대상 없음 qimUserId={}", qimUserId);
            return;
        }

        for (Object sid : sessionIds) {
            String key = KEY_PREFIX + sid.toString();
            Object raw = redisTemplate.opsForValue().get(key);
            if (raw != null) {
                FeSession updated = castSession(raw).withAdvisoryFlag(true);
                // TTL 유지 (getExpire 후 재설정)
                Long ttlSec = redisTemplate.getExpire(key);
                Duration ttl = (ttlSec != null && ttlSec > 0)
                        ? Duration.ofSeconds(ttlSec)
                        : Duration.ofMinutes(slidingTtlMinutes);
                redisTemplate.opsForValue().set(key, updated, ttl);
            }
        }

        log.info("[FeSession] Advisory 플래그 설정 qimUserId={} reason={}", qimUserId, reason);
    }

    // ── 내부 유틸 ─────────────────────────────────────────────────────────

    private String generateSessionId() {
        return CryptoProviders.current().randomToken(32);   // 256-bit 엔트로피
    }

    /** Redis 에서 읽은 값 → 세션. 직렬화기가 타입을 싣지 않아 보통 Map 으로 돌아온다 — <b>필드를 더하면 여기에도 더한다</b>(테스트가 지킨다). */
    @SuppressWarnings("unchecked")
    static FeSession castSession(Object raw) {
        if (raw instanceof FeSession session) return session;
        // LinkedHashMap (Jackson 역직렬화 fallback) 처리
        if (raw instanceof Map<?,?> map) {
            Map<String, Object> m = (Map<String, Object>) map;
            return FeSession.builder()
                    .feSessionId(str(m, "feSessionId"))
                    .idpSub(str(m, "idpSub"))
                    .idpSid(str(m, "idpSid"))
                    .qimUserId(str(m, "qimUserId"))
                    .authResultId(str(m, "authResultId"))
                    .authLevel(str(m, "authLevel"))
                    .createdAt(parseInstant(m.get("createdAt")))
                    .lastActivityAt(parseInstant(m.get("lastActivityAt")))
                    .absoluteExpiresAt(parseInstant(m.get("absoluteExpiresAt")))
                    .returnUrl(str(m, "returnUrl"))
                    .sid(str(m, "sid"))
                    .providerCode(str(m, "providerCode"))
                    .authTime(parseInstant(m.get("authTime")))
                    .advisoryFlag(Boolean.TRUE.equals(m.get("advisoryFlag")))
                    .build();
        }
        throw new IllegalStateException("Redis 역직렬화 실패: " + raw.getClass());
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v != null ? v.toString() : null;
    }

    private static Instant parseInstant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        return Instant.parse(v.toString());
    }
}
