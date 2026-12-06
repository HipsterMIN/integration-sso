package io.github.hipstermin.idem.hub.oidc.logout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.hub.oidc.client.OidcClientDirectory;
import io.github.hipstermin.idem.hub.oidc.client.OidcClientView;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
@DisplayName("OidcLogoutService — RP 가 시작한 로그아웃의 등록: 돌아갈 곳은 프로파일과 글자까지 같아야 하고, 요청은 한 번만 꺼낸다 (2.0 PR-2.0-2e-3)")
class OidcLogoutServiceTest {

    private static final String SVC = "AG_OIDC";
    private static final String AFTER = "https://rp.example.org/logged-out?from=idem";
    private static final String PLAIN = "https://rp.example.org/bye";
    private static final String SID = "sid-0123456789abcdef";

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    @Mock OidcClientDirectory clients;
    private final Map<String, String> mem = new HashMap<>();
    private OidcLogoutService sut;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().doAnswer(inv -> mem.put(inv.getArgument(0), inv.getArgument(1))).when(values).set(anyString(), anyString(), any(Duration.class));
        lenient().when(values.get(anyString())).thenAnswer(inv -> mem.get(inv.<String>getArgument(0)));
        lenient().when(values.getAndDelete(anyString())).thenAnswer(inv -> mem.remove(inv.<String>getArgument(0)));
        lenient().when(values.setIfPresent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(inv -> mem.containsKey(inv.<String>getArgument(0)) && mem.put(inv.getArgument(0), inv.getArgument(1)) != null);
        lenient().when(clients.find(SVC)).thenReturn(Optional.of(client(SVC, true, List.of(AFTER, PLAIN))));
        lenient().when(clients.find("AG_OTHER")).thenReturn(Optional.of(client("AG_OTHER", true, List.of("https://other.example.org/bye"))));
        lenient().when(clients.find("AG_OFF")).thenReturn(Optional.of(client("AG_OFF", false, List.of("https://off.example.org/bye"))));
        lenient().when(clients.find("AG_NOPE")).thenReturn(Optional.empty());
        sut = new OidcLogoutService(new OidcLogoutRequestStore(redis), clients, "https://hub.example.org/");
    }

    private static OidcClientView client(String code, boolean active, List<String> postLogoutRedirectUris) {
        return new OidcClientView(code, code, active, OidcClientView.AUTH_BASIC, List.of(), List.of("https://rp.example.org/cb"),
                postLogoutRedirectUris, null, null);
    }

    private static String requestId(String logoutUrl) {
        return logoutUrl.substring(logoutUrl.indexOf("req=") + 4);
    }

    @Test
    @DisplayName("등록하면 로그아웃 프런트의 주소가 나온다 — 주소에는 요청의 id 뿐이다. 서비스 · 세션 · 돌아갈 곳은 저장된 요청에 있다(10분)")
    void registersAndReturnsTheFrontUrl() {
        Instant before = Instant.now();

        String logoutUrl = sut.register(SVC, SID, AFTER, "st 1&x=<y>", "cid-1");

        assertThat(logoutUrl).startsWith("https://hub.example.org/api/v1/handoff/logout?req=")
                .doesNotContain(SID).doesNotContain(SVC).doesNotContain("rp.example.org").doesNotContain("st");
        String id = requestId(logoutUrl);
        assertThat(id).matches("[0-9a-f]{32}");
        verify(values).set(eq("idem:oidc:logout:" + id), anyString(), eq(Duration.ofMinutes(10)));
        OidcLogoutRequest stored = sut.find(id).orElseThrow();
        assertThat(stored.requestId()).isEqualTo(id);
        assertThat(stored.clientId()).isEqualTo(SVC);
        assertThat(stored.sid()).isEqualTo(SID);
        assertThat(stored.returnTo()).isEqualTo(AFTER + "&state=st%201%26x%3D%3Cy%3E");
        assertThat(stored.correlationId()).isEqualTo("cid-1");
        assertThat(stored.createdAt()).isBetween(before, Instant.now());
    }

    @Test
    @DisplayName("state 는 등록된 주소 그대로에 붙인다 — 매개변수가 없던 주소에는 ? 로, 있던 주소에는 & 로. state 가 없으면 주소 그대로다")
    void stateIsAppendedToTheRegisteredAddressAsIs() {
        assertThat(OidcLogoutService.withState(PLAIN, "abc")).isEqualTo(PLAIN + "?state=abc");
        assertThat(OidcLogoutService.withState(AFTER, "abc")).isEqualTo(AFTER + "&state=abc");
        assertThat(OidcLogoutService.withState(AFTER, null)).isEqualTo(AFTER);
        assertThat(OidcLogoutService.withState(AFTER, "")).isEqualTo(AFTER);
        // 빈칸은 %20, 더하기는 %2B — 받는 쪽이 더하기를 빈칸으로 읽어도 RP 가 보낸 값이 그대로 돌아간다
        assertThat(OidcLogoutService.withState(PLAIN, "a b&c=d#e+f/한")).isEqualTo(PLAIN + "?state=a%20b%26c%3Dd%23e%2Bf%2F%ED%95%9C");
        assertThat(java.net.URLDecoder.decode("a%20b%26c%3Dd%23e%2Bf%2F%ED%95%9C", java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("a b&c=d#e+f/한");
        // 등록된 글자는 다시 조립하지 않는다 — 이미 인코딩된 것도 그대로다
        assertThat(OidcLogoutService.withState("https://rp.example.org/bye?next=%2Fhome%20page", "s")).isEqualTo("https://rp.example.org/bye?next=%2Fhome%20page&state=s");

        assertThat(sut.find(requestId(sut.register(SVC, SID, PLAIN, null, "cid")))).get().extracting(OidcLogoutRequest::returnTo).isEqualTo(PLAIN);
    }

    @Test
    @DisplayName("돌아갈 곳은 그 서비스의 프로파일에 글자까지 같은 값이 있어야 한다 — 아니면 등록하지 않는다(400). 꺼진 서비스 · 모르는 서비스로도 보내지 않는다")
    void theReturnAddressMustBeRegisteredExactly() {
        Map<String, String[]> bad = new java.util.LinkedHashMap<>();
        bad.put("등록되지 않은 주소", new String[] {SVC, "https://evil.example/after"});
        bad.put("매개변수를 더했다", new String[] {SVC, AFTER + "&next=x"});
        bad.put("매개변수를 뺐다", new String[] {SVC, "https://rp.example.org/logged-out"});
        bad.put("끝에 빗금", new String[] {SVC, PLAIN + "/"});
        bad.put("대소문자", new String[] {SVC, PLAIN.replace("bye", "Bye")});
        bad.put("다른 서비스에 등록된 주소", new String[] {"AG_OTHER", AFTER});
        bad.put("꺼진 서비스", new String[] {"AG_OFF", "https://off.example.org/bye"});
        bad.put("없는 서비스", new String[] {"AG_NOPE", AFTER});
        bad.put("서비스를 모른다", new String[] {null, AFTER});

        bad.forEach((why, c) -> assertThatThrownBy(() -> sut.register(c[0], SID, c[1], "s", "cid")).as(why)
                .isInstanceOf(IllegalArgumentException.class));
        assertThat(mem).isEmpty();
    }

    @Test
    @DisplayName("등록된 주소여도 주소로 읽히지 않으면(빈칸 · 줄바꿈 · 호스트 없음) 등록하지 않는다 — 세션을 끝낸 뒤에야 보낼 수 없음을 알게 되지 않는다")
    void anUnusableRegisteredAddressIsRefusedUpFront() {
        // 프로파일 검증은 주소의 앞머리(http(s)://)만 본다 — 이런 값이 프로파일에 들어갈 수 있다
        List<String> odd = List.of("https://rp.example.org/logged out", "https://rp.example.org/a\r\nSet-Cookie: x=1", "http://", "https:///no-host",
                "https://rp.example.org/ok?q=a b");
        given(clients.find("AG_ODD")).willReturn(Optional.of(client("AG_ODD", true, odd)));

        for (String uri : odd) {
            assertThatThrownBy(() -> sut.register("AG_ODD", SID, uri, "s", "cid")).as(uri).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(mem).isEmpty();
        // 글자가 낯설 뿐인 주소는 된다
        given(clients.find("AG_KO")).willReturn(Optional.of(client("AG_KO", true, List.of("https://rp.example.org/로그아웃?from=idem"))));
        assertThat(sut.register("AG_KO", SID, "https://rp.example.org/로그아웃?from=idem", "s", "cid")).contains("req=");
    }

    @Test
    @DisplayName("돌아갈 곳이 없으면 서비스를 몰라도, 꺼졌어도 등록한다 — 로그아웃은 된다. 모르는 서비스의 이름은 남기지 않는다")
    void withoutAReturnAddressAnyoneMayAsk() {
        OidcLogoutRequest nobody = sut.find(requestId(sut.register(null, null, null, null, "cid"))).orElseThrow();
        OidcLogoutRequest off = sut.find(requestId(sut.register("AG_OFF", SID, null, "ignored", "cid"))).orElseThrow();
        OidcLogoutRequest gone = sut.find(requestId(sut.register("AG_NOPE", SID, null, null, "cid"))).orElseThrow();
        OidcLogoutRequest known = sut.find(requestId(sut.register(SVC, null, null, null, "cid"))).orElseThrow();

        assertThat(List.of(nobody, off, gone)).allSatisfy(r -> {
            assertThat(r.clientId()).isNull();
            assertThat(r.returnTo()).isNull();
        });
        assertThat(nobody.sid()).isNull();
        assertThat(off.sid()).isEqualTo(SID);
        assertThat(known.clientId()).isEqualTo(SVC);
    }

    @Test
    @DisplayName("sid 의 꼴이 다르거나 state 가 너무 길면 등록하지 않는다")
    void oddSidOrLongStateIsRefused() {
        for (String sid : new String[] {"short", "sid with space 0123456789", "sid-0123456789abcdef' OR '1'='1", "s".repeat(129), "sid-0123456789abcdef\n"}) {
            assertThatThrownBy(() -> sut.register(SVC, sid, AFTER, null, "cid")).as(sid).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> sut.register(SVC, SID, AFTER, "s".repeat(513), "cid")).isInstanceOf(IllegalArgumentException.class);
        assertThat(mem).isEmpty();

        assertThat(sut.register(SVC, SID, AFTER, "s".repeat(512), "cid")).contains("req=");
    }

    @Test
    @DisplayName("요청은 읽기만 할 수도 있고(확인 화면), 꺼내면 한 번뿐이다(답). 모르는 id · 이상한 id 는 없는 것이다")
    void takenOnce() {
        String id = requestId(sut.register(SVC, SID, AFTER, null, "cid"));

        assertThat(sut.find(id)).isPresent();
        assertThat(sut.find(id)).as("읽기는 지우지 않는다").isPresent();
        assertThat(sut.take(id)).isPresent();
        assertThat(sut.take(id)).as("두 번째는 없다").isEmpty();
        assertThat(sut.find(id)).isEmpty();

        for (String odd : new String[] {null, "", " ", "nope", "x".repeat(65)}) {
            assertThat(sut.find(odd)).as(String.valueOf(odd)).isEmpty();
            assertThat(sut.take(odd)).as(String.valueOf(odd)).isEmpty();
        }
    }

    @Test
    @DisplayName("확인 화면을 본 세션을 적어 둔다 — 답은 그 세션에서 온 것만 받는다. 저장소에는 세션 id 가 아니라 해시가 남고, 이미 꺼내 간 요청은 되살아나지 않는다")
    void rememberWhoWasAsked() {
        String id = requestId(sut.register(SVC, null, AFTER, null, "cid"));
        OidcLogoutRequest fresh = sut.find(id).orElseThrow();
        assertThat(fresh.askedOf()).isNull();
        assertThat(sut.wasAskedOf(fresh, "fe-session-1")).as("묻지 않은 요청에는 누구도 답하지 못한다").isFalse();

        sut.asked(fresh, "fe-session-1");

        OidcLogoutRequest asked = sut.find(id).orElseThrow();
        assertThat(sut.wasAskedOf(asked, "fe-session-1")).isTrue();
        assertThat(sut.wasAskedOf(asked, "fe-session-2")).as("다른 세션").isFalse();
        assertThat(sut.wasAskedOf(asked, null)).isFalse();
        assertThat(mem.get("idem:oidc:logout:" + id)).doesNotContain("fe-session-1");
        assertThat(asked.returnTo()).isEqualTo(fresh.returnTo());
        assertThat(asked.clientId()).isEqualTo(SVC);

        // 그사이 답한(꺼내 간) 요청에 뒤늦게 적어도 되살아나지 않는다
        assertThat(sut.take(id)).isPresent();
        sut.asked(asked, "fe-session-1");
        assertThat(sut.find(id)).isEmpty();
        assertThat(mem).isEmpty();
    }

    @Test
    @DisplayName("저장된 것을 읽을 수 없으면 없는 요청이다")
    void unreadableIsAbsent() {
        mem.put("idem:oidc:logout:broken", "{not json");

        assertThat(sut.find("broken")).isEmpty();
        assertThat(sut.take("broken")).isEmpty();
    }
}
