package io.github.hipstermin.idem.hub.localaccount;

import io.github.hipstermin.idem.hub.admin.auth.AdminAuthFilter;
import io.github.hipstermin.idem.hub.admin.auth.AdminAuthorization;
import io.github.hipstermin.idem.hub.admin.auth.AdminPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이용자 계정 관리 API(2.0 PR-2.0-2f-1) — SYSTEM_ADMIN(글로벌) 전용({@link AdminAuthorization}). 계정은 플랫폼 전체의 것이라
 * 테넌트 범위의 관리자는 다루지 못한다.
 */
@RestController
@RequestMapping("/api/v1/admin/local-accounts")
@RequiredArgsConstructor
public class LocalAccountAdminController {

    private final LocalAccountService service;

    public record CreateRequest(String username, String displayName) {}

    public record UpdateRequest(LocalAccountStatus status, String displayName) {}

    // 읽기도 AdminPrincipal 인자 필수 — 필터를 지나쳐도 리졸버가 401 (심층 방어)
    @GetMapping
    public List<LocalAccountService.AccountView> list(AdminPrincipal actor) {
        return service.list();
    }

    @GetMapping("/{accountId}")
    public LocalAccountService.AccountView get(@PathVariable String accountId, AdminPrincipal actor) {
        return service.get(accountId);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody CreateRequest req, AdminPrincipal actor, HttpServletRequest http) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.create(req.username(), req.displayName(), actor, AdminAuthFilter.clientIp(http)));
    }

    @PutMapping("/{accountId}")
    public LocalAccountService.AccountView update(@PathVariable String accountId, @RequestBody UpdateRequest req, AdminPrincipal actor,
                                                  HttpServletRequest http) {
        return service.update(accountId, req.status(), req.displayName(), actor, AdminAuthFilter.clientIp(http));
    }

    @PostMapping("/{accountId}/reset-password")
    public Map<String, Object> resetPassword(@PathVariable String accountId, AdminPrincipal actor, HttpServletRequest http) {
        return service.resetPassword(accountId, actor, AdminAuthFilter.clientIp(http));
    }

    @PostMapping("/{accountId}/unlock")
    public LocalAccountService.AccountView unlock(@PathVariable String accountId, AdminPrincipal actor, HttpServletRequest http) {
        return service.unlock(accountId, actor, AdminAuthFilter.clientIp(http));
    }

    @PostMapping("/{accountId}/reset-mfa")
    public LocalAccountService.AccountView resetMfa(@PathVariable String accountId, AdminPrincipal actor, HttpServletRequest http) {
        return service.resetMfa(accountId, actor, AdminAuthFilter.clientIp(http));
    }
}
