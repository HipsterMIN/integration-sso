package io.github.hipstermin.idem.gate.config;

import io.github.hipstermin.idem.common.json.JsonMappers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * gate 의 {@code RedisTemplate<String, Object>} (S6 점검에서 발견한 기동 결함 수정).
 *
 * <p>{@code PkceService} 가 이 타입을 요구하지만 Boot 기본 빈은 {@code RedisTemplate<Object, Object>} 라 제네릭이
 * 맞지 않아 컨텍스트가 뜨지 않았다(설치본의 gate 는 기동하지 못했다). 키는 문자열, 값은 JSON 으로 둔다.
 */
@Configuration
public class GateRedisConfig {

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        StringRedisSerializer keys = new StringRedisSerializer();
        GenericJacksonJsonRedisSerializer values = typedJson();
        template.setKeySerializer(keys);
        template.setHashKeySerializer(keys);
        template.setValueSerializer(values);
        template.setHashValueSerializer(values);
        template.afterPropertiesSet();
        return template;
    }

    /**
     * 값에 타입 정보({@code @class})를 넣는 JSON 직렬화기 — 1.x 의 {@code new GenericJackson2JsonRedisSerializer()} 와 같은 모양이다
     * (문자열은 JSON 문자열 그대로, 객체는 {@code @class} 와 함께). 읽을 타입을 값이 정하므로 gate 자신이 쓴 값에만 쓴다.
     */
    static GenericJacksonJsonRedisSerializer typedJson() {
        return GenericJacksonJsonRedisSerializer.builder(JsonMappers::strictBuilder)
                .enableUnsafeDefaultTyping()
                .enableSpringCacheNullValueSupport()
                .build();
    }
}
