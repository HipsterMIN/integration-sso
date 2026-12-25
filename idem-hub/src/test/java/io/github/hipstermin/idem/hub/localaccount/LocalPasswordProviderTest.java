package io.github.hipstermin.idem.hub.localaccount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.common.spi.identity.IdentityVerificationException;
import io.github.hipstermin.idem.common.spi.identity.VerificationCallback;
import io.github.hipstermin.idem.common.spi.identity.VerificationRequest;
import io.github.hipstermin.idem.common.spi.identity.VerificationStart;
import io.github.hipstermin.idem.common.spi.identity.VerifiedIdentity;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("인증 수단 LOCAL_PASSWORD — hub 의 로그인 화면으로 보내고, 끝난 로그인을 표준 결과로 낸다(동일인 판정 키 = 계정 ID)")
class LocalPasswordProviderTest {

    static final String RETURN = "https://hub.example/api/v1/handoff/login/continue?req=r1";

    @Mock LocalLoginService logins;

    LocalPasswordProvider provider() {
        return new LocalPasswordProvider(logins, "https://hub.example/");
    }

    @Test
    @DisplayName("시작 — 로그인 프런트 아래의 화면으로 보낸다. 서비스가 L2 이상을 청했으면 2단계까지 가는 로그인을 연다")
    void initiateSendsTheBrowserToTheLoginPage() {
        given(logins.start(RETURN, false)).willReturn("lp-one");
        given(logins.start(RETURN, true)).willReturn("lp-two");

        VerificationStart start = provider().initiate(new VerificationRequest("cid", RETURN, Map.of()));

        assertThat(start.providerCode()).isEqualTo("LOCAL_PASSWORD");
        assertThat(start.txId()).isEqualTo("lp-one");
        assertThat(start.redirectUrl()).isEqualTo("https://hub.example/api/v1/handoff/login/local?tx=lp-one");
        assertThat(provider().initiate(new VerificationRequest("cid", RETURN, Map.of("requestedLevel", "L1"))).txId()).isEqualTo("lp-one");
        assertThat(provider().initiate(new VerificationRequest("cid", RETURN, Map.of("requestedLevel", "nonsense"))).txId()).isEqualTo("lp-one");
        assertThat(provider().initiate(new VerificationRequest("cid", RETURN, Map.of("requestedLevel", "L2"))).txId()).isEqualTo("lp-two");
        assertThat(provider().initiate(new VerificationRequest("cid", RETURN, Map.of("requestedLevel", "L3"))).txId()).isEqualTo("lp-two");
        assertThat(provider().code()).isEqualTo("LOCAL_PASSWORD");
        assertThat(provider().level()).as("낼 수 있는 가장 높은 수준").isEqualTo(AuthResult.AuthLevel.L2);
    }

    @Test
    @DisplayName("돌아갈 주소 없이는 시작하지 않는다 — 화면으로만 하는 로그인이다")
    void initiateNeedsAReturnUrl() {
        for (String missing : new String[] {null, "", " "}) {
            assertThatThrownBy(() -> provider().initiate(new VerificationRequest("cid", missing, Map.of())))
                    .isInstanceOf(IdentityVerificationException.class).extracting("reasonCode").isEqualTo("RETURN_URL_REQUIRED");
        }
        verify(logins, never()).start(any(), anyBoolean());
    }

    @Test
    @DisplayName("돌아갈 주소는 hub 로그인 프런트의 continue 만 받는다 — 남의 주소를 받으면 hub 의 화면에서 인증한 이용자를 1회용 값과 함께 밖으로 보내게 된다")
    void initiateOnlyReturnsToTheLoginFront() {
        for (String elsewhere : new String[] {"https://evil.example/collect", "https://hub.example.evil.test/api/v1/handoff/login/continue?req=r1",
                "https://hub.example/api/v1/other?req=r1", "http://hub.example/api/v1/handoff/login/continue?req=r1", "//hub.example/api/v1/handoff/login/continue?req=r1",
                "https://hub.example/api/v1/handoff/login/continue?req=r1#"}) {       // 조각 — 1회용 값이 조각 뒤에 붙어 서버로 오지 않는다(2.0 fix-8)
            assertThatThrownBy(() -> provider().initiate(new VerificationRequest("cid", elsewhere, Map.of()))).as(elsewhere)
                    .isInstanceOf(IdentityVerificationException.class).extracting("reasonCode").isEqualTo("RETURN_URL_NOT_ALLOWED");
        }
        verify(logins, never()).start(any(), anyBoolean());
    }

    @Test
    @DisplayName("완료 — 1회용 값을 댄 끝난 로그인만 결과가 된다: 동일인 판정 키는 계정 ID, 스킴은 EXTERNAL_SUB, 수준은 그 로그인이 지난 데까지")
    void completeTurnsAFinishedLoginIntoAnIdentity() {
        Instant at = Instant.parse("2026-12-09T01:00:00Z");
        given(logins.finish("lp-one", "proof-1")).willReturn(Optional.of(new LocalLoginService.Verified("acc-1", "김민수", AuthResult.AuthLevel.L2, at)));

        VerifiedIdentity identity = provider().complete(new VerificationCallback("LOCAL_PASSWORD", "lp-one", "cid", Map.of("lp", "proof-1", "req", "r1")));

        assertThat(identity.providerCode()).isEqualTo("LOCAL_PASSWORD");
        assertThat(identity.txId()).isEqualTo("lp-one");
        assertThat(identity.subjectKey()).isEqualTo("acc-1");
        assertThat(identity.subjectScheme()).isEqualTo(SubjectScheme.EXTERNAL_SUB);
        assertThat(identity.name()).isEqualTo("김민수");
        assertThat(identity.level()).isEqualTo(AuthResult.AuthLevel.L2);
        assertThat(identity.verifiedAt()).isEqualTo(at);
        assertThat(identity.phone()).isNull();
        assertThat(identity.attributes()).isEmpty();

        given(logins.finish(anyString(), any())).willReturn(Optional.empty());
        assertThatThrownBy(() -> provider().complete(new VerificationCallback("LOCAL_PASSWORD", "lp-one", "cid", Map.of())))
                .isInstanceOf(IdentityVerificationException.class).extracting("reasonCode").isEqualTo("NOT_VERIFIED");
    }
}
