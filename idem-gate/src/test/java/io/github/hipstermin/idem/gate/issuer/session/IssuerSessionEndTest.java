package io.github.hipstermin.idem.gate.issuer.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutQueue;
import io.github.hipstermin.idem.gate.issuer.logout.MemoryBackchannelLogoutStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

@DisplayName("세션 종료 — 인가 상태 폐기와 RP 에 알릴 줄 만들기를 한 트랜잭션으로, 폐기를 먼저")
class IssuerSessionEndTest {

    final List<String> steps = new ArrayList<>();
    final MemoryBackchannelLogoutStore store = new MemoryBackchannelLogoutStore();
    List<SessionClient> clients = List.of(new SessionClient("svc-a", "sub-a"), new SessionClient("svc-b", "sub-b"));
    int revokes = 3;
    boolean revokeFails;

    /** 저장소 없이 — 세션 종료가 부르는 둘만 답한다. 부른 순서와, 트랜잭션 안에서 불렀는지를 적는다. */
    final IdemAuthorizationService authorizations = new IdemAuthorizationService(null, Clock.systemUTC()) {
        @Override public int revokeSession(String sid) {
            steps.add("revoke:" + sid + (inTransaction ? ":tx" : ""));
            if (revokeFails) throw new IllegalStateException("폐기 실패");
            return revokes;
        }

        @Override public List<SessionClient> sessionClients(String sid) {
            steps.add("clients:" + sid + (inTransaction ? ":tx" : ""));
            return clients;
        }
    };
    boolean inTransaction;
    final TransactionOperations transactions = new TransactionOperations() {
        @Override public <T> T execute(TransactionCallback<T> action) {
            inTransaction = true;
            try {
                return action.doInTransaction(null);
            } finally {
                inTransaction = false;
            }
        }
    };
    final IssuerSessionEnd sut = new IssuerSessionEnd(authorizations, new BackchannelLogoutQueue(store, Clock.systemUTC()), transactions);

    @Test
    @DisplayName("폐기를 먼저 하고 알릴 곳을 읽는다(폐기 직전에 토큰을 받아 간 client 가 빠지지 않게) — 셋 다 한 트랜잭션 안이다. 폐기한 수와 만든 줄 수를 돌려준다")
    void revokesFirstThenQueuesInOneTransaction() {
        IssuerSessionEnd.Result result = sut.end("sid-1");

        assertThat(steps).containsExactly("revoke:sid-1:tx", "clients:sid-1:tx");
        assertThat(result).isEqualTo(new IssuerSessionEnd.Result(3, 2));
        assertThat(store.rows()).extracting(r -> r.sid + "/" + r.clientId + "/" + r.subject + "/" + r.status)
                .containsExactly("sid-1/svc-a/sub-a/PENDING", "sid-1/svc-b/sub-b/PENDING");
    }

    @Test
    @DisplayName("다시 불러도 같다 — 폐기할 것도 새로 만들 줄도 없다")
    void endingTwiceChangesNothing() {
        sut.end("sid-1");
        revokes = 0;

        assertThat(sut.end("sid-1")).isEqualTo(new IssuerSessionEnd.Result(0, 0));
        assertThat(store.rows()).hasSize(2);
    }

    @Test
    @DisplayName("토큰을 받아 간 client 가 없는 세션 — 줄을 만들지 않는다")
    void nobodyToTell() {
        clients = List.of();
        revokes = 1;                                                          // 교환 전의 코드만 있었다

        assertThat(sut.end("sid-1")).isEqualTo(new IssuerSessionEnd.Result(1, 0));
        assertThat(store.rows()).isEmpty();
    }

    @Test
    @DisplayName("폐기가 실패하면 줄도 만들지 않는다 — 실패는 부른 쪽(hub 의 통지)으로 나가고, hub 가 다시 알린다")
    void revokeFailurePropagatesAndQueuesNothing() {
        revokeFails = true;

        assertThatThrownBy(() -> sut.end("sid-1")).isInstanceOf(IllegalStateException.class);
        assertThat(store.rows()).isEmpty();
    }
}
