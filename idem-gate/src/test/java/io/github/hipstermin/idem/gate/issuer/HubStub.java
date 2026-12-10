package io.github.hipstermin.idem.gate.issuer;

import io.github.hipstermin.idem.gate.issuer.audit.IssuerAuditEvent;
import io.github.hipstermin.idem.gate.issuer.hub.AccessCheck;
import io.github.hipstermin.idem.gate.issuer.hub.AuditRejectedException;
import io.github.hipstermin.idem.gate.issuer.hub.HubGateway;
import io.github.hipstermin.idem.gate.issuer.hub.HubUnavailableException;
import io.github.hipstermin.idem.gate.issuer.hub.LoginOutcome;
import io.github.hipstermin.idem.gate.issuer.hub.LoginStart;
import io.github.hipstermin.idem.gate.issuer.hub.LogoutRefusedException;
import io.github.hipstermin.idem.gate.issuer.hub.LogoutStart;
import io.github.hipstermin.idem.gate.issuer.hub.OidcClient;
import io.github.hipstermin.idem.gate.issuer.hub.UnknownLoginCodeException;
import io.github.hipstermin.idem.gate.issuer.login.UserLogin;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** hub 의 대역 — 테스트가 hub 노릇을 한다: client 를 등록하고, 로그인 결과를 1회용 코드로 내주고, 재판정에 답하고, 감사 사건을 받는다. */
public class HubStub implements HubGateway {

    public static final String LOGIN_FRONT = "https://hub.example.org/api/v1/handoff/login";
    public static final String LOGOUT_FRONT = "https://hub.example.org/api/v1/handoff/logout";

    public final Map<String, OidcClient> clients = new ConcurrentHashMap<>();
    /** hub 가 받은 로그인 요청 — 테스트가 넘어온 값(prompt · max_age)을 본다. */
    public final List<LoginStart> starts = new CopyOnWriteArrayList<>();
    /** hub 가 받은 재판정 — 테스트가 누구의 어느 세션을, 유휴 시간을 미루며({@code touch}) 물었는지 본다. */
    public final List<Check> checks = new CopyOnWriteArrayList<>();

    /** hub 가 받은 로그아웃 요청 — 테스트가 gate 가 검증해 넘긴 값을 본다. */
    public final List<LogoutStart> logouts = new CopyOnWriteArrayList<>();
    /** hub 가 로그아웃 요청을 받아들이지 않는 상황(400). */
    public volatile boolean refusesLogout;

    /** 재판정 한 번. */
    public record Check(String clientId, String userId, String sid, boolean touch) {
    }

    /** 재판정에서 거부할 사용자(플랫폼 ID). */
    public final Set<String> blocked = ConcurrentHashMap.newKeySet();
    /** hub 에 닿지 않는 상황 — 로그인 · 재판정. */
    public volatile boolean down;
    /** hub 에 닿지 않는 상황 — client 조회. */
    public volatile boolean clientsDown;

    private final Map<String, LoginOutcome> codes = new ConcurrentHashMap<>();

    /** hub 가 받은 감사 사건 — 받은 순서대로(같은 사건이 두 번 올 수 있다). */
    public final List<IssuerAuditEvent> audits = new CopyOnWriteArrayList<>();
    /** hub 가 감사 사건을 받은 횟수(묶음 하나가 한 번). */
    public final java.util.concurrent.atomic.AtomicInteger auditCalls = new java.util.concurrent.atomic.AtomicInteger();
    /** hub 에 닿지 않는 상황 — 감사 전달. */
    public volatile boolean auditDown;
    /** hub 가 읽지 못하는 사건(그 사건이 든 묶음은 400 이다). */
    public final Set<String> unreadableAuditIds = ConcurrentHashMap.newKeySet();

    public void reset() {
        clients.clear();
        starts.clear();
        checks.clear();
        logouts.clear();
        refusesLogout = false;
        blocked.clear();
        codes.clear();
        down = false;
        clientsDown = false;
        audits.clear();
        auditCalls.set(0);
        auditDown = false;
        unreadableAuditIds.clear();
    }

    @Override
    public void recordAudit(List<IssuerAuditEvent> events) {
        auditCalls.incrementAndGet();
        if (auditDown) throw new HubUnavailableException("대역: hub 가 내려가 있다");
        if (events.stream().anyMatch(event -> unreadableAuditIds.contains(event.id()))) throw new AuditRejectedException("대역: 읽지 못하는 사건이 있다");
        audits.addAll(events);
    }

    /** hub 로그인 프런트가 로그인을 마쳤다 — 콜백에 실어 보낼 1회용 코드를 낸다. */
    public String finish(String tx, LoginOutcome outcome) {
        String code = UUID.randomUUID().toString();
        codes.put(tx + ":" + code, outcome);
        return code;
    }

    @Override
    public Optional<OidcClient> findClient(String clientId) {
        if (clientsDown) throw new HubUnavailableException("대역: hub 가 내려가 있다");
        return Optional.ofNullable(clients.get(clientId));
    }

    @Override
    public String startLogin(LoginStart start) {
        if (down) throw new HubUnavailableException("대역: hub 가 내려가 있다");
        starts.add(start);
        return LOGIN_FRONT + "?oidc_tx=" + start.tx();
    }

    @Override
    public LoginOutcome consumeLogin(String tx, String code) {
        if (down) throw new HubUnavailableException("대역: hub 가 내려가 있다");
        LoginOutcome outcome = codes.remove(tx + ":" + code);          // 한 번만
        if (outcome == null) throw new UnknownLoginCodeException("대역: 모르는 코드다");      // hub 는 404 로 답한다
        return outcome;
    }

    @Override
    public String startLogout(LogoutStart start) {
        if (down) throw new HubUnavailableException("대역: hub 가 내려가 있다");
        if (refusesLogout) throw new LogoutRefusedException("대역: hub 가 받아들이지 않는다");
        logouts.add(start);
        return LOGOUT_FRONT + "?req=" + logouts.size();
    }

    @Override
    public AccessCheck checkAccess(String clientId, UserLogin login, boolean touch) {
        if (down) throw new HubUnavailableException("대역: hub 가 내려가 있다");
        checks.add(new Check(clientId, login.userId(), login.sid(), touch));
        if (blocked.contains(login.userId())) return AccessCheck.denied("E-HUB-120");
        return AccessCheck.allowed(Map.of("idem_service", login.serviceCode(), "idem_user_id", login.userId(),
                "idem_roles", List.of("USER"), "sub", "hub-must-not-override-sub"));
    }
}
