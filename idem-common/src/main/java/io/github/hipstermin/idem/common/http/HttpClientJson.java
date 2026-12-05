package io.github.hipstermin.idem.common.http;

import java.util.List;
import org.springframework.http.codec.ClientCodecConfigurer;
import org.springframework.http.codec.json.Jackson2JsonDecoder;
import org.springframework.http.codec.json.Jackson2JsonEncoder;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestTemplate;

/**
 * 외부 호출(HTTP 클라이언트)의 JSON 변환기를 한 가지로 고정한다 — {@code RestTemplate} 을 만드는 자리마다 {@link #pin(RestTemplate)} 으로 감싸고,
 * {@code WebClient} 는 {@code .codecs(HttpClientJson::pin)} 으로 등록한다.
 *
 * <p>왜: 프레임워크가 골라 주는 기본 변환기는 클래스패스와 판에 따라 달라진다(Spring Framework 7 의 {@code new RestTemplate(...)} 과
 * WebClient 기본 코덱은 Jackson 3 과 2 가 함께 있으면 3 을 고른다). 우리가 보내는 요청 본문의 모양(속성 순서·시각 표기)과 받는 응답의 해석
 * (모르는 속성·null 원시값)이 그에 따라 바뀌면 상대 시스템(KMS·SCIM·IdP·본인확인 기관·registry 내부 API)과의 계약이 조용히 달라진다.
 *
 * <p>고정한 뜻은 {@code HttpClientJsonContractTest} 가 지킨다 — 쓰기: 선언 순서, null 포함, 시각은 숫자(초.나노)·날짜와 일시는 배열
 * (1.x 가 쓰던 Spring 기본 변환기 그대로다). 읽기: 모르는 속성은 버리고 원시 타입의 null 은 0·false.
 *
 * <p>지금(2.0 의 Jackson 2 공존 단계)은 Spring 의 Jackson 2 기본 변환기를 끼운다. Jackson 3 전환 때 이 클래스의 안쪽만 바꾸고
 * 계약 테스트는 그대로 통과해야 한다 — 호출부는 바뀌지 않는다.
 */
public final class HttpClientJson {

    private HttpClientJson() {}

    /** {@code restTemplate} 의 JSON 변환기를 고정한 변환기로 바꿔 끼우고 같은 객체를 돌려준다(나머지 변환기와 순서는 그대로). */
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

    /** WebClient 의 JSON 코덱을 고정한다 — {@code WebClient.builder().codecs(HttpClientJson::pin)}. 사용자 코덱은 기본 코덱보다 먼저 고려된다. */
    @SuppressWarnings("removal")
    public static void pin(ClientCodecConfigurer codecs) {
        codecs.customCodecs().register(new Jackson2JsonDecoder());
        codecs.customCodecs().register(new Jackson2JsonEncoder());
    }
}
