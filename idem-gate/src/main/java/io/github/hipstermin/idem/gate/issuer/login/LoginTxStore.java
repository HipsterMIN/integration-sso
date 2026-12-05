package io.github.hipstermin.idem.gate.issuer.login;

import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import java.time.Duration;
import java.util.Optional;

/**
 * 로그인 왕복의 저장소. 10분을 넘긴 것은 없는 것이다.
 *
 * <p>저장소에 닿지 않으면 어느 메서드든 {@link LoginStoreUnavailableException} 을 던진다 — "그런 왕복은 없다" 로 답하지 않는다.
 */
public interface LoginTxStore {

    Duration TTL = Duration.ofMinutes(10);

    void save(LoginTx tx);

    Optional<LoginTx> find(String id);

    /**
     * hub 의 결과를 붙인다. 한 번만 된다.
     *
     * @return 이 호출이 붙였으면 true. 없는 왕복이거나 이미 결과가 붙어 있으면 false
     */
    boolean attach(String id, LoginOutcome outcome);

    /** 꺼내면서 지운다 — 로그인 결과는 한 번만 쓰인다. 둘이 같이 꺼내도 한쪽만 받는다. */
    Optional<LoginTx> take(String id);
}
