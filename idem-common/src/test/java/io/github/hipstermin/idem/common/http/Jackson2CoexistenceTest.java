package io.github.hipstermin.idem.common.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestTemplate;

/** 2.0 1단계(Jackson 2 공존) 장치 둘 — 2단계에서 장치와 함께 지운다. */
@DisplayName("Jackson 2 공존 — MVC 기본값과 RestTemplate 변환기 고정")
class Jackson2CoexistenceTest {

    private final Jackson2CoexistenceEnvironmentPostProcessor processor = new Jackson2CoexistenceEnvironmentPostProcessor();

    @Test
    @DisplayName("환경에 값이 없으면 preferred-json-mapper=jackson2 를 기본값으로 넣는다")
    void addsDefault() {
        StandardEnvironment env = new StandardEnvironment();
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty(Jackson2CoexistenceEnvironmentPostProcessor.PREFERRED_JSON_MAPPER)).isEqualTo("jackson2");
    }

    @Test
    @DisplayName("yml·환경변수가 준 값이 이긴다(가장 낮은 우선순위), 두 번 돌려도 속성 소스는 하나")
    void explicitValueWins() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("explicit",
                Map.of(Jackson2CoexistenceEnvironmentPostProcessor.PREFERRED_JSON_MAPPER, "jackson")));
        processor.postProcessEnvironment(env, new SpringApplication());
        processor.postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty(Jackson2CoexistenceEnvironmentPostProcessor.PREFERRED_JSON_MAPPER)).isEqualTo("jackson");
        assertThat(env.getPropertySources().stream()
                .filter(s -> s.getName().equals(Jackson2CoexistenceEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))).hasSize(1);
    }

    @Test
    @DisplayName("RestTemplate 의 Jackson 3 변환기를 같은 자리의 Jackson 2 변환기로 바꾼다 — 나머지 변환기는 그대로")
    @SuppressWarnings("removal")
    void pinsRestTemplate() {
        RestTemplate fresh = new RestTemplate();
        // 전제: Framework 7 은 둘 다 있으면 Jackson 3 을 고른다 — 이 전제가 깨지면(프레임워크가 바뀌면) 도우미를 다시 본다
        assertThat(fresh.getMessageConverters()).anyMatch(c -> c instanceof JacksonJsonHttpMessageConverter);
        int size = fresh.getMessageConverters().size();

        RestTemplate pinned = Jackson2Http.pin(fresh);

        assertThat(pinned).isSameAs(fresh);
        assertThat(pinned.getMessageConverters()).hasSize(size);
        assertThat(pinned.getMessageConverters()).noneMatch(c -> c instanceof JacksonJsonHttpMessageConverter);
        assertThat(pinned.getMessageConverters()).anyMatch(c -> c instanceof MappingJackson2HttpMessageConverter);
    }
}
