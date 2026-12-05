package io.github.hipstermin.idem.common.http;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;

/**
 * 2.0 1단계(Spring Boot 4 + Jackson 2 공존)의 기본값 — 2단계(Jackson 3 이행)에서 지운다.
 *
 * <p>Spring Boot 4 의 MVC 는 Jackson 3 {@code JsonMapper} 로 요청·응답 본문을 바꾼다. Idem 의 컨트롤러와 DTO 는 아직 Jackson 2
 * ({@code com.fasterxml.jackson.databind.JsonNode} 인자, Lombok {@code @Jacksonized} 빌더, 앱마다 설정한 {@code ObjectMapper} 빈)에
 * 맞춰져 있다 — Jackson 3 이 읽으면 500 이 난다. {@code spring.http.converters.preferred-json-mapper=jackson2} 를 기본값으로 넣어
 * 종전처럼 Jackson 2 {@code ObjectMapper} 빈이 HTTP 메시지를 바꾸게 한다.
 *
 * <p>yml 이 아니라 여기에 두는 까닭: hub·KR hub 는 테스트 리소스의 {@code application.yml} 이 main 의 것을 가린다 — yml 에만 적으면
 * 통합 테스트가 운영과 다른 변환기로 돈다(2026-12-05, 통합 테스트 21건이 그렇게 실패했다). 속성 소스는 가장 낮은 우선순위라
 * yml·환경변수·명령행에서 준 값이 이긴다.
 */
public class Jackson2CoexistenceEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    public static final String PROPERTY_SOURCE_NAME = "idemJackson2CoexistenceDefaults";
    public static final String PREFERRED_JSON_MAPPER = "spring.http.converters.preferred-json-mapper";

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        MutablePropertySources sources = environment.getPropertySources();
        if (!sources.contains(PROPERTY_SOURCE_NAME)) {
            sources.addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, Map.of(PREFERRED_JSON_MAPPER, "jackson2")));
        }
    }
}
