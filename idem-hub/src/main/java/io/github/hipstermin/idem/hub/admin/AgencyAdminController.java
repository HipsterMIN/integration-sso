package io.github.hipstermin.idem.hub.admin;

import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.hub.admin.dto.AgencyCreateRequest;
import io.github.hipstermin.idem.hub.admin.dto.AgencyResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 기관(Service) Admin REST API 컨트롤러 — 서비스의 등록 기록(이름 · 상태 · API Key · 웹훅)을 다룬다.
 *
 * <p>2.0(PR-2.0-3c)에서 경로가 1.x 의 {@code …/admin/agencies} 에서 {@code /api/v1/admin/services} 로 옮겨 왔다 —
 * 프로파일({@link ServiceProfileAdminController}) · 할당 · SCIM 과 같은 자리다. 요청 · 응답의 필드 이름({@code agencyCode} 등)은
 * 그대로다(대응표 {@code docs/naming.md} §5.2).
 *
 * <p><b>엔드포인트 11개 (설계서 §18.2 + 1.1.1 의 웹훅 둘)</b>:
 * <ol>
 *   <li>POST   /api/v1/admin/services            — 기관 등록</li>
 *   <li>GET    /api/v1/admin/services?page&size&q — 기관 목록 조회 (1.1.1: 페이지 응답·검색)</li>
 *   <li>GET    /api/v1/admin/services/{code}     — 기관 단건 조회</li>
 *   <li>PUT    /api/v1/admin/services/{code}     — 기관 정보 수정</li>
 *   <li>POST   /api/v1/admin/services/{code}/activate   — 기관 활성화</li>
 *   <li>POST   /api/v1/admin/services/{code}/deactivate — 기관 비활성화</li>
 *   <li>POST   /api/v1/admin/services/{code}/rotate-key — API Key 로테이션</li>
 *   <li>POST   /api/v1/admin/services/{code}/webhook/rotate-secret — 웹훅 서명 비밀 회전 (1.1.1), GET …/webhook 상태</li>
 *   <li>GET    /api/v1/admin/services/{code}/history    — 변경 이력 조회</li>
 *   <li>GET    /api/v1/admin/services/{code}/stats      — 연동 통계 조회</li>
 * </ol>
 *
 * <p><b>보안</b>: 관리자 세션({@code AdminAuthFilter})과 역할({@code AdminAuthorization} 의 "그 외" 규칙 — 읽기는 전 역할,
 * 쓰기는 SYSTEM · POLICY), 테넌트 범위({@code AdminTenantScope}).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin/services")
@RequiredArgsConstructor
public class AgencyAdminController {

    private final AgencyAdminService agencyAdminService;
    private final io.github.hipstermin.idem.hub.admin.auth.AdminTenantScope tenantScope;

    // ────────────────────────────────────────────────────────────────────────
    // 1. 기관 등록
    // POST /api/v1/admin/services
    // ────────────────────────────────────────────────────────────────────────

    @PostMapping
    public ResponseEntity<AgencyResponse> createAgency(
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin,
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @Valid @RequestBody AgencyCreateRequest request) {

        String cid = cid(correlationId);
        log.info("[AdminCtrl] 기관 등록 요청: agencyCode={} adminId={} cid={}", request.getAgencyCode(), admin.username(), cid);

        tenantScope.checkTenant(admin, null);   // 레거시 등록 API 는 DEFAULT Tenant 에 만든다
        AgencyResponse response = agencyAdminService.createAgency(request, admin.username());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // ────────────────────────────────────────────────────────────────────────
    // 2. 기관 목록 조회
    // GET /api/v1/admin/services?page=0&size=20
    // ────────────────────────────────────────────────────────────────────────

    @GetMapping
    public ResponseEntity<AgencyAdminService.AgencyPage> listAgencies(
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String q,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {

        // 1.1.1 G1-3: 페이지 응답(items·page·size·total)·검색(q). S7 테넌트 범위는 DB 에서 거른다
        return ResponseEntity.ok(agencyAdminService.listAgencies(page, size, q, admin.isGlobal() ? null : admin.tenantCode()));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 3. 기관 단건 조회
    // GET /api/v1/admin/services/{agencyCode}
    // ────────────────────────────────────────────────────────────────────────

    @GetMapping("/{agencyCode}")
    public ResponseEntity<AgencyResponse> getAgency(@PathVariable String agencyCode,
                                                    io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {
        tenantScope.checkService(admin, agencyCode);
        return ResponseEntity.ok(agencyAdminService.getAgency(agencyCode));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 4. 기관 정보 수정
    // PUT /api/v1/admin/services/{agencyCode}
    // ────────────────────────────────────────────────────────────────────────

    @PutMapping("/{agencyCode}")
    public ResponseEntity<AgencyResponse> updateAgency(
            @PathVariable String agencyCode,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin,
            @RequestBody AgencyCreateRequest request) {

        log.info("[AdminCtrl] 기관 수정: agencyCode={} adminId={}", agencyCode, admin.username());
        tenantScope.checkService(admin, agencyCode);
        return ResponseEntity.ok(agencyAdminService.updateAgency(agencyCode, request, admin.username()));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 5. 기관 활성화
    // POST /api/v1/admin/services/{agencyCode}/activate
    // ────────────────────────────────────────────────────────────────────────

    @PostMapping("/{agencyCode}/activate")
    public ResponseEntity<Map<String, Object>> activate(
            @PathVariable String agencyCode,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {

        tenantScope.checkService(admin, agencyCode);
        agencyAdminService.activate(agencyCode, admin.username());
        return ResponseEntity.ok(Map.of("agencyCode", agencyCode, "active", true, "adminId", admin.username()));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 6. 기관 비활성화
    // POST /api/v1/admin/services/{agencyCode}/deactivate
    // ────────────────────────────────────────────────────────────────────────

    @PostMapping("/{agencyCode}/deactivate")
    public ResponseEntity<Map<String, Object>> deactivate(
            @PathVariable String agencyCode,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {

        tenantScope.checkService(admin, agencyCode);
        agencyAdminService.deactivate(agencyCode, admin.username());
        return ResponseEntity.ok(Map.of("agencyCode", agencyCode, "active", false, "adminId", admin.username()));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 7. API Key 로테이션 (1회성 — 반환된 키는 다시 조회 불가)
    // POST /api/v1/admin/services/{agencyCode}/rotate-key
    // ────────────────────────────────────────────────────────────────────────

    @PostMapping("/{agencyCode}/rotate-key")
    public ResponseEntity<Map<String, String>> rotateApiKey(
            @PathVariable String agencyCode,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {

        log.warn("[AdminCtrl] API Key 로테이션: agencyCode={} adminId={}", agencyCode, admin.username());
        tenantScope.checkService(admin, agencyCode);
        Map<String, String> result = agencyAdminService.rotateApiKey(agencyCode, admin.username());
        return ResponseEntity.ok(result);
    }

    // ──────────────────────────────────────────────────────
    // 7b. 웹훅 서명 비밀 회전 · 상태 (1.1.1 G1-4) — 비밀은 응답에서 1회만, 저장은 KMS 봉인
    // POST /api/v1/admin/services/{agencyCode}/webhook/rotate-secret
    // GET  /api/v1/admin/services/{agencyCode}/webhook
    // ──────────────────────────────────────────────────────

    @PostMapping("/{agencyCode}/webhook/rotate-secret")
    public ResponseEntity<Map<String, Object>> rotateWebhookSecret(
            @PathVariable String agencyCode,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {

        log.warn("[AdminCtrl] 웹훅 서명 비밀 회전: agencyCode={} adminId={}", agencyCode, admin.username());
        tenantScope.checkService(admin, agencyCode);
        return ResponseEntity.ok(agencyAdminService.rotateWebhookSecret(agencyCode, admin.username()));
    }

    @GetMapping("/{agencyCode}/webhook")
    public ResponseEntity<Map<String, Object>> webhookStatus(
            @PathVariable String agencyCode,
            io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {
        tenantScope.checkService(admin, agencyCode);
        return ResponseEntity.ok(agencyAdminService.webhookStatus(agencyCode));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 8. 변경 이력 조회
    // GET /api/v1/admin/services/{agencyCode}/history
    // ────────────────────────────────────────────────────────────────────────

    @GetMapping("/{agencyCode}/history")
    public ResponseEntity<List<Map<String, Object>>> getHistory(@PathVariable String agencyCode, io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {
        tenantScope.checkService(admin, agencyCode);
        return ResponseEntity.ok(agencyAdminService.getHistory(agencyCode));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 9. 연동 통계 조회
    // GET /api/v1/admin/services/{agencyCode}/stats
    // ────────────────────────────────────────────────────────────────────────

    @GetMapping("/{agencyCode}/stats")
    public ResponseEntity<Map<String, Object>> getStats(@PathVariable String agencyCode, io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal admin) {
        tenantScope.checkService(admin, agencyCode);
        return ResponseEntity.ok(agencyAdminService.getStats(agencyCode));
    }

    // ────────────────────────────────────────────────────────────────────────
    // 전역 예외 처리 (Admin 전용 간단 핸들러)
    // ────────────────────────────────────────────────────────────────────────

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", "BAD_REQUEST", "message", e.getMessage()));
    }

    private String cid(String correlationId) {
        if (correlationId != null && !correlationId.isBlank()) {
            CorrelationIdHolder.set(correlationId);
            return correlationId;
        }
        return CorrelationIdHolder.generate();
    }
}
