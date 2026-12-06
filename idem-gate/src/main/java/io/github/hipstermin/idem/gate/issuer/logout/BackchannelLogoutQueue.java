package io.github.hipstermin.idem.gate.issuer.logout;

import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import java.time.Clock;
import java.util.List;

/** 세션이 끝난 것을 알릴 줄을 만든다 — 세션 종료가 쓰는 쪽이다. 보내는 것은 {@link BackchannelLogoutSender} 다. */
public class BackchannelLogoutQueue {

    private final BackchannelLogoutStore store;
    private final Clock clock;

    public BackchannelLogoutQueue(BackchannelLogoutStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** @return 새로 생긴 줄 수. 그 세션 · client 의 줄이 이미 있으면 만들지 않는다 */
    public int enqueue(String sid, List<SessionClient> clients) {
        if (clients.isEmpty()) return 0;
        return store.enqueue(sid, clients, clock.instant());
    }
}
