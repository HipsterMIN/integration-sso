package io.github.hipstermin.idem.gate.issuer.logout;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.gate.issuer.authorization.SessionClient;
import io.github.hipstermin.idem.gate.issuer.logout.BackchannelLogoutStore.Delivery;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 배달 표의 약속 — 메모리 대역과 실제 PostgreSQL 구현에 같은 테스트가 돈다. 대역으로 돌린 보내는 쪽의 테스트가 실제 구현의 동작을
 * 말하려면 둘이 같아야 한다.
 */
abstract class BackchannelLogoutStoreContract {

    static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");
    static final SessionClient A = new SessionClient("svc-a", "sub-kim-a");
    static final SessionClient B = new SessionClient("svc-b", "sub-kim-b");

    /** 비어 있는 저장소. */
    abstract BackchannelLogoutStore store();

    /** 그 세션 · client 의 줄: {@code "상태:시도 횟수:마지막 오류"}. 없으면 null. */
    abstract String state(String sid, String clientId);

    /** 표에 있는 줄 수. */
    abstract int count();

    static Instant at(long seconds) {
        return T0.plus(seconds, ChronoUnit.SECONDS);
    }

    @Test
    @DisplayName("줄은 세션 · client 마다 하나다 — 같은 세션이 다시 와도 새로 만들지 않고, 처음 온 client 의 줄만 생긴다")
    void oneRowPerSessionAndClient() {
        BackchannelLogoutStore store = store();

        assertThat(store.enqueue("sid-1", List.of(A, B), T0)).isEqualTo(2);
        assertThat(store.enqueue("sid-1", List.of(A, B), at(5))).isZero();
        assertThat(store.enqueue("sid-1", List.of(A, new SessionClient("svc-c", "sub-kim-c")), at(6))).isEqualTo(1);
        assertThat(store.enqueue("sid-2", List.of(A), at(7))).isEqualTo(1);
        assertThat(store.enqueue("sid-3", List.of(), at(8))).isZero();

        assertThat(count()).isEqualTo(4);
        assertThat(state("sid-1", "svc-a")).isEqualTo("PENDING:0:null");
    }

    @Test
    @DisplayName("집기: 때가 된 줄을 오래된 것부터 하나씩. 집은 줄은 임대가 끝날 때까지 다시 집히지 않고, 끝나면(결과를 적지 못하고 죽었다) 다시 집힌다")
    void claimLeasesTheOldestDueRow() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A), T0);
        store.enqueue("sid-2", List.of(A), at(1));

        Delivery first = store.claim(at(2), at(120));
        Delivery second = store.claim(at(2), at(180));

        assertThat(first).isNotNull();
        assertThat(first.sid()).isEqualTo("sid-1");
        assertThat(first.clientId()).isEqualTo("svc-a");
        assertThat(first.subject()).isEqualTo("sub-kim-a");
        assertThat(first.attempts()).isZero();
        assertThat(first.createdAt()).isEqualTo(T0);
        assertThat(second.sid()).isEqualTo("sid-2");
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(store.claim(at(3), at(121))).as("둘 다 임대 중").isNull();
        assertThat(store.claim(at(119), at(240))).isNull();
        // 첫 줄의 임대가 끝났다 — 같은 줄(같은 id)이 다시 집힌다. 둘째 줄은 아직 임대 중이다.
        // 2.0 fix-11: 결과를 적지 못한 시도(보내다 죽었다)도 센다 — 종전에는 0 인 채로 영영 다시 집혔다
        Delivery again = store.claim(at(120), at(240));
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(again.attempts()).as("앞의 집기 하나를 센다").isEqualTo(1);
        assertThat(state("sid-1", "svc-a")).as("줄에는 이번 것까지 적혀 있다").isEqualTo("PENDING:2:null");
        assertThat(store.claim(at(121), at(241))).isNull();
        assertThat(store.claim(at(180), at(300)).id()).isEqualTo(second.id());
    }

    @Test
    @DisplayName("다시 하기: 정한 때가 되기 전에는 집히지 않는다. 때가 되면 보내 본 횟수와 함께 집힌다")
    void retryWaitsUntilItsTime() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A), T0);
        Delivery d = store.claim(T0, at(120));

        store.retry(d.id(), 1, at(30), "RP 응답 503", at(1));

        assertThat(state("sid-1", "svc-a")).isEqualTo("PENDING:1:RP 응답 503");
        assertThat(store.claim(at(29), at(150))).isNull();
        Delivery again = store.claim(at(30), at(150));
        assertThat(again.id()).isEqualTo(d.id());
        assertThat(again.attempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("오류 글의 제어 문자는 빈칸으로 바꿔 적는다 — RP 가 깨진 응답(0 바이트)을 보내도 시도 횟수와 포기가 적힌다. 적지 못하면 영영 다시 보낸다")
    void errorTextWithControlCharactersIsRecorded() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A, B), T0);
        Delivery a = store.claim(T0, at(120));
        Delivery b = store.claim(T0, at(120));
        // RP 가 상태 줄에 0 바이트 · BEL · ESC 를 보냈을 때 HTTP 클라이언트가 내는 예외 글의 꼴
        String broken = "ProtocolException: Invalid status line: \"H\u0000\u0007\u001b[31m\"";

        store.retry(a.id(), 1, at(10), broken, at(1));
        store.failed(b.id(), 3, broken, at(1));

        assertThat(state("sid-1", a.clientId())).isEqualTo("PENDING:1:ProtocolException: Invalid status line: \"H   [31m\"");
        assertThat(state("sid-1", b.clientId())).isEqualTo("FAILED:3:ProtocolException: Invalid status line: \"H   [31m\"");
        assertThat(store.claim(at(9), at(120))).isNull();                    // 다시 할 시각이 적혔다 — 그 전에는 집히지 않는다
        assertThat(store.claim(at(10), at(130)).id()).isEqualTo(a.id());
    }

    @Test
    @DisplayName("끝난 줄(보냈다 · 포기했다)은 다시 집히지 않고, 뒤늦은 결과가 덮어쓰지 못한다. 그 세션 · client 의 줄이 다시 생기지도 않는다")
    void finishedRowsStayFinished() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A, B), T0);
        Delivery a = store.claim(T0, at(120));
        Delivery b = store.claim(T0, at(120));

        store.delivered(a.id(), 1, at(1));
        store.failed(b.id(), 27, "RP 응답 500", at(1));

        assertThat(state("sid-1", a.clientId())).isEqualTo("DELIVERED:1:null");
        assertThat(state("sid-1", b.clientId())).isEqualTo("FAILED:27:RP 응답 500");
        // 임대가 끝난 뒤에도 집히지 않는다
        assertThat(store.claim(at(500), at(620))).isNull();
        // 뒤늦게 온 결과(임대가 끝나 다른 쪽이 먼저 끝냈다)는 아무것도 바꾸지 않는다
        store.retry(a.id(), 9, at(600), "늦은 실패", at(501));
        store.failed(a.id(), 9, "늦은 포기", at(501));
        store.drop(a.id());
        store.delivered(b.id(), 9, at(501));
        assertThat(state("sid-1", a.clientId())).isEqualTo("DELIVERED:1:null");
        assertThat(state("sid-1", b.clientId())).isEqualTo("FAILED:27:RP 응답 500");
        // 같은 세션 종료가 다시 와도 또 보내지 않는다
        assertThat(store.enqueue("sid-1", List.of(A, B), at(502))).isZero();
    }

    @Test
    @DisplayName("보낼 곳이 없는 줄은 지운다 — 보내는 중인 줄만 지워진다")
    void dropRemovesAPendingRow() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A, B), T0);
        Delivery a = store.claim(T0, at(120));

        store.drop(a.id());
        store.drop("no-such-id");

        assertThat(state("sid-1", a.clientId())).isNull();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("정리: 끝난 줄 가운데 기준 시각 전에 끝난 것만 지운다 — 보내는 중인 줄은 아무리 오래돼도 남는다")
    void purgeRemovesOnlyOldFinishedRows() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A), T0);
        store.enqueue("sid-2", List.of(A), at(1));
        store.enqueue("sid-3", List.of(A), at(2));
        store.enqueue("sid-4", List.of(A), at(3));
        store.delivered(store.claim(at(5), at(120)).id(), 1, at(10));        // sid-1: 10초에 보냈다
        store.failed(store.claim(at(5), at(120)).id(), 3, "포기", at(20));    // sid-2: 20초에 포기했다
        store.delivered(store.claim(at(5), at(120)).id(), 1, at(40));        // sid-3: 40초에 보냈다
        // sid-4: 보내는 중

        assertThat(store.purge(at(30))).isEqualTo(2);

        assertThat(state("sid-1", "svc-a")).isNull();
        assertThat(state("sid-2", "svc-a")).isNull();
        assertThat(state("sid-3", "svc-a")).isEqualTo("DELIVERED:1:null");
        assertThat(state("sid-4", "svc-a")).isEqualTo("PENDING:0:null");
        assertThat(store.purge(at(30))).isZero();
    }

    @Test
    @DisplayName("오류 글자는 500자에서 자른다 — RP 가 돌려준 긴 글자가 줄을 못 쓰게 만들지 않는다")
    void longErrorIsCut() {
        BackchannelLogoutStore store = store();
        store.enqueue("sid-1", List.of(A), T0);
        Delivery d = store.claim(T0, at(120));

        store.retry(d.id(), 1, at(30), "x".repeat(2_000), at(1));

        assertThat(state("sid-1", "svc-a")).isEqualTo("PENDING:1:" + "x".repeat(500));
    }
}
