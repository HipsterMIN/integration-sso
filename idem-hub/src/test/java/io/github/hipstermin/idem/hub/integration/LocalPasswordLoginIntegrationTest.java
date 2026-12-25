package io.github.hipstermin.idem.hub.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.hipstermin.idem.common.crypto.CryptoProviders;
import io.github.hipstermin.idem.common.util.ApiKeyHashUtil;
import io.github.hipstermin.idem.hub.credential.TotpCodes;
import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.fe.session.FeSessionCookie;
import io.github.hipstermin.idem.hub.fe.session.FeSessionService;
import io.github.hipstermin.idem.hub.infrastructure.jpa.entity.AgencyMetaJpaEntity;
import io.github.hipstermin.idem.hub.infrastructure.jpa.repository.AgencyMetaJpaRepository;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 2.0 PR-2.0-2f-2 끝-끝: 실제 hub(PostgreSQL · Redis) + registry(WireMock). 브라우저처럼 한 홉씩 간다 —
 * 진입 → 인증 수단 LOCAL_PASSWORD 의 화면 → 비밀번호 → (바꾸기 · 2단계) → 로그인 프런트로 복귀 → 기관 콜백.
 */
@DisplayName("아이디 · 비밀번호 로그인 통합 — hub 전체 + 실제 PostgreSQL · Redis: 화면의 걸음, 브라우저 묶기, 1회용 값, 잠금, 2단계, 세션 끝내기")
class LocalPasswordLoginIntegrationTest extends IntegrationTestBase {

    /** hub 가 브라우저를 되돌릴 자기 주소 — 기동 시 고정되므로 자리표시자를 두고 테스트가 홉마다 바꿔 끼운다. */
    private static final String PUBLIC_URL = "http://hub.public.test";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("idem.hub.local-account.login.enabled", () -> "true");
        registry.add("idem.hub.public-url", () -> PUBLIC_URL);
    }

    private static final String AGENCY = "LOCAL_LOGIN_001";
    private static final String CB = "https://agency.example.org/local-cb";
    private static final String USER = "qim-local-login-0001";
    private static final String LOCAL = "/api/v1/handoff/login/local";

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AgencyMetaJpaRepository agencies;
    @Autowired FeSessionService feSessionService;

    /** 로그인 프런트의 묶음 쿠키(2.0 fix-8)를 브라우저처럼 들고 다닌다 */
    private final BindingCookieJar browserBinding = new BindingCookieJar();
    private final RestTemplate http = browserBinding.attach(noRedirect());
    private String base;

    @BeforeEach
    void setUp() {
        base = "http://localhost:" + port;
        // WireMock 은 서버 객체로 직접 다룬다 — 정적 클라이언트(HTTP)는 스텁을 건 뒤 확인까지가 긴 이 테스트에서 쉬는 연결이 끊긴 적이 있다
        wireMockServer.resetAll();
        wireMockServer.stubFor(get(urlPathMatching("/api/v1/users/.*")).willReturn(json(200, "{\"status\":\"ACTIVE\"}")));
        wireMockServer.stubFor(post(urlPathEqualTo("/api/v1/internal/users/register-subject"))
                .willReturn(json(201, "{\"qimUserId\":\"" + USER + "\",\"status\":\"ACTIVE\",\"isNew\":true}")));
        wireMockServer.stubFor(get(urlPathEqualTo("/api/v1/internal/users/" + USER))
                .willReturn(json(200, "{\"qimUserId\":\"" + USER + "\",\"status\":\"ACTIVE\",\"nameMasked\":\"김*수\",\"subjectScheme\":\"EXTERNAL_SUB\"}")));
        wireMockServer.stubFor(get(urlPathMatching("/api/v1/internal/users/[^/]+/di"))
                .willReturn(json(200, "{\"qimUserId\":\"" + USER + "\",\"agencyCode\":\"" + AGENCY + "\",\"di\":\"di-local-login\",\"isNew\":false,\"scheme\":\"PAIRWISE_HMAC\"}")));
        jdbc.update("DELETE FROM idem_hub.agency_meta_history WHERE agency_code = ?", AGENCY);
        agencies.findById(AGENCY).ifPresent(agencies::delete);
        agencies.save(AgencyMetaJpaEntity.builder()
                .agencyCode(AGENCY).officialName("아이디 로그인 기관").minAuthLevel("L1").policyVersion("1.0")
                .apiKeyHash(CryptoProviders.current().sha256Hex("local-login-agency-key"))
                .callbackWhitelist("[\"" + CB + "\"]").allowedAttributes("[\"name_masked\"]")
                .integrationType(IntegrationType.DIRECT).active(true).build());
    }

    @Test
    @DisplayName("임시 비밀번호로 처음 로그인한다 — 화면이 열리며 쿠키가 심기고, 틀린 비밀번호는 같은 화면에 남고, 비밀번호를 바꿔야 끝난다. "
            + "돌아갈 때 1회용 값이 없으면 결과가 나가지 않는다. 값을 대면 registry 에 계정 ID 로 등록되고 기관 콜백으로 간다. 관리자가 계정을 끄면 세션이 끝난다")
    void firstLoginWithTemporaryPassword() throws Exception {
        HttpHeaders admin = adminJson();
        JsonNode created = read(call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"it-local-kim\",\"displayName\":\"김민수\"}", admin).getBody());
        String accountId = created.path("account").path("accountId").asText();
        String temp = created.path("temporaryPassword").asText();

        // ① 진입 → 인증 수단의 화면으로
        String page = location(http.getForEntity(URI.create(entry("&state=s1")), String.class));
        assertThat(page).startsWith(PUBLIC_URL + LOCAL + "?tx=lp-");
        String tx = page.substring(page.indexOf("tx=") + 3);

        // ② 화면을 연다 — 이 브라우저에 묶는 쿠키가 심긴다. 로그인 프런트의 CSP 가 걸려 있다
        ResponseEntity<String> opened = http.getForEntity(URI.create(here(page)), String.class);
        assertThat(opened.getStatusCode().value()).as(opened.getBody()).isEqualTo(200);
        assertThat(opened.getBody()).contains("name=\"username\"", "name=\"password\"", "action=\"" + PUBLIC_URL + LOCAL + "/password\"", "value=\"" + tx + "\"");
        assertThat(opened.getHeaders().getFirst("Content-Security-Policy")).contains("form-action 'self'");
        assertThat(opened.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        String setCookie = opened.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        // 이 테스트의 공개 주소는 http 다 — __Host- 접두와 Secure 는 https 일 때만 붙는다(2.0 fix-13. https 의 꼴은 LocalPasswordLoginControllerTest 가 본다)
        assertThat(setCookie).startsWith("idemLocalLogin=").contains("HttpOnly", "SameSite=Lax", "Path=/").doesNotContain("Secure");
        String cookie = setCookie.substring(0, setCookie.indexOf(';'));

        // ③ 쿠키 없이는 이어 가지 못한다. 틀린 비밀번호는 같은 화면에 같은 말로 남고 실패로 센다
        assertThat(submit("/password", null, tx, "username", "it-local-kim", "password", temp).getStatusCode().value()).isEqualTo(410);
        assertThat(submit("/password", "idemLocalLogin=someone-else", tx, "username", "it-local-kim", "password", temp).getStatusCode().value()).isEqualTo(410);
        ResponseEntity<String> wrong = submit("/password", cookie, tx, "username", "it-local-kim", "password", "Wrong-Pass-2026!");
        assertThat(wrong.getStatusCode().value()).isEqualTo(200);
        assertThat(wrong.getBody()).contains("아이디 또는 비밀번호가 맞지 않습니다", "name=\"username\"");
        assertThat(submit("/password", cookie, tx, "username", "no-such-user", "password", temp).getBody()).contains("아이디 또는 비밀번호가 맞지 않습니다");
        assertThat(failures(accountId)).isEqualTo(1);

        // ④ 임시 비밀번호 → 바꾸는 화면. 정책을 어기면 까닭을 보이고, 바꾸면 서비스로 넘기는 화면이 나온다
        ResponseEntity<String> change = submit("/password", cookie, tx, "username", "it-local-kim", "password", temp);
        assertThat(change.getBody()).contains("name=\"newPassword\"", "action=\"" + PUBLIC_URL + LOCAL + "/change-password\"");
        assertThat(submit("/change-password", cookie, tx, "newPassword", "short", "confirmPassword", "short").getBody())
                .contains("비밀번호를 다시 정하세요", "name=\"newPassword\"");
        assertThat(submit("/change-password", cookie, tx, "newPassword", "Brand-New-2026!", "confirmPassword", "Brand-New-2027!").getBody()).contains("두 비밀번호가 다릅니다");
        ResponseEntity<String> done = submit("/change-password", cookie, tx, "newPassword", "Brand-New-2026!", "confirmPassword", "Brand-New-2026!");
        assertThat(done.getStatusCode().value()).as(done.getBody()).isEqualTo(200);
        String next = proceedUrl(done.getBody());
        assertThat(next).startsWith(PUBLIC_URL + "/api/v1/handoff/login/continue?req=").contains("&lp=");

        // ⑤ 1회용 값 없이 돌아오면(로그인을 시작한 쪽이 가로채려 할 때) 결과가 나가지 않는다 — 세션도 콜백도 없다
        ResponseEntity<String> stolen = http.getForEntity(URI.create(here(next.substring(0, next.indexOf("&lp=")))), String.class);
        assertThat(stolen.getStatusCode().value()).isEqualTo(400);
        assertThat(stolen.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();

        // ⑥ 값을 대면 → registry 등록(계정 ID · EXTERNAL_SUB) → 세션 → 기관 콜백
        ResponseEntity<String> back = http.getForEntity(URI.create(here(next)), String.class);
        assertThat(back.getStatusCode().value()).as(back.getBody()).isEqualTo(302);
        assertThat(location(back)).startsWith(CB + "?ticketId=").endsWith("&state=s1");
        wireMockServer.verify(postRequestedFor(urlPathEqualTo("/api/v1/internal/users/register-subject"))
                .withRequestBody(containing(accountId)).withRequestBody(containing("EXTERNAL_SUB")).withRequestBody(containing("LOCAL_PASSWORD")));
        String sessionCookie = String.join(";", back.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE));
        assertThat(sessionCookie).contains(FeSessionCookie.NAME + "=");
        String sessionId = sessionCookie.substring(sessionCookie.indexOf(FeSessionCookie.NAME + "=") + FeSessionCookie.NAME.length() + 1).split(";")[0];
        assertThat(feSessionService.findById(sessionId).orElseThrow().getAuthLevel()).isEqualTo("L1");

        // ⑦ 표: 실패 수 0 · 마지막 로그인 · 바꾼 비밀번호 · registry 사용자와의 연결
        Map<String, Object> row = row(accountId);
        assertThat(((Number) row.get("failed_attempts")).intValue()).isZero();
        assertThat(row.get("last_login_at")).isNotNull();
        assertThat(row.get("must_change_password")).isEqualTo(false);
        assertThat(row.get("member_id")).isEqualTo(USER);
        assertThat(ApiKeyHashUtil.verify("Brand-New-2026!", (String) row.get("password_hash"))).isTrue();

        // ⑧ 관리자가 계정을 끄면 그 사람의 세션이 끝나고, 꺼진 계정은 틀린 비밀번호와 같은 말을 듣는다
        assertThat(call(HttpMethod.PUT, "/api/v1/admin/local-accounts/" + accountId, "{\"status\":\"DISABLED\"}", admin).getStatusCode().value()).isEqualTo(200);
        assertThat(feSessionService.findById(sessionId)).isEmpty();
        String[] again = open(entry(""));
        assertThat(submit("/password", again[1], again[0], "username", "it-local-kim", "password", "Brand-New-2026!").getBody())
                .contains("아이디 또는 비밀번호가 맞지 않습니다");

        Thread.sleep(800);                                                      // 감사는 비동기로 적힌다
        String audit = call(HttpMethod.GET, "/api/v1/admin/audit?category=AUTH&size=100", null, admin).getBody();
        assertThat(audit).contains("LOCAL_LOGIN_FAILED", "LOCAL_PASSWORD_CHANGED").doesNotContain(temp).doesNotContain("Brand-New-2026!");
    }

    @Test
    @DisplayName("서비스가 L2 를 청하면 2단계를 등록하고 L2 세션이 된다. 비밀번호를 다섯 번 틀리면 잠기고, 관리자가 풀면 다시 된다. 등록한 계정은 다음부터 코드를 낸다 — 쓴 코드는 다시 쓰지 못한다")
    void secondFactorAndLock() throws Exception {
        HttpHeaders admin = adminJson();
        String accountId = read(call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"it-local-lee\"}", admin).getBody())
                .path("account").path("accountId").asText();
        jdbc.update("UPDATE idem_hub.local_account SET password_hash = ?, must_change_password = FALSE WHERE account_id = ?",
                ApiKeyHashUtil.hash("Known-Pass-2026!"), accountId);

        // ① L2 를 청한 진입 → 비밀번호 → 2단계 등록 화면(키가 보인다)
        String[] first = open(entry("&level=L2"));
        ResponseEntity<String> enroll = submit("/password", first[1], first[0], "username", "it-local-lee", "password", "Known-Pass-2026!");
        assertThat(enroll.getBody()).contains("2단계 인증 등록", "name=\"code\"", "otpauth://totp/");
        String secret = between(enroll.getBody(), "<code>", "</code>");
        assertThat(secret).hasSize(32);
        assertThat(row(accountId).get("totp_enrolled")).as("코드가 맞기 전에는 등록되지 않는다").isEqualTo(false);

        // ② 맞는 코드 → 끝 → 세션은 L2 다. 표에는 봉인한 값만 있다
        String code = new TotpCodes("Idem", 1).currentCode(secret, Instant.now());
        ResponseEntity<String> back = http.getForEntity(URI.create(here(proceedUrl(submit("/totp", first[1], first[0], "code", code).getBody()))), String.class);
        assertThat(back.getStatusCode().value()).as(back.getBody()).isEqualTo(302);
        String sessionCookie = String.join(";", back.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE));
        String sessionId = sessionCookie.substring(sessionCookie.indexOf(FeSessionCookie.NAME + "=") + FeSessionCookie.NAME.length() + 1).split(";")[0];
        assertThat(feSessionService.findById(sessionId).orElseThrow().getAuthLevel()).isEqualTo("L2");
        Map<String, Object> row = row(accountId);
        assertThat(row.get("totp_enrolled")).isEqualTo(true);
        assertThat((String) row.get("totp_secret_enc")).startsWith("v1:").doesNotContain(secret);

        // ③ 다음 로그인(L1 을 청해도) — 코드를 낸다. 방금 쓴 코드는 다시 쓰지 못한다
        String[] second = open(entry(""));
        ResponseEntity<String> verify = submit("/password", second[1], second[0], "username", "it-local-lee", "password", "Known-Pass-2026!");
        assertThat(verify.getBody()).contains("2단계 인증", "name=\"code\"").doesNotContain("2단계 인증 등록").doesNotContain(secret);
        assertThat(submit("/totp", second[1], second[0], "code", code).getBody()).contains("이미 사용한 코드입니다");

        // ④ 비밀번호를 다섯 번 틀리면 잠긴다 — 잠긴 동안은 맞는 비밀번호도 받지 않는다. 관리자가 풀면 다시 된다
        String[] third = open(entry(""));
        for (int i = 0; i < 5; i++) {
            assertThat(submit("/password", third[1], third[0], "username", "it-local-lee", "password", "Wrong-" + i).getBody()).contains("아이디 또는 비밀번호가 맞지 않습니다");
        }
        assertThat(row(accountId).get("status")).isEqualTo("LOCKED");
        assertThat(row(accountId).get("locked_until")).isNotNull();
        assertThat(submit("/password", third[1], third[0], "username", "it-local-lee", "password", "Known-Pass-2026!").getBody()).contains("계정이 잠겨 있습니다");
        assertThat(call(HttpMethod.POST, "/api/v1/admin/local-accounts/" + accountId + "/unlock", null, admin).getStatusCode().value()).isEqualTo(200);
        assertThat(submit("/password", third[1], third[0], "username", "it-local-lee", "password", "Known-Pass-2026!").getBody()).contains("name=\"code\"");
        assertThat(failures(accountId)).isEqualTo(0);
    }

    @Test
    @DisplayName("2.0 fix-13(4차 점검 M10 · M12): 변경 걸음에 세워 둔 로그인은 관리자가 임시 비밀번호를 다시 내면 끝난다. 2단계는 관리자가 연 기간 안에서만 "
            + "스스로 등록된다 — 실제 표의 문장(자격 증명의 판 · 등록 기간)으로 본다")
    void parkedLoginsAndTheEnrollmentWindow() throws Exception {
        HttpHeaders admin = adminJson();
        JsonNode created = read(call(HttpMethod.POST, "/api/v1/admin/local-accounts", "{\"username\":\"it-local-park\"}", admin).getBody());
        String accountId = created.path("account").path("accountId").asText();
        String temp = created.path("temporaryPassword").asText();
        assertThat(created.path("account").path("mfaEnrollUntil").asText()).as("만들 때 등록 기간이 열린다").isNotBlank();
        assertThat(((Number) row(accountId).get("credential_version")).intValue()).isZero();

        // ① 임시 비밀번호로 변경 걸음까지 와서 세워 둔다 — 그사이 관리자가 임시 비밀번호를 다시 낸다(판이 오른다)
        String[] parked = open(entry("&state=park"));
        assertThat(submit("/password", parked[1], parked[0], "username", "it-local-park", "password", temp).getBody()).contains("name=\"newPassword\"");
        String again = read(call(HttpMethod.POST, "/api/v1/admin/local-accounts/" + accountId + "/reset-password", null, admin).getBody())
                .path("temporaryPassword").asText();
        assertThat(((Number) row(accountId).get("credential_version")).intValue()).isEqualTo(1);
        String reissuedHash = (String) row(accountId).get("password_hash");

        ResponseEntity<String> refused = submit("/change-password", parked[1], parked[0], "newPassword", "Intruder-Pass-2026!",
                "confirmPassword", "Intruder-Pass-2026!");

        assertThat(refused.getStatusCode().value()).isEqualTo(410);
        assertThat(refused.getBody()).contains("바뀌었습니다");
        assertThat(row(accountId).get("password_hash")).as("관리자가 다시 낸 임시 비밀번호 그대로다 — 세워 둔 로그인이 덮어쓰지 못한다").isEqualTo(reissuedHash);
        assertThat(row(accountId).get("must_change_password")).isEqualTo(true);

        // ② 새 임시 비밀번호로 들어와 바꾼다 — 판이 한 번 더 오른다
        String[] fresh = open(entry("&state=fresh"));
        assertThat(submit("/password", fresh[1], fresh[0], "username", "it-local-park", "password", again).getBody()).contains("name=\"newPassword\"");
        assertThat(submit("/change-password", fresh[1], fresh[0], "newPassword", "Owner-Pass-2026!", "confirmPassword", "Owner-Pass-2026!")
                .getStatusCode().value()).isEqualTo(200);
        assertThat(((Number) row(accountId).get("credential_version")).intValue()).isEqualTo(2);
        assertThat(ApiKeyHashUtil.verify("Owner-Pass-2026!", (String) row(accountId).get("password_hash"))).isTrue();

        // ③ 2단계를 스스로 등록할 수 있는 기간이 끝났다 — L2 를 청한 로그인은 끝나지 않고 등록도 되지 않는다
        jdbc.update("UPDATE idem_hub.local_account SET mfa_enroll_until = NOW() - INTERVAL '1 minute' WHERE account_id = ?", accountId);
        String[] closedLogin = open(entry("&level=L2&state=l2"));
        ResponseEntity<String> closed = submit("/password", closedLogin[1], closedLogin[0], "username", "it-local-park", "password", "Owner-Pass-2026!");
        assertThat(closed.getStatusCode().value()).isEqualTo(410);
        assertThat(closed.getBody()).contains("등록할 수 있는 기간이 지났습니다");
        assertThat(row(accountId).get("totp_enrolled")).isEqualTo(false);

        // 관리자가 2단계를 초기화하면 기간이 열린다 — 등록 화면이 나온다
        assertThat(call(HttpMethod.POST, "/api/v1/admin/local-accounts/" + accountId + "/reset-mfa", null, admin).getStatusCode().value()).isEqualTo(200);
        assertThat(row(accountId).get("mfa_enroll_until")).isNotNull();
        String[] reopened = open(entry("&level=L2&state=l2b"));
        assertThat(submit("/password", reopened[1], reopened[0], "username", "it-local-park", "password", "Owner-Pass-2026!").getBody())
                .contains("2단계 인증 등록");
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────────

    private String entry(String more) {
        return base + "/api/v1/handoff/login?service=" + AGENCY + "&callback=https%3A%2F%2Fagency.example.org%2Flocal-cb&provider=LOCAL_PASSWORD" + more;
    }

    /** 진입해 화면을 연다. @return {로그인 식별자, 쿠키} */
    private String[] open(String entryUrl) {
        String page = location(http.getForEntity(URI.create(entryUrl), String.class));
        ResponseEntity<String> opened = http.getForEntity(URI.create(here(page)), String.class);
        assertThat(opened.getStatusCode().value()).as(opened.getBody()).isEqualTo(200);
        String setCookie = opened.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        return new String[] {page.substring(page.indexOf("tx=") + 3), setCookie.substring(0, setCookie.indexOf(';'))};
    }

    private ResponseEntity<String> submit(String step, String cookie, String tx, String... pairs) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        if (cookie != null) headers.add(HttpHeaders.COOKIE, cookie);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("tx", tx);
        for (int i = 0; i < pairs.length; i += 2) form.add(pairs[i], pairs[i + 1]);
        return http.exchange(URI.create(base + LOCAL + step), HttpMethod.POST, new HttpEntity<>(form, headers), String.class);
    }

    private int failures(String accountId) {
        return ((Number) row(accountId).get("failed_attempts")).intValue();
    }

    private Map<String, Object> row(String accountId) {
        return jdbc.queryForMap("SELECT * FROM idem_hub.local_account WHERE account_id = ?", accountId);
    }

    /** 공개 주소 → 이 테스트 서버. */
    private String here(String url) {
        assertThat(url).startsWith(PUBLIC_URL);
        return base + url.substring(PUBLIC_URL.length());
    }

    private static String location(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).as("body=%s", response.getBody()).isEqualTo(302);
        return response.getHeaders().getFirst(HttpHeaders.LOCATION);
    }

    /** 서비스로 넘기는 중간 화면이 가리키는 주소. */
    private static String proceedUrl(String body) {
        assertThat(body).as("넘기는 화면").contains("http-equiv=\"refresh\"");
        return between(body, "content=\"0;url=", "\"").replace("&amp;", "&");
    }

    private static String between(String text, String from, String to) {
        int start = text.indexOf(from) + from.length();
        return text.substring(start, text.indexOf(to, start));
    }

    private HttpHeaders adminJson() {
        HttpHeaders headers = new HttpHeaders();
        headers.addAll(adminHeaders(rest, base));
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(AdminTestSupport.CSRF, "it");
        return headers;
    }

    private ResponseEntity<String> call(HttpMethod method, String path, String body, HttpHeaders headers) {
        return rest.exchange(base + path, method, new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode read(String json) throws Exception {
        return mapper.readTree(json);
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
    }

    /** 리다이렉트를 따라가지 않고 4xx/5xx 도 응답으로 받는 클라이언트 — 브라우저 홉을 하나씩 검사한다. */
    private static RestTemplate noRedirect() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws java.io.IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(30_000);
        RestTemplate template = new RestTemplate(factory);
        template.setErrorHandler(new DefaultResponseErrorHandler() {
            @Override public boolean hasError(ClientHttpResponse response) { return false; }
        });
        return template;
    }
}
