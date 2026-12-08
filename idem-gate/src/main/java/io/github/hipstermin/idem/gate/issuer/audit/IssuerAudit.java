package io.github.hipstermin.idem.gate.issuer.audit;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 발급 엔진의 사건을 적는 곳(2.0 PR-2.0-2e-4a). 사건이 난 자리는 {@link #record} 만 부른다 — 줄에 적히고, 보내는 쪽
 * ({@link IssuerAuditRelay})이 hub 의 감사로 넘긴다.
 *
 * <p><b>적지 못해도 요청은 그대로 간다.</b> 감사 기록의 실패가 로그인 · 토큰 발급을 막지 않는다(hub 의 감사와 같은 원칙).
 * 적지 못한 사건은 ERROR 로그와 {@link #lost()} 에 남는다.
 */
public class IssuerAudit {

    private static final Logger log = LoggerFactory.getLogger(IssuerAudit.class);

    /** 아무것도 적지 않는다 — 발급 엔진을 조립하는 시험과, 감사 없이 만든 부품의 기본값. */
    public static final IssuerAudit NONE = new IssuerAudit(null, Clock.systemUTC()) {
        @Override
        public void record(IssuerAuditEvent event) {
            // 적지 않는다
        }
    };

    private final IssuerAuditStore store;
    private final Clock clock;
    private final AtomicLong lost = new AtomicLong();

    public IssuerAudit(IssuerAuditStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** 지금 — 사건이 난 시각으로 쓴다. */
    public Instant now() {
        return clock.instant();
    }

    /** 사건 하나를 적는다. 실패해도 던지지 않는다. */
    public void record(IssuerAuditEvent event) {
        try {
            store.insert(event, clock.instant());
        } catch (RuntimeException e) {
            lost.incrementAndGet();
            // 토큰도 sid 도 찍지 않는다 — 사건 이름과 client 만
            log.error("감사 사건을 적지 못했다 — 이 사건은 hub 의 감사에 남지 않는다 (action={}, client={}, 까닭={})", event.action(), event.clientId(),
                    e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + cut(e.getMessage())));
        }
    }

    /** 적지 못해 잃은 사건의 수(기동 뒤). */
    public long lost() {
        return lost.get();
    }

    private static String cut(String text) {
        return text.length() > 200 ? text.substring(0, 200) : text;
    }
}
