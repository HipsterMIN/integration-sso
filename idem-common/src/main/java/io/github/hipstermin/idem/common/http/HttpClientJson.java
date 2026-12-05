package io.github.hipstermin.idem.common.http;

import io.github.hipstermin.idem.common.json.JsonMappers;
import java.util.List;
import org.springframework.http.codec.ClientCodecConfigurer;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 외부 호출(HTTP 클라이언트)의 JSON 변환기를 한 가지로 고정한다 — {@code RestTemplate} 을 만드는 자리마다 {@link #pin(RestTemplate)} 으로 감싸고,
 * {@code WebClient} 는 {@code .codecs(HttpClientJson::pin)} 으로 등록한다.
 *
 * <p>왜: 프레임워크가 골라 주는 기본 변환기는 매퍼의 기본값을 그대로 쓴다. Jackson 3 의 기본값이면 요청 본문의 속성이 알파벳 순으로 나가고
 * 시각 표기가 바뀌며, 응답에 null 원시값이 오면 실패한다. 우리가 보내는 요청 본문의 모양과 받는 응답의 해석이 그렇게 바뀌면
 * 상대 시스템(KMS·SCIM·IdP·본인확인 기관·registry 내부 API)과의 계약이 조용히 달라진다.
 *
 * <p>고정한 뜻은 {@code HttpClientJsonContractTest} 가 지킨다 — 쓰기: 선언 순서, null 포함, 시각은 숫자(초.나노)·날짜와 일시는 배열
 * (1.x 가 쓰던 Spring 기본 변환기 그대로다). 읽기: 모르는 속성은 버리고 원시 타입의 null 은 0·false. 매퍼는 {@link JsonMappers#httpClient()}.
 */
public final class HttpClientJson {

    private HttpClientJson() {}

    /** {@code restTemplate} 의 JSON 변환기를 고정한 변환기로 바꿔 끼우고 같은 객체를 돌려준다(나머지 변환기와 순서는 그대로). */
    public static RestTemplate pin(RestTemplate restTemplate) {
        JsonMapper mapper = JsonMappers.httpClient();
        List<HttpMessageConverter<?>> converters = restTemplate.getMessageConverters();
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i) instanceof JacksonJsonHttpMessageConverter) {
                converters.set(i, new JacksonJsonHttpMessageConverter(mapper));
            }
        }
        return restTemplate;
    }

    /** WebClient 의 JSON 코덱을 고정한다 — {@code WebClient.builder().codecs(HttpClientJson::pin)}. 사용자 코덱은 기본 코덱보다 먼저 고려된다. */
    public static void pin(ClientCodecConfigurer codecs) {
        JsonMapper mapper = JsonMappers.httpClient();
        codecs.customCodecs().register(new JacksonJsonDecoder(mapper));
        codecs.customCodecs().register(new JacksonJsonEncoder(mapper));
    }
}
