package io.github.hipstermin.idem.common.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.codec.Decoder;
import org.springframework.core.codec.Encoder;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ClientCodecConfigurer;
import org.springframework.http.codec.DecoderHttpMessageReader;
import org.springframework.http.codec.EncoderHttpMessageWriter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.http.MockHttpOutputMessage;
import org.springframework.web.client.RestTemplate;

/**
 * {@link HttpClientJson} 의 계약 — 외부 호출(RestTemplate 19곳 · WebClient 2곳)이 보내는 요청 본문의 모양과 받는 응답의 해석을
 * 같은 탐침({@link JsonContractProbe})으로 고정한다.
 *
 * <p>기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전에 잰 것이다. 이 테스트는 Jackson 의 타입을 모른다 — 이행 뒤에도 그대로 통과해야
 * KMS·SCIM·IdP·본인확인 기관·registry 내부 API 가 받는 본문이 같다.
 */
@DisplayName("HttpClientJson 계약 — 외부 호출의 JSON(RestTemplate 변환기 · WebClient 코덱)")
class HttpClientJsonContractTest {

    @Test
    @DisplayName("RestTemplate — JSON 변환기 하나만 바꿔 끼운다(자리·개수 그대로), 같은 객체를 돌려준다")
    void pinKeepsTheOtherConverters() {
        RestTemplate fresh = new RestTemplate();
        List<String> before = fresh.getMessageConverters().stream().map(c -> c.getClass().getSimpleName()).toList();

        RestTemplate pinned = HttpClientJson.pin(fresh);

        assertThat(pinned).isSameAs(fresh);
        List<String> after = pinned.getMessageConverters().stream().map(c -> c.getClass().getSimpleName()).toList();
        assertThat(after).hasSameSizeAs(before);
        long changed = java.util.stream.IntStream.range(0, before.size()).filter(i -> !before.get(i).equals(after.get(i))).count();
        assertThat(changed).as("바뀐 변환기 수: %s → %s", before, after).isLessThanOrEqualTo(1);
        // 두 번 감싸도 같다
        assertThat(HttpClientJson.pin(pinned).getMessageConverters().stream().map(c -> c.getClass().getSimpleName()).toList()).isEqualTo(after);
    }

    @Test
    @DisplayName("RestTemplate — 요청 본문: 선언 순서 · 시각은 숫자, 응답 본문: 모르는 속성은 버린다")
    @SuppressWarnings("unchecked")
    void restTemplateConverter() {
        HttpMessageConverter<Object> json = (HttpMessageConverter<Object>) HttpClientJson.pin(new RestTemplate()).getMessageConverters().stream()
                .filter(c -> c.canWrite(JsonContractProbe.Wide.class, MediaType.APPLICATION_JSON)).findFirst().orElseThrow();

        assertThat(JsonContractProbe.writes(value -> {
            MockHttpOutputMessage out = new MockHttpOutputMessage();
            json.write(value, MediaType.APPLICATION_JSON, out);
            return out.getBodyAsString(StandardCharsets.UTF_8);
        })).containsExactlyEntriesOf(JsonContractExpectations.WRITE_HTTP_CLIENT);
        assertThat(JsonContractProbe.reads((body, type) ->
                json.read(type, new MockHttpInputMessage(body.getBytes(StandardCharsets.UTF_8)))))
                .containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("WebClient — 코덱도 같은 계약이다(KR 통합인증 클라이언트 · NICE 본인확인)")
    @SuppressWarnings("unchecked")
    void webClientCodecs() {
        ClientCodecConfigurer configurer = ClientCodecConfigurer.create();
        HttpClientJson.pin(configurer);

        // 사용자 코덱은 기본 코덱보다 앞에 온다 — WebClient 가 JSON 에 쓰는 것이 이 둘이다
        Encoder<Object> encoder = (Encoder<Object>) configurer.getWriters().stream()
                .filter(w -> w.canWrite(ResolvableType.forClass(JsonContractProbe.Wide.class), MediaType.APPLICATION_JSON))
                .map(w -> ((EncoderHttpMessageWriter<?>) w).getEncoder()).findFirst().orElseThrow();
        Decoder<Object> decoder = (Decoder<Object>) configurer.getReaders().stream()
                .filter(r -> r.canRead(ResolvableType.forClass(JsonContractProbe.Wide.class), MediaType.APPLICATION_JSON))
                .map(r -> ((DecoderHttpMessageReader<?>) r).getDecoder()).findFirst().orElseThrow();
        DefaultDataBufferFactory buffers = DefaultDataBufferFactory.sharedInstance;

        assertThat(JsonContractProbe.writes(value -> {
            DataBuffer out = encoder.encodeValue(value, buffers, ResolvableType.forInstance(value), MediaType.APPLICATION_JSON, null);
            return out.toString(StandardCharsets.UTF_8);
        })).containsExactlyEntriesOf(JsonContractExpectations.WRITE_HTTP_CLIENT);
        assertThat(JsonContractProbe.reads((body, type) ->
                decoder.decode(buffers.wrap(body.getBytes(StandardCharsets.UTF_8)), ResolvableType.forClass(type), MediaType.APPLICATION_JSON, null)))
                .containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }
}
