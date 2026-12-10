package io.github.hipstermin.idem.common.packaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 이미지 빌드 입력 가드 — Gradle 을 돌리는 Dockerfile 은 저장소 루트의 빌드 입력을 빠짐없이 복사한다.
 *
 * <p>왜 테스트로 막는가: Dockerfile 은 빌드 컨텍스트에서 파일을 골라 복사하므로, 루트에 빌드 입력이 하나 늘어도 이미지 빌드는
 * 그것 없이 돈다. {@code lombok.config} 가 그랬다 — 로컬·CI 의 Gradle 빌드는 통과하는데 이미지 빌드만
 * {@code @Jacksonized} 가 Jackson 2 애너테이션을 만들어 컴파일이 깨졌다(2.0 PR-2.0-1b-3, PR #302 의 첫 CI).
 * 이미지 빌드는 push 전 훅이 돌리지 않으므로 여기서 잡는다.
 */
@DisplayName("이미지 빌드 입력 가드 — Gradle 을 돌리는 Dockerfile 은 루트의 빌드 입력을 복사한다")
class DockerBuildInputsGuardTest {

    private static final Path ROOT = findRoot();

    /** Gradle 빌드가 읽는 저장소 루트의 파일·디렉터리. 루트에 빌드 입력을 더하면 여기에도 더한다. */
    private static final List<String> ROOT_BUILD_INPUTS = List.of("gradlew", "gradle/", "settings.gradle.kts", "build.gradle.kts", "lombok.config");

    @Test
    @DisplayName("gradlew 를 부르는 Dockerfile 은 gradlew·gradle/·settings·build·lombok.config 를 모두 복사한다")
    void gradleDockerfilesCopyEveryRootBuildInput() throws IOException {
        List<Path> dockerfiles = gradleDockerfiles();
        assertThat(dockerfiles).as("Gradle 을 돌리는 Dockerfile 을 찾지 못했다 — 가드가 아무것도 보지 않는다").hasSizeGreaterThanOrEqualTo(6);

        List<String> missing = new ArrayList<>();
        for (Path f : dockerfiles) {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            for (String input : ROOT_BUILD_INPUTS) {
                if (!copies(text, input)) missing.add(ROOT.relativize(f).toString().replace('\\', '/') + " — COPY " + input + " 가 없다");
            }
        }
        assertThat(missing).as("이미지 빌드가 루트의 빌드 입력 없이 돈다:\n" + String.join("\n", missing)).isEmpty();
    }

    @Test
    @DisplayName("루트의 빌드 입력 목록이 실제와 같다 — 루트에 있는 설정 파일은 전부 목록에 있다")
    void rootBuildInputListIsComplete() throws IOException {
        for (String input : ROOT_BUILD_INPUTS) {
            assertThat(Files.exists(ROOT.resolve(input))).as("루트에 %s 가 없다", input).isTrue();
        }
        // 루트에 새 빌드 설정 파일(*.kts·*.config·gradle.properties)이 생기면 목록에 넣을지 정하게 한다
        List<String> unlisted = new ArrayList<>();
        try (Stream<Path> files = Files.list(ROOT)) {
            for (Path p : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                String name = p.getFileName().toString();
                boolean buildInput = name.endsWith(".kts") || name.endsWith(".config") || name.equals("gradle.properties");
                if (buildInput && !ROOT_BUILD_INPUTS.contains(name)) unlisted.add(name);
            }
        }
        assertThat(unlisted).as("루트의 빌드 설정 파일이 목록(ROOT_BUILD_INPUTS)에 없다 — Dockerfile 이 복사해야 하는지 정한다").isEmpty();
    }

    @Test
    @DisplayName("gradlew 는 재시도 스크립트로 감싸 부른다 — 저장소의 일시 오류(Maven Central 429)에 이미지 빌드가 죽지 않는다")
    void gradleCallsGoThroughTheRetryScript() throws IOException {
        assertThat(Files.isRegularFile(ROOT.resolve(RETRY_SCRIPT))).as("%s 가 없다", RETRY_SCRIPT).isTrue();
        List<String> problems = new ArrayList<>();
        for (Path f : gradleDockerfiles()) {
            String name = ROOT.relativize(f).toString().replace('\\', '/');
            String text = Files.readString(f, StandardCharsets.UTF_8);
            if (!copies(text, RETRY_SCRIPT)) problems.add(name + " — COPY " + RETRY_SCRIPT + " 가 없다");
            for (String bare : bareGradleCalls(text)) problems.add(name + " — 재시도 없이 부른다: " + bare);
        }
        assertThat(problems).as("이미지 빌드의 Gradle 호출이 재시도 없이 돈다(2.0 fix-7):\n" + String.join("\n", problems)).isEmpty();
    }

    @Test
    @DisplayName("가드가 실제로 본다 — 재시도 없는 호출을 가른다")
    void retryGuardIsNotVacuous() {
        assertThat(bareGradleCalls("RUN ./gradlew :a:bootJar\n")).hasSize(1);
        assertThat(bareGradleCalls("RUN x && \\\n    ./gradlew :a:bootJar \\\n")).hasSize(1);
        assertThat(bareGradleCalls("    sh /usr/local/bin/gradle-retry.sh ./gradlew :a:bootJar \\\n")).isEmpty();
        assertThat(bareGradleCalls("#   ./gradlew :a:bootJar -x test\n")).isEmpty();                                  // 주석
        assertThat(bareGradleCalls("COPY gradlew .\nRUN chmod +x gradlew\n")).isEmpty();                              // 부르는 것이 아니다
    }

    @Test
    @DisplayName("가드가 실제로 본다 — COPY 판정이 예시 문장을 가른다")
    void guardIsNotVacuous() {
        assertThat(copies("COPY gradlew .\nCOPY lombok.config .\n", "lombok.config")).isTrue();
        assertThat(copies("COPY lombok.config        .\n", "lombok.config")).isTrue();
        assertThat(copies("COPY gradle/              gradle/\n", "gradle/")).isTrue();
        assertThat(copies("# COPY lombok.config .\nCOPY build.gradle.kts .\n", "lombok.config")).isFalse();   // 주석은 아니다
        assertThat(copies("COPY idem-common/build.gradle.kts idem-common/\n", "build.gradle.kts")).isFalse();    // 모듈의 것은 아니다
        assertThat(copies("COPY --from=builder /workspace/lombok.config ./\n", "lombok.config")).isFalse();       // 다른 단계에서 가져오는 것은 아니다
    }

    /** Gradle 호출을 감싸는 재시도 스크립트 — 빌드 컨텍스트 루트에서 본 경로. */
    private static final String RETRY_SCRIPT = "scripts/ci/gradle-retry.sh";

    /** 주석이 아닌 줄의 {@code ./gradlew} 호출 가운데 재시도 스크립트를 거치지 않는 것. */
    private static List<String> bareGradleCalls(String dockerfile) {
        List<String> bare = new ArrayList<>();
        for (String line : dockerfile.split("\\R")) {
            String t = line.strip();
            if (t.startsWith("#") || !t.contains("./gradlew ")) continue;
            if (!t.contains("gradle-retry.sh ./gradlew ")) bare.add(t);
        }
        return bare;
    }

    /** 줄 머리의 {@code COPY <input> ...} — 빌드 컨텍스트 루트에서 그 파일을 복사한다. */
    private static boolean copies(String dockerfile, String input) {
        return Pattern.compile("(?m)^COPY\\s+" + Pattern.quote(input) + "\\s+\\S+").matcher(dockerfile).find();
    }

    /** 저장소 안의 Dockerfile 가운데 {@code gradlew} 를 부르는 것. */
    private static List<Path> gradleDockerfiles() throws IOException {
        List<Path> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(ROOT, 4)) {
            for (Path p : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                String rel = "/" + ROOT.relativize(p).toString().replace('\\', '/');
                if (rel.contains("/build/") || rel.contains("/node_modules/") || rel.contains("/.git/") || rel.contains("/.gradle/")) continue;
                if (!p.getFileName().toString().startsWith("Dockerfile")) continue;
                if (Files.readString(p, StandardCharsets.UTF_8).contains("./gradlew")) found.add(p);
            }
        }
        return found;
    }

    private static Path findRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.exists(p.resolve("settings.gradle.kts"))) p = p.getParent();
        if (p == null) throw new IllegalStateException("settings.gradle.kts 를 찾지 못했다");
        return p;
    }
}
