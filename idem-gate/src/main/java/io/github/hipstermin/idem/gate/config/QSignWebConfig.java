package io.github.hipstermin.idem.gate.config;

import io.github.hipstermin.idem.common.http.HttpClientJson;
import io.github.hipstermin.idem.common.json.JsonMappers;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

/**
 * gate 의 Web 공통 빈 — 바깥을 부르는 {@link RestTemplate} 과 JSON 매퍼.
 *
 * <p>{@code RestTemplate} 은 발급 엔진이 hub 의 내부 API 를 부를 때 쓴다({@code HubHttpGateway}). 2.0 PR-2.0-2h-2 앞에는
 * Keycloak 의 토큰 엔드포인트 · JWKS 호출과 그 공개키의 Redis 캐시도 여기 있었다 — Keycloak 과 함께 없어졌다.
 */
@Configuration
public class QSignWebConfig implements WebMvcConfigurer {

    @Value("${idem.gate.http.connect-timeout-ms:3000}")
    private int connectTimeoutMs;

    @Value("${idem.gate.http.read-timeout-ms:5000}")
    private int readTimeoutMs;

    @Bean
    public RestTemplate restTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        return HttpClientJson.pin(new RestTemplate(factory));
    }

    @Bean
    public JsonMapper objectMapper() {
        return JsonMappers.lenient();
    }
}
