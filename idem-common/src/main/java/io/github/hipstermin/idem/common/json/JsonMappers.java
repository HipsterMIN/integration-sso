package io.github.hipstermin.idem.common.json;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * JSON 매퍼 공장 — 제품이 쓰는 매퍼 구성은 이 셋뿐이다. 매퍼를 직접 만들지 않고({@code new ObjectMapper()}) 여기서 받는다.
 *
 * <p>왜 한곳인가: 매퍼의 기본값은 Jackson 판마다 다르다(2 → 3 에서 속성 순서·모르는 속성·원시 타입 null·뒤따르는 토큰이 바뀐다 —
 * {@code docs/analysis/spring-boot-4-assessment.md} §9). 만드는 곳이 흩어져 있으면 판을 올릴 때 곳곳의 동작이 조용히 달라진다.
 * 이 클래스의 동작은 {@code JsonMappersContractTest} 가 탐침({@code JsonContractProbe})으로 고정한다.
 *
 * <p>부를 때마다 새 매퍼를 준다 — 받은 쪽이 필드에 두고 재사용한다(매퍼는 스레드 안전하다).
 * Spring Boot 가 자동 구성하는 매퍼(registry·authz 의 {@code ObjectMapper} 빈)는 여기를 거치지 않는다 — 각 앱의 {@code application.yml} 이 정한다.
 */
public final class JsonMappers {

    private JsonMappers() {}

    /**
     * 느슨한 매퍼 — 시각은 ISO-8601 문자열로 쓰고, 읽을 때 모르는 속성은 버린다.
     * HTTP 본문(앱의 {@code ObjectMapper} 빈), Kafka 소비, 상대가 필드를 더할 수 있는 저장값.
     */
    public static ObjectMapper lenient() {
        return strict().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    /**
     * 엄격한 매퍼 — 시각은 ISO-8601 문자열로 쓰고, 읽을 때 모르는 속성이 있으면 실패한다.
     * 우리가 쓰고 우리가 읽는 값(Redis 직렬화기, Kafka 발행).
     */
    public static ObjectMapper strict() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * 기본값 그대로의 매퍼 — java.time 타입을 다루지 않는다(문자열·숫자뿐인 값, 트리 읽기).
     */
    public static ObjectMapper plain() {
        return new ObjectMapper();
    }
}
