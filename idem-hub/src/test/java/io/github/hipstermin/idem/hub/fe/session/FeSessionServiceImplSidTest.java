package io.github.hipstermin.idem.hub.fe.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("FeSessionServiceImpl — sid · 인증 수단 · 인증 시각 (2.0 PR-2.0-2d-2)")
class FeSessionServiceImplSidTest {

    private final FakeRedis redis = new FakeRedis();
    private FeSessionServiceImpl sut;

    @BeforeEach
    void setUp() {
        sut = new FeSessionServiceImpl(redis.template(), event -> { });
        ReflectionTestUtils.setField(sut, "slidingTtlMinutes", 30L);
        ReflectionTestUtils.setField(sut, "absoluteTimeoutMinutes", 480L);
    }

    @Test
    @DisplayName("만들 때 sid 가 붙는다 — 쿠키 값과 다른 값이고, sid 로 세션을 찾을 수 있다")
    void createAssignsASid() {
        Instant before = Instant.now();
        FeSession created = sut.create("u1", "ar-1", "L2", null, null, null, "MOCK");

        assertThat(created.getSid()).isNotBlank().isNotEqualTo(created.getFeSessionId()).hasSizeGreaterThanOrEqualTo(32);
        assertThat(created.getProviderCode()).isEqualTo("MOCK");
        assertThat(created.getAuthTime()).isBetween(before, Instant.now());
        assertThat(sut.findBySid(created.getSid())).map(FeSession::getFeSessionId).contains(created.getFeSessionId());
        assertThat(sut.create("u1", "ar-2", "L2", null, null, null, "MOCK").getSid()).as("세션마다 다른 sid").isNotEqualTo(created.getSid());
    }

    @Test
    @DisplayName("인증 수단을 모르는 길(종전 create)로 만든 세션에도 sid 와 인증 시각은 있다 — 인증 수단만 비어 있다")
    void legacyCreateStillGetsASid() {
        FeSession created = sut.create("u1", "ar-1", "L1", null);

        assertThat(created.getSid()).isNotBlank();
        assertThat(created.getAuthTime()).isNotNull();
        assertThat(created.getProviderCode()).isNull();
    }

    @Test
    @DisplayName("없는 sid · 빈 sid 로는 찾아지지 않는다")
    void unknownSid() {
        sut.create("u1", "ar-1", "L1", null, null, null, "MOCK");

        assertThat(sut.findBySid("no-such-sid")).isEmpty();
        assertThat(sut.findBySid("")).isEmpty();
        assertThat(sut.findBySid(null)).isEmpty();
    }

    @Test
    @DisplayName("갱신 · 정책 적용 · 안내 플래그를 지나도 sid · 인증 수단 · 인증 시각이 그대로다")
    void fieldsSurviveEveryRewrite() throws Exception {
        FeSession created = sut.create("u1", "ar-1", "L2", "https://portal.example.org/back", "kc-sub", "kc-sid", "MOCK");

        FeSession refreshed = sut.refresh(created.getFeSessionId());
        FeSessionFieldsTest.assertSameFields(refreshed, created, "lastActivityAt");

        FeSession tightened = sut.applySessionPolicy(created.getFeSessionId(), 10, 60, null).orElseThrow();
        FeSessionFieldsTest.assertSameFields(tightened, refreshed, "absoluteExpiresAt");

        sut.markAdvisoryFlag("u1", "test");
        FeSession flagged = sut.findById(created.getFeSessionId()).orElseThrow();
        FeSessionFieldsTest.assertSameFields(flagged, tightened, "advisoryFlag");
        assertThat(flagged.isAdvisoryFlag()).isTrue();
        assertThat(sut.findBySid(created.getSid())).as("다시 써도 sid 로 찾아진다").isPresent();
    }

    @Test
    @DisplayName("재인증: 인증 시각 · 수준 · 수단이 새 것이 되고 sid 와 만료는 그대로다")
    void reauthenticationKeepsTheSession() throws Exception {
        FeSession created = sut.create("u1", "ar-1", "L1", null, null, null, "MOCK");

        FeSession again = sut.reauthenticated(created.getFeSessionId(), "ar-2", "L2", "LOCAL_PASSWORD").orElseThrow();

        assertThat(again.getSid()).isEqualTo(created.getSid());
        assertThat(again.getAuthTime()).isAfterOrEqualTo(created.getAuthTime());
        assertThat(again.getAuthLevel()).isEqualTo("L2");
        assertThat(again.getProviderCode()).isEqualTo("LOCAL_PASSWORD");
        assertThat(again.getAuthResultId()).isEqualTo("ar-2");
        FeSessionFieldsTest.assertSameFields(again, created, "authTime", "authLevel", "providerCode", "authResultId", "lastActivityAt");
        FeSessionFieldsTest.assertSameFields(sut.findById(created.getFeSessionId()).orElseThrow(), again);
        assertThat(redis.ttls.get("idem:fe:session:" + created.getFeSessionId())).as("유휴 TTL 은 다시 30분").isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    @DisplayName("재인증: 끝난 세션은 되살아나지 않는다")
    void reauthenticationDoesNotReviveADeadSession() {
        FeSession created = sut.create("u1", "ar-1", "L1", null, null, null, "MOCK");
        sut.expire(created.getFeSessionId());

        assertThat(sut.reauthenticated(created.getFeSessionId(), "ar-2", "L2", "MOCK")).isEmpty();
        assertThat(sut.findById(created.getFeSessionId())).isEmpty();
    }

    @Test
    @DisplayName("세션이 끝나면 sid 로도 찾아지지 않는다 — 만료 · 사용자 일괄 무효화 · 유휴로 사라진 값")
    void deadSessionsAreNotFoundBySid() {
        FeSession expired = sut.create("u1", "ar-1", "L1", null, null, null, "MOCK");
        sut.expire(expired.getFeSessionId());
        assertThat(sut.findBySid(expired.getSid())).isEmpty();
        assertThat(redis.values).as("sid 인덱스도 지워진다").doesNotContainKey("idem:fe:sid:" + expired.getSid());

        FeSession invalidated = sut.create("u2", "ar-2", "L1", null, null, null, "MOCK");
        sut.invalidateByQimUserId("u2", "test");
        assertThat(sut.findBySid(invalidated.getSid())).isEmpty();
        assertThat(redis.values).doesNotContainKey("idem:fe:sid:" + invalidated.getSid());

        FeSession idledOut = sut.create("u3", "ar-3", "L1", null, null, null, "MOCK");
        redis.values.remove("idem:fe:session:" + idledOut.getFeSessionId());      // 유휴 TTL 로 값만 사라졌다(인덱스는 남는다)
        assertThat(sut.findBySid(idledOut.getSid())).isEmpty();
    }

    @Test
    @DisplayName("sid 인덱스가 다른 세션을 가리켜도 그 세션을 내주지 않는다 — 값의 sid 를 다시 본다")
    void indexAloneIsNotTrusted() {
        FeSession a = sut.create("u1", "ar-1", "L1", null, null, null, "MOCK");
        FeSession b = sut.create("u2", "ar-2", "L1", null, null, null, "MOCK");
        redis.values.put("idem:fe:sid:" + a.getSid(), redis.values.get("idem:fe:sid:" + b.getSid()));   // 인덱스가 엉켰다

        assertThat(sut.findBySid(a.getSid())).isEmpty();
    }
}
