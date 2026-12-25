package io.github.hipstermin.idem.hub;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 2.0 fix-16 (4차 적대적 점검 — "부르는 곳이 없는 것") — 지운 엔드포인트가 되살아나지 않게 지킨다.
 *
 * <ul>
 *   <li>{@code /api/ext/**} — 회원 포털이 쓰던 프록시. 받은 요청을 registry 의 같은 경로로 넘겼는데, 그 경로를 받는 API 가 저장소에 없었다.
 *       인증도 요청 한도도 없이 안쪽 서비스로 요청을 넘기는 문이었다.</li>
 *   <li>{@code /api/v1/sp/**} — SP 수신 API(회원 조회 · 등록 · 탈퇴 통지). 부르는 곳이 없었다.</li>
 * </ul>
 * 컨트롤러의 매핑(코어 · KR 에디션 · 플러그인의 main)에 그 경로가 다시 생기면 실패한다. gate 쪽은 {@code GateExistingPathsGuardTest} 가 본다.
 */
@DisplayName("2.0 fix-16 — 지운 엔드포인트(/api/ext/** · /api/v1/sp/**)가 hub 에 다시 생기지 않는다")
class RemovedEndpointsGuardTest {

    private static final Path ROOT = findRoot();

    private static final List<String> SCAN_DIRS = List.of("idem-hub/src/main/java", "editions/idem-kr-hub/src/main/java",
            "plugins/idem-plugin-mock-auth/src/main/java", "plugins/idem-plugin-nice-oacx/src/main/java", "plugins/idem-plugin-anyid/src/main/java");

    /** 매핑 애너테이션 안의 경로 글자 — {@code @RequestMapping("/api/ext")}, {@code @GetMapping(value = {"/api/v1/sp/x"})} … */
    private static final Pattern MAPPING = Pattern.compile("@(?:Request|Get|Post|Put|Delete|Patch)Mapping\\s*\\(([^)]*)\\)");
    private static final Pattern REMOVED = Pattern.compile("\"(/api/ext(?:/[^\"]*)?|/api/v1/sp(?:/[^\"]*)?)\"");

    @Test
    @DisplayName("컨트롤러의 매핑에 /api/ext · /api/v1/sp 가 없다")
    void removedPathsAreNotMappedAgain() throws IOException {
        List<String> found = new ArrayList<>();
        for (String dir : SCAN_DIRS) {
            Path base = ROOT.resolve(dir);
            if (!Files.isDirectory(base)) continue;
            try (Stream<Path> files = Files.walk(base)) {
                for (Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) {
                    Matcher mapping = MAPPING.matcher(Files.readString(file));
                    while (mapping.find()) {
                        Matcher removed = REMOVED.matcher(mapping.group(1));
                        while (removed.find()) found.add(ROOT.relativize(file) + " → " + removed.group(1));
                    }
                }
            }
        }
        assertThat(found).as("지운 엔드포인트가 다시 매핑됐다 — 2.0 fix-16 이 지운 까닭을 먼저 읽는다(CHANGELOG)").isEmpty();
    }

    @Test
    @DisplayName("이 가드는 실제로 잡는다 — 지운 컨트롤러의 매핑 글자를 넣어 본다(가드가 헛돌지 않는지)")
    void theGuardActuallyMatches() {
        for (String source : new String[] {
                "@RequestMapping(\"/api/ext\")", "@GetMapping(\"/api/ext/members/{id}\")", "@RequestMapping(\"/api/v1/sp\")",
                "@PostMapping(value = {\"/api/v1/sp/member/query\"})"}) {
            Matcher mapping = MAPPING.matcher(source);
            assertThat(mapping.find()).as(source).isTrue();
            assertThat(REMOVED.matcher(mapping.group(1)).find()).as(source).isTrue();
        }
        // 닮았지만 다른 경로는 잡지 않는다
        for (String source : new String[] {"@RequestMapping(\"/api/v1/slo\")", "@GetMapping(\"/api/extension\")", "@RequestMapping(\"/api/v1/sps\")"}) {
            Matcher mapping = MAPPING.matcher(source);
            assertThat(mapping.find()).isTrue();
            assertThat(REMOVED.matcher(mapping.group(1)).find()).as(source).isFalse();
        }
    }

    private static Path findRoot() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null && !Files.exists(p.resolve("settings.gradle.kts"))) p = p.getParent();
        if (p == null) throw new IllegalStateException("저장소 루트(settings.gradle.kts)를 찾지 못했다");
        return p;
    }
}
