package io.github.hipstermin.idem.gate.issuer.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditStore.Pending;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 감사 줄의 약속 — 메모리 대역과 실제 PostgreSQL 구현에 같은 테스트가 돈다. 대역으로 돌린 보내는 쪽의 테스트가 실제 구현의 동작을
 * 말하려면 둘이 같아야 한다.
 */
abstract class IssuerAuditStoreContract {

    static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");
    static final UserLogin KIM = new UserLogin("user-kim", "pairwise-kim-svc-a", "svc-a", "L2", "LOCAL_PASSWORD", T0.minusSeconds(20), "sid-1");

    /** 비어 있는 저장소. */
    abstract IssuerAuditStore store();

    /** 그 줄: {@code "시도 횟수:다음에 집힐 시각(T0 뒤 몇 초):마지막 오류"}. 없으면 null. */
    abstract String state(String id);

    static Instant at(long seconds) {
        return T0.plus(seconds, ChronoUnit.SECONDS);
    }

    /** {@code seconds} 초에 난 사건. */
    static IssuerAuditEvent event(long seconds) {
        return IssuerAuditEvent.ofClient(IssuerAuditEvent.TOKEN_DENIED, at(seconds), "svc-a").failure("invalid_grant").build();
    }

    static List<String> ids(List<Pending> claimed) {
        return claimed.stream().map(p -> p.event().id()).toList();
    }

    @Test
    @DisplayName("적은 것이 그대로 나온다 — 모든 칸, 한글, 비어 있는 칸, metadata 의 글자 · 수 · 참거짓. 난 시각은 밀리초까지 같다")
    void whatIsWrittenComesBack() {
        IssuerAuditStore store = store();
        IssuerAuditEvent full = IssuerAuditEvent.of(IssuerAuditEvent.TOKEN_DENIED, at(1).plusMillis(123), KIM).authorization("auth-1")
                .sourceIp("2001:db8::1").failure("hub 가 거부했다 — E-IDO-120").with("grant", "refresh_token").with("revoked", true)
                .with("count", 3).build();
        IssuerAuditEvent bare = IssuerAuditEvent.ofSystem(IssuerAuditEvent.SESSION_TOKENS_REVOKED, at(2), null).build();

        store.insert(full, at(3));
        store.insert(bare, at(3));
        List<Pending> claimed = store.claim(at(3), at(60), 10);

        assertThat(claimed).extracting(Pending::event).containsExactly(full, bare);
        assertThat(claimed).extracting(Pending::attempts).containsExactly(0, 0);
        assertThat(claimed.get(0).event().occurredAt()).isEqualTo(Instant.parse("2026-12-05T10:00:01.123Z"));
        assertThat(claimed.get(1).event().metadata()).isEmpty();
        assertThat(claimed.get(1).event().clientId()).isNull();
    }

    @Test
    @DisplayName("집기: 때가 된 줄을 난 순서대로 limit 개까지. 집은 줄은 임대가 끝날 때까지 다시 집히지 않고, 끝나면(지우지 못하고 죽었다) 다시 집힌다")
    void claimLeasesDueRowsInOrder() {
        IssuerAuditStore store = store();
        IssuerAuditEvent e1 = event(1);
        IssuerAuditEvent e2 = event(2);
        IssuerAuditEvent e3 = event(3);
        store.insert(e3, at(5));                      // 적힌 순서가 아니라 난 순서로 나간다
        store.insert(e1, at(5));
        store.insert(e2, at(5));
        IssuerAuditEvent later = event(4);
        store.insert(later, at(100));                 // 아직 때가 아니다

        assertThat(ids(store.claim(at(5), at(65), 2))).containsExactly(e1.id(), e2.id());
        assertThat(ids(store.claim(at(5), at(90), 10))).containsExactly(e3.id());
        assertThat(store.claim(at(6), at(66), 10)).isEmpty();
        assertThat(store.claim(at(64), at(124), 10)).isEmpty();
        // 임대가 끝났다 — 지우지도 미루지도 못하고 죽은 쪽의 줄이 다시 집힌다. 시도 횟수는 그대로다(보냈는지 모른다)
        List<Pending> again = store.claim(at(65), at(125), 10);
        assertThat(ids(again)).containsExactly(e1.id(), e2.id());
        assertThat(again).extracting(Pending::attempts).containsExactly(0, 0);
        assertThat(ids(store.claim(at(90), at(150), 10))).containsExactly(e3.id());
        assertThat(ids(store.claim(at(100), at(160), 10))).containsExactly(later.id());
        assertThat(store.count()).isEqualTo(4);       // 집는 것은 지우는 것이 아니다
    }

    @Test
    @DisplayName("받았다 → 지운다. 안 됐다 → 횟수를 올리고 그 시각까지 미룬다(까닭을 남긴다). 때가 되면 다시 집히고 횟수가 따라온다")
    void deleteAndRetry() {
        IssuerAuditStore store = store();
        IssuerAuditEvent e1 = event(1);
        IssuerAuditEvent e2 = event(2);
        IssuerAuditEvent e3 = event(3);
        for (IssuerAuditEvent e : List.of(e1, e2, e3)) store.insert(e, T0.plusSeconds(3));
        assertThat(store.claim(at(3), at(63), 10)).hasSize(3);

        store.delete(List.of(e1.id()));
        store.retry(List.of(e2.id(), e3.id()), at(15), "hub 가 받지 않는다 (503)");

        assertThat(store.count()).isEqualTo(2);
        assertThat(state(e1.id())).isNull();
        assertThat(state(e2.id())).isEqualTo("1:15:hub 가 받지 않는다 (503)");
        assertThat(state(e3.id())).isEqualTo("1:15:hub 가 받지 않는다 (503)");
        assertThat(store.claim(at(14), at(74), 10)).isEmpty();
        List<Pending> due = store.claim(at(15), at(75), 10);
        assertThat(ids(due)).containsExactly(e2.id(), e3.id());
        assertThat(due).extracting(Pending::attempts).containsExactly(1, 1);

        // 까닭은 500자까지다. 없는 줄 · 빈 목록은 아무 일도 아니다
        store.retry(List.of(e2.id()), at(30), "x".repeat(600));
        assertThat(state(e2.id())).isEqualTo("2:30:" + "x".repeat(500));
        store.retry(List.of(), at(40), "none");
        store.retry(List.of("no-such-id"), at(40), "none");
        store.delete(List.of());
        store.delete(List.of("no-such-id"));
        assertThat(store.count()).isEqualTo(2);
        assertThat(state(e3.id())).isEqualTo("1:75:hub 가 받지 않는다 (503)");       // 집힌 채다(임대 75초) — 횟수와 까닭은 그대로
    }

    @Test
    @DisplayName("남은 줄의 수와 가장 오래된 줄 — 오래됨은 적힌 시각으로 잰다(난 시각이 아니다). 비어 있으면 0 과 null")
    void countAndOldest() {
        IssuerAuditStore store = store();
        assertThat(store.count()).isZero();
        assertThat(store.oldest()).isNull();

        IssuerAuditEvent first = event(1);
        store.insert(first, at(10));
        store.insert(event(0), at(20));               // 먼저 난 사건이 나중에 적혔다

        assertThat(store.count()).isEqualTo(2);
        assertThat(store.oldest()).isEqualTo(at(10));
        store.delete(List.of(first.id()));
        assertThat(store.oldest()).isEqualTo(at(20));
    }

    @Test
    @DisplayName("칸보다 긴 값은 잘라 적는다 — 길어서 적지 못하면 그 사건을 잃는다. 칸의 길이는 hub 의 감사 표와 같다")
    void longValuesAreCutToTheColumns() {
        IssuerAuditStore store = store();
        IssuerAuditEvent wide = new IssuerAuditEvent(UuidV7.generateAt(T0), T0, "OIDC_" + "A".repeat(95), false, IssuerAuditEvent.CLIENT,
                "c".repeat(150), "R".repeat(60), "r".repeat(150), "s".repeat(150), "1".repeat(60), "가".repeat(600), Map.of("k", "v"));

        store.insert(wide, T0);
        IssuerAuditEvent stored = store.claim(T0, at(60), 1).get(0).event();

        assertThat(stored.id()).isEqualTo(wide.id());
        assertThat(stored.action()).hasSize(80);
        assertThat(stored.actorId()).hasSize(100);
        assertThat(stored.resourceType()).hasSize(50);
        assertThat(stored.resourceId()).hasSize(100);
        assertThat(stored.clientId()).hasSize(50);
        assertThat(stored.sourceIp()).hasSize(45);
        assertThat(stored.detail()).isEqualTo("가".repeat(500));
        assertThat(stored.metadata()).isEqualTo(Map.of("k", "v"));
    }

    @Test
    @DisplayName("제어 문자는 빈칸으로 바꿔 적는다 — 0 바이트가 든 글은 DB 가 받지 않아 그 사건을 잃는다. 까닭에는 밖에서 온 글이 실린다(RP 의 깨진 응답)")
    void controlCharactersBecomeSpaces() {
        IssuerAuditStore store = store();
        // RP 가 상태 줄에 0 바이트 · BEL · ESC 를 보냈을 때 HTTP 클라이언트가 내는 예외 글의 꼴
        IssuerAuditEvent odd = IssuerAuditEvent.ofSystem(IssuerAuditEvent.BACKCHANNEL_LOGOUT, at(1), "svc-a").session("sid-1")
                .failure("ProtocolException: Invalid status line: \"H\u0000\u0007\u001b[31m\"\r\n다음 줄").with("note", "a\u0000b\tc").with("attempts", 3)
                .with("ok", false).build();

        store.insert(odd, at(1));
        IssuerAuditEvent stored = store.claim(at(1), at(60), 1).get(0).event();

        assertThat(stored.detail()).isEqualTo("ProtocolException: Invalid status line: \"H   [31m\"  다음 줄");
        assertThat(stored.metadata()).isEqualTo(Map.of("note", "a b c", "attempts", 3, "ok", false));
        assertThat(stored.id()).isEqualTo(odd.id());
        assertThat(stored.resourceId()).isEqualTo("sid-1");

        // 다시 할 때 남기는 까닭도 그렇다
        store.retry(List.of(odd.id()), at(30), "hub 에 닿지 않는다: \u0000\u001b!");
        assertThat(state(odd.id())).isEqualTo("1:30:hub 에 닿지 않는다:   !");
    }

    @Test
    @DisplayName("같은 id 의 줄은 하나다 — 두 번 적으면 실패하고 처음 것이 남는다")
    void sameIdTwice() {
        IssuerAuditStore store = store();
        IssuerAuditEvent event = event(1);
        store.insert(event, at(1));

        assertThatThrownBy(() -> store.insert(event, at(2))).isInstanceOf(RuntimeException.class);
        assertThat(store.count()).isEqualTo(1);
        assertThat(store.oldest()).isEqualTo(at(1));
    }
}
