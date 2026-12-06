package io.github.hipstermin.idem.hub.handoff.validate;

import static org.assertj.core.api.Assertions.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * CallbackUrlValidator — Callback URL 화이트리스트 검증 단위 테스트
 *
 * <p>검증 전략 (구현 우선순위):
 * <ol>
 *   <li>완전 일치 — whitelist에 URL이 그대로 있으면 통과</li>
 *   <li>와일드카드 — {@code *.domain.com} 패턴 지원</li>
 *   <li>접두사 일치 — {@code https://domain.com}으로 시작하면 통과</li>
 * </ol>
 *
 * <p>스킵 조건:
 * <ul>
 *   <li>requestedUrl이 null 또는 blank → 검증 스킵 (예외 미발생)</li>
 *   <li>whitelist가 null 또는 empty → (D2) 콜백 거부</li>
 * </ul>
 *
 * <p>차단 시: PlatformException(AGENCY_CALLBACK_BLOCKED) 발생
 */
@DisplayName("CallbackUrlValidator — Callback URL 화이트리스트 검증")
class CallbackUrlValidatorTest {

    private CallbackUrlValidator validator;

    private static final String CID               = "test-cid-001";
    private static final String ALLOWED_URL        = "https://agency.example.com/callback";
    private static final String BLOCKED_URL        = "https://evil.com/steal";
    private static final List<String> WHITELIST_SINGLE = List.of(ALLOWED_URL);

    @BeforeEach
    void setUp() {
        validator = new CallbackUrlValidator();
    }

    // ════════════════════════════════════════════════════════════════════════
    // Nested 1: 검증 스킵 조건
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("검증 스킵 조건")
    class SkipValidation {

        @Test
        @DisplayName("requestedUrl이 null이면 검증 스킵 — 예외 미발생")
        void nullRequestedUrl_skips() {
            assertThatCode(() ->
                    validator.validate(null, WHITELIST_SINGLE, CID)
            ).doesNotThrowAnyException();
        }

        @ParameterizedTest(name = "requestedUrl=\"{0}\" → 스킵")
        @ValueSource(strings = {"", "  ", "\t", "\n"})
        @DisplayName("requestedUrl이 blank이면 검증 스킵")
        void blankRequestedUrl_skips(String blank) {
            assertThatCode(() ->
                    validator.validate(blank, WHITELIST_SINGLE, CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("(D2) whitelist가 null이면 콜백 거부 — AGENCY_CALLBACK_BLOCKED (종전 PoC 스킵 제거)")
        void nullWhitelist_blocks() {
            assertThatThrownBy(() -> validator.validate(BLOCKED_URL, null, CID))
                    .isInstanceOf(PlatformException.class)
                    .satisfies(e -> assertThat(((PlatformException) e).getErrorCode())
                            .isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED));
        }

        @Test
        @DisplayName("(D2) whitelist가 빈 리스트이면 콜백 거부 — AGENCY_CALLBACK_BLOCKED")
        void emptyWhitelist_blocks() {
            assertThatThrownBy(() -> validator.validate(BLOCKED_URL, Collections.emptyList(), CID))
                    .isInstanceOf(PlatformException.class);
        }

        @Test
        @DisplayName("whitelist가 null이고 requestedUrl도 null이면 스킵")
        void bothNull_skips() {
            assertThatCode(() ->
                    validator.validate(null, null, CID)
            ).doesNotThrowAnyException();
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Nested 2: 완전 일치 검증
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("완전 일치 검증")
    class ExactMatch {

        @Test
        @DisplayName("URL이 whitelist에 그대로 있으면 통과")
        void exactMatch_allowed() {
            assertThatCode(() ->
                    validator.validate(ALLOWED_URL, WHITELIST_SINGLE, CID)
            ).doesNotThrowAnyException();
        }

        @ParameterizedTest(name = "허용={0}, 요청={1} → 통과")
        @CsvSource({
                "https://agency.example.com/callback,  https://agency.example.com/callback",
                "https://sso.gov.kr/done,              https://sso.gov.kr/done",
                "http://localhost:8080/cb,              http://localhost:8080/cb"
        })
        @DisplayName("완전 일치 다양한 케이스 — 모두 통과")
        void exactMatch_various(String allowed, String requested) {
            String req = requested.trim();
            assertThatCode(() ->
                    validator.validate(req, List.of(allowed.trim()), CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("URL이 whitelist에 없으면 AGENCY_CALLBACK_BLOCKED 예외 발생")
        void exactMatch_blocked() {
            assertThatThrownBy(() ->
                    validator.validate(BLOCKED_URL, WHITELIST_SINGLE, CID)
            )
                    .isInstanceOf(PlatformException.class)
                    .satisfies(ex -> {
                        PlatformException pe = (PlatformException) ex;
                        assertThat(pe.getErrorCode()).isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED);
                        assertThat(pe.getCorrelationId()).isEqualTo(CID);
                    });
        }

        @Test
        @DisplayName("대소문자 불일치는 차단 (대소문자 구분)")
        void caseInsensitive_blocked() {
            // URL 비교는 대소문자 구분
            assertThatThrownBy(() ->
                    validator.validate(
                            ALLOWED_URL.toUpperCase(),
                            WHITELIST_SINGLE,
                            CID
                    )
            ).isInstanceOf(PlatformException.class);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Nested 3: 와일드카드 패턴 검증 (*.domain.com)
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("와일드카드 패턴 검증 (*.domain.com)")
    class WildcardMatch {

        @Test
        @DisplayName("*.domain.com — 서브도메인 URL 허용")
        void wildcard_subdomain_allowed() {
            List<String> whitelist = List.of("*.agency.example.com");

            assertThatCode(() ->
                    validator.validate("https://auth.agency.example.com/callback", whitelist, CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("*.domain.com — 여러 레벨 서브도메인 허용")
        void wildcard_multiLevel_subdomain_allowed() {
            List<String> whitelist = List.of("*.example.com");

            // sub.example.com → endsWith(".example.com") → 허용
            assertThatCode(() ->
                    validator.validate("https://sub.example.com/path", whitelist, CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("*.domain.com — 루트 도메인 자체도 허용 (suffix 제거 후 equals)")
        void wildcard_rootDomain_allowed() {
            List<String> whitelist = List.of("*.example.com");

            // host=example.com, suffix=.example.com → suffix.substring(1)=example.com
            assertThatCode(() ->
                    validator.validate("https://example.com/callback", whitelist, CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("*.domain.com — 다른 도메인은 차단")
        void wildcard_differentDomain_blocked() {
            List<String> whitelist = List.of("*.agency.example.com");

            assertThatThrownBy(() ->
                    validator.validate("https://evil.com/steal", whitelist, CID)
            ).isInstanceOf(PlatformException.class)
                    .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode())
                            .isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED));
        }

        @Test
        @DisplayName("*.domain.com — 유사 도메인(evil.agency.example.com.hack.com)은 차단")
        void wildcard_spoofedDomain_blocked() {
            List<String> whitelist = List.of("*.agency.example.com");

            // host=agency.example.com.hack.com → endsWith(".agency.example.com") == false
            assertThatThrownBy(() ->
                    validator.validate("https://agency.example.com.hack.com/cb", whitelist, CID)
            ).isInstanceOf(PlatformException.class);
        }

        @Test
        @DisplayName("*.domain.com — 잘못된 URI 형식은 차단 (파싱 예외 처리)")
        void wildcard_invalidUri_blocked() {
            List<String> whitelist = List.of("*.agency.example.com");

            // 완전 일치도 아니고, 와일드카드 파싱 실패 → false → 예외
            assertThatThrownBy(() ->
                    validator.validate("not a valid uri !!!!", whitelist, CID)
            ).isInstanceOf(PlatformException.class);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Nested 4: 접두사 일치 검증 (prefix match)
    // ════════════════════════════════════════════════════════════════════════
    // ════════════════════════════════════════════════════════════════════════
    // 2.0 PR-2.0-fix-2: 와일드카드는 https 만 · 경로의 점 구간 · 로그에 찍는 꼴
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("와일드카드의 스킴 · 경로의 점 구간 (2.0 fix-2)")
    class SchemeAndDotSegments {

        private void blocked(String requested, List<String> whitelist) {
            assertThatThrownBy(() -> validator.validate(requested, whitelist, CID)).as(requested)
                    .isInstanceOf(PlatformException.class)
                    .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode()).isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED));
        }

        private void allowed(String requested, List<String> whitelist) {
            assertThatCode(() -> validator.validate(requested, whitelist, CID)).as(requested).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("와일드카드 규칙은 https 만 맞는다 — http 로 내려간 콜백 · 다른 스킴(javascript · 앱 스킴)은 호스트가 맞아도 차단")
        void wildcard_httpsOnly() {
            List<String> whitelist = List.of("*.agency.example.com");
            allowed("https://auth.agency.example.com/callback", whitelist);
            allowed("HTTPS://auth.agency.example.com:8443/callback?x=1", whitelist);
            blocked("http://auth.agency.example.com/callback", whitelist);
            blocked("javascript://auth.agency.example.com/%0aalert(1)", whitelist);
            blocked("myapp://auth.agency.example.com/callback", whitelist);
            blocked("ftp://auth.agency.example.com/callback", whitelist);
        }

        @Test
        @DisplayName("http 콜백은 주소를 그대로 적거나 접두사로 적으면 된다 — 와일드카드와 같이 있어도")
        void http_viaExactOrPrefix() {
            List<String> whitelist = List.of("*.agency.example.com", "http://dev.agency.example.com:8084", "http://legacy.agency.example.com/cb");
            allowed("http://dev.agency.example.com:8084/agency/callback", whitelist);
            allowed("http://legacy.agency.example.com/cb", whitelist);
            blocked("http://other.agency.example.com/callback", whitelist);
        }

        @Test
        @DisplayName("접두사 규칙: 경로의 점 구간은 차단 — 브라우저가 접어서 적은 경로 밖으로 나간다. 인코딩된 점(%2e)과 역슬래시도 같이 본다")
        void prefix_dotSegmentsBlocked() {
            List<String> whitelist = List.of("https://agency.example.com/app");
            for (String bad : List.of("https://agency.example.com/app/../admin", "https://agency.example.com/app/./cb", "https://agency.example.com/app/..",
                    "https://agency.example.com/app/%2e%2e/admin", "https://agency.example.com/app/%2E%2E/admin", "https://agency.example.com/app/.%2e/admin",
                    "https://agency.example.com/app/..\\admin", "https://agency.example.com/app/x/../../admin?y=1")) {
                blocked(bad, whitelist);
            }
        }

        @Test
        @DisplayName("경로 매개변수가 붙은 점 구간(..;x)도 차단 — 서블릿 컨테이너는 ; 뒤를 떼고 구간을 접는다. 이름에 붙은 매개변수는 그대로 통과한다")
        void prefix_dotSegmentsWithPathParametersBlocked() {
            List<String> whitelist = List.of("https://agency.example.com/app");
            for (String bad : List.of("https://agency.example.com/app/..;/admin", "https://agency.example.com/app/..;x=1/admin",
                    "https://agency.example.com/app/.;a/cb", "https://agency.example.com/app/%2e%2E;jsessionid=AB/admin")) {
                blocked(bad, whitelist);
            }
            for (String good : List.of("https://agency.example.com/app/cb;jsessionid=AB.CD", "https://agency.example.com/app/v1;a=../cb",
                    "https://agency.example.com/app/;a=1/cb", "https://agency.example.com/app/cb?next=..;/x")) {
                allowed(good, whitelist);
            }
        }

        @Test
        @DisplayName("점이 든 이름 · 쿼리 안의 점 구간은 그대로 통과한다 — 막는 것은 경로의 . 과 .. 구간뿐이다")
        void prefix_dotsInNamesAllowed() {
            List<String> whitelist = List.of("https://agency.example.com/app");
            for (String good : List.of("https://agency.example.com/app/v1.2/cb.do", "https://agency.example.com/app/.well-known/cb", "https://agency.example.com/app/a..b/cb",
                    "https://agency.example.com/app/cb?next=../x", "https://agency.example.com/app/cb?next=%2e%2e%2Fx", "https://agency.example.com/app")) {
                allowed(good, whitelist);
            }
            assertThat(CallbackUrlValidator.hasDotSegment("https://agency.example.com")).isFalse();
            assertThat(CallbackUrlValidator.hasDotSegment("https://agency.example.com?x=/../y")).isFalse();
            assertThat(CallbackUrlValidator.hasDotSegment("https://agency.example.com/a#/../b")).isFalse();
        }

        @Test
        @DisplayName("와일드카드 규칙도 경로의 점 구간은 차단. 정확히 적은 주소는 적은 그대로 맞는다")
        void wildcard_dotSegmentsBlocked() {
            blocked("https://auth.agency.example.com/app/../admin", List.of("*.agency.example.com"));
            allowed("https://auth.agency.example.com/app/../admin", List.of("https://auth.agency.example.com/app/../admin"));
        }

        @Test
        @DisplayName("주소로 읽히지 않는 값은 종전대로다 — 접두사 규칙은 글자로 보고(보낼 때 인코딩된다), 와일드카드 규칙은 받지 않는다")
        void unparsable_asBefore() {
            allowed("https://agency.example.com/cb?name=a b", List.of("https://agency.example.com"));
            allowed("https://agency.example.com/cb?q={x}", List.of("https://agency.example.com"));
            blocked("https://auth.agency.example.com/cb?name=a b", List.of("*.agency.example.com"));
            blocked("https://agency.example.com\\@evil.example/", List.of("https://agency.example.com"));
            blocked("https://agency.example.com@evil.example/", List.of("https://agency.example.com"));
        }

        @Test
        @DisplayName("로그에 찍는 꼴: 줄바꿈 같은 제어 문자는 물음표가 된다 — 요청이 준 값으로 로그 줄을 꾸밀 수 없다. 500자에서 자른다")
        void printable() {
            assertThat(CallbackUrlValidator.printable("https://evil.example/x\r\n2026-12-06 WARN 가짜 줄\t끝")).isEqualTo("https://evil.example/x??2026-12-06 WARN 가짜 줄?끝");
            assertThat(CallbackUrlValidator.printable("https://agency.example.com/cb?name=한글")).isEqualTo("https://agency.example.com/cb?name=한글");
            assertThat(CallbackUrlValidator.printable("a".repeat(600))).hasSize(501).endsWith("…");
        }
    }

    @Nested
    @DisplayName("접두사 일치 검증 (prefix)")
    class PrefixMatch {

        @ParameterizedTest(name = "허용={0}, 요청={1} → 통과")
        @CsvSource({
                // whitelist entry (origin),       requested URL
                "https://agency.example.com,        https://agency.example.com/callback",
                "https://agency.example.com,        https://agency.example.com/callback?state=abc",
                "https://agency.example.com,        https://agency.example.com",
        })
        @DisplayName("허용 도메인 접두사 — 하위 경로/쿼리 파라미터 URL 통과")
        void prefix_pathAndQuery_allowed(String allowed, String requested) {
            assertThatCode(() ->
                    validator.validate(requested.trim(), List.of(allowed.trim()), CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("접두사 일치 — 슬래시 없이 다른 도메인으로 이어지는 URL 차단 (evil.com.hack.com 방지)")
        void prefix_spoofedDomain_blocked() {
            // allowed=https://agency.example.com
            // requested=https://agency.example.com.evil.com/cb
            // → remainder=".evil.com/cb" → startsWith("/")? NO → 차단
            List<String> whitelist = List.of("https://agency.example.com");

            assertThatThrownBy(() ->
                    validator.validate("https://agency.example.com.evil.com/cb", whitelist, CID)
            ).isInstanceOf(PlatformException.class)
                    .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode())
                            .isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED));
        }

        @Test
        @DisplayName("접두사 일치 — 완전히 다른 도메인은 차단")
        void prefix_differentDomain_blocked() {
            List<String> whitelist = List.of("https://agency.example.com");

            assertThatThrownBy(() ->
                    validator.validate("https://evil.com/steal", whitelist, CID)
            ).isInstanceOf(PlatformException.class);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Nested 5: 복합 whitelist 검증
    // ════════════════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("복합 whitelist 검증")
    class MultipleWhitelist {

        @Test
        @DisplayName("여러 항목 중 하나라도 일치하면 통과")
        void multipleEntries_oneMatch_allowed() {
            List<String> whitelist = List.of(
                    "https://agency-a.example.com/callback",
                    "https://agency-b.example.com/callback",
                    "*.agency-c.example.com"
            );

            // 첫 번째 항목 완전 일치
            assertThatCode(() ->
                    validator.validate("https://agency-a.example.com/callback", whitelist, CID)
            ).doesNotThrowAnyException();

            // 와일드카드 일치
            assertThatCode(() ->
                    validator.validate("https://sub.agency-c.example.com/cb", whitelist, CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("어떤 항목과도 일치하지 않으면 차단")
        void multipleEntries_noMatch_blocked() {
            List<String> whitelist = List.of(
                    "https://agency-a.example.com/callback",
                    "*.agency-b.example.com"
            );

            assertThatThrownBy(() ->
                    validator.validate("https://evil.com/steal", whitelist, CID)
            ).isInstanceOf(PlatformException.class)
                    .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode())
                            .isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED));
        }

        @Test
        @DisplayName("whitelist에 blank 항목이 섞여 있어도 유효 항목으로 검증")
        void whitelist_withBlankEntries_stillValidates() {
            // blank 항목은 matches() 내부에서 false 반환 → 다음 항목으로 진행
            List<String> whitelist = List.of(
                    "",
                    "  ",
                    ALLOWED_URL
            );

            assertThatCode(() ->
                    validator.validate(ALLOWED_URL, whitelist, CID)
            ).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("correlationId가 null이어도 PlatformException에 null correlationId 포함")
        void blockedUrl_nullCorrelationId_exceptionContainsNull() {
            assertThatThrownBy(() ->
                    validator.validate(BLOCKED_URL, WHITELIST_SINGLE, null)
            )
                    .isInstanceOf(PlatformException.class)
                    .satisfies(ex -> {
                        PlatformException pe = (PlatformException) ex;
                        assertThat(pe.getErrorCode()).isEqualTo(PlatformErrorCode.AGENCY_CALLBACK_BLOCKED);
                        // correlationId가 null이어도 예외 생성은 정상 동작
                        assertThat(pe.getCorrelationId()).isNull();
                    });
        }
    }
}
