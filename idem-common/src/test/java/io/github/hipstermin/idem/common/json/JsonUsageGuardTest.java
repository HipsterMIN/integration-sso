package io.github.hipstermin.idem.common.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * JSON 사용 가드 — 제품 코드(모든 모듈의 {@code src/main/java})는 매퍼를 {@link JsonMappers} 에서 받고,
 * 트리에서 값을 꺼낼 때 {@link JsonNodes} 를 거친다.
 *
 * <p>왜 테스트로 막는가: 두 가지 모두 Jackson 판에 따라 동작이 달라지는 지점이고(매퍼 기본값, {@code asText()}·{@code asInt()} 의 뜻 —
 * {@code docs/analysis/spring-boot-4-assessment.md} §9), 한 곳이라도 직접 쓰면 그 곳만 조용히 다른 동작을 한다.
 * 테스트 코드는 대상이 아니다(응답을 읽어 확인하는 쪽이라 판의 차이가 곧 실패로 드러난다).
 *
 * <p>셋째 가드는 테스트 코드까지 본다: Jackson 2 의 구현 패키지를 쓰지 않는다. hub 에는 jjwt 와 JSON 스키마 검증기가
 * Jackson 2 {@code databind} 를 끌고 와서 {@code com.fasterxml.jackson.databind.ObjectMapper} 가 여전히 컴파일된다 —
 * 그렇게 만든 매퍼는 Spring 의 변환기와 다른 라이브러리라 조용히 다른 JSON 을 낸다.
 */
@DisplayName("JSON 사용 가드 — 매퍼는 JsonMappers, 트리 읽기는 JsonNodes, Jackson 2 구현은 쓰지 않는다")
class JsonUsageGuardTest {

    private static final Path ROOT = findRoot();

    /** 매퍼를 직접 만든다. */
    private static final Pattern NEW_MAPPER = Pattern.compile(
            "new\\s+(?:[\\w.]+\\.)?(ObjectMapper|JsonMapper)\\s*\\(|JsonMapper\\s*\\.\\s*builder\\w*\\s*\\(|Jackson2?ObjectMapperBuilder");

    /** 트리 노드의 값 접근자를 직접 부른다({@code JsonNodes.asText(...)} 는 아니다). */
    private static final Pattern DIRECT_ACCESSOR = Pattern.compile(
            "(?<!JsonNodes)\\.(asText|asString|asInt|asLong|asDouble|asBoolean|textValue|stringValue|isTextual|fieldNames)\\s*\\(");

    /** Jackson 2 의 구현 패키지. 애너테이션({@code com.fasterxml.jackson.annotation})은 Jackson 3 도 같은 것을 쓴다. */
    private static final Pattern JACKSON2_IMPL = Pattern.compile("com\\.fasterxml\\.jackson\\.(?!annotation\\b)\\w+");

    private static final String FACTORY = "idem-common/src/main/java/io/github/hipstermin/idem/common/json/JsonMappers.java";
    private static final String HELPER = "idem-common/src/main/java/io/github/hipstermin/idem/common/json/JsonNodes.java";
    private static final String SELF = "idem-common/src/test/java/io/github/hipstermin/idem/common/json/JsonUsageGuardTest.java";

    @Test
    @DisplayName("제품 코드는 매퍼를 직접 만들지 않는다 — JsonMappers.lenient()·strict()·plain()")
    void mappersComeFromTheFactory() throws IOException {
        List<String> violations = scan(mainSourceRoots(), NEW_MAPPER, Set.of(FACTORY));
        assertThat(violations).as("매퍼는 JsonMappers 에서 받는다(구성이 흩어지면 Jackson 판을 올릴 때 곳곳이 조용히 달라진다). 위반:\n"
                + String.join("\n", violations)).isEmpty();
    }

    @Test
    @DisplayName("제품 코드는 트리 노드의 asText()·asInt()… 를 직접 부르지 않는다 — JsonNodes.asText(node)")
    void treeValuesGoThroughTheHelper() throws IOException {
        List<String> violations = scan(mainSourceRoots(), DIRECT_ACCESSOR, Set.of(HELPER));
        assertThat(violations).as("트리에서 값을 꺼낼 때는 JsonNodes 를 거친다(같은 이름의 메서드가 Jackson 판마다 다르게 답한다). 위반:\n"
                + String.join("\n", violations)).isEmpty();
    }

    @Test
    @DisplayName("제품·테스트 코드는 Jackson 2 의 구현(databind·core·datatype …)을 쓰지 않는다 — 애너테이션만 그대로")
    void noJackson2Implementation() throws IOException {
        List<String> violations = scan(allSourceRoots(), JACKSON2_IMPL, Set.of(SELF));
        assertThat(violations).as("Jackson 은 tools.jackson(3.x)을 쓴다. com.fasterxml.jackson 에서 남는 것은 annotation 뿐이다. 위반:\n"
                + String.join("\n", violations)).isEmpty();
    }

    @Test
    @DisplayName("가드가 실제로 본다 — 소스 루트를 여럿 찾고, 금지 패턴이 예시 문장을 잡는다")
    void guardIsNotVacuous() throws IOException {
        assertThat(mainSourceRoots()).hasSizeGreaterThanOrEqualTo(10);
        assertThat(allSourceRoots()).hasSizeGreaterThan(mainSourceRoots().size() + 9);   // test·testFixtures 까지
        assertThat(JACKSON2_IMPL.matcher("import com.fasterxml.jackson.databind.ObjectMapper;").find()).isTrue();
        assertThat(JACKSON2_IMPL.matcher("x = new com.fasterxml.jackson.core.JsonFactory();").find()).isTrue();
        assertThat(JACKSON2_IMPL.matcher("import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;").find()).isTrue();
        assertThat(JACKSON2_IMPL.matcher("import com.fasterxml.jackson.annotation.JsonProperty;").find()).isFalse();
        assertThat(JACKSON2_IMPL.matcher("import tools.jackson.databind.ObjectMapper;").find()).isFalse();
        assertThat(DIRECT_ACCESSOR.matcher("String s = node.path(\"a\").asText();").find()).isTrue();
        assertThat(DIRECT_ACCESSOR.matcher("String s = node.path(\"a\")\n        .asText(null);").find()).isTrue();
        assertThat(DIRECT_ACCESSOR.matcher("String s = JsonNodes.asText(node.path(\"a\"));").find()).isFalse();
        assertThat(NEW_MAPPER.matcher("ObjectMapper om = new ObjectMapper();").find()).isTrue();
        assertThat(NEW_MAPPER.matcher("x = new tools.jackson.databind.ObjectMapper().valueToTree(v);").find()).isTrue();   // 패키지 이름을 풀어 쓴 것도
        assertThat(NEW_MAPPER.matcher("JsonMapper m = JsonMapper.builderWithJackson2Defaults().build();").find()).isTrue();
        assertThat(NEW_MAPPER.matcher("ObjectMapper om = JsonMappers.lenient();").find()).isFalse();
    }

    private static List<String> scan(List<Path> roots, Pattern forbidden, Set<String> allowedFiles) throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path root : roots) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                    String rel = ROOT.relativize(f).toString().replace('\\', '/');
                    if (allowedFiles.contains(rel)) continue;
                    String text = Files.readString(f, StandardCharsets.UTF_8);
                    Matcher m = forbidden.matcher(text);
                    while (m.find()) {
                        long line = text.substring(0, m.start()).chars().filter(c -> c == '\n').count() + 1;
                        violations.add(rel + ":" + line + "  " + m.group().trim());
                    }
                }
            }
        }
        return violations;
    }

    /** 저장소 안의 모든 {@code src/main/java} — 모듈이 늘어도 따로 등록하지 않는다. */
    private static List<Path> mainSourceRoots() throws IOException {
        return sourceRoots("main"::equals);
    }

    /** 저장소 안의 모든 {@code src/<소스 집합>/java} — main·test·testFixtures(통합 테스트도 {@code src/test} 에 있다). */
    private static List<Path> allSourceRoots() throws IOException {
        return sourceRoots(sourceSet -> true);
    }

    private static List<Path> sourceRoots(Predicate<String> sourceSet) throws IOException {
        List<Path> roots = new ArrayList<>();
        try (Stream<Path> dirs = Files.walk(ROOT, 5)) {
            dirs.filter(Files::isDirectory)
                    .filter(p -> p.getNameCount() >= 3 && p.endsWith("java") && p.getParent().getParent().endsWith("src")
                            && sourceSet.test(p.getParent().getFileName().toString()))
                    .filter(p -> {
                        String rel = "/" + ROOT.relativize(p).toString().replace('\\', '/') + "/";
                        return !rel.contains("/build/") && !rel.contains("/node_modules/") && !rel.contains("/.git/") && !rel.contains("/.gradle/");
                    })
                    .forEach(roots::add);
        }
        return roots;
    }

    private static Path findRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.exists(p.resolve("settings.gradle.kts"))) p = p.getParent();
        if (p == null) throw new IllegalStateException("settings.gradle.kts 를 찾지 못했다");
        return p;
    }
}
