package io.github.hipstermin.idem.gate.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.IdOAuthInput;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.gate.infrastructure.AuthResultRepository;
import io.github.hipstermin.idem.gate.infrastructure.LockRepository;
import io.github.hipstermin.idem.gate.metrics.AuthMetrics;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * AuthServiceImpl 단위 테스트 — q-sign 신뢰 루트의 핵심 비즈니스 로직 회귀 안전망
 *
 * <p>검증 범위:
 * <ul>
 *   <li>issueFromIdOAuthInput(): 비OIDC 정규화 입력 → AuthResult 발급 + Kafka publish</li>
 *   <li>findById(): 존재/부재 분기</li>
 *   <li>isLocked(): LockRepository 위임 검증</li>
 *   <li>잠금 상태 / providerVerified=false 분기</li>
 * </ul>
 *
 * <p>외부 의존 (LockRepository / AuthResultRepository / KafkaTemplate / AuthMetrics) 은
 * 모두 Mock 으로 대체하여 순수 비즈니스 로직만 검증한다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AuthServiceImpl — q-sign 신뢰 루트 단위 테스트")
class AuthServiceImplTest {

    private static final String TOPIC_AUTH_EVENTS = "idem.gate.auth.events";

    @Mock private AuthResultRepository authResultRepository;
    @Mock private LockRepository       lockRepository;
    @Mock private KafkaTemplate<String, Object> kafkaTemplate;
    @Mock private AuthMetrics          authMetrics;

    @InjectMocks
    private AuthServiceImpl authService;

    @Test
    @DisplayName("authMethod 분류 규칙 — KAKAO_OIDC → STANDARD_OIDC_KAKAO_OIDC (지운 issueFromOidc 테스트가 보던 규칙)")
    void authMethodResolvedForOidcProvider() {
        assertThat(AuthResult.resolveAuthMethod("KAKAO_OIDC")).isEqualTo("STANDARD_OIDC_KAKAO_OIDC");
    }

    // ════════════════════════════════════════════════════════════════════════
    // issueFromIdOAuthInput() — 비OIDC broker-input 경로
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("issueFromIdOAuthInput() — IdO broker-input 정규화 입력")
    class IssueFromIdOAuthInput {

        private IdOAuthInput buildInput(boolean providerVerified, String identifierHash) {
            return IdOAuthInput.builder()
                    .correlationId("cid-broker")
                    .providerCode("PASS")
                    .providerTxId("pass-tx-001")
                    .requestedAuthLevel(AuthResult.AuthLevel.L2)
                    .identifierHash(identifierHash)
                    .providerVerified(providerVerified)
                    .build();
        }

        @Test
        @DisplayName("정상 흐름: providerVerified=true → AuthResult 저장 + Kafka publish")
        void normalFlowSavesAndPublishes() {
            String identifierHash = "abcdef1234567890";
            IdOAuthInput input = buildInput(true, identifierHash);
            given(lockRepository.isLocked(identifierHash, "PASS")).willReturn(false);

            AuthResult result = authService.issueFromIdOAuthInput(input);

            assertThat(result.getCorrelationId()).isEqualTo("cid-broker");
            assertThat(result.getProviderCode()).isEqualTo("PASS");
            assertThat(result.getProviderTxId()).isEqualTo("pass-tx-001");
            assertThat(result.getIdentifierHash()).isEqualTo(identifierHash);
            assertThat(result.getAuthLevel()).isEqualTo(AuthResult.AuthLevel.L2);
            // PASS 는 OIDC 아니므로 NON_STANDARD_PASS
            assertThat(result.getAuthMethod()).isEqualTo("NON_STANDARD_PASS");

            then(authResultRepository).should().save(result);
            then(kafkaTemplate).should().send(eq(TOPIC_AUTH_EVENTS), eq(identifierHash), any());
            then(authMetrics).should().incrementAuthSuccess("PASS", "L2");
        }

        @Test
        @DisplayName("providerVerified=false 이면 IDP_RESPONSE_INVALID + failureMetric")
        void providerNotVerifiedThrows() {
            IdOAuthInput input = buildInput(false, "hash-x");

            assertThatThrownBy(() -> authService.issueFromIdOAuthInput(input))
                    .isInstanceOf(PlatformException.class)
                    .extracting("errorCode")
                    .isEqualTo(PlatformErrorCode.IDP_RESPONSE_INVALID);

            then(authMetrics).should()
                    .incrementAuthFailure("PASS", AuthMetrics.REASON_INVALID_RESPONSE);
            then(authResultRepository).shouldHaveNoInteractions();
            then(kafkaTemplate).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("identifierHash 기반 잠금이면 QS_AUTH_LOCKED 예외 + 저장 미실행")
        void lockedByIdentifierHashThrows() {
            String identifierHash = "locked-hash";
            IdOAuthInput input = buildInput(true, identifierHash);
            given(lockRepository.isLocked(identifierHash, "PASS")).willReturn(true);

            assertThatThrownBy(() -> authService.issueFromIdOAuthInput(input))
                    .isInstanceOf(PlatformException.class)
                    .extracting("errorCode")
                    .isEqualTo(PlatformErrorCode.QS_AUTH_LOCKED);

            then(authMetrics).should().incrementAuthLocked("PASS");
            then(authResultRepository).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("[D3] providerVerified=false 이면 (identifierHash, provider) 실패 카운터가 오른다")
        void providerNotVerifiedIncrementsLockCounter() {
            IdOAuthInput input = buildInput(false, "hash-x");
            assertThatThrownBy(() -> authService.issueFromIdOAuthInput(input)).isInstanceOf(PlatformException.class);
            then(lockRepository).should().incrementAttempt("hash-x", "PASS");
            then(lockRepository).should(never()).unlock(anyString(), anyString());
        }

        @Test
        @DisplayName("[D3] 성공하면 실패 카운터를 초기화(unlock)한다")
        void successResetsLockCounter() {
            IdOAuthInput input = buildInput(true, "hash-ok");
            given(lockRepository.isLocked("hash-ok", "PASS")).willReturn(false);
            authService.issueFromIdOAuthInput(input);
            then(lockRepository).should().unlock("hash-ok", "PASS");
            then(lockRepository).should(never()).incrementAttempt(anyString(), anyString());
        }

        @Test
        @DisplayName("[D3] 잠금 검사는 검증 결과보다 먼저 — 잠긴 식별자는 providerVerified 와 무관하게 QS_AUTH_LOCKED")
        void lockCheckedBeforeVerification() {
            IdOAuthInput input = buildInput(false, "locked-hash");
            given(lockRepository.isLocked("locked-hash", "PASS")).willReturn(true);
            assertThatThrownBy(() -> authService.issueFromIdOAuthInput(input))
                    .isInstanceOf(PlatformException.class)
                    .extracting("errorCode").isEqualTo(PlatformErrorCode.QS_AUTH_LOCKED);
            then(lockRepository).should(never()).incrementAttempt(anyString(), anyString());
        }

        @Test
        @DisplayName("Kafka publish 시 partition key 가 identifierHash 와 동일해야 한다")
        void kafkaPartitionKeyIsIdentifierHash() {
            String identifierHash = "partition-key-hash";
            IdOAuthInput input = buildInput(true, identifierHash);
            given(lockRepository.isLocked(identifierHash, "PASS")).willReturn(false);

            authService.issueFromIdOAuthInput(input);

            ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
            then(kafkaTemplate).should().send(
                    eq(TOPIC_AUTH_EVENTS), keyCaptor.capture(), any());
            assertThat(keyCaptor.getValue()).isEqualTo(identifierHash);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // findById() / isLocked()
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("findById() / isLocked()")
    class QueryMethods {

        @Test
        @DisplayName("findById() 존재하면 AuthResult 반환")
        void findByIdExisting() {
            AuthResult stored = AuthResult.builder()
                    .authResultId("ar-001")
                    .correlationId("cid-find")
                    .build();
            given(authResultRepository.findById("ar-001")).willReturn(Optional.of(stored));

            AuthResult result = authService.findById("ar-001", "cid-find");

            assertThat(result).isSameAs(stored);
        }

        @Test
        @DisplayName("findById() 부재이면 QS_AUTH_FAILED 예외")
        void findByIdMissing() {
            given(authResultRepository.findById("missing")).willReturn(Optional.empty());

            assertThatThrownBy(() -> authService.findById("missing", "cid-find"))
                    .isInstanceOf(PlatformException.class)
                    .extracting("errorCode")
                    .isEqualTo(PlatformErrorCode.QS_AUTH_FAILED);
        }

        @Test
        @DisplayName("isLocked() 는 LockRepository 위임")
        void isLockedDelegates() {
            given(lockRepository.isLocked("h1", "p1")).willReturn(true);
            given(lockRepository.isLocked("h2", "p2")).willReturn(false);

            assertThat(authService.isLocked("h1", "p1")).isTrue();
            assertThat(authService.isLocked("h2", "p2")).isFalse();
        }
    }
}
