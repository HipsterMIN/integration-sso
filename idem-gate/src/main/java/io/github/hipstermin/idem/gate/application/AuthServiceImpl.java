package io.github.hipstermin.idem.gate.application;

import io.github.hipstermin.idem.common.domain.AuthResult;
import io.github.hipstermin.idem.common.domain.IdOAuthInput;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.event.AuthEvent;
import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.gate.infrastructure.AuthResultRepository;
import io.github.hipstermin.idem.gate.infrastructure.LockRepository;
import io.github.hipstermin.idem.gate.metrics.AuthMetrics;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Q-Sign AuthService 구현체
 * 설계서 9.3 / 9.5 / 9.6절 참조
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final String TOPIC_AUTH_EVENTS = "idem.gate.auth.events";
    private static final String SOURCE_SYSTEM     = "idem-gate";

    private final AuthResultRepository authResultRepository;
    private final LockRepository       lockRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final AuthMetrics authMetrics;

    @Override
    @Transactional
    public AuthResult issueFromIdOAuthInput(IdOAuthInput input) {
        log.info("[Q-Sign] IdOAuthInput 수신 correlationId={} provider={}",
                input.getCorrelationId(), input.getProviderCode());

        // 흐름 B (NonOidc broker-input) — PASS, GPKI 등 비OIDC 인증 정규화 입력
        // internalSignature 는 X-Internal-Sig 헤더로 수신 (AuthController 에서 검증)
        // identifierHash 는 ido NonOidcBroker 가 CI 기반으로 계산하여 전달

        if (lockRepository.isLocked(input.getIdentifierHash(), input.getProviderCode())) {
            authMetrics.incrementAuthLocked(input.getProviderCode());
            throw new PlatformException(PlatformErrorCode.QS_AUTH_LOCKED, input.getCorrelationId());
        }

        if (!input.isProviderVerified()) {
            // D3: 검증 실패를 센다 — 임계치(5)에 닿으면 LockRepository 가 잠근다. 종전엔 카운터를 올리는 호출자가 없었다
            if (input.getIdentifierHash() != null && !input.getIdentifierHash().isBlank()) {
                lockRepository.incrementAttempt(input.getIdentifierHash(), input.getProviderCode());
            }
            authMetrics.incrementAuthFailure(input.getProviderCode(), AuthMetrics.REASON_INVALID_RESPONSE);
            throw new PlatformException(PlatformErrorCode.IDP_RESPONSE_INVALID, input.getCorrelationId());
        }

        long startMs = System.currentTimeMillis();
        String authLevelTag = input.getRequestedAuthLevel() != null
                ? input.getRequestedAuthLevel().name() : "UNKNOWN";

        AuthResult result = AuthResult.builder()
                .authResultId(UuidV7.generate())
                .correlationId(input.getCorrelationId())
                .authLevel(input.getRequestedAuthLevel())
                .providerCode(input.getProviderCode())
                .authMethod(AuthResult.resolveAuthMethod(input.getProviderCode()))
                .providerTxId(input.getProviderTxId())
                .identifierHash(input.getIdentifierHash())
                .authenticatedAt(Instant.now())
                .verificationResult(AuthResult.VerificationResult.SUCCESS)
                .build();

        authResultRepository.save(result);
        publishAuthEvent(result, AuthEvent.TYPE_AUTH_COMPLETED);
        lockRepository.unlock(input.getIdentifierHash(), input.getProviderCode());   // D3: 성공 시 실패 카운터 초기화

        authMetrics.incrementAuthSuccess(input.getProviderCode(), authLevelTag);
        authMetrics.recordAuthDuration(input.getProviderCode(), authLevelTag, System.currentTimeMillis() - startMs);

        log.info("[Q-Sign] IdOAuthInput 기반 인증 결과 발급 authResultId={}", result.getAuthResultId());
        return result;
    }

    @Override
    public AuthResult findById(String authResultId, String correlationId) {
        return authResultRepository.findById(authResultId)
                .orElseThrow(() -> new PlatformException(
                        PlatformErrorCode.QS_AUTH_FAILED, correlationId,
                        "AuthResult not found: " + authResultId));
    }

    @Override
    public boolean isLocked(String identifierHash, String providerCode) {
        return lockRepository.isLocked(identifierHash, providerCode);
    }

    // ── 내부 유틸 ────────────────────────────────────────────────────────────

    private void publishAuthEvent(AuthResult result, String eventType) {
        AuthEvent event = new AuthEvent(
                eventType, SOURCE_SYSTEM,
                result.getCorrelationId(), result.getIdentifierHash(), 1L,
                result.getAuthResultId(), result.getAuthLevel(),
                result.getProviderCode(), result.getProviderTxId(),
                result.getVerificationResult()
        );
        kafkaTemplate.send(TOPIC_AUTH_EVENTS, result.getIdentifierHash(), event);
    }
}
