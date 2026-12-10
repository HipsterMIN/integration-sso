package io.github.hipstermin.idem.hub.oidc.client;

import io.github.hipstermin.idem.hub.domain.IntegrationType;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileService;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 자체 발급 엔진의 client 목록 — <b>client 는 서비스 프로파일 그 자체다</b>({@code docs/oidc-issuer-design.md} §6.5).
 * 따로 프로비저닝하는 것이 없으므로 프로파일과 어긋날 수 없다. {@code client_id} 는 서비스 코드다.
 * gate 가 묻는 내부 API({@link OidcClientInternalController})와 관리 API({@link OidcClientAdminService})가 같은 목록을 본다.
 *
 * <p>표준 OIDC 유형({@code OIDC_RP})의 프로파일만 client 다. 다른 유형의 서비스 코드를 물으면 "없다" 고 답한다 —
 * Handoff 로 붙는 서비스가 표준 OIDC 로도 열리는 일은 없다.
 */
@Service
@RequiredArgsConstructor
public class OidcClientDirectory {

    /** 프로파일 스키마의 서비스 코드 규칙({@code service-profile.v1.schema.json}) — 밖의 값은 조회하지 않는다. */
    private static final Pattern SERVICE_CODE = Pattern.compile("^[A-Za-z0-9_\\-]{2,50}$");

    private final ServiceProfileService profiles;
    private final OidcClientSecretStore secrets;
    private final Clock clock = Clock.systemUTC();

    public Optional<OidcClientView> find(String clientId) {
        if (clientId == null || !SERVICE_CODE.matcher(clientId).matches()) return Optional.empty();
        ServiceProfile profile = profiles.find(clientId).orElse(null);
        if (profile == null || profile.service() == null || !clientId.equals(profile.service().code())) return Optional.empty();
        ServiceProfile.Protocol protocol = profile.protocol();
        if (protocol == null || protocol.type() != IntegrationType.OIDC_RP || protocol.oidc() == null) return Optional.empty();

        ServiceProfile.Oidc oidc = protocol.oidc();
        String authMethod = ServiceProfile.Oidc.AUTH_POST.equals(oidc.clientAuthMethodOrDefault())
                ? OidcClientView.AUTH_POST : OidcClientView.AUTH_BASIC;
        return Optional.of(new OidcClientView(clientId, clientId, profile.isActive(), authMethod,
                secrets.liveHashes(clientId, clock.instant()),
                copy(oidc.redirectUris()), copy(oidc.postLogoutRedirectUris()), blankToNull(oidc.backchannelLogoutUri()),
                sessionPolicy(profile), oidc.requirePkceOrDefault()));
    }

    private static OidcClientView.SessionPolicy sessionPolicy(ServiceProfile profile) {
        ServiceProfile.Session s = profile.policy() != null ? profile.policy().session() : null;
        if (s == null || (s.idleMinutes() == null && s.absoluteMinutes() == null && s.concurrent() == null)) return null;
        return new OidcClientView.SessionPolicy(s.idleMinutes(), s.absoluteMinutes(), s.concurrent());
    }

    private static List<String> copy(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
