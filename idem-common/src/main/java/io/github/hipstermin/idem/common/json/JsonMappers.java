package io.github.hipstermin.idem.common.json;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 매퍼 공장 — 제품이 쓰는 매퍼 구성은 여기 있는 것뿐이다. 매퍼를 직접 만들지 않고({@code JsonMapper.builder()} …) 여기서 받는다.
 *
 * <p>왜 한곳인가: 매퍼의 기본값은 Jackson 판마다 다르다. Jackson 3 의 기본값은 객체 속성을 알파벳 순으로 쓰고, 모르는 속성을 버리고,
 * 원시 타입의 null 과 문서 뒤의 토큰에서 실패한다({@code docs/analysis/spring-boot-4-assessment.md} §9.1). 만드는 곳이 흩어져 있으면
 * 판을 올릴 때 곳곳의 동작이 조용히 달라진다. 이 클래스의 동작은 {@code JsonMappersContractTest} 가 탐침({@code JsonContractProbe})으로 고정한다.
 *
 * <p>바탕은 {@link JsonMapper#builderWithJackson2Defaults()} 다 — 1.x(Jackson 2)가 쓰던 기본값을 그대로 잇는다:
 * 속성은 선언 순서, enum 은 이름, 원시 타입의 null 은 0·false, 문서 뒤의 토큰은 무시. 저장된 값(Redis·아웃박스)과
 * 기관이 받는 응답·웹훅의 모양이 여기에 걸려 있어서 기본값을 "새 판답게" 바꾸지 않는다.
 *
 * <p>부를 때마다 새 매퍼를 준다 — 받은 쪽이 필드에 두고 재사용한다(매퍼는 바꿀 수 없고 스레드 안전하다).
 * Spring Boot 가 자동 구성하는 매퍼(registry·authz 의 {@code JsonMapper} 빈)는 여기를 거치지 않는다 — 각 앱의 {@code application.yml} 이 정한다.
 */
public final class JsonMappers {

    private JsonMappers() {}

    /**
     * 느슨한 매퍼 — 시각은 ISO-8601 문자열로 쓰고, 읽을 때 모르는 속성은 버린다.
     * HTTP 본문(앱의 {@code JsonMapper} 빈), Kafka 소비, 상대가 필드를 더할 수 있는 저장값.
     */
    public static JsonMapper lenient() {
        return base().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    /**
     * 엄격한 매퍼 — 시각은 ISO-8601 문자열로 쓰고, 읽을 때 모르는 속성이 있으면 실패한다.
     * 우리가 쓰고 우리가 읽는 값(Redis 직렬화기, Kafka 발행).
     */
    public static JsonMapper strict() {
        return base().build();
    }

    /**
     * 기본값 그대로의 매퍼 — 문자열·숫자뿐인 값과 트리 읽기에 쓴다. 시각은 숫자(초.나노)로 쓴다
     * (Jackson 2 의 기본 매퍼는 java.time 타입을 아예 다루지 못했다 — 그 차이만 있다).
     */
    public static JsonMapper plain() {
        return JsonMapper.builderWithJackson2Defaults().build();
    }

    /**
     * 외부 호출(HTTP 클라이언트)용 매퍼 — {@code HttpClientJson} 만 쓴다. 1.x 가 쓰던 Spring 기본 변환기의 동작을 잇는다:
     * 시각은 숫자(초.나노)·날짜와 일시는 배열로 쓰고, 읽을 때 모르는 속성은 버린다.
     */
    public static JsonMapper httpClient() {
        return JsonMapper.builderWithJackson2Defaults().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    /**
     * {@link #strict()} 와 같은 구성의 빌더 — 받는 쪽이 설정을 더해야 할 때만 쓴다
     * (값에 타입 정보를 넣는 Redis 직렬화기처럼 Spring 이 빌더를 요구하는 자리).
     */
    public static JsonMapper.Builder strictBuilder() {
        return base();
    }

    private static JsonMapper.Builder base() {
        return JsonMapper.builderWithJackson2Defaults().disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}
