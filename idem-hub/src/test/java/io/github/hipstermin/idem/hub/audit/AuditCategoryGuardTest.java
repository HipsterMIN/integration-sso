package io.github.hipstermin.idem.hub.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 감사 분류는 두 곳에 적혀 있다 — DB 의 CHECK({@code chk_audit_event_category})와 관리 콘솔의 감사 조회 화면.
 * 분류를 더하면서 한쪽만 고치면 콘솔에서 그 분류로 걸러 볼 수 없다(2.0 PR-2.0-2e-4a 에서 {@code OIDC} 를 더하며 어긋나 있던 것을 맞췄다).
 */
@DisplayName("감사 분류 — DB 가 받는 분류와 관리 콘솔이 고르게 하는 분류가 같다")
class AuditCategoryGuardTest {

    private static final Pattern CHECK = Pattern.compile("CONSTRAINT chk_audit_event_category\\s+CHECK \\(event_category IN \\(([^)]*)\\)\\)");
    private static final Pattern VERSION = Pattern.compile("^V(\\d+)__");
    private static final Pattern CONSOLE = Pattern.compile("const CATEGORIES = \\[([^\\]]*)\\]");
    private static final Pattern QUOTED = Pattern.compile("'([^']*)'");

    @Test
    @DisplayName("콘솔의 분류 목록은 가장 나중의 마이그레이션이 정한 CHECK 와 같다 — 없는 분류를 고르게 두지 않고, 있는 분류를 빠뜨리지 않는다")
    void consoleOffersExactlyTheCategoriesTheTableAccepts() throws IOException {
        Path root = findRoot();

        Set<String> accepted = null;
        int latest = -1;
        try (Stream<Path> files = Files.list(root.resolve("idem-hub/src/main/resources/db/migration"))) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Matcher version = VERSION.matcher(file.getFileName().toString());
                if (!version.find()) continue;
                Matcher check = CHECK.matcher(Files.readString(file, StandardCharsets.UTF_8));
                Set<String> last = null;
                while (check.find()) last = quoted(check.group(1));
                if (last != null && Integer.parseInt(version.group(1)) > latest) {
                    latest = Integer.parseInt(version.group(1));
                    accepted = last;
                }
            }
        }
        assertThat(accepted).as("chk_audit_event_category 를 정한 마이그레이션").isNotNull();

        Matcher console = CONSOLE.matcher(Files.readString(root.resolve("idem-console-admin/src/pages/Audit.tsx"), StandardCharsets.UTF_8));
        assertThat(console.find()).as("콘솔의 CATEGORIES").isTrue();
        Set<String> offered = quoted(console.group(1));
        assertThat(offered.remove("")).as("'(전체)' 가 있다").isTrue();

        assertThat(offered).isEqualTo(accepted);
        assertThat(accepted).contains("OIDC", "ADMIN", "AUTH");
        assertThat(List.copyOf(offered)).as("고르기 쉽게 가나다(알파벳) 순서로 둔다").isSorted();
    }

    private static Set<String> quoted(String list) {
        Set<String> names = new LinkedHashSet<>();
        Matcher m = QUOTED.matcher(list);
        while (m.find()) names.add(m.group(1));
        return names;
    }

    private static Path findRoot() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null && !Files.exists(p.resolve("settings.gradle.kts"))) p = p.getParent();
        if (p == null) throw new IllegalStateException("settings.gradle.kts 를 찾지 못했다");
        return p;
    }
}
