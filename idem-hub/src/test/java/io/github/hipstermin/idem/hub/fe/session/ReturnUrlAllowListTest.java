package io.github.hipstermin.idem.hub.fe.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

/**
 * 2.0 fix-17 — 동결 문서(PR-2.0-4c)를 코드와 대조하다 나온 작은 수리 둘(하나는 4차 적대적 점검 §3 의 항목).
 *
 * <ul>
 *   <li>hub {@code application.yml} 의 {@code idem.hub.fe.allowed-return-urls} 값 줄 아래에 옛 YAML 시퀀스의 줄 셋이 남아 있었다.
 *       YAML 은 그것을 같은 글자열의 이어진 줄로 읽는다 — 마지막 주소 뒤에 {@code " - http://…"} 가 붙어, 마지막 주소는 어떤 요청과도
 *       맞지 않았다.</li>
 *   <li>화이트리스트를 앞머리만 견줬다 — {@code http://localhost:3000} 을 허용하면 {@code http://localhost:3000.evil.example} 도 통과했다.</li>
 * </ul>
 */
@DisplayName("2.0 fix-17 — returnUrl 화이트리스트: 설정 값이 주소의 목록으로 읽히고, 주소의 경계까지 견준다")
class ReturnUrlAllowListTest {

    static final String KEY = "idem.hub.fe.allowed-return-urls";

    static String configured(String env) throws Exception {
        // 테스트 클래스패스의 application.yml(src/test/resources)이 본 설정을 가린다 — 본 설정 파일을 소스 트리에서 직접 읽는다
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle.kts"))) root = root.getParent();
        assertThat(root).as("저장소 루트").isNotNull();
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("application",
                new FileSystemResource(root.resolve("idem-hub/src/main/resources/application.yml")));
        String raw = sources.stream().filter(s -> s.containsProperty(KEY)).map(s -> String.valueOf(s.getProperty(KEY))).findFirst().orElseThrow();
        MockEnvironment environment = new MockEnvironment();
        if (env != null) environment.setProperty("IDEM_HUB_FE_ALLOWED_RETURN_URLS", env);
        return environment.resolveRequiredPlaceholders(raw);
    }

    @Test
    @DisplayName("application.yml 의 값은 쉼표로 가른 주소의 목록이다 — 값 뒤에 다른 줄이 이어 붙지 않는다(종전: 마지막 주소 뒤에 ' - http://…')")
    void theConfiguredValueIsAListOfUrls() throws Exception {
        for (String env : new String[] {null, "https://a.example.org,https://b.example.org"}) {
            String value = configured(env);
            assertThat(value).as("설정 값").doesNotContain(" ").doesNotContain("${").doesNotContain("\n");
            assertThat(Arrays.asList(value.split(","))).allSatisfy(url -> assertThat(url).matches("https?://[A-Za-z0-9.:-]+"));
        }
        assertThat(configured("https://a.example.org,https://b.example.org")).isEqualTo("https://a.example.org,https://b.example.org");
    }

    @Test
    @DisplayName("허용한 주소의 것만 통과한다 — 앞머리가 같아도 그 뒤가 주소의 경계(/ · ? · # · 끝)가 아니면 다른 주소다")
    void matchesUpToTheBoundaryOfTheAddress() {
        String allowed = "https://portal.example.org";
        assertThat(FeSessionServiceImpl.under("https://portal.example.org", allowed)).isTrue();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org/after-login", allowed)).isTrue();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org?x=1", allowed)).isTrue();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org#top", allowed)).isTrue();
        // 종전에는 통과하던 것들
        assertThat(FeSessionServiceImpl.under("https://portal.example.org.evil.example/x", allowed)).isFalse();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org:8443/x", allowed)).isFalse();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org@evil.example/x", allowed)).isFalse();
        assertThat(FeSessionServiceImpl.under("https://portal.example.orgx", allowed)).isFalse();
        assertThat(FeSessionServiceImpl.under("https://other.example.org/", allowed)).isFalse();
        // 경로까지 적은 허용 값 — 끝이 / 면 그 아래 전부, 아니면 경계까지
        assertThat(FeSessionServiceImpl.under("https://portal.example.org/app/x", "https://portal.example.org/app/")).isTrue();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org/app2", "https://portal.example.org/app")).isFalse();
        assertThat(FeSessionServiceImpl.under("https://portal.example.org/app/x", "https://portal.example.org/app")).isTrue();
    }
}
