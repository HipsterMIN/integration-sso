package io.github.hipstermin.idem.hub.serviceprofile;

import com.networknt.schema.InputFormat;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.identity.AttributeCatalog;
import io.github.hipstermin.idem.common.identity.SubjectScheme;
import io.github.hipstermin.idem.common.json.JsonNodes;
import io.github.hipstermin.idem.hub.infrastructure.AgencyCredentialStore;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Service Profile 검증기 — JSON Schema(S2) + 의미 규칙(S4: 속성 카탈로그·스킴).
 *
 * <p>스키마 파일은 저장소에 두고 Admin API·콘솔(S7)·마이그레이션이 같은 파일로 검증한다.
 * 스키마 버전이 늘면 {@code service-profile.v{n}.schema.json} 을 추가하고 마이그레이터 체인으로 올린다.
 */
@Component
public class ServiceProfileValidator {

    public static final String SCHEMA_PATH = "service-profile/service-profile.v1.schema.json";

    private final JsonSchema schema;
    private final String schemaText;

    public ServiceProfileValidator() {
        try (InputStream in = new ClassPathResource(SCHEMA_PATH).getInputStream()) {
            this.schemaText = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Service Profile 스키마를 읽을 수 없습니다: " + SCHEMA_PATH, e);
        }
        this.schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schemaText);
    }

    /** 위반 메시지 목록(스키마 + 의미 검증). 비어 있으면 유효. */
    public List<String> violations(JsonNode profile) {
        // 스키마 검증기(json-schema-validator 1.5)는 Jackson 2 의 트리를 받는다 — 우리 트리는 Jackson 3 이라 JSON 글자로 넘겨 그쪽이 읽게 한다.
        // 검증기를 3.x 로 올리면 위반 메시지의 문구가 달라진다(콘솔에 그대로 나가는 글자다) — 올림은 따로 한다
        Set<ValidationMessage> messages = schema.validate(profile.toString(), InputFormat.JSON);
        List<String> out = new ArrayList<>(messages.stream().map(ValidationMessage::getMessage).sorted().toList());
        if (out.isEmpty()) out.addAll(semanticViolations(profile));
        return out;
    }

    /**
     * 스키마로는 못 잡는 규칙 (S4):
     * <ul>
     *   <li>{@code identity.attributes[]} 이름은 {@link AttributeCatalog} 에 있어야 한다 (정규 이름 또는 별칭)</li>
     *   <li>같은 속성을 두 번 선언할 수 없다 (별칭과 정규 이름 혼용 포함)</li>
     *   <li>{@code identity.attributeMapping} 의 키는 선언한 속성이어야 한다</li>
     *   <li>{@code identity.subjectScheme} 은 기관향으로 선택 가능한 스킴이어야 한다 (스키마 enum 이 1차 방어)</li>
     * </ul>
     */
    static List<String> semanticViolations(JsonNode profile) {
        List<String> out = new ArrayList<>();
        out.addAll(oidcViolations(profile.get("protocol")));
        out.addAll(scimViolations(profile.get("protocol"), JsonNodes.asText(profile.path("service").path("code"), null)));
        out.addAll(endpointViolations(profile.get("protocol")));
        JsonNode identity = profile.get("identity");
        if (identity == null || identity.isNull()) return out;

        List<String> declared = new ArrayList<>();
        Set<String> canonicalSeen = new HashSet<>();
        JsonNode attrs = identity.get("attributes");
        if (attrs != null && attrs.isArray()) {
            for (JsonNode item : attrs) {
                String name = JsonNodes.isTextual(item) ? JsonNodes.asText(item) : JsonNodes.asText(item.path("name"), null);
                if (name == null) continue;
                declared.add(name);
                Optional<String> canonical = AttributeCatalog.canonicalName(name);
                if (canonical.isEmpty()) {
                    out.add("identity.attributes: 알 수 없는 속성 '" + name + "' — 카탈로그: " + AttributeCatalog.names());
                } else if (!canonicalSeen.add(canonical.get())) {
                    out.add("identity.attributes: 속성 '" + name + "'(" + canonical.get() + ") 이(가) 중복 선언되었습니다");
                }
            }
        }
        JsonNode mapping = identity.get("attributeMapping");
        if (mapping != null && mapping.isObject()) {
            Set<String> declaredCanonical = new HashSet<>();
            for (String d : declared) AttributeCatalog.canonicalName(d).ifPresent(declaredCanonical::add);
            JsonNodes.fieldNames(mapping).forEachRemaining(key -> {
                Optional<String> canonical = AttributeCatalog.canonicalName(key);
                if (canonical.isEmpty() || !declaredCanonical.contains(canonical.get())) {
                    out.add("identity.attributeMapping: '" + key + "' 은(는) identity.attributes 에 선언되지 않은 속성입니다");
                }
            });
        }
        JsonNode scheme = identity.get("subjectScheme");
        if (scheme != null && JsonNodes.isTextual(scheme)) {
            Optional<SubjectScheme> parsed = SubjectScheme.parse(JsonNodes.asText(scheme));
            if (parsed.isEmpty() || !parsed.get().isTenantSelectable()) {
                out.add("identity.subjectScheme: '" + JsonNodes.asText(scheme) + "' 은(는) 기관향 식별자로 선택할 수 없습니다");
            }
        }
        return out;
    }

    /**
     * S6 {@code protocol.oidc} 규칙 (스키마 {@code if/then} 이 OIDC_RP 의 {@code oidc} 필수를 잡고, 여기서는 값의 뜻을 본다):
     * <ul>
     *   <li>redirect URI 는 절대 URL 이어야 하고 와일드카드({@code *})·fragment 를 담을 수 없다 (RFC 6749 §3.1.2)</li>
     *   <li>{@code oidc} 블록은 OIDC_RP 유형에서만 뜻이 있다 — 다른 유형에 있으면 설정 실수로 보고 거부</li>
     * </ul>
     */
    /**
     * 1.1 SCIM 아웃바운드: 켜져 있으면 baseUrl 은 http(s) 의 절대 URL 이어야 하고, 사설·루프백·이름만인 호스트는 거부한다
     * (백채널 로그아웃 URI 와 같은 SSRF 규칙 — 설치본이 사설망 기관을 허용하려면 {@code idem.hub.scim.allow-private-hosts=true}).
     */
    static List<String> scimViolations(JsonNode protocol, String serviceCode) {
        List<String> out = new ArrayList<>();
        JsonNode scim = protocol != null ? protocol.get("scim") : null;
        if (scim == null || scim.isNull()) return out;
        // 2.0 fix-10(4차 점검 H4): 자격증명 참조는 이 서비스의 SCIM 토큰만 가리킨다 — 꺼 둔 블록에 적힌 것도 본다(켤 때 다시 보지 않아도 되게).
        // 참조는 환경변수로 읽혀 baseUrl 로 나간다. 남의 기관을 가리키는 참조를 받으면 그 기관의 토큰이 이 서비스가 적은 주소로 간다
        String ref = JsonNodes.asText(scim.path("credentialRef"), null);
        if (ref != null && serviceCode != null && !ref.equals(AgencyCredentialStore.scimTokenRef(serviceCode))) {
            out.add("protocol.scim.credentialRef: 이 서비스의 SCIM 토큰만 가리킬 수 있습니다 — " + AgencyCredentialStore.scimTokenRef(serviceCode));
        }
        if (!JsonNodes.asBoolean(scim.path("enabled"), false)) return out;
        String base = JsonNodes.asText(scim.path("baseUrl"), null);
        if (base == null || base.isBlank()) return out;   // 스키마(then.required)가 잡는다
        java.net.URI uri;
        try {
            uri = java.net.URI.create(base.trim());
        } catch (IllegalArgumentException e) {
            out.add("protocol.scim.baseUrl: URL 형식이 아닙니다");
            return out;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("https") && !scheme.equals("http")) {
            out.add("protocol.scim.baseUrl: http(s) URL 이어야 합니다");
        }
        if (uri.getHost() == null) {
            out.add("protocol.scim.baseUrl: 호스트가 없습니다");
        } else if (!ALLOW_PRIVATE_SCIM_HOSTS && isInternalHost(uri.getHost())) {
            out.add("protocol.scim.baseUrl: 루프백·사설망·내부 이름 호스트는 허용하지 않습니다 (idem.hub.scim.allow-private-hosts)");
        }
        return out;
    }

    /** 설치본 설정 — 정적 검증 메서드가 읽는다(Spring 주입 뒤 세팅). 기본 false. */
    static volatile boolean ALLOW_PRIVATE_SCIM_HOSTS = false;

    @org.springframework.beans.factory.annotation.Value("${idem.hub.scim.allow-private-hosts:false}")
    void setAllowPrivateScimHosts(boolean allow) { ALLOW_PRIVATE_SCIM_HOSTS = allow; }

    static List<String> oidcViolations(JsonNode protocol) {
        List<String> out = new ArrayList<>();
        if (protocol == null || protocol.isNull()) return out;
        JsonNode oidc = protocol.get("oidc");
        boolean isOidcRp = "OIDC_RP".equals(JsonNodes.asText(protocol.path("type"), null));
        if (oidc == null || oidc.isNull()) return out;
        if (!isOidcRp) {
            out.add("protocol.oidc: 연동 유형이 OIDC_RP 일 때만 지정할 수 있습니다 (현재 " + JsonNodes.asText(protocol.path("type"), "") + ")");
            return out;
        }
        for (String field : List.of("redirectUris", "postLogoutRedirectUris")) {
            JsonNode uris = oidc.get(field);
            if (uris == null || !uris.isArray()) continue;
            for (JsonNode u : uris) {
                String v = JsonNodes.asText(u, "");
                // 2.0 PR-2.0-fix-2: 앞머리만 보지 않는다 — 주소로 읽혀야 한다(빈칸 · 줄바꿈 · 중괄호가 든 값은 gate 가 client 를 만들다 실패한다)
                if (v.contains("*") || v.contains("#") || !(v.startsWith("https://") || v.startsWith("http://")) || !isAddress(v)) {
                    out.add("protocol.oidc." + field + ": '" + v + "' — 절대 http(s) URL 이어야 하며 와일드카드·fragment 는 허용하지 않습니다");
                }
            }
        }
        // 1.0.1(3차 점검 M15): backchannelLogoutUri 는 발급 엔진(서버)이 POST 하는 주소다 — 테넌트 관리자가 내부 주소를 적으면 SSRF.
        // 같은 URL 규칙 + 내부·루프백·사설 호스트 거부. 스킴은 http(s) 를 허용하되 운영 문서는 https 를 권한다(gate 가 보낼 때 대상 주소를 다시 본다).
        JsonNode bc = oidc.get("backchannelLogoutUri");
        if (bc != null && !bc.isNull()) {
            String v = JsonNodes.asText(bc, "");
            if (v.contains("*") || v.contains("#") || !(v.startsWith("https://") || v.startsWith("http://"))) {
                out.add("protocol.oidc.backchannelLogoutUri: '" + v + "' — 절대 http(s) URL 이어야 하며 와일드카드·fragment 는 허용하지 않습니다");
            } else {
                String host = hostOf(v);
                if (host == null || isInternalHost(host)) {
                    out.add("protocol.oidc.backchannelLogoutUri: '" + v + "' — 공개 호스트여야 합니다 (루프백·사설망·링크로컬·호스트 이름만인 주소는 허용하지 않습니다)");
                }
            }
        }
        return out;
    }

    /** 와일드카드 콜백 규칙의 꼴 — {@code *.domain.tld}. 도메인은 두 마디 이상이어야 한다({@code *.com} 은 모든 .com 이다). */
    private static final java.util.regex.Pattern WILDCARD_HOST = java.util.regex.Pattern.compile("^\\*\\.[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$");

    /**
     * 2.0 PR-2.0-fix-2 — {@code protocol.endpoints} 의 주소들. 스키마의 {@code format: uri} 는 검사가 아니라 설명이다(2020-12 초안) —
     * 주소로 읽히는지는 여기서 본다.
     * <ul>
     *   <li>{@code callbackWhitelist[]}: 절대 http(s) URL(정확한 주소 또는 접두사) 이거나 {@code *.domain.tld} 꼴의 와일드카드</li>
     *   <li>{@code bridge} · {@code apacheGate} · {@code ssoEntry}: 절대 http(s) URL</li>
     * </ul>
     */
    static List<String> endpointViolations(JsonNode protocol) {
        List<String> out = new ArrayList<>();
        JsonNode endpoints = protocol != null ? protocol.get("endpoints") : null;
        if (endpoints == null || endpoints.isNull()) return out;
        JsonNode whitelist = endpoints.get("callbackWhitelist");
        if (whitelist != null && whitelist.isArray()) {
            for (JsonNode item : whitelist) {
                String violation = callbackWhitelistViolation(JsonNodes.asText(item, ""));
                if (violation != null) out.add("protocol.endpoints.callbackWhitelist: " + violation);
            }
        }
        for (String field : List.of("bridge", "apacheGate", "ssoEntry")) {
            String v = JsonNodes.asText(endpoints.path(field), null);
            if (v == null || v.isBlank()) continue;
            if (!isWebUrl(v)) out.add("protocol.endpoints." + field + ": '" + v + "' — 절대 http(s) URL 이어야 합니다");
        }
        return out;
    }

    /**
     * 콜백 화이트리스트 한 줄의 위반 — 없으면 null. 절대 http(s) URL(정확한 주소 또는 접두사)이거나 {@code *.domain.tld} 꼴의 와일드카드여야 한다.
     * 기관 등록 API(1.0 호환)도 같은 규칙을 쓴다.
     */
    public static String callbackWhitelistViolation(String v) {
        if (v == null) return "값이 비었습니다";
        if (v.startsWith("*.")) {
            return WILDCARD_HOST.matcher(v).matches() ? null : "'" + v + "' — 와일드카드는 *.domain.tld 꼴이어야 합니다 (도메인은 두 마디 이상)";
        }
        return !v.contains("*") && !v.contains("#") && isWebUrl(v) ? null : "'" + v + "' — 절대 http(s) URL 이거나 *.domain.tld 꼴이어야 합니다";
    }

    /** 절대 http(s) URL 인가 — 주소로 읽히고 호스트 자리가 있다. */
    public static boolean isWebUrl(String v) {
        return v != null && (v.startsWith("https://") || v.startsWith("http://")) && isAddress(v);
    }

    /** 주소로 읽히는가 — 스킴과 호스트 자리(권한부)가 있어야 한다. 빈칸 · 줄바꿈 · 역슬래시 · 중괄호가 든 값은 주소가 아니다. */
    static boolean isAddress(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return uri.getScheme() != null && uri.getRawAuthority() != null && !uri.getRawAuthority().isEmpty();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static String hostOf(String url) {
        try {
            String h = java.net.URI.create(url).getHost();
            return h == null || h.isBlank() ? null : h.toLowerCase(java.util.Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 루프백·사설·링크로컬·메타데이터 주소, 점 없는 호스트 이름(컨테이너·서비스 이름), {@code .local}·{@code .internal} */
    public static boolean isInternalHost(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")) return true;
        if (!h.contains(".") && !h.contains(":")) return true;
        if (h.equals("::1") || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")) return true;
        if (h.startsWith("::ffff:")) h = h.substring("::ffff:".length());
        String[] p = h.split("\\.");
        if (p.length == 4) {
            try {
                int a = Integer.parseInt(p[0]);
                int b = Integer.parseInt(p[1]);
                if (a == 0 || a == 10 || a == 127 || (a == 169 && b == 254) || (a == 172 && b >= 16 && b <= 31)
                        || (a == 192 && b == 168) || (a == 100 && b >= 64 && b <= 127)) return true;
            } catch (NumberFormatException ignored) {
                // 숫자 호스트가 아니면 이름 — 위에서 판정했다
            }
        }
        return false;
    }

    /** 유효하지 않으면 400(E-HUB-113) — 메시지에 위반 항목을 담는다. */
    public void validateOrThrow(JsonNode profile, String correlationId) {
        List<String> errors = violations(profile);
        if (!errors.isEmpty()) {
            throw new PlatformException(PlatformErrorCode.IDO_INVALID_TENANT_PROFILE, correlationId,
                    "기관 프로파일이 스키마(v" + ServiceProfile.SCHEMA_VERSION + ")에 맞지 않습니다: " + String.join("; ", errors));
        }
    }

    /** 원문 스키마 — 콘솔·도구가 폼 생성·클라이언트 검증에 쓴다. */
    public String schemaText() {
        return schemaText;
    }
}
