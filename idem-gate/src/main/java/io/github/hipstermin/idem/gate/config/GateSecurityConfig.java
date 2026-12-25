package io.github.hipstermin.idem.gate.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * gate 의 Spring Security 구성 (2.0 PR-2.0-2b — 자체 발급 엔진의 토대, {@code docs/oidc-issuer-design.md} §7).
 *
 * <p>Spring Security 는 클래스패스에 오르는 순간 모든 경로를 인증 뒤로 보낸다(기본 체인 — 설계 시제품에서 gate 의 전 경로가 401 이 됐다).
 * gate 의 기존 경로는 Spring Security 가 아니라 제 필터와 내부 서명의 필터({@code InternalSignatureFilter})가 지킨다. 그래서
 * <b>"발급 엔드포인트가 아닌 모든 경로는 Spring Security 를 넣기 전과 같게 둔다"</b> 는 체인을 가장 낮은 우선순위로 항상 둔다.
 * 발급 엔드포인트만 잡는 체인(2c)은 이보다 앞선 순서로 더한다.
 *
 * <p>끄는 것: CSRF(쿠키 세션이 없다)·보안 헤더(gate 의 {@code SecurityHeadersFilter} 가 낸다)·로그아웃·요청 캐시·HTTP 세션.
 * {@code GateExistingPathsGuardTest} 가 전체 컨텍스트를 띄워 이 약속을 지킨다.
 */
@Configuration
public class GateSecurityConfig {

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    public SecurityFilterChain everythingElse(HttpSecurity http) throws Exception {
        http.securityMatcher("/**")
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .csrf(c -> c.disable())
                .headers(h -> h.disable())
                .logout(l -> l.disable())
                .requestCache(r -> r.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
