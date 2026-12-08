package io.github.hipstermin.idem.gate.issuer.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

@DisplayName("감사 적기 — 줄에 적는다. 적지 못해도 던지지 않고(요청은 그대로 간다) 잃은 수를 센다")
class IssuerAuditTest {

    static final Instant NOW = Instant.parse("2026-12-06T08:30:15Z");
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    static IssuerAuditEvent event() {
        return IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, NOW.minusSeconds(1), "svc-a").failure("invalid_grant").build();
    }

    @Test
    @DisplayName("사건을 줄에 적는다 — 적힌 시각은 지금이고, 곧바로 보낼 수 있다")
    void recordsIntoTheOutbox() {
        MemoryIssuerAuditStore store = new MemoryIssuerAuditStore();
        IssuerAudit audit = new IssuerAudit(store, clock);
        IssuerAuditEvent event = event();

        audit.record(event);

        assertThat(audit.now()).isEqualTo(NOW);
        assertThat(store.ids()).containsExactly(event.id());
        assertThat(store.oldest()).isEqualTo(NOW);
        assertThat(store.claim(NOW, NOW.plusSeconds(60), 10)).extracting(p -> p.event()).containsExactly(event);
        assertThat(audit.lost()).isZero();
    }

    @Test
    @DisplayName("적지 못해도 던지지 않는다 — 감사의 실패가 토큰 발급을 막지 않는다. 잃은 사건은 수로 남고, DB 가 돌아오면 다음 사건부터 적힌다")
    void neverThrows() {
        AtomicBoolean down = new AtomicBoolean(true);
        MemoryIssuerAuditStore store = new MemoryIssuerAuditStore() {
            @Override
            public synchronized void insert(IssuerAuditEvent event, Instant now) {
                if (down.get()) throw new DataAccessResourceFailureException("대역: DB 에 닿지 않는다");
                super.insert(event, now);
            }
        };
        IssuerAudit audit = new IssuerAudit(store, clock);

        assertThatCode(() -> audit.record(event())).doesNotThrowAnyException();
        assertThatCode(() -> audit.record(event())).doesNotThrowAnyException();
        assertThat(audit.lost()).isEqualTo(2);
        assertThat(store.count()).isZero();

        down.set(false);
        audit.record(event());
        assertThat(store.count()).isEqualTo(1);
        assertThat(audit.lost()).isEqualTo(2);
    }

    @Test
    @DisplayName("NONE 은 아무것도 적지 않는다 — 감사 없이 조립한 부품의 기본값")
    void none() {
        assertThatCode(() -> IssuerAudit.NONE.record(event())).doesNotThrowAnyException();
        assertThat(IssuerAudit.NONE.lost()).isZero();
        assertThat(IssuerAudit.NONE.now()).isNotNull();
    }
}
