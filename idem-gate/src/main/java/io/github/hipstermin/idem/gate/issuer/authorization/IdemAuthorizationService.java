package io.github.hipstermin.idem.gate.issuer.authorization;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import java.io.Serializable;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.util.Assert;

/**
 * 인가 상태의 저장소 — PostgreSQL, 토큰은 해시만({@code docs/oidc-issuer-design.md} §6.1).
 *
 * <p>프레임워크는 읽고 → 고치고 → 저장한다. 잠그지 않는다. 그래서 같은 코드가 동시에 두 번 오면 둘 다 "아직 안 쓴 코드" 를 보고
 * 둘 다 토큰을 만들어 저장한다(프레임워크의 JDBC 구현이 그렇다). 여기서는 줄마다 버전을 두고, 읽을 때의 버전을 인가 상태의
 * 속성에 실어 보냈다가 저장할 때 대조한다 — 그사이 줄이 바뀌었으면 저장하지 않고 {@link StaleAuthorizationException} 을 던진다.
 *
 * <ul>
 *   <li>코드 하나에서 토큰 묶음은 하나만 나온다.</li>
 *   <li>refresh 토큰 하나에서 다음 토큰은 하나만 나온다.</li>
 *   <li>폐기(revoke·세션 종료)를 그 전에 읽어 간 요청이 덮어쓰지 못한다 — 끝난 세션의 토큰이 되살아나지 않는다.</li>
 * </ul>
 *
 * <p>저장한 뒤의 인가 상태 객체는 옛 버전을 들고 있다. 다시 저장하려면 다시 읽는다.
 */
public class IdemAuthorizationService implements OAuth2AuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(IdemAuthorizationService.class);

    /** 줄에서 되살린 인가 상태에 붙이는 속성 — 읽었을 때의 줄 상태. 줄에는 저장하지 않는다. */
    static final String LOADED = IdemAuthorizationService.class.getName() + ".loaded";

    /**
     * @param version     읽었을 때의 버전
     * @param refreshHash 읽었을 때의 refresh 토큰 해시 — 저장할 때 달라져 있으면 회전이고, 이것이 물러난 토큰이다
     */
    record Loaded(long version, String refreshHash) implements Serializable { }

    private final AuthorizationStore store;
    private final Clock clock;
    private final IssuerAudit audit;

    public IdemAuthorizationService(AuthorizationStore store, Clock clock) {
        this(store, clock, IssuerAudit.NONE);
    }

    public IdemAuthorizationService(AuthorizationStore store, Clock clock, IssuerAudit audit) {
        this.store = store;
        this.clock = clock;
        this.audit = audit;
    }

    /** 시험용. */
    AuthorizationStore store() {
        return store;
    }

    @Override
    public void save(OAuth2Authorization authorization) {
        Assert.notNull(authorization, "authorization cannot be null");
        Loaded loaded = authorization.getAttribute(LOADED);
        AuthorizationRow row = AuthorizationMapping.toRow(authorization, loaded == null);
        Instant now = clock.instant();
        boolean saved;
        if (loaded == null) {
            saved = store.insert(row, now);
        } else {
            String refreshHash = row.refresh() == null ? null : row.refresh().hash();
            String consumed = loaded.refreshHash() != null && !loaded.refreshHash().equals(refreshHash) ? loaded.refreshHash() : null;
            saved = store.update(row, loaded.version(), consumed, now);
        }
        if (!saved) {
            // 토큰도 해시도 찍지 않는다
            log.warn("인가 상태가 읽은 뒤에 바뀌어 저장하지 않았다 — 같은 코드·refresh 토큰의 동시 사용이거나 그사이 폐기됐다 (id={}, client={})",
                    row.id(), row.clientId());
            throw new StaleAuthorizationException(row.id());
        }
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        Assert.notNull(authorization, "authorization cannot be null");
        store.delete(authorization.getId());
    }

    @Override
    public OAuth2Authorization findById(String id) {
        Assert.hasText(id, "id cannot be empty");
        AuthorizationRow row = store.findById(id);
        return row == null ? null : AuthorizationMapping.toAuthorization(row, null, null);
    }

    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        Assert.hasText(token, "token cannot be empty");
        if (token.startsWith(AuthorizationMapping.HASHED_PREFIX)) return null;   // 자리표시는 토큰이 아니다
        TokenKind kind = null;
        if (tokenType != null) {
            kind = TokenKind.of(tokenType);
            if (kind == null) return null;                                        // state·device_code·user_code — 두지 않는다
        }
        String hash = AuthorizationMapping.hash(token);
        AuthorizationRow row = store.findByTokenHash(hash, kind);
        if (row == null) {
            // refresh 토큰으로 찾는 것은 토큰 요청(refresh grant)뿐이다 — introspect · revoke 는 종류 없이 찾는다
            if (kind == TokenKind.REFRESH) revokeIfConsumed(hash);
            return null;
        }
        return AuthorizationMapping.toAuthorization(row, kind != null ? kind : row.kindOf(hash), token);
    }

    /**
     * 회전으로 물러난 refresh 토큰이 토큰 요청에 다시 왔다(2.0 PR-2.0-2e-1, 설계 문서 §6.1) — 토큰이 새어 나갔다는 신호다.
     * 누가 진짜인지 알 수 없으므로 그 인가 상태 전체를 폐기한다: 지금 살아 있는 refresh 토큰과 액세스 토큰도 끝난다.
     * 이용자는 그 서비스에 다시 로그인해야 한다(세션이 살아 있으면 화면 없이 된다). 요청은 종전대로 {@code invalid_grant} 다.
     */
    private void revokeIfConsumed(String refreshHash) {
        String authorizationId = store.findAuthorizationIdByConsumedRefreshHash(refreshHash);
        if (authorizationId == null) return;
        boolean revoked = store.revokeById(authorizationId, clock.instant()) > 0;
        AuthorizationRow row = store.findById(authorizationId);
        // 토큰도 해시도 sid 도 찍지 않는다
        log.warn("물러난 refresh 토큰이 다시 왔다 — 탈취 신호로 보고 인가 상태를 폐기한다 (id={}, client={}, 이번에 폐기={})",
                authorizationId, row == null ? "-" : row.clientId(), revoked);
        if (row != null) {
            // 감사에도 남긴다(2e-4a) — 누구의 어느 세션 · 어느 서비스의 토큰이 새어 나갔는가. 요청의 거절은 토큰 엔드포인트가 따로 적는다
            audit.record(IssuerAuditEvent.of(IssuerAuditEvent.REFRESH_TOKEN_REUSED, clock.instant(), row.login()).authorization(authorizationId)
                    .failure("물러난 refresh 토큰이 다시 왔다").with("revoked", revoked).build());
        }
    }

    /**
     * 회전으로 물러난 refresh 토큰이면 그것이 속한 인가 상태의 id. 물러난 토큰이 다시 왔다는 것은 탈취 신호다 —
     * 무엇을 할지(전체 폐기·감사)는 부르는 쪽이 정한다.
     */
    public Optional<String> findAuthorizationIdByConsumedRefreshToken(String refreshToken) {
        Assert.hasText(refreshToken, "refreshToken cannot be empty");
        return Optional.ofNullable(store.findAuthorizationIdByConsumedRefreshHash(AuthorizationMapping.hash(refreshToken)));
    }

    /**
     * 세션이 끝났다 — 그 {@code sid} 의 코드·액세스 토큰·refresh 토큰을 전부 폐기한다. 이미 나간 액세스 토큰(JWT)은 만료까지
     * 서명 검증을 통과한다. introspect·userinfo·refresh 는 곧바로 거절한다.
     *
     * @return 이 호출로 폐기된 인가 상태의 수(이미 폐기된 것은 세지 않는다)
     */
    public int revokeSession(String sid) {
        Assert.hasText(sid, "sid cannot be empty");
        return store.revokeBySid(sid, clock.instant());
    }

    /** 그 세션으로 토큰을 받아 간 client 들 — 세션이 끝난 것을 알릴 곳(Back-Channel Logout). client 마다 하나다. */
    public List<SessionClient> sessionClients(String sid) {
        Assert.hasText(sid, "sid cannot be empty");
        return store.clientsOfSession(sid);
    }

    /** 인가 상태 하나를 폐기한다. @return 이 호출로 폐기됐으면 true */
    public boolean revoke(String authorizationId) {
        Assert.hasText(authorizationId, "authorizationId cannot be empty");
        return store.revokeById(authorizationId, clock.instant()) > 0;
    }
}
