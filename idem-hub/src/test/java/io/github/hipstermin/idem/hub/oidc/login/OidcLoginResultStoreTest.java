package io.github.hipstermin.idem.hub.oidc.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
@DisplayName("OidcLoginResultStore — 로그인 결과는 1회용 코드에 묶여 한 번만 나간다 (2.0 PR-2.0-2d-2)")
class OidcLoginResultStoreTest {

    private static final String TX = "tx-0123456789abcdefghij";

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    private final Map<String, String> mem = new HashMap<>();
    private OidcLoginResultStore sut;

    @BeforeEach
    void setUp() {
        given(redis.opsForValue()).willReturn(values);
        org.mockito.Mockito.lenient().doAnswer(inv -> mem.put(inv.getArgument(0), inv.getArgument(1)))
                .when(values).set(anyString(), anyString(), any(Duration.class));
        org.mockito.Mockito.lenient().when(values.getAndDelete(anyString())).thenAnswer(inv -> mem.remove(inv.<String>getArgument(0)));
        sut = new OidcLoginResultStore(redis);
    }

    private static OidcLoginOutcome success() {
        return OidcLoginOutcome.success(TX, new OidcLoginOutcome.Login("qim-1", "di-ag1", "AG1", "L2", "MOCK",
                Instant.parse("2026-12-05T01:02:03Z"), "sid-1"));
    }

    @Test
    @DisplayName("넣으면 코드가 나오고, 그 코드로 한 번만 꺼낸다")
    void oneTime() {
        String code = sut.put(success());

        assertThat(code).hasSizeGreaterThanOrEqualTo(43);
        assertThat(sut.take(TX, code)).contains(success());
        assertThat(sut.take(TX, code)).as("두 번째는 없다").isEmpty();
    }

    @Test
    @DisplayName("저장소에는 코드가 아니라 그 해시가 열쇠로 남고, 60초만 산다")
    void storedUnderTheHashOfTheCode() {
        String code = sut.put(success());

        assertThat(mem).hasSize(1);
        String key = mem.keySet().iterator().next();
        assertThat(key).startsWith("idem:oidc:login-result:").doesNotContain(code);
        verify(values).set(eq(key), anyString(), eq(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("거절도 결과다 — 오류와 설명이 그대로 돌아온다")
    void errorsAreOutcomesToo() {
        String code = sut.put(OidcLoginOutcome.error(TX, "access_denied", "E-HUB-120 할당되지 않은 사용자"));

        OidcLoginOutcome outcome = sut.take(TX, code).orElseThrow();

        assertThat(outcome.login()).isNull();
        assertThat(outcome.error()).isEqualTo("access_denied");
        assertThat(outcome.errorDescription()).isEqualTo("E-HUB-120 할당되지 않은 사용자");
    }

    @Test
    @DisplayName("다른 왕복(tx)의 코드를 끼워 넣으면 주지 않는다 — 그 코드는 그 자리에서 버려진다")
    void wrongTxBurnsTheCode() {
        String code = sut.put(success());

        assertThat(sut.take("tx-another-0123456789abc", code)).isEmpty();
        assertThat(sut.take(TX, code)).as("진짜 주인도 더는 쓸 수 없다 — 코드가 새어 나갔다는 뜻이다").isEmpty();
    }

    @Test
    @DisplayName("모르는 코드 · 빈 값 · 터무니없이 긴 값은 저장소에 묻지도 않는다")
    void unknownOrMalformed() {
        assertThat(sut.take(TX, "no-such-code")).isEmpty();
        assertThat(sut.take(TX, null)).isEmpty();
        assertThat(sut.take(TX, " ")).isEmpty();
        assertThat(sut.take(null, "code")).isEmpty();
        assertThat(sut.take(TX, "x".repeat(129))).isEmpty();
        verify(values, never()).getAndDelete(org.mockito.ArgumentMatchers.contains("x".repeat(40)));
    }

    @Test
    @DisplayName("저장된 값이 깨져 있으면 결과 없음으로 답한다(예외가 아니다)")
    void corruptedValue() {
        String code = sut.put(success());
        mem.replaceAll((k, v) -> "{not json");

        assertThat(sut.take(TX, code)).isEmpty();
    }
}
