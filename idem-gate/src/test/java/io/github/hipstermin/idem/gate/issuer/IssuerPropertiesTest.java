package io.github.hipstermin.idem.gate.issuer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

@DisplayName("2.0 fix-15 — issuer 는 끝의 / 없이 쓴다: 설치 입력값에 / 를 붙여 적어도 토큰의 iss · Discovery 와 hub 가 기관에 알려 주는 값이 같다")
class IssuerPropertiesTest {

    static IssuerProperties bound(String issuer) {
        return new Binder(new MapConfigurationPropertySource(Map.of("idem.gate.issuer.issuer", issuer)))
                .bind("idem.gate.issuer", IssuerProperties.class).get();
    }

    @Test
    @DisplayName("끝의 / 와 앞뒤 공백을 뗀다 — 설정에서 읽을 때 한 번(쓰는 곳은 전부 이 값을 읽는다). 경로 없는 주소는 그대로다")
    void trailingSlashIsDropped() {
        assertThat(bound("https://sso.example.org/").issuer()).isEqualTo("https://sso.example.org");
        assertThat(bound("https://sso.example.org//").issuer()).isEqualTo("https://sso.example.org");
        assertThat(bound(" https://sso.example.org ").issuer()).isEqualTo("https://sso.example.org");
        assertThat(bound("http://localhost:8081").issuer()).isEqualTo("http://localhost:8081");
        // 나머지 값의 기본은 그대로다
        assertThat(bound("https://sso.example.org/").backchannelLogout()).isNotNull();
    }
}
