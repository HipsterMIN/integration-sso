package io.github.hipstermin.idem.hub.oidc.audit;

import io.github.hipstermin.idem.common.error.PlatformErrorCode;
import io.github.hipstermin.idem.common.error.PlatformException;
import io.github.hipstermin.idem.common.util.CorrelationIdHolder;
import io.github.hipstermin.idem.common.util.UuidV7;
import io.github.hipstermin.idem.hub.audit.AuditLogPublisher;
import io.github.hipstermin.idem.hub.broker.InternalSigVerifier;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * gate → hub 내부 API: 발급 엔진에서 난 사건을 감사로 받는다(2.0 PR-2.0-2e-4a, {@code docs/oidc-issuer-design.md} §4 · §7).
 * 내부 서명({@code X-Internal-Sig})이 맞아야 답한다.
 *
 * <p>{@code POST /api/internal/v1/oidc/audit-events} — {@code {events:[{id, occurredAt, action, outcome, actorType, actorId?,
 * resourceType?, resourceId?, clientId?, sourceIp?, detail?, metadata?}]}} → {@code {accepted, duplicates}}.
 *
 * <ul>
 *   <li><b>사건의 id 가 감사 행의 id 다.</b> 같은 사건이 다시 와도 한 번만 들어간다 — gate 는 "적어도 한 번" 보낸다.</li>
 *   <li><b>id 는 사건이 난 시각으로 만든 UUID v7 이어야 한다</b>(id 의 시각과 {@code occurredAt} 이 1초 안에서 같다). 감사 행의 id 는
 *       시간 순서이고 이상 탐지({@code AuditAnomalyScorer})가 그 순서로 커서를 옮긴다 — 시각과 무관한 id 가 하나 들어가면 커서가 그 뒤로
 *       넘어가 그 사이의 행을 영영 읽지 않는다. 늦게 닿은 사건은 id 가 커서보다 앞이라 이상 탐지의 방아쇠가 되지 못한다(조회와
 *       창 안의 건수에는 든다) — hub 가 제 사건을 WAL 에서 되살릴 때와 같다.</li>
 *   <li>발생 시각은 gate 가 적은 것이다. 분류는 언제나 {@code OIDC}, 출처는 {@code idem-gate} 다 — 요청이 고르지 못한다.
 *       사건 이름은 {@code OIDC_} 로 시작해야 한다(이 길로 다른 분류의 감사를 꾸며 넣지 못한다).</li>
 *   <li>묶음에 읽지 못하는 사건이 하나라도 있으면 400 이고 아무것도 적지 않는다 — gate 가 하나씩 다시 보낸다.</li>
 *   <li>DB 에 적지 못하면 503 이다 — gate 가 나중에 다시 보낸다.</li>
 *   <li>DB 가 <b>그 사건을</b> 받지 않으면(데이터 탓 — 예상하지 못한 꼴) 400 이다. 다시 보내도 같은 답이므로 503 으로 답하면 gate 의
 *       전달이 그 사건에서 멈춘다. 400 이면 gate 가 하나씩 다시 보내 그 사건만 버린다(먼저 적힌 것은 id 로 걸러진다).</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/internal/v1/oidc")
public class OidcAuditInternalController {

    public static final String CATEGORY = "OIDC";
    public static final String SOURCE = "idem-gate";
    /** 한 요청에 받는 사건의 상한. */
    static final int MAX_EVENTS = 200;
    /** gate 의 시계가 앞서 있을 수 있는 폭 — 이보다 뒤의 시각은 받지 않는다. */
    static final Duration FUTURE_SKEW = Duration.ofMinutes(5);
    /** metadata 를 글자로 적었을 때의 상한. 넘으면 metadata 만 버리고 사건은 적는다. */
    static final int METADATA_MAX = 4_000;

    /** id 의 시각과 발생 시각이 어긋나도 되는 폭. gate 는 같은 값으로 만든다 — 여유는 표현의 차이(반올림)만큼이다. */
    static final Duration ID_TIME_SLACK = Duration.ofSeconds(1);

    private static final Pattern ACTION = Pattern.compile("^OIDC_[A-Z][A-Z_]{0,73}$");
    private static final Set<String> OUTCOMES = Set.of("SUCCESS", "FAILURE");
    private static final Set<String> ACTOR_TYPES = Set.of("USER", "AGENCY", "SYSTEM");

    private final InternalSigVerifier internalSigVerifier;
    private final AuditLogPublisher audit;
    private final Clock clock;

    @Autowired
    public OidcAuditInternalController(InternalSigVerifier internalSigVerifier, AuditLogPublisher audit) {
        this(internalSigVerifier, audit, Clock.systemUTC());
    }

    OidcAuditInternalController(InternalSigVerifier internalSigVerifier, AuditLogPublisher audit, Clock clock) {
        this.internalSigVerifier = internalSigVerifier;
        this.audit = audit;
        this.clock = clock;
    }

    public record AuditEvent(String id, String occurredAt, String action, String outcome, String actorType, String actorId,
                             String resourceType, String resourceId, String clientId, String sourceIp, String detail,
                             Map<String, Object> metadata) {
    }

    public record AuditEventsBody(List<AuditEvent> events) {
    }

    public record AuditEventsAnswer(int accepted, int duplicates) {
    }

    @PostMapping("/audit-events")
    public ResponseEntity<AuditEventsAnswer> record(
            @RequestHeader(value = "X-Internal-Sig", required = false) String internalSig,
            @RequestHeader(value = "X-Internal-Caller", required = false) String caller,
            @RequestHeader(value = "X-Correlation-Id", required = false) String cid,
            @RequestBody AuditEventsBody body) {
        if (cid != null) CorrelationIdHolder.set(cid);
        if (!internalSigVerifier.verify(internalSig, cid)) {
            log.warn("[OidcAudit] X-Internal-Sig 검증 실패: caller={} cid={}", caller, cid);
            throw new PlatformException(PlatformErrorCode.IDP_SIGNATURE_MISMATCH, cid);
        }
        List<AuditEvent> events = body == null || body.events() == null ? List.of() : body.events();
        if (events.size() > MAX_EVENTS) return rejected(cid, "사건이 " + events.size() + "개다(상한 " + MAX_EVENTS + ")");
        Instant latest = clock.instant().plus(FUTURE_SKEW);
        Instant[] times = new Instant[events.size()];
        for (int i = 0; i < events.size(); i++) {
            String problem = problemOf(events.get(i));
            if (problem == null) {
                try {
                    times[i] = Instant.parse(events.get(i).occurredAt());
                    if (times[i].isAfter(latest)) problem = "occurredAt 이 앞날이다";
                    else if (Math.abs(UuidV7.epochMillisOf(events.get(i).id()) - times[i].toEpochMilli()) > ID_TIME_SLACK.toMillis()) {
                        problem = "id 의 시각이 occurredAt 과 다르다";
                    }
                } catch (DateTimeParseException e) {
                    problem = "occurredAt 을 읽을 수 없다";
                }
            }
            if (problem != null) return rejected(cid, (i + 1) + "번째 사건: " + problem);
        }

        int accepted = 0;
        int duplicates = 0;
        try {
            for (int i = 0; i < events.size(); i++) {
                AuditEvent event = events.get(i);
                AuditLogPublisher.AuditEntry entry = AuditLogPublisher.AuditEntry.builder()
                        .eventCategory(CATEGORY).eventAction(event.action())
                        .actorType(event.actorType()).actorId(event.actorId())
                        .resourceType(event.resourceType()).resourceId(event.resourceId())
                        .agencyCode(event.clientId()).correlationId(null).sourceIp(event.sourceIp())
                        .outcome(event.outcome()).outcomeDetail(cut(event.detail(), 500))
                        .metadata(fits(event.metadata()) ? event.metadata() : Map.of("metadataDropped", true))
                        .build();
                if (audit.ingest(event.id(), times[i], SOURCE, entry)) accepted++;
                else duplicates++;
            }
        } catch (DataIntegrityViolationException e) {
            // 그 사건의 값을 DB 가 받지 않는다 — 몇 번을 다시 와도 같다. 읽지 못하는 사건으로 답해 gate 가 그 사건만 버리게 한다
            log.error("[OidcAudit] DB 가 받지 않는 사건이다(400) — {}번째 (받은 {}개 가운데 {}개까지 적었다, cid={}): {}", accepted + duplicates + 1,
                    events.size(), accepted + duplicates, cid, e.getMostSpecificCause().getMessage());
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        } catch (DataAccessException e) {
            // 적다 만 것은 다시 올 때 id 로 걸러진다
            log.error("[OidcAudit] 감사 사건을 적지 못했다 — gate 가 다시 보낸다 (받은 {}개 가운데 {}개까지 적었다, cid={}): {}", events.size(),
                    accepted + duplicates, cid, e.getMostSpecificCause().getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
        }
        if (accepted > 0) log.debug("[OidcAudit] gate 의 사건 {}개를 적었다(이미 있던 것 {}개, cid={})", accepted, duplicates, cid);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AuditEventsAnswer(accepted, duplicates));
    }

    private ResponseEntity<AuditEventsAnswer> rejected(String cid, String why) {
        log.warn("[OidcAudit] 감사 사건의 묶음을 받지 않았다(400): {} (cid={})", why, cid);
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    /** 사건 하나의 문제 — 없으면 null. 시각은 따로 본다. */
    static String problemOf(AuditEvent event) {
        if (event == null) return "사건이 비었다";
        if (UuidV7.epochMillisOf(event.id()) < 0) return "id 가 UUID v7 이 아니다";
        if (event.occurredAt() == null) return "occurredAt 이 없다";
        if (event.action() == null || !ACTION.matcher(event.action()).matches()) return "action 이 OIDC_ 로 시작하는 이름이 아니다";
        if (event.outcome() == null || !OUTCOMES.contains(event.outcome())) return "outcome 이 SUCCESS · FAILURE 가 아니다";
        if (event.actorType() == null || !ACTOR_TYPES.contains(event.actorType())) return "actorType 이 USER · AGENCY · SYSTEM 이 아니다";
        if (tooLong(event.actorId(), 100)) return "actorId 가 길다";
        if (tooLong(event.resourceType(), 50)) return "resourceType 이 길다";
        if (tooLong(event.resourceId(), 100)) return "resourceId 가 길다";
        if (tooLong(event.clientId(), 50)) return "clientId 가 길다";
        if (tooLong(event.sourceIp(), 45)) return "sourceIp 가 길다";
        return null;
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.length() > max;
    }

    private static String cut(String text, int max) {
        if (text == null) return null;
        return text.length() > max ? text.substring(0, max) : text;
    }

    /** metadata 가 적을 만한 크기인가 — 글자로 어림한다. */
    private static boolean fits(Map<String, Object> metadata) {
        return metadata == null || String.valueOf(metadata).length() <= METADATA_MAX;
    }
}
