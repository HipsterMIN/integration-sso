package io.github.hipstermin.idem.hub.oidc.session;

import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.fe.session.FeSessionEnded;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 끝난 세션 가운데 gate 가 아는 것을 gate 에 알릴 큐에 넣는다(2.0 PR-2.0-2e-1).
 *
 * <p>알리는 것은 <b>표준 OIDC 로그인이 나간 세션</b>뿐이다 — Handoff 로만 쓴 세션의 {@code sid} 는 gate 가 모른다. 수명이 다해 치운 세션은
 * 알리지 않는다: 그 세션의 토큰은 다음 갱신에서 끝나고, RP 에 로그아웃을 알리는 것은 누군가 세션을 끝냈을 때의 일이다.
 */
@Slf4j
@Component
public class OidcSessionEndNotifier {

    private final OidcSessionEndQueue queue;
    private final ObjectProvider<OidcSessionEndRelay> relay;

    public OidcSessionEndNotifier(OidcSessionEndQueue queue, ObjectProvider<OidcSessionEndRelay> relay) {
        this.queue = queue;
        this.relay = relay;
    }

    @EventListener
    public void on(FeSessionEnded ended) {
        if (!ended.oidcLogin() || ended.sid() == null || FeSessionEnded.EXPIRED.equals(ended.reason())) return;
        String id = queue.enqueue(ended.sid(), ended.qimUserId(), ended.reason(), CorrelationIdHolder.get());
        if (id == null) return;
        log.info("[OidcSessionEnd] 세션 종료 → gate 에 알릴 큐: reason={} id={}", ended.reason(), id);
        relay.ifAvailable(OidcSessionEndRelay::wake);
    }
}
