package io.github.hipstermin.idem.hub.fe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.hipstermin.idem.hub.admin.auth.AdminPrincipalArgumentResolver;
import io.github.hipstermin.idem.hub.config.HandoffAgencyKeyInterceptor;
import io.github.hipstermin.idem.hub.ratelimit.AuthRateLimitInterceptor;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.util.ServletRequestPathUtils;

@DisplayName("hub 의 인터셉터 배치 — 어느 경로에 무엇이 걸리는가")
class IdoWebMvcConfigTest {

    /** 등록된 것을 꺼내 볼 수 있게 한다 */
    static final class Exposed extends InterceptorRegistry {
        List<Object> all() {
            return getInterceptors();
        }
    }

    private final HandoffAgencyKeyInterceptor agencyKey = mock(HandoffAgencyKeyInterceptor.class);
    private final AuthRateLimitInterceptor ipRateLimit = mock(AuthRateLimitInterceptor.class);
    private final InternalCallerAuthInterceptor internalCaller = mock(InternalCallerAuthInterceptor.class);
    private final IdoWebMvcConfig sut = new IdoWebMvcConfig(agencyKey, ipRateLimit, internalCaller, mock(AdminPrincipalArgumentResolver.class));

    private boolean applies(HandlerInterceptor interceptor, String method, String path) {
        Exposed registry = new Exposed();
        sut.addInterceptors(registry);
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        ServletRequestPathUtils.parseAndCache(request);
        return registry.all().stream().filter(MappedInterceptor.class::isInstance).map(MappedInterceptor.class::cast)
                .anyMatch(mapped -> mapped.getInterceptor() == interceptor && mapped.matches(request));
    }

    @Test
    @DisplayName("IP 당 한도는 브라우저가 인증 없이 닿는 화면에 걸린다 — 로그인 프런트 · 로그아웃 프런트(2.0) · 관리자 로그인. 내부 API 와 기관 API 에는 걸지 않는다")
    void ipRateLimitCoversTheBrowserFronts() {
        assertThat(applies(ipRateLimit, "GET", "/api/v1/handoff/login")).isTrue();
        assertThat(applies(ipRateLimit, "GET", "/api/v1/handoff/login/oidc")).isTrue();
        assertThat(applies(ipRateLimit, "POST", "/api/v1/handoff/login/consent")).isTrue();
        assertThat(applies(ipRateLimit, "GET", "/api/v1/handoff/logout")).as("로그아웃 프런트 — 요청마다 Redis 를 읽는다").isTrue();
        assertThat(applies(ipRateLimit, "POST", "/api/v1/handoff/logout")).isTrue();
        assertThat(applies(ipRateLimit, "POST", "/api/v1/admin/auth/login")).isTrue();

        assertThat(applies(ipRateLimit, "POST", "/api/v1/handoff/verify")).as("기관 API 는 기관 키와 기관별 한도가 지킨다").isFalse();
        assertThat(applies(ipRateLimit, "POST", "/api/internal/v1/oidc/logout-requests")).as("내부 API 는 내부 서명이 지킨다").isFalse();
        assertThat(applies(ipRateLimit, "POST", "/api/internal/v1/oidc/login-requests")).isFalse();
    }

    @Test
    @DisplayName("기관 키 검사는 기관 API 에만 걸린다 — 로그인 · 로그아웃 프런트는 브라우저가 키 없이 온다")
    void agencyKeyIsForAgencyApisOnly() {
        assertThat(applies(agencyKey, "POST", "/api/v1/handoff/verify")).isTrue();
        assertThat(applies(agencyKey, "POST", "/api/v1/handoff/issue")).isTrue();

        assertThat(applies(agencyKey, "GET", "/api/v1/handoff/login")).isFalse();
        assertThat(applies(agencyKey, "GET", "/api/v1/handoff/logout")).isFalse();
        assertThat(applies(agencyKey, "POST", "/api/v1/handoff/logout")).isFalse();
    }
}
