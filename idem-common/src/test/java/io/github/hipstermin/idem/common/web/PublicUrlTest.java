package io.github.hipstermin.idem.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("2.0 fix-15 — 공개 주소를 쓰는 꼴: 앞뒤 공백과 끝의 / 를 뗀다(gate 와 hub 가 같은 입력값을 같은 꼴로 읽는다)")
class PublicUrlTest {

    @Test
    @DisplayName("끝의 / 는 몇 개든 뗀다. 경로 · 포트 · 대소문자는 건드리지 않는다. null 은 null")
    void base() {
        assertThat(PublicUrl.base("https://sso.example.org/")).isEqualTo("https://sso.example.org");
        assertThat(PublicUrl.base(" https://sso.example.org// ")).isEqualTo("https://sso.example.org");
        assertThat(PublicUrl.base("http://localhost:8081")).isEqualTo("http://localhost:8081");
        assertThat(PublicUrl.base("https://Example.org/idem/")).isEqualTo("https://Example.org/idem");
        assertThat(PublicUrl.base("")).isEmpty();
        assertThat(PublicUrl.base(null)).isNull();
    }
}
