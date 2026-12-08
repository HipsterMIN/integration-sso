package io.github.hipstermin.idem.gate.issuer.session;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutQueue;
import java.util.List;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 세션(sid)이 끝났을 때 gate 가 하는 일({@code docs/oidc-issuer-design.md} §3.5) — ① 그 세션의 인가 상태를 모두 폐기하고
 * ② 그 세션으로 토큰을 받아 간 client 마다 알릴 줄을 만든다(Back-Channel Logout, 2.0 PR-2.0-2e-2). 둘은 한 트랜잭션이다:
 * 토큰만 끊기고 RP 는 듣지 못하는 일도, 그 반대도 없다.
 *
 * <p>몇 번을 불러도 같다 — 두 번째에는 폐기할 것도, 새로 만들 줄도 없다.
 */
public class IssuerSessionEnd {

    /**
     * @param revoked 이 호출로 폐기된 인가 상태의 수
     * @param queued  이 호출로 생긴 알릴 줄의 수
     */
    public record Result(int revoked, int queued) {
    }

    private final IdemAuthorizationService authorizations;
    private final BackchannelLogoutQueue logouts;
    private final TransactionOperations transactions;
    private final IssuerAudit audit;

    public IssuerSessionEnd(IdemAuthorizationService authorizations, BackchannelLogoutQueue logouts, TransactionOperations transactions) {
        this(authorizations, logouts, transactions, IssuerAudit.NONE);
    }

    public IssuerSessionEnd(IdemAuthorizationService authorizations, BackchannelLogoutQueue logouts, TransactionOperations transactions,
                            IssuerAudit audit) {
        this.authorizations = authorizations;
        this.logouts = logouts;
        this.transactions = transactions;
        this.audit = audit;
    }

    public Result end(String sid) {
        return end(sid, null);
    }

    /** @param reason hub 가 알려 준 종료의 까닭(로그아웃 · 만료 등). 감사에 적는다 — 없어도 된다 */
    public Result end(String sid, String reason) {
        Result result = revokeAndQueue(sid);
        // 처음 들은 종료만 적는다 — hub 는 같은 종료를 여러 번 알릴 수 있고, 두 번째부터는 폐기할 것이 없다
        if (result.revoked() > 0) {
            audit.record(IssuerAuditEvent.ofSystem(IssuerAuditEvent.SESSION_TOKENS_REVOKED, audit.now(), null).session(sid)
                    .with("reason", reason).with("revoked", result.revoked()).with("backchannelLogoutQueued", result.queued()).build());
        }
        return result;
    }

    private Result revokeAndQueue(String sid) {
        return transactions.execute(status -> {
            // 폐기를 먼저 한다. 폐기는 그 세션의 줄을 잠근다 — 그 뒤에 읽으면, 폐기 직전에 토큰을 받아 간 client 도 빠지지 않고
            // (이미 저장됐다), 폐기와 겹친 코드 교환은 잠금이 풀린 뒤 버전이 맞지 않아 실패한다(토큰이 나가지 않았으니 알릴 것도 없다).
            int revoked = authorizations.revokeSession(sid);
            List<SessionClient> clients = authorizations.sessionClients(sid);
            int queued = logouts.enqueue(sid, clients);
            return new Result(revoked, queued);
        });
    }
}
