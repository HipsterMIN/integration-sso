package io.github.hipstermin.idem.gate.issuer.authorization;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 만료된 인가 상태를 지운다 — 가장 늦게 끝나는 토큰까지 만료된 줄. 대부분은 코드만 받고 교환하지 않은 줄이다(60초).
 *
 * <p>폐기된 줄은 만료 전까지 남긴다: 쓴 코드가 다시 오면 그 코드로 나간 토큰을 폐기해야 하고(프레임워크), 물러난 refresh 토큰이
 * 다시 오면 알아채야 한다. 여러 인스턴스가 같이 돌아도 된다 — 서로의 줄을 건너뛴다.
 */
public class AuthorizationCleanup {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationCleanup.class);

    /** 한 번에 지우는 줄 수 — 삭제 트랜잭션 하나의 크기다. */
    static final int BATCH = 1_000;

    /** 한 주기에 도는 묶음 수의 상한. 밀린 것이 많아도 주기 하나가 끝없이 돌지 않는다. */
    static final int MAX_BATCHES = 100;

    private final AuthorizationStore store;
    private final Clock clock;
    private final int batch;

    public AuthorizationCleanup(AuthorizationStore store, Clock clock) {
        this(store, clock, BATCH);
    }

    AuthorizationCleanup(AuthorizationStore store, Clock clock, int batch) {
        this.store = store;
        this.clock = clock;
        this.batch = batch;
    }

    @Scheduled(fixedDelayString = "${idem.gate.issuer.authorizations.cleanup-interval:5m}",
            initialDelayString = "${idem.gate.issuer.authorizations.cleanup-interval:5m}")
    public void tick() {
        int deleted = run();
        if (deleted > 0) log.info("만료된 인가 상태 {}건을 지웠다", deleted);
    }

    /** @return 지운 줄 수 */
    int run() {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int deleted = store.deleteExpired(clock.instant(), batch);
            total += deleted;
            if (deleted < batch) break;
        }
        return total;
    }
}
