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

    // ── 2.0 fix-8: 허용 출처 (4차 점검 H1) ──────────────────────────────────────────────

    @Test
    @DisplayName("허용 출처에는 hub 자신의 공개 출처가 언제나 들어간다 — 프록시 뒤에서 같은 출처의 form 제출이 '다른 출처' 로 읽혀도 통과한다")
    void ownPublicOriginIsAlwaysAllowed() {
        org.springframework.mock.env.MockEnvironment none = new org.springframework.mock.env.MockEnvironment();
        assertThat(IdoWebMvcConfig.allowedOrigins(none, "https://hub.example.org")).containsExactly("https://hub.example.org");
        assertThat(IdoWebMvcConfig.allowedOrigins(none, "https://hub.example.org/")).containsExactly("https://hub.example.org");
        assertThat(IdoWebMvcConfig.allowedOrigins(none, "https://Hub.Example.org:443/base")).as("브라우저가 Origin 에 적는 꼴 — 기본 포트는 없다").containsExactly("https://hub.example.org");
        assertThat(IdoWebMvcConfig.allowedOrigins(none, "http://localhost:8083")).containsExactly("http://localhost:8083");
        assertThat(IdoWebMvcConfig.allowedOrigins(null, "https://hub.example.org")).containsExactly("https://hub.example.org");
        assertThat(IdoWebMvcConfig.allowedOrigins(none, "not a url")).isEmpty();
    }

    @Test
    @DisplayName("설정한 허용 출처를 실제로 읽는다 — YAML 목록(application.yml 의 꼴)이든 쉼표로 나눈 글자든. 빈 항목은 버린다")
    void configuredOriginsAreRead() {
        org.springframework.mock.env.MockEnvironment yamlList = new org.springframework.mock.env.MockEnvironment()
                .withProperty("idem.hub.cors.allowed-origins[0]", "http://localhost:3000")
                .withProperty("idem.hub.cors.allowed-origins[1]", "");          // ${CORS_ORIGIN_PROD:} 가 비었을 때
        assertThat(IdoWebMvcConfig.allowedOrigins(yamlList, "https://hub.example.org"))
                .containsExactly("http://localhost:3000", "https://hub.example.org");

        org.springframework.mock.env.MockEnvironment commaSeparated = new org.springframework.mock.env.MockEnvironment()
                .withProperty("idem.hub.cors.allowed-origins", "https://a.example.org, https://b.example.org");
        assertThat(IdoWebMvcConfig.allowedOrigins(commaSeparated, "https://hub.example.org"))
                .containsExactly("https://a.example.org", "https://b.example.org", "https://hub.example.org");
    }
}
