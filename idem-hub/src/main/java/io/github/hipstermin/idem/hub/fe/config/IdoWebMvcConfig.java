package io.github.hipstermin.idem.hub.fe.config;

import io.github.hipstermin.idem.hub.config.HandoffAgencyKeyInterceptor;
import io.github.hipstermin.idem.hub.ratelimit.AuthRateLimitInterceptor;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * IdO WebMvc CORS 설정
 * 설계서 §12.2 참조
 *
 * <p>onepass-fe Spring Boot BFF 제거에 따라
 * React SPA(port 3000/3001) ↔ IdO(port 8083) 간 CORS 허용.
 *
 * <p>운영 환경에서는 Nginx 리버스 프록시를 통해 same-origin 으로
 * 서빙하므로 CORS 불필요 (idem.hub.cors.enabled=false).
 *
 * <p><b>S7-T2 추가 (NICE/OACX 본인인증):</b>
 * {@code /api/v1/auth/**} CORS 매핑 추가.
 * Q1=B 결정: API Key 인터셉터 없음 — Nginx same-origin으로 보안 처리.
 * 개발환경: webpack proxy (FE port 3000 → ido port 8083) 통해 same-origin 처리.
 * 운영환경: Nginx가 FE와 ido를 같은 origin으로 묶음.
 */
@Configuration
@RequiredArgsConstructor
public class IdoWebMvcConfig implements WebMvcConfigurer, EnvironmentAware {

    private final HandoffAgencyKeyInterceptor handoffAgencyKeyInterceptor;
    private final AuthRateLimitInterceptor authRateLimitInterceptor;
    private final InternalCallerAuthInterceptor internalCallerAuthInterceptor;
    private final io.github.hipstermin.idem.hub.admin.auth.AdminPrincipalArgumentResolver adminPrincipalArgumentResolver;

    @Value("${idem.hub.cors.enabled:true}")
    private boolean corsEnabled;

    /** hub 의 공개 주소 — 그 출처는 언제나 허용 출처다({@link #allowedOrigins}) */
    @Value("${idem.hub.public-url:http://localhost:8083}")
    private String publicUrl;

    /** 허용 출처의 목록을 읽는 곳. {@code @Value} 는 YAML 목록을 읽지 못한다 — 종전에는 설정이 무엇이든 기본값이 쓰였다(4차 점검 H1). */
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    /**
     * 허용 출처 = 설정한 출처({@code idem.hub.cors.allowed-origins} — 목록이든 쉼표로 나눈 글자든) + <b>hub 자신의 공개 출처</b>.
     *
     * <p>hub 자신의 출처를 넣는 까닭(2.0 fix-8 — 4차 점검 H1): Spring 은 {@code Origin} 헤더를 <i>서블릿이 본</i> scheme · host · port 와
     * 견줘 같은 출처인지 정한다. TLS 를 끝내는 프록시 뒤에서 hub 가 보는 scheme 은 {@code http} 인데 브라우저는 같은 출처의 form POST 에도
     * {@code Origin: https://…} 를 붙인다 — 로그인 프런트의 form 제출(아이디 · 비밀번호 · 동의 · 로그아웃 확인)이 전부 "다른 출처" 로 읽혀
     * 403 이 됐다. 공개 주소는 설치하는 쪽이 정한 값이므로 프록시가 무엇을 넘기든 맞는다.
     */
    static List<String> allowedOrigins(Environment environment, String publicUrl) {
        Set<String> origins = new LinkedHashSet<>();
        if (environment != null) {
            for (String origin : Binder.get(environment).bind("idem.hub.cors.allowed-origins", Bindable.listOf(String.class)).orElse(List.of())) {
                if (origin != null && !origin.isBlank()) origins.add(origin.trim());
            }
        }
        String own = originOf(publicUrl);
        if (own != null) origins.add(own);
        return List.copyOf(origins);
    }

    /** 주소의 출처(scheme://host[:port]) — 브라우저가 {@code Origin} 헤더에 적는 꼴 그대로(기본 포트는 적지 않는다). 주소가 아니면 null */
    static String originOf(String url) {
        if (url == null || url.isBlank()) return null;
        try {
            URI uri = URI.create(url.trim());
            if (uri.getScheme() == null || uri.getHost() == null) return null;
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            boolean defaultPort = port == -1 || (scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80);
            return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * X-Agency-Key 검증 인터셉터 등록
     *
     * <p>적용 경로:
     * <ul>
     *   <li>{@code POST /api/v1/handoff/verify}  — 기관이 티켓 소비 시 API Key 필수</li>
     *   <li>{@code POST /api/v1/handoff/issue}   — 내부 연동 발급 시 API Key 필수</li>
     *   <li>{@code GET  /api/v1/agency/events}   — P1-06 기관 이벤트 폴링 (API Key 필수)</li>
     *   <li>{@code POST /api/v1/agency/events/**} — 읽음 처리 (API Key 필수)</li>
     * </ul>
     *
     * <p>제외 경로: {@code /api/v1/handoff/{ticketId}} (DELETE 취소는 관리 API 별도 인증)
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(handoffAgencyKeyInterceptor)
                .addPathPatterns(
                        "/api/v1/handoff/verify",
                        "/api/v1/handoff/issue",
                        // P1-06: 기관 이벤트 폴링 API — X-Agency-Key 검증 필수
                        "/api/v1/agency/**"
                );

        // S9-T7: auth 엔드포인트 IP 기반 Rate Limiting
        // - /api/v1/auth/** 경로 전체 적용
        // - OPTIONS(CORS preflight)는 인터셉터 내부에서 제외 처리
        registry.addInterceptor(authRateLimitInterceptor)
                .addPathPatterns("/api/v1/auth/**",
                        "/api/v1/admin/auth/login", "/api/v1/admin/auth/mfa",   // S7: 관리자 로그인도 IP 레이트리밋
                        "/api/v1/handoff/login", "/api/v1/handoff/login/**",     // 1.1: 코어 로그인 프런트 진입도 IP 레이트리밋
                        "/api/v1/handoff/logout");                                // 2.0: 로그아웃 프런트도

        // ────────────────────────────────────────────────────────────────
        // F4.8 (Sprint β-2) — 내부 호출자 인증
        //
        // /api/v1/fe-session (POST) 은 (KR 에디션의 /conversion 은 idem-kr-hub 가 같은 인터셉터를 등록한다)
        // Q-Sign 등 내부 서비스에서만 호출되어야 한다. 본 인터셉터로
        // X-Internal-Caller + X-Internal-Api-Key 헤더 검증을 강제한다.
        //
        // 단, /check (GET) 와 /logout (POST) 은 최종 사용자(쿠키 보유자)가 직접
        // 호출하므로 본 인터셉터 대상이 아니다 — 명시적으로 excludePathPatterns 적용.
        registry.addInterceptor(internalCallerAuthInterceptor)
                .addPathPatterns(
                        "/api/v1/fe-session",
                        "/api/v1/fe-session/"
                )
                .excludePathPatterns(
                        "/api/v1/fe-session/check",
                        "/api/v1/fe-session/logout"
                );
    }

    /** S7: 컨트롤러 인자 {@code AdminPrincipal} — AdminAuthFilter 가 넣은 인증된 관리자 */
    @Override
    public void addArgumentResolvers(List<org.springframework.web.method.support.HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(adminPrincipalArgumentResolver);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (!corsEnabled) return;

        String[] origins = allowedOrigins(environment, publicUrl).toArray(String[]::new);

        // /api/v1/fe-session/**: FE 세션 API (feSessionId 쿠키 포함)
        registry.addMapping("/api/v1/fe-session/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)   // feSessionId 쿠키 허용 (필수)
                .maxAge(3600);

        // /api/v1/handoff/**: Handoff Ticket API
        registry.addMapping("/api/v1/handoff/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);

        // /api/v1/agency/**: 기관 이벤트 폴링 API (P1-06)
        registry.addMapping("/api/v1/agency/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)   // 기관 서버 간 통신 — 쿠키 불필요
                .maxAge(3600);

        // ── S7-T2: NICE/OACX 본인인증 API ─────────────────────────────────────
        // /api/v1/auth/**: 본인인증 API (NICE 휴대폰, OACX 간편서명, 기업인증 콜백)
        //
        // Q1=B 결정: API Key 인터셉터 없음
        // - 운영: Nginx same-origin 프록시로 보안 처리
        // - 개발: webpack proxy (port 3000 → 8083)로 same-origin 처리
        //
        // allowCredentials=true: feSessionId 쿠키 포함 (세션 연동 가능성 대비)
        // 향후 NICE/OACX 결과를 FE 세션과 연결할 경우 쿠키 공유 필요
        registry.addMapping("/api/v1/auth/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);

        // /actuator/**: 헬스체크 (읽기 전용)
        registry.addMapping("/actuator/**")
                .allowedOrigins(origins)
                .allowedMethods("GET")
                .allowedHeaders("*")
                .maxAge(3600);
    }
}
