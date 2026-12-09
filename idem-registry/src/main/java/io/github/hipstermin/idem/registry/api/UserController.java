package io.github.hipstermin.idem.registry.api;

import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.registry.api.dto.*;
import io.github.hipstermin.idem.registry.crypto.CiCryptoService;
import io.github.hipstermin.idem.registry.identity.DiGenerationService;
import io.github.hipstermin.idem.registry.infrastructure.jpa.entity.UserProfileJpaEntity;
import io.github.hipstermin.idem.registry.infrastructure.jpa.repository.QimUserJpaRepository;
import io.github.hipstermin.idem.registry.outbox.OutboxService;
import io.github.hipstermin.idem.registry.user.UserRegistrationService;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Q-IM 사용자 내부 API 컨트롤러
 * — IdO 가 직접 호출하는 내부 전용 엔드포인트
 *
 * <p>보안: X-Internal-Api-Key 헤더 검증 (InternalApiKeyInterceptor)
 *
 * <p>소셜 계정용 엔드포인트({@code find-by-social-sub} · {@code register-social})는 2.0 PR-2.0-3a 에서 없어졌다 —
 * 부르던 Keycloak 중계 로그인이 없어졌다.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/internal/users")
@RequiredArgsConstructor
public class UserController {

    private final UserRegistrationService userRegistrationService;
    private final QimUserJpaRepository    userRepository;
    private final DiGenerationService     diGenerationService;
    private final OutboxService           outboxService;
    private final CiCryptoService         ciCryptoService;

    // ── 기존 CRUD API ─────────────────────────────────────────────────────────

    /**
     * 사용자 등록 또는 기존 사용자 반환 (Upsert)
     * POST /api/v1/internal/users
     */
    @PostMapping
    public ResponseEntity<UserResponse> registerOrGet(
            @RequestHeader(value = "X-Internal-Api-Key", required = false) String apiKey,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestBody UserRegisterRequest request) {

        log.info("[UserCtrl] 사용자 등록/조회 요청: correlationId={}", correlationId);
        UserResponse response = userRegistrationService.registerOrGet(request);
        HttpStatus status = response.isNew() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(response);
    }

    /**
     * S4: 스킴 중립 사용자 등록 (Upsert) — hub {@code QimClient.registerSubject} 의 대응 엔드포인트.
     * POST /api/v1/internal/users/register-subject
     * body: { scheme, subjectKey, identifierHash?, providerCode, authResultId?, authLevel?, rawName?, rawMobile?,
     *         birthYear?, gender?, nationalityType?, correlationId? }
     * 본문 형식은 {@link UserRegisterRequest} 와 같다 — {@code POST /api/v1/internal/users} 와 처리도 같다.
     */
    @PostMapping("/register-subject")
    public ResponseEntity<UserResponse> registerSubject(
            @RequestHeader(value = "X-Internal-Api-Key", required = false) String apiKey,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @RequestBody UserRegisterRequest request) {

        log.info("[UserCtrl] register-subject: scheme={} provider={} correlationId={}",
                request.getScheme(), request.getProviderCode(), correlationId);
        UserResponse response = userRegistrationService.registerOrGet(request);
        HttpStatus status = response.isNew() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(response);
    }

    /**
     * S4: 주체 키 조회 — 기관향 식별자로 EMAIL/PHONE/EXTERNAL_SUB 를 고른 기관의 Handoff 가 부른다.
     * GET /api/v1/internal/users/{qimUserId}/subject?scheme=EMAIL
     *
     * <ul>
     *   <li>400 — 기관향으로 고를 수 없는 스킴(CI 등) 또는 모르는 스킴. CI 평문은 registry 밖으로 나가지 않는다</li>
     *   <li>404 — 사용자가 없거나 그 스킴으로 등록되지 않았다 (hub 는 GUEST 로 본다)</li>
     *   <li>200 — { qimUserId, scheme, subjectKey }</li>
     * </ul>
     */
    @GetMapping("/{qimUserId}/subject")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> getSubjectKey(
            @PathVariable String qimUserId,
            @RequestParam String scheme,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId) {

        var parsed = SubjectScheme.parse(scheme);
        if (parsed.isEmpty() || !parsed.get().isRegistryKey() || !parsed.get().isTenantSelectable()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "SUBJECT_SCHEME_NOT_SELECTABLE",
                    "message", "기관향으로 조회할 수 없는 스킴입니다: " + scheme));
        }
        SubjectScheme wanted = parsed.get();
        return userRepository.findById(qimUserId)
                .<ResponseEntity<Map<String, Object>>>map(u -> {
                    UserProfileJpaEntity profile = u.getProfile();
                    if (profile == null || profile.getSubjectKey() == null
                            || !wanted.name().equals(profile.getSubjectScheme())) {
                        log.info("[UserCtrl] 주체 키 없음(스킴 불일치): qimUserId={} wanted={} actual={} cid={}",
                                qimUserId, wanted, profile != null ? profile.getSubjectScheme() : null, correlationId);
                        return ResponseEntity.notFound().build();
                    }
                    String key = ciCryptoService.isEncrypted(profile.getSubjectKey())
                            ? ciCryptoService.decrypt(profile.getSubjectKey()) : profile.getSubjectKey();
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("qimUserId", qimUserId);
                    body.put("scheme", wanted.name());
                    body.put("subjectKey", key);
                    return ResponseEntity.ok(body);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 사용자 조회 by qimUserId
     * GET /api/v1/internal/users/{qimUserId}
     */
    @GetMapping("/{qimUserId}")
    @Transactional(readOnly = true)
    public ResponseEntity<UserResponse> getUser(
            @PathVariable String qimUserId,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId) {

        return userRepository.findById(qimUserId)
                .map(u -> {
                    String nameMasked   = u.getProfile() != null ? u.getProfile().getNameMasked() : null;
                    String mobileMasked = u.getProfile() != null ? u.getProfile().getMobileMasked() : null;
                    String nationality  = u.getProfile() != null ? u.getProfile().getNationalityType() : null;
                    Short  birthYear    = u.getProfile() != null ? u.getProfile().getBirthYear() : null;
                    String gender       = u.getProfile() != null ? u.getProfile().getGender() : null;
                    String scheme       = u.getProfile() != null ? u.getProfile().getSubjectScheme() : null;
                    return ResponseEntity.ok(UserResponse.builder()
                            .qimUserId(u.getQimUserId())
                            .status(u.getStatus())
                            .nameMasked(nameMasked)
                            .mobileMasked(mobileMasked)
                            .nationalityType(nationality)
                            .birthYear(birthYear)
                            .gender(gender)
                            .subjectScheme(scheme)
                            .tenantCode(u.getTenantCode())
                            .isNew(false)
                            .createdAt(u.getCreatedAt())
                            .updatedAt(u.getUpdatedAt())
                            .build());
                })
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * identifierHash 기반 사용자 조회
     * GET /api/v1/internal/users/by-hash?identifierHash=
     */
    @GetMapping("/by-hash")
    @Transactional(readOnly = true)
    public ResponseEntity<UserResponse> getUserByHash(
            @RequestParam String identifierHash,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId) {

        return userRepository.findByIdentifierHash(identifierHash)
                .map(u -> ResponseEntity.ok(UserResponse.builder()
                        .qimUserId(u.getQimUserId())
                        .status(u.getStatus())
                        .isNew(false)
                        .createdAt(u.getCreatedAt())
                        .updatedAt(u.getUpdatedAt())
                        .build()))
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 사용자 상태 변경
     * PATCH /api/v1/internal/users/{qimUserId}/status
     */
    @PatchMapping("/{qimUserId}/status")
    public ResponseEntity<Map<String, String>> updateStatus(
            @PathVariable String qimUserId,
            @RequestBody UserStatusUpdateRequest request) {

        userRegistrationService.updateStatus(
                qimUserId, request.getNewStatus(), request.getChangedBy(), request.getReason());
        return ResponseEntity.ok(Map.of("qimUserId", qimUserId, "status", request.getNewStatus()));
    }

    /**
     * 사용자 탈퇴 (PII 즉시 삭제)
     * DELETE /api/v1/internal/users/{qimUserId}
     */
    @DeleteMapping("/{qimUserId}")
    public ResponseEntity<Void> withdraw(
            @PathVariable String qimUserId,
            @RequestParam(defaultValue = "USER_REQUEST") String reason) {

        userRegistrationService.withdraw(qimUserId, reason);
        return ResponseEntity.noContent().build();
    }

    /**
     * 기관별 DI 조회/생성
     * GET /api/v1/internal/users/{qimUserId}/di?agencyCode=
     */
    @GetMapping("/{qimUserId}/di")
    @Transactional
    public ResponseEntity<DiResponse> getDi(
            @PathVariable String qimUserId,
            @RequestParam String agencyCode) {

        return userRepository.findById(qimUserId)
                .map(u -> {
                    UserProfileJpaEntity profile = u.getProfile();
                    String currentDiMap = profile != null ? profile.getDiMap() : null;
                    boolean alreadyExists = diGenerationService.parseDiMap(currentDiMap).containsKey(agencyCode);

                    String di = diGenerationService.getOrCreateDi(qimUserId, agencyCode, currentDiMap);

                    if (!alreadyExists && profile != null) {
                        String updatedDiMap = diGenerationService.addDiToMap(currentDiMap, agencyCode, di);
                        profile.setDiMap(updatedDiMap);
                    }

                    return ResponseEntity.ok(DiResponse.builder()
                            .qimUserId(qimUserId)
                            .agencyCode(agencyCode)
                            .di(di)
                            .isNew(!alreadyExists)
                            .build());
                })
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * 사용자 상태 조회 (IdO 캐시 미스 시 직접 조회)
     * GET /api/v1/internal/users/{qimUserId}/status-check
     */
    @GetMapping("/{qimUserId}/status-check")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, String>> getUserStatus(@PathVariable String qimUserId) {
        return userRepository.findById(qimUserId)
                .map(u -> ResponseEntity.ok(Map.of("status", u.getStatus())))
                .orElse(ResponseEntity.ok(Map.of("status", "UNKNOWN")));
    }
}
