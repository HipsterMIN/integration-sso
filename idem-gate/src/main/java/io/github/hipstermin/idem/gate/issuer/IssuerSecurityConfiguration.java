package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.common.crypto.CryptoProvider;
import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.gate.issuer.audit.IssuerAudit;
import io.github.hipstermin.idem.gate.issuer.audit.TokenEndpointAudit;
import io.github.hipstermin.idem.gate.issuer.authorization.IdemAuthorizationService;
import io.github.hipstermin.idem.gate.issuer.client.ClientSecretHashes;
import io.github.hipstermin.idem.gate.issuer.client.ProfileRegisteredClientRepository;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubHttpGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableFilter;
import io.github.hipstermin.idem.gate.issuer.key.IdemJwtDecoder;
import io.github.hipstermin.idem.gate.issuer.key.SigningKeyRegistry;
import io.github.hipstermin.idem.gate.issuer.limit.ClientAuthFailures;
import io.github.hipstermin.idem.gate.issuer.login.AuthorizationRequestRules;
import io.github.hipstermin.idem.gate.issuer.login.AuthorizeRequestGuard;
import io.github.hipstermin.idem.gate.issuer.login.HubLoginEntryPoint;
import io.github.hipstermin.idem.gate.issuer.login.LoginReturnFilter;
import io.github.hipstermin.idem.gate.issuer.login.LoginTxCookies;
import io.github.hipstermin.idem.gate.issuer.login.LoginTxStore;
import io.github.hipstermin.idem.gate.issuer.login.RedisLoginTxStore;
import io.github.hipstermin.idem.gate.issuer.token.IdemTokenCustomizer;
import io.github.hipstermin.idem.gate.issuer.token.IdemUserInfoMapper;
import io.github.hipstermin.idem.gate.issuer.token.OwnTokenIntrospection;
import io.github.hipstermin.idem.gate.issuer.token.TemporarilyUnavailable;
import java.time.Clock;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2RefreshTokenGenerator;
import org.springframework.security.oauth2.server.authorization.web.OAuth2AuthorizationEndpointFilter;
import org.springframework.security.oauth2.server.authorization.web.authentication.ClientSecretBasicAuthenticationConverter;
import org.springframework.security.oauth2.server.authorization.web.authentication.ClientSecretPostAuthenticationConverter;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AccessTokenResponseAuthenticationSuccessHandler;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2AuthorizationCodeAuthenticationConverter;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2ErrorAuthenticationFailureHandler;
import org.springframework.security.oauth2.server.authorization.web.authentication.OAuth2RefreshTokenAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 발급 엔드포인트의 보안 체인(2.0 PR-2.0-2c-4, {@code docs/oidc-issuer-design.md} §5 · §7) — {@code idem.gate.issuer.enabled=true} 일 때만 뜬다.
 *
 * <p>프로토콜 처리(인가 코드 · PKCE · 토큰 · JWKS · introspect · revoke · Discovery)는 Spring Security 의 authorization server 가 하고,
 * 여기서는 그것을 우리 것에 잇는다: client 는 서비스 프로파일, 인가 상태는 우리 저장소, 서명은 우리 키, 로그인은 hub.
 * 이 체인은 발급 엔드포인트만 잡는다. 나머지 경로는 {@code GateSecurityConfig} 의 "전부 통과" 체인이 종전대로 맡는다.
 *
 * <p><b>프레임워크의 기본값에서 뺀 것</b> — 켜 두면 Discovery 에 없는 것이 실제로는 되거나, gate 가 상태를 갖게 된다:
 * <ul>
 *   <li>client 인증은 secret 뿐이다({@code private_key_jwt} · mTLS · 공개 client 없음). 토큰은 인가 코드와 refresh 로만 나간다
 *       ({@code client_credentials} · 기기 흐름 · token exchange 의 처리기를 뺀다 — 사람 없이 토큰이 나가는 길이 없다).</li>
 *   <li>OIDC 를 켜면 프레임워크는 인가 요청마다 HTTP 세션을 만들어({@code JSESSIONID}) 메모리 세션 목록에 올리고, 토큰의
 *       {@code sid} · {@code auth_time} 을 거기서 얻는다. 끈다 — gate 는 세션을 만들지 않고, 그 값은 hub 의 로그인 사실에서 온다.</li>
 *   <li>프레임워크의 로그아웃과 RFC 8414 메타데이터 주소는 이 체인에 넣지 않는다. {@code /connect/logout} 은 우리 것이 받는다
 *       ({@code RpInitiatedLogoutController} — 2e-3). 프레임워크의 로그아웃은 gate 에 세션이 있다고 본다: 아무것도 끝내지 않고
 *       "로그아웃됐다" 고 돌려보내며, ID 토큰을 저장된 마지막 것과 글자로 대조한다. 메타데이터 주소는 404 다.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "idem.gate.issuer.enabled", havingValue = "true")
@EnableConfigurationProperties(IssuerProperties.class)
public class IssuerSecurityConfiguration {

    private static final String AUTHORIZE = "/oauth2/authorize";


    /**

     * 이 체인이 잡는 경로 — 프레임워크의 엔드포인트 가운데 발급 엔진이 내놓는 것 전부다. 요청 한도의 목록({@code IssuerRateLimitFilter.LIMITED})은

     * 이것을 다 담아야 한다(테스트가 본다) — 체인에 닿는 경로가 한도 밖에 있으면 그 경로로 client 인증을 제한 없이 두드릴 수 있다.

     */

    public static final Set<String> FRAMEWORK_ENDPOINTS = Set.of(AUTHORIZE, "/oauth2/token", "/oauth2/introspect", "/oauth2/revoke", "/oauth2/jwks",

            "/userinfo", "/.well-known/openid-configuration");

    /**
     * hub 연결 — 내부 서명을 단 내부 API 호출(2d-3). hub 의 주소와 서명 비밀은 gate 가 이미 쓰는 것이다
     * ({@code idem.gate.hub.base-url} · {@code idem.gate.hub.internal-sig-secret}). 비밀이 비어 있으면 뜨지 않는다.
     */
    @Bean
    HubGateway issuerHubGateway(RestTemplate restTemplate, ObjectMapper objectMapper, IssuerProperties props,
                                @Value("${idem.gate.hub.base-url:http://localhost:8083}") String hubBaseUrl,
                                @Value("${idem.gate.hub.internal-sig-secret:}") String internalSigSecret) {
        return new HubHttpGateway(restTemplate, objectMapper, CryptoProviders.current(), Clock.systemUTC(), hubBaseUrl, internalSigSecret,
                props.hub().clientCacheTtl());
    }

    /** 로그인 왕복의 저장소 — Redis(2d-3). 왕복을 시작한 인스턴스와 콜백을 받는 인스턴스가 달라도 이어진다. */
    @Bean
    LoginTxStore issuerLoginTxStore(StringRedisTemplate redis) {
        return new RedisLoginTxStore(redis, Clock.systemUTC());
    }

    @Bean
    LoginTxCookies issuerLoginTxCookies(IssuerProperties props) {
        return new LoginTxCookies(props.issuer());
    }

    /**
     * client 인증의 실패 — 적고 답한다. 한 주소의 실패가 분당 한도를 넘기면 답만 한다(2e-4b). 한도를 두지 않은 구성(작은 시험 구성)에서는
     * 언제나 적는다.
     */
    private static AuthenticationFailureHandler clientRejected(ObjectProvider<ClientAuthFailures> failures, TokenEndpointAudit tokenAudit) {
        ClientAuthFailures counter = failures.getIfAvailable();
        return counter == null ? tokenAudit.clientRejected() : counter.capping(tokenAudit.clientRejected(), tokenAudit.clientRejectedUnrecorded());
    }

    @Bean
    @Order(0)
    SecurityFilterChain issuerChain(HttpSecurity http, IssuerProperties props, HubGateway hub, LoginTxStore txs, LoginTxCookies cookies,
                                    IdemAuthorizationService authorizations, SigningKeyRegistry keys, JwtEncoder jwtEncoder,
                                    IssuerAudit audit, ObjectProvider<ClientAuthFailures> clientAuthFailures) throws Exception {
        CryptoProvider crypto = CryptoProviders.current();
        // 토큰 · 폐기 엔드포인트와 client 인증의 사건을 감사로(2e-4a) — 프레임워크의 처리기를 감싸 먼저 적고 넘긴다
        TokenEndpointAudit tokenAudit = new TokenEndpointAudit(audit, authorizations);
        ClientSecretHashes secrets = new ClientSecretHashes(crypto);
        JwtGenerator jwtGenerator = new JwtGenerator(jwtEncoder);
        jwtGenerator.setJwtCustomizer(new IdemTokenCustomizer(hub));
        PathPatternRequestMatcher.Builder path = PathPatternRequestMatcher.withDefaults();

        OAuth2AuthorizationServerConfigurer server = new OAuth2AuthorizationServerConfigurer();
        server.withObjectPostProcessor(new NoHttpSessionTracking());
        RequestMatcher endpoints = server.getEndpointsMatcher();
        // 이 체인이 잡는 것은 내놓는 엔드포인트뿐이다. 프레임워크의 매처는 켜지 않은 것까지 합친 것이다 — client 인증의 매처에는
        // POST /oauth2/par · /oauth2/device_authorization 이 들어 있어, 그 두 경로가 요청 한도 밖에서 client 인증에 닿았다(4차 점검 M1).
        // 여기 없는 경로는 "나머지는 통과" 체인으로 간다(로그아웃은 우리 컨트롤러가, 그 밖은 404)
        RequestMatcher offered = new OrRequestMatcher(FRAMEWORK_ENDPOINTS.stream().map(p -> (RequestMatcher) path.matcher(p)).toList());
        RequestMatcher authorizeEndpoint = new OrRequestMatcher(path.matcher(HttpMethod.GET, AUTHORIZE), path.matcher(HttpMethod.POST, AUTHORIZE));

        http.securityMatcher(request -> offered.matches(request) && endpoints.matches(request))
                .with(server, s -> s
                        .registeredClientRepository(new ProfileRegisteredClientRepository(hub))
                        .authorizationService(authorizations)
                        .authorizationServerSettings(AuthorizationServerSettings.builder().issuer(props.issuer()).build())
                        .tokenGenerator(new DelegatingOAuth2TokenGenerator(jwtGenerator, new OAuth2RefreshTokenGenerator()))
                        .clientAuthentication(client -> client
                                .authenticationConverters(converters -> converters.removeIf(c ->
                                        !(c instanceof ClientSecretBasicAuthenticationConverter) && !(c instanceof ClientSecretPostAuthenticationConverter)))
                                .authenticationProviders(providers -> {
                                    providers.removeIf(p -> !(p instanceof ClientSecretAuthenticationProvider));
                                    providers.forEach(p -> ((ClientSecretAuthenticationProvider) p).setPasswordEncoder(secrets));
                                })
                                .errorResponseHandler(clientRejected(clientAuthFailures, tokenAudit)))
                        // 이 설정은 기본 검증기(redirect_uri · scope)를 "대체" 한다 — 기본 검증기 뒤에 붙인다
                        .authorizationEndpoint(authorize -> authorize.authorizationCodeRequestAuthenticationValidator(
                                new OAuth2AuthorizationCodeRequestAuthenticationValidator().andThen(new AuthorizationRequestRules())))
                        .tokenEndpoint(token -> token
                                .accessTokenRequestConverters(converters -> converters.removeIf(c ->
                                        !(c instanceof OAuth2AuthorizationCodeAuthenticationConverter) && !(c instanceof OAuth2RefreshTokenAuthenticationConverter)))
                                .authenticationProviders(providers -> providers.removeIf(p ->
                                        !(p instanceof OAuth2AuthorizationCodeAuthenticationProvider) && !(p instanceof OAuth2RefreshTokenAuthenticationProvider)))
                                .accessTokenResponseHandler(tokenAudit.issued(new OAuth2AccessTokenResponseAuthenticationSuccessHandler()))
                                .errorResponseHandler(tokenAudit.denied(new TemporarilyUnavailable(new OAuth2ErrorAuthenticationFailureHandler()))))
                        .tokenRevocationEndpoint(revocation -> revocation.revocationResponseHandler(tokenAudit.revoked()))
                        .tokenIntrospectionEndpoint(introspect -> introspect
                                .authenticationProviders(providers -> providers.replaceAll(OwnTokenIntrospection::new)))
                        .oidc(oidc -> oidc
                                .providerConfigurationEndpoint(discovery -> discovery
                                        .providerConfigurationCustomizer(document -> document.claims(IssuerDiscovery::offered)))
                                .userInfoEndpoint(userInfo -> userInfo
                                        .userInfoMapper(new IdemUserInfoMapper(hub))
                                        .errorResponseHandler(new TemporarilyUnavailable(TemporarilyUnavailable.userInfoDefault())))))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                // userinfo 의 액세스 토큰 — 우리 키로 한 서명만, CryptoProvider 로 검증한다. bearer 토큰은 userinfo 에서만 읽는다:
                // 다른 엔드포인트에서 읽으면 유효한 JWT 하나(제 ID 토큰이면 된다)로 "인증된 요청" 이 되어 client 인증 없이 토큰 엔드포인트의
                // 처리기까지 간다 — 토큰은 나가지 않지만 그 실패가 요청이 댄 아무 client 의 이름으로 감사에 적혔다(4차 점검 M2)
                .oauth2ResourceServer(resource -> resource
                        .bearerTokenResolver(onlyAt(path.matcher("/userinfo")))
                        .jwt(jwt -> jwt.decoder(new IdemJwtDecoder(keys, props.issuer()))))
                .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                        new HubLoginEntryPoint(hub, txs, cookies, crypto, Clock.systemUTC()), authorizeEndpoint))
                // 크기와 request_uri 는 무엇보다 먼저 본다 — 저장소도 hub 도 건드리기 전에(4차 점검 H3)
                .addFilterBefore(new AuthorizeRequestGuard(authorizeEndpoint), SecurityContextHolderFilter.class)
                .addFilterBefore(new HubUnavailableFilter(), SecurityContextHolderFilter.class)
                // 프레임워크의 사전 검증보다 앞 — 사전 검증이 그때의 주체를 요청에 묶는다
                .addFilterAfter(new LoginReturnFilter(path.matcher(HttpMethod.GET, AUTHORIZE), txs, cookies, crypto), SecurityContextHolderFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.disable())
                .logout(logout -> logout.disable());
        return http.build();
    }

    /** bearer 토큰을 정해진 경로에서만 읽는다 — 다른 경로에서는 헤더가 있어도 없는 것으로 본다. */
    private static BearerTokenResolver onlyAt(RequestMatcher where) {
        DefaultBearerTokenResolver resolver = new DefaultBearerTokenResolver();
        return request -> where.matches(request) ? resolver.resolve(request) : null;
    }

    /**
     * 프레임워크가 인가 엔드포인트에 다는 세션 추적을 뗀다. OIDC 를 켜면 프레임워크는 {@code openid} 요청마다
     * {@code request.getSession()} 을 불러 HTTP 세션을 만들고(세션 정책이 STATELESS 여도) 메모리 세션 목록에 올린다 —
     * 인스턴스마다 다른 메모리이고, 요청마다 세션이 쌓인다. 필터가 다 만들어진 뒤에 아무것도 하지 않는 것으로 바꾼다.
     */
    private static final class NoHttpSessionTracking implements ObjectPostProcessor<OAuth2AuthorizationEndpointFilter> {
        @Override
        public <O extends OAuth2AuthorizationEndpointFilter> O postProcess(O filter) {
            filter.setSessionAuthenticationStrategy((authentication, request, response) -> { });
            return filter;
        }
    }
}
