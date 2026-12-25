package io.github.hipstermin.idem.hub.serviceprofile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@DisplayName("ServiceProfileValidator — JSON Schema v1")
class ServiceProfileValidatorTest {

    private final ObjectMapper om = new ObjectMapper();
    private final ServiceProfileValidator validator = new ServiceProfileValidator();

    private JsonNode json(String s) throws Exception { return om.readTree(s); }

    static final String MINIMAL = """
            {"schemaVersion":1,
             "service":{"code":"AG_MIN","name":"최소 기관"},
             "protocol":{"type":"DIRECT"},
             "policy":{"minAuthLevel":"L1"}}
            """;

    @Test
    void scim_block_validation() throws Exception {
        String base = MINIMAL.substring(0, MINIMAL.lastIndexOf('}'));
        List<String> missing = validator.violations(json(base.replace("\"protocol\":{", "\"protocol\":{\"scim\":{\"enabled\":true},") + "}"));
        assertThat(missing).as("켜져 있는데 baseUrl·credentialRef 없음").isNotEmpty();
        String ok = base.replace("\"protocol\":{", "\"protocol\":{\"scim\":{\"enabled\":true,\"baseUrl\":\"https://agency.example.org/scim/v2\",\"credentialRef\":\"secrets/agency/AG_MIN/scim-token\",\"onUnassign\":\"DELETE\"},") + "}";
        assertThat(validator.violations(json(ok))).isEmpty();
        String priv = ok.replace("https://agency.example.org/scim/v2", "http://10.0.0.5/scim/v2");
        assertThat(validator.violations(json(priv))).as("사설망 호스트 기본 거부").anyMatch(v -> v.contains("protocol.scim.baseUrl"));
        String badRef = ok.replace("secrets/agency/AG_MIN/scim-token", "token-in-profile");
        assertThat(validator.violations(json(badRef))).as("credentialRef 형식").isNotEmpty();
        // 2.0 fix-10(4차 점검 H4): 참조는 이 서비스(AG_MIN)의 SCIM 토큰만 가리킨다 — 남의 기관 · 다른 이름 · 이름 자리로 남의 코드를 잇는 꼴 · 대소문자만 다른 코드
        for (String foreign : List.of("secrets/agency/OTHER/scim-token", "secrets/agency/AG_MIN/api-key", "secrets/agency/AG/MIN_scim-token",
                "secrets/agency/ag_min/scim-token", "secrets/agency/AG-MIN/scim-token")) {
            assertThat(validator.violations(json(ok.replace("secrets/agency/AG_MIN/scim-token", foreign)))).as(foreign).isNotEmpty();
        }
        assertThat(validator.violations(json(ok.replace("secrets/agency/AG_MIN/scim-token", "secrets/agency/OTHER/scim-token"))))
                .as("남의 기관의 토큰을 가리키는 참조").anyMatch(v -> v.contains("protocol.scim.credentialRef"));
        String offButForeign = ok.replace("\"enabled\":true", "\"enabled\":false").replace("secrets/agency/AG_MIN/scim-token", "secrets/agency/OTHER/scim-token");
        assertThat(validator.violations(json(offButForeign))).as("꺼 둔 블록에 적힌 남의 참조도 받지 않는다").anyMatch(v -> v.contains("protocol.scim.credentialRef"));
        String off = base.replace("\"protocol\":{", "\"protocol\":{\"scim\":{\"enabled\":false},") + "}";
        assertThat(validator.violations(json(off))).isEmpty();
    }

    @Test
    @DisplayName("1.1 consent 블록: enabled·includePlatform 만 허용 — 항목 자체는 registry 카탈로그에 있어 프로파일에 넣으면 위반")
    void consent_block_validation() throws Exception {
        String base = MINIMAL.substring(0, MINIMAL.lastIndexOf('}'));
        assertThat(validator.violations(json(base + ",\"consent\":{\"enabled\":true,\"includePlatform\":false}}"))).isEmpty();
        assertThat(validator.violations(json(base + ",\"consent\":{\"enabled\":true}}"))).isEmpty();
        assertThat(validator.violations(json(base + ",\"consent\":{\"enabled\":true,\"items\":[]}}"))).as("미지 키").isNotEmpty();
        assertThat(validator.violations(json(base + ",\"consent\":{\"enabled\":\"yes\"}}"))).as("타입").isNotEmpty();
    }

    @Test
    @DisplayName("필수 4개 블록만 있는 최소 프로파일은 유효하다")
    void minimalProfile_isValid() throws Exception {
        assertThat(validator.violations(json(MINIMAL))).isEmpty();
    }

    @Test
    @DisplayName("모든 블록을 채운 프로파일도 유효하다")
    void fullProfile_isValid() throws Exception {
        String full = """
                {"schemaVersion":1,
                 "service":{"code":"AG_FULL","name":"전체 기관","status":"ACTIVE"},
                 "protocol":{"type":"BRIDGE",
                             "endpoints":{"callbackWhitelist":["https://a.example.org/cb"],"bridge":"https://bridge.example.org/push","ssoDomain":".example.org"}},
                 "identity":{"attributes":["name_masked","mobile_masked"],"attributeMapping":{"name_masked":"userNm"}},
                 "policy":{"minAuthLevel":"L2","policyVersion":"1.3","allowedProviders":["NICE"],
                           "session":{"idleMinutes":30,"absoluteMinutes":480,"concurrent":1},
                           "maintenance":[{"dayOfWeek":"MON","startTime":"02:00","endTime":"04:00"}],
                           "assignment":{"required":true,"selfSignup":false}},
                 "limits":{"tps":50,"daily":100000}}
                """;
        assertThat(validator.violations(json(full))).isEmpty();
    }

    @Test
    @DisplayName("2.0 에서 뺀 항목 — protocol.security 와 ui 는 받지 않는다(선언만 있고 동작이 없던 것)")
    void removedBlocks_areRejected() throws Exception {
        String withUi = MINIMAL.replaceFirst("\\}\\s*$", ",\"ui\":{\"brandName\":\"기관 A\"}}");
        assertThat(withUi).contains("\"ui\"");
        assertThat(validator.violations(json(withUi))).anySatisfy(m -> assertThat(m).contains("ui"));

        String withSecurity = """
                {"schemaVersion":1,
                 "service":{"code":"AG_SEC","name":"기관"},
                 "protocol":{"type":"DIRECT","security":{"mtlsRequired":true,"ipAllowlist":["10.0.0.0/8"]}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        assertThat(validator.violations(json(withSecurity))).anySatisfy(m -> assertThat(m).contains("security"));
    }

    @Test
    @DisplayName("S6 OIDC_RP: oidc 블록이 있으면 유효하고, 없으면 if/then 이 잡는다")
    void oidcRp_requiresOidcBlock() throws Exception {
        String ok = """
                {"schemaVersion":1,
                 "service":{"code":"AG_OIDC","name":"OIDC 기관"},
                 "protocol":{"type":"OIDC_RP",
                             "oidc":{"redirectUris":["https://rp.example.org/login/oauth2/code/idem"],
                                     "postLogoutRedirectUris":["https://rp.example.org/"],
                                     "backchannelLogoutUri":"https://rp.example.org/logout/backchannel",
                                     "clientAuthMethod":"CLIENT_SECRET_POST"}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        assertThat(validator.violations(json(ok))).isEmpty();
        assertThat(validator.violations(json(ok.replace("\"clientAuthMethod\":\"CLIENT_SECRET_POST\"", "\"requirePkce\":false"))))
                .as("PKCE 를 끄는 것은 불 값 하나다").isEmpty();
        assertThat(validator.violations(json(ok.replace("\"clientAuthMethod\":\"CLIENT_SECRET_POST\"", "\"requirePkce\":\"no\""))))
                .anySatisfy(m -> assertThat(m).contains("requirePkce"));

        List<String> missing = validator.violations(json(
                "{\"schemaVersion\":1,\"service\":{\"code\":\"AG\",\"name\":\"x\"},\"protocol\":{\"type\":\"OIDC_RP\"},\"policy\":{\"minAuthLevel\":\"L1\"}}"));
        assertThat(missing).anySatisfy(m -> assertThat(m).contains("oidc"));

        List<String> emptyUris = validator.violations(json(
                "{\"schemaVersion\":1,\"service\":{\"code\":\"AG\",\"name\":\"x\"},\"protocol\":{\"type\":\"OIDC_RP\",\"oidc\":{\"redirectUris\":[]}},\"policy\":{\"minAuthLevel\":\"L1\"}}"));
        assertThat(emptyUris).anySatisfy(m -> assertThat(m).contains("redirectUris"));
    }

    @Test
    @DisplayName("S6 OIDC_RP: 와일드카드·fragment·상대 redirect URI 와 다른 유형의 oidc 블록은 의미 검증이 거부한다")
    void oidcRp_semanticRules() throws Exception {
        String wildcard = """
                {"schemaVersion":1,"service":{"code":"AG","name":"x"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/*"]}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        assertThat(validator.violations(json(wildcard))).anySatisfy(m -> assertThat(m).contains("와일드카드"));

        String fragment = wildcard.replace("https://rp.example.org/*", "https://rp.example.org/cb#x");
        assertThat(validator.violations(json(fragment))).anySatisfy(m -> assertThat(m).contains("redirectUris"));

        String onDirect = """
                {"schemaVersion":1,"service":{"code":"AG","name":"x"},
                 "protocol":{"type":"DIRECT","oidc":{"redirectUris":["https://rp.example.org/cb"]}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        assertThat(validator.violations(json(onDirect))).anySatisfy(m -> assertThat(m).contains("OIDC_RP 일 때만"));
    }

    @Test
    @DisplayName("2.0 fix-2 OIDC_RP: redirect URI 는 주소로 읽혀야 한다 — 앞머리(https://)만 맞고 빈칸 · 줄바꿈 · 중괄호 · 역슬래시가 든 값, 호스트가 없는 값은 위반")
    void oidcRp_urisMustParse() throws Exception {
        String base = """
                {"schemaVersion":1,"service":{"code":"AG","name":"x"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["%s"],"postLogoutRedirectUris":["%s"]}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        String good = "https://rp.example.org/cb?x=%2Fhome";
        assertThat(validator.violations(json(base.formatted(good, good)))).isEmpty();
        assertThat(validator.violations(json(base.formatted("http://localhost:8084/cb", "http://127.0.0.1:9922/rp/logged-out?from=idem")))).isEmpty();

        for (String bad : List.of("https://rp.example.org/c b", "https://rp.example.org/cb\\nSet-Cookie: x", "https://rp.example.org/{tenant}/cb",
                "https://rp.example.org\\\\evil", "https://", "https:///cb", "https://rp.example.org/cb?x=100%")) {
            assertThat(validator.violations(json(base.formatted(bad, good)))).as("redirectUris %s", bad)
                    .anySatisfy(m -> assertThat(m).startsWith("protocol.oidc.redirectUris"));
            assertThat(validator.violations(json(base.formatted(good, bad)))).as("postLogoutRedirectUris %s", bad)
                    .anySatisfy(m -> assertThat(m).startsWith("protocol.oidc.postLogoutRedirectUris"));
        }
    }

    @Test
    @DisplayName("2.0 fix-2 endpoints: callbackWhitelist 는 절대 http(s) URL 이거나 *.domain.tld 꼴 — 스킴 없는 값 · 주소로 읽히지 않는 값 · *.com 은 위반. bridge · apacheGate · ssoEntry 도 주소여야 한다")
    void endpoints_addressesMustParse() throws Exception {
        String base = """
                {"schemaVersion":1,"service":{"code":"AG","name":"x"},
                 "protocol":{"type":"DIRECT","endpoints":{"callbackWhitelist":["%s"]}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        for (String good : List.of("https://agency.example.org/cb", "https://agency.example.org", "http://portal.example.go.kr:8444/idem/callback",
                "http://localhost:8084/agency/callback", "*.agency.example.com", "*.bizinfo.go.kr", "https://agency.example.org/cb?next=%2Fhome")) {
            assertThat(validator.violations(json(base.formatted(good)))).as(good).isEmpty();
        }
        for (String bad : List.of("agency.example.org/cb", "//agency.example.org/cb", "ftp://agency.example.org/cb", "myapp://callback",
                "https://agency.example.org/c b", "https://agency.example.org/{x}", "https://agency.example.org/*", "https://*.example.org/cb",
                "https://agency.example.org/cb#frag", "https://", "*.com", "*.", "*.exa mple.com", "*.example.com/cb")) {
            assertThat(validator.violations(json(base.formatted(bad)))).as(bad)
                    .anySatisfy(m -> assertThat(m).startsWith("protocol.endpoints.callbackWhitelist"));
        }

        String others = """
                {"schemaVersion":1,"service":{"code":"AG","name":"x"},
                 "protocol":{"type":"BRIDGE","endpoints":{"bridge":"%s","apacheGate":"%s","ssoEntry":"%s"}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        String ok = "https://b.example.org/push";
        assertThat(validator.violations(json(others.formatted(ok, "http://gw.agency.local:8080/idem?zone=a%2Fb", "https://b.example.org/sso")))).isEmpty();
        assertThat(validator.violations(json(others.formatted("b.example.org/push", ok, ok)))).anySatisfy(m -> assertThat(m).startsWith("protocol.endpoints.bridge"));
        assertThat(validator.violations(json(others.formatted(ok, "https://gw.example.org/a b", ok)))).anySatisfy(m -> assertThat(m).startsWith("protocol.endpoints.apacheGate"));
        assertThat(validator.violations(json(others.formatted(ok, ok, "https://b.example.org/{sso}")))).anySatisfy(m -> assertThat(m).startsWith("protocol.endpoints.ssoEntry"));
    }

    @Test
    @DisplayName("1.0.1 (3차 점검 M15): backchannelLogoutUri 는 공개 http(s) 호스트만 — 내부·루프백·사설망·컨테이너 이름은 SSRF 라 거부")
    void oidcRp_backchannelLogoutUri() throws Exception {
        String tpl = """
                {"schemaVersion":1,"service":{"code":"AG","name":"x"},
                 "protocol":{"type":"OIDC_RP","oidc":{"redirectUris":["https://rp.example.org/cb"],"backchannelLogoutUri":"%s"}},
                 "policy":{"minAuthLevel":"L1"}}
                """;
        for (String bad : new String[] {"http://idem-hub:8083/api/internal/v1/session/idp-logout", "http://localhost:8083/x", "http://127.0.0.1/x",
                "http://10.0.0.5/x", "http://172.16.3.4/x", "http://192.168.0.1/x", "http://169.254.169.254/latest", "http://[::1]/x",
                "http://hub.internal/x", "http://svc.local/x", "https://rp.example.org/*", "https://rp.example.org/cb#f", "ftp://rp.example.org/x", "/relative"}) {
            assertThat(validator.violations(json(tpl.formatted(bad)))).as(bad).anySatisfy(m -> assertThat(m).contains("backchannelLogoutUri"));
        }
        for (String ok : new String[] {"https://rp.example.org/logout/backchannel", "http://rp.example.org:8080/bc", "https://8.8.8.8/bc"}) {
            assertThat(validator.violations(json(tpl.formatted(ok)))).as(ok).noneSatisfy(m -> assertThat(m).contains("backchannelLogoutUri"));
        }
        assertThat(ServiceProfileValidator.isInternalHost("100.64.0.1")).isTrue();
        assertThat(ServiceProfileValidator.isInternalHost("fd00::1")).isTrue();
        assertThat(ServiceProfileValidator.isInternalHost("rp.example.org")).isFalse();
    }

    @Test
    @DisplayName("필수 항목 누락·미지 속성·허용값 밖은 각각 위반으로 잡힌다")
    void violations_areReported() throws Exception {
        List<String> missingName = validator.violations(json(
                "{\"schemaVersion\":1,\"service\":{\"code\":\"AG\"},\"protocol\":{\"type\":\"DIRECT\"},\"policy\":{\"minAuthLevel\":\"L1\"}}"));
        assertThat(missingName).anySatisfy(m -> assertThat(m).contains("name"));

        List<String> unknown = validator.violations(json(
                "{\"schemaVersion\":1,\"service\":{\"code\":\"AG\",\"name\":\"x\"},\"protocol\":{\"type\":\"DIRECT\"},\"policy\":{\"minAuthLevel\":\"L1\"},\"foo\":1}"));
        assertThat(unknown).anySatisfy(m -> assertThat(m).contains("foo"));

        List<String> badType = validator.violations(json(
                "{\"schemaVersion\":1,\"service\":{\"code\":\"AG\",\"name\":\"x\"},\"protocol\":{\"type\":\"SAML\"},\"policy\":{\"minAuthLevel\":\"L1\"}}"));
        assertThat(badType).anySatisfy(m -> assertThat(m).contains("protocol.type"));

        List<String> badVersion = validator.violations(json(MINIMAL.replace("\"schemaVersion\":1", "\"schemaVersion\":2")));
        assertThat(badVersion).isNotEmpty();
    }

    @Test
    @DisplayName("S4 identity: 객체형 속성 선언·subjectScheme 은 유효, 카탈로그 밖 이름·중복·미선언 매핑·CI 스킴은 위반")
    void identityContract_semanticRules() throws Exception {
        String ok = MINIMAL.replace("\"policy\"", "\"identity\":{\"subjectScheme\":\"EMAIL\",\"attributes\":[\"name_masked\",{\"name\":\"email\",\"required\":true,\"masking\":\"NONE\"},\"qimUserId\"],\"attributeMapping\":{\"email\":\"mail\",\"qimUserId\":\"uid\"}},\"policy\"");
        assertThat(validator.violations(json(ok))).isEmpty();

        List<String> unknown = validator.violations(json(MINIMAL.replace("\"policy\"", "\"identity\":{\"attributes\":[\"not_in_catalog\"]},\"policy\"")));
        assertThat(unknown).singleElement().satisfies(m -> assertThat(m).contains("not_in_catalog").contains("name_masked"));

        List<String> dup = validator.violations(json(MINIMAL.replace("\"policy\"", "\"identity\":{\"attributes\":[\"qim_user_id\",\"qimUserId\"]},\"policy\"")));
        assertThat(dup).singleElement().satisfies(m -> assertThat(m).contains("중복"));

        List<String> mapping = validator.violations(json(MINIMAL.replace("\"policy\"", "\"identity\":{\"attributes\":[\"email\"],\"attributeMapping\":{\"phone\":\"tel\"}},\"policy\"")));
        assertThat(mapping).singleElement().satisfies(m -> assertThat(m).contains("attributeMapping").contains("phone"));

        List<String> ci = validator.violations(json(MINIMAL.replace("\"policy\"", "\"identity\":{\"subjectScheme\":\"CI\"},\"policy\"")));
        assertThat(ci).isNotEmpty();   // 스키마 enum 이 1차로 막는다

        List<String> badMasking = validator.violations(json(MINIMAL.replace("\"policy\"", "\"identity\":{\"attributes\":[{\"name\":\"email\",\"masking\":\"ROT13\"}]},\"policy\"")));
        assertThat(badMasking).isNotEmpty();
    }

    @Test
    @DisplayName("validateOrThrow 는 400(E-HUB-113) 과 위반 내용을 담아 던진다")
    void validateOrThrow_throwsPlatformException() throws Exception {
        JsonNode bad = json("{\"schemaVersion\":1,\"service\":{\"code\":\"AG\",\"name\":\"x\"},\"policy\":{\"minAuthLevel\":\"L9\"}}");

        assertThatThrownBy(() -> validator.validateOrThrow(bad, "cid-1"))
                .isInstanceOf(PlatformException.class)
                .satisfies(ex -> assertThat(((PlatformException) ex).getErrorCode())
                        .isEqualTo(PlatformErrorCode.IDO_INVALID_TENANT_PROFILE))
                .hasMessageContaining("protocol")
                .hasMessageContaining("minAuthLevel");
    }

    @Test
    @DisplayName("스키마 원문을 노출한다 (콘솔 폼 생성용)")
    void schemaText_isExposed() {
        assertThat(validator.schemaText()).contains("Idem Service Profile v1");
    }
}
