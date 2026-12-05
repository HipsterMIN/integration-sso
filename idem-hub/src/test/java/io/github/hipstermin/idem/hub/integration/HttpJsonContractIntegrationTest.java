package io.github.hipstermin.idem.hub.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.http.MockHttpOutputMessage;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

/**
 * 2.0 직렬화 계약 — <b>MVC 가 실제로 쓰는 JSON 변환기</b>를 전체 컨텍스트에서 꺼내 탐침에 건다.
 *
 * <p>{@code HubJsonContractTest} 는 {@code IdoWebConfig.objectMapper()} 가 만드는 매퍼를 직접 잰다. 그것만으로는
 * "요청·응답 본문이 그 매퍼로 변환된다" 는 결선을 보지 못한다 — Spring Boot 가 자기 매퍼를 따로 만들어 MVC 에 꽂으면
 * 단위 테스트는 통과하고 API 응답만 달라진다(Jackson 3 이행에서 가장 틀어지기 쉬운 곳이다).
 * 이 테스트는 Jackson 의 타입을 모른다 — 이행 뒤에도 그대로 통과해야 한다.
 */
@DisplayName("2.0 직렬화 계약 — MVC 가 실제로 쓰는 JSON 변환기(전체 컨텍스트)")
class HttpJsonContractIntegrationTest extends IntegrationTestBase {

    @Autowired RequestMappingHandlerAdapter adapter;

    @SuppressWarnings("unchecked")
    private HttpMessageConverter<Object> jsonConverter() {
        return (HttpMessageConverter<Object>) adapter.getMessageConverters().stream()
                .filter(c -> c.canWrite(JsonContractProbe.Wide.class, MediaType.APPLICATION_JSON))
                .findFirst().orElseThrow();
    }

    @Test
    @DisplayName("응답 본문 — 선언 순서·ISO 시각·null 포함, 앱의 웹 매퍼와 같다")
    void responseBody() {
        HttpMessageConverter<Object> json = jsonConverter();
        assertThat(JsonContractProbe.writes(value -> {
            MockHttpOutputMessage out = new MockHttpOutputMessage();
            json.write(value, MediaType.APPLICATION_JSON, out);
            return out.getBodyAsString(StandardCharsets.UTF_8);
        })).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO_UTF8_BYTES);
    }

    @Test
    @DisplayName("요청 본문 — 모르는 속성은 버린다, 앱의 웹 매퍼와 같다")
    void requestBody() {
        HttpMessageConverter<Object> json = jsonConverter();
        assertThat(JsonContractProbe.reads((body, type) ->
                json.read(type, new MockHttpInputMessage(body.getBytes(StandardCharsets.UTF_8)))))
                .containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }
}
