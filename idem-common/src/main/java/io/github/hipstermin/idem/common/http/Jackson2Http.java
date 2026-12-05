package io.github.hipstermin.idem.common.http;

import java.util.List;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestTemplate;

/**
 * 2.0 1단계(Spring Boot 4 + Jackson 2 공존)의 임시 도우미 — 2단계(Jackson 3 이행)에서 지운다.
 *
 * <p>Spring Framework 7 의 {@code new RestTemplate(...)} 은 Jackson 3 과 2 가 함께 있으면 Jackson 3 변환기
 * ({@link JacksonJsonHttpMessageConverter})를 고른다. 1.x 의 외부 호출은 Jackson 2 기본 변환기로 나갔다 — 날짜 표기·알 수 없는
 * 속성·null 원시값 처리·속성 순서가 Jackson 3 기본값과 다르다. 프레임워크를 올리는 단계와 JSON 라이브러리를 바꾸는 단계를
 * 나누려고, RestTemplate 을 만드는 자리마다 이 메서드로 종전 변환기를 되돌려 끼운다.
 */
public final class Jackson2Http {

    private Jackson2Http() {}

    /** {@code restTemplate} 의 Jackson 3 JSON 변환기를 Jackson 2 기본 변환기로 바꿔 끼우고 같은 객체를 돌려준다. */
    @SuppressWarnings("removal")
    public static RestTemplate pin(RestTemplate restTemplate) {
        List<HttpMessageConverter<?>> converters = restTemplate.getMessageConverters();
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i) instanceof JacksonJsonHttpMessageConverter) {
                converters.set(i, new MappingJackson2HttpMessageConverter());
            }
        }
        return restTemplate;
    }
}
