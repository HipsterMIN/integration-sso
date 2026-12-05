package io.github.hipstermin.idem.hub.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.hipstermin.idem.common.event.UserEvent;
import io.github.hipstermin.idem.common.json.JsonContractExpectations;
import io.github.hipstermin.idem.common.json.JsonContractProbe;
import io.github.hipstermin.idem.hub.admin.auth.AdminRole;
import io.github.hipstermin.idem.hub.admin.auth.AdminSessionStore;
import io.github.hipstermin.idem.hub.broker.provider.ProviderConfig;
import io.github.hipstermin.idem.hub.broker.state.IdoOidcStateEntry;
import io.github.hipstermin.idem.hub.config.IdoWebConfig;
import io.github.hipstermin.idem.hub.config.KafkaConsumerConfig;
import io.github.hipstermin.idem.hub.config.RedisConfig;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequest;
import io.github.hipstermin.idem.hub.login.HandoffLoginRequestStore;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfile;
import io.github.hipstermin.idem.hub.serviceprofile.ServiceProfileMapper;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * hub 의 직렬화 계약 — <b>제품 코드가 만드는 그대로의</b> 매퍼·직렬화기(설정 클래스의 공장 메서드)로 탐침을 돌리고,
 * Redis·DB 에 남는 형식을 글자 단위로 못박는다. 기대값은 2.0 PR-2.0-1b(Jackson 3 이행) 직전의 Jackson 2.21 동작이다.
 *
 * <p>이 테스트가 깨지면 연동 계약이나 저장 형식이 바뀐 것이다 — 기대값을 고치기 전에 왜 바뀌는지부터 적는다.
 */
@DisplayName("hub 직렬화 계약 — 제품의 매퍼·직렬화기와 저장 형식")
class HubJsonContractTest {

    private static final Instant T = Instant.parse("2026-12-05T06:00:00.120Z");

    /** 앱의 ObjectMapper 빈 — MVC 응답·아웃박스 payload·감사 metadata·프로파일 JSON·관리자 세션이 전부 이것으로 쓰인다. */
    private final ObjectMapper web = new IdoWebConfig().objectMapper();

    @Test
    @DisplayName("ObjectMapper 빈 — 쓰기 ISO · 읽기 느슨")
    void webMapper() {
        assertThat(JsonContractProbe.writes(web::writeValueAsString)).containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO);
        assertThat(JsonContractProbe.reads((json, type) -> web.readValue(json, type))).containsExactlyEntriesOf(JsonContractExpectations.READ_LENIENT);
    }

    @Test
    @DisplayName("RedisTemplate 값 직렬화기 — 타입 정보(@class) 없이 쓰고, 타입을 주면 엄격하게 읽는다")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void redisTemplateSerializer() {
        RedisTemplate<String, Object> template = new RedisConfig().redisTemplate(mock(RedisConnectionFactory.class));
        RedisSerializer<Object> serializer = (RedisSerializer<Object>) template.getValueSerializer();
        GenericJacksonJsonRedisSerializer typed = (GenericJacksonJsonRedisSerializer) (RedisSerializer) serializer;

        assertThat(JsonContractProbe.writes(v -> new String(serializer.serialize(v), StandardCharsets.UTF_8)))
                .containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO_UTF8_BYTES);
        assertThat(JsonContractProbe.reads((json, type) -> typed.deserialize(json.getBytes(StandardCharsets.UTF_8), type)))
                .containsExactlyEntriesOf(JsonContractExpectations.READ_STRICT_REDIS);

        // 타입 없이 읽으면 Map 이다 — @class 를 쓰지 않으므로 캐시 적중 값을 도메인 타입으로 캐스트하면 안 된다(1.1.4 G2-10 의 결함)
        Object untyped = serializer.deserialize("{\"a\":1,\"b\":[true]}".getBytes(StandardCharsets.UTF_8));
        assertThat(untyped).isInstanceOf(LinkedHashMap.class).hasToString("{a=1, b=[true]}");
        assertThat(new String(serializer.serialize("plain"), StandardCharsets.UTF_8)).isEqualTo("\"plain\"");
        assertThat(new String(serializer.serialize(42L), StandardCharsets.UTF_8)).isEqualTo("42");
        assertThat(serializer.serialize(null)).isEmpty();
        assertThat(template.getHashValueSerializer()).isSameAs(template.getValueSerializer());
    }

    @Test
    @DisplayName("캐시 직렬화기 — 캐시 넷, 범용 값은 같은 JSON, provider-config 는 타입을 지정해 왕복한다")
    void cacheSerializers() {
        RedisCacheManager cacheManager = new RedisConfig().cacheManager(mock(RedisConnectionFactory.class));
        cacheManager.afterPropertiesSet();
        assertThat(cacheManager.getCacheNames()).containsExactlyInAnyOrder("qimUserStatus", "agencyMeta", "keycloakJwks", "provider-config");

        for (String name : new String[] {"qimUserStatus", "agencyMeta", "keycloakJwks"}) {
            RedisCacheConfiguration cfg = cacheManager.getCacheConfigurations().get(name);
            ByteBuffer bytes = cfg.getValueSerializationPair().write(JsonContractProbe.wide());
            assertThat(StandardCharsets.UTF_8.decode(bytes).toString()).as(name).isEqualTo(JsonContractExpectations.WRITE_ISO.get("record"));
        }

        RedisCacheConfiguration providerCfg = cacheManager.getCacheConfigurations().get("provider-config");
        ProviderConfig config = ProviderConfig.builder().providerCode("KAKAO").displayName("카카오").authLevel("L1").brokerMode("keycloak")
                .idpHint("social-kakao").providerType(ProviderConfig.ProviderType.STANDARD_OIDC).active(true).build();
        ByteBuffer written = providerCfg.getValueSerializationPair().write(config);
        assertThat(StandardCharsets.UTF_8.decode(written.duplicate()).toString())
                .isEqualTo("{\"providerCode\":\"KAKAO\",\"displayName\":\"카카오\",\"authLevel\":\"L1\",\"brokerMode\":\"keycloak\",\"idpHint\":\"social-kakao\",\"providerType\":\"STANDARD_OIDC\",\"active\":true}");
        Object back = providerCfg.getValueSerializationPair().read(written);
        assertThat(back).isInstanceOf(ProviderConfig.class);
        assertThat(((ProviderConfig) back).getIdpHint()).isEqualTo("social-kakao");
        assertThat(((ProviderConfig) back).isActive()).isTrue();
    }

    @Test
    @DisplayName("표준 OIDC 로그인 진입 상태(2.0) — 저장되는 JSON 과 다시 읽기: 조건(oidc)이 함께 저장되고, usesOidc 는 저장되지 않는다")
    @SuppressWarnings("unchecked")
    void handoffLoginRequestStore_oidc() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        AtomicReference<String> stored = new AtomicReference<>();
        doAnswer(inv -> { stored.set(inv.getArgument(1)); return null; }).when(ops).set(anyString(), anyString(), any(Duration.class));
        HandoffLoginRequestStore store = new HandoffLoginRequestStore(redis);

        HandoffLoginRequest request = HandoffLoginRequest.builder().requestId("req-o").agencyCode("AGENCY001")
                .callbackUrl("https://sso.example.org/oidc/login/callback").requestedLevel("L2").correlationId("cid-1").createdAt(T)
                .oidc(new HandoffLoginRequest.Oidc("tx-abc", true, T.minusSeconds(300))).build();
        store.save(request);
        assertThat(stored.get()).isEqualTo(
                "{\"requestId\":\"req-o\",\"agencyCode\":\"AGENCY001\",\"callbackUrl\":\"https://sso.example.org/oidc/login/callback\",\"requestedLevel\":\"L2\",\"providerCode\":null,"
                + "\"txId\":null,\"state\":null,\"correlationId\":\"cid-1\",\"createdAt\":\"2026-12-05T06:00:00.120Z\","
                + "\"oidc\":{\"tx\":\"tx-abc\",\"promptNone\":true,\"authNotBefore\":\"2026-12-05T05:55:00.120Z\"},\"brokerProvider\":false}");

        when(ops.get(anyString())).thenReturn(stored.get());
        assertThat(store.find("req-o")).contains(request);
        assertThat(store.find("req-o").orElseThrow().usesOidc()).isTrue();
    }

    @Test
    @DisplayName("Handoff 로그인 진입 상태 — 저장되는 JSON 과 다시 읽기(파생 속성 brokerProvider 가 함께 저장된다)")
    @SuppressWarnings("unchecked")
    void handoffLoginRequestStore() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        AtomicReference<String> stored = new AtomicReference<>();
        doAnswer(inv -> { stored.set(inv.getArgument(1)); return null; }).when(ops).set(anyString(), anyString(), any(Duration.class));
        HandoffLoginRequestStore store = new HandoffLoginRequestStore(redis);

        HandoffLoginRequest request = HandoffLoginRequest.builder().requestId("req-1").agencyCode("AGENCY001")
                .callbackUrl("https://agency.example.org/cb").requestedLevel("L2").providerCode("broker:keycloak").txId("tx-1")
                .state("st-1").correlationId("cid-1").createdAt(T).build();
        store.save(request);
        assertThat(stored.get()).isEqualTo(
                "{\"requestId\":\"req-1\",\"agencyCode\":\"AGENCY001\",\"callbackUrl\":\"https://agency.example.org/cb\",\"requestedLevel\":\"L2\",\"providerCode\":\"broker:keycloak\","
                + "\"txId\":\"tx-1\",\"state\":\"st-1\",\"correlationId\":\"cid-1\",\"createdAt\":\"2026-12-05T06:00:00.120Z\",\"oidc\":null,\"brokerProvider\":true}");
        // 2.0 (PR-2.0-2d-2): oidc 구성요소가 생겼다 — Handoff 진입에서는 null 이다. 표준 OIDC 진입은 아래 handoffLoginRequestStore_oidc

        when(ops.get(anyString())).thenReturn(stored.get());
        assertThat(store.find("req-1")).contains(request);   // brokerProvider 는 읽을 때 버려진다(모르는 속성 허용)

        when(ops.get(anyString())).thenReturn("{\"requestId\":\"req-2\",\"agencyCode\":\"A\",\"somethingNew\":1}");
        assertThat(store.find("req-2")).hasValueSatisfying(r -> {
            assertThat(r.requestId()).isEqualTo("req-2");
            assertThat(r.createdAt()).isNull();
        });
    }

    @Test
    @DisplayName("hub 직결 OIDC state — 쓰기는 되고 읽기는 지금 실패한다(기존 결함, 설치본은 이 경로를 쓰지 않는다)")
    void oidcStateEntry() {
        IdoOidcStateEntry entry = IdoOidcStateEntry.builder().state("st-1").nonce("n-1").correlationId("cid-1")
                .returnUrl("https://hub.example.org/r").requestedLevel("L2").provider("keycloak").build();
        assertThat(entry.toJson()).isEqualTo(
                "{\"state\":\"st-1\",\"nonce\":\"n-1\",\"correlationId\":\"cid-1\",\"returnUrl\":\"https://hub.example.org/r\",\"requestedLevel\":\"L2\",\"provider\":\"keycloak\"}");
        assertThat(IdoOidcStateEntry.builder().state("s").build().toJson()).isEqualTo(
                "{\"state\":\"s\",\"nonce\":null,\"correlationId\":null,\"returnUrl\":null,\"requestedLevel\":null,\"provider\":null}");

        // gate 의 쌍둥이(KeycloakStateEntry)는 D3 에서 @Jacksonized 를 받았고 이 클래스는 빠졌다 — 빌더만 있어 Jackson 이 만들지 못한다.
        // hub 가 Keycloak 을 직접 부르는 경로(IDEM_HUB_BROKER_MODE 가 qsign 이 아닐 때)의 콜백이 항상 실패한다는 뜻이다.
        // 2.0 에서 Keycloak 과 함께 지울 코드라 고치지 않는다(플랜 §6 #4). 이 단언이 깨지면 동작이 바뀐 것이니 알고 넘어간다.
        assertThatThrownBy(() -> IdoOidcStateEntry.fromJson(entry.toJson()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("역직렬화 실패");
    }

    @Test
    @DisplayName("관리자 세션·2단계 대기 — Redis 에 남는 JSON 과 왕복")
    void adminSession() throws Exception {
        AdminSessionStore.AdminSession session = new AdminSessionStore.AdminSession("sid-1", "adm-1", "admin", AdminRole.SYSTEM_ADMIN,
                "DEFAULT", true, T, T.plusSeconds(30), "10.0.0.1");
        String json = web.writeValueAsString(session);
        assertThat(json).isEqualTo(
                "{\"sessionId\":\"sid-1\",\"adminId\":\"adm-1\",\"username\":\"admin\",\"role\":\"SYSTEM_ADMIN\",\"tenantCode\":\"DEFAULT\","
                + "\"mustChangePassword\":true,\"createdAt\":\"2026-12-05T06:00:00.120Z\",\"lastActivityAt\":\"2026-12-05T06:00:30.120Z\",\"ip\":\"10.0.0.1\"}");
        assertThat(web.readValue(json, AdminSessionStore.AdminSession.class)).isEqualTo(session);

        AdminSessionStore.PendingMfa pending = new AdminSessionStore.PendingMfa("adm-1", "ENROLL", "sealed==", "10.0.0.1");
        assertThat(web.writeValueAsString(pending)).isEqualTo(
                "{\"adminId\":\"adm-1\",\"purpose\":\"ENROLL\",\"secretSealed\":\"sealed==\",\"ip\":\"10.0.0.1\"}");
        assertThat(web.readValue(web.writeValueAsString(pending), AdminSessionStore.PendingMfa.class)).isEqualTo(pending);
    }

    /** 모든 블록을 채운 프로파일 — 속성 선택의 세 표기(문자열·객체·소문자 masking)와 스키마에 없는 속성 하나를 넣었다. */
    private static final String PROFILE_INPUT =
            "{\"schemaVersion\":1,\"service\":{\"code\":\"SVC_GOLD\",\"name\":\"골든 서비스\",\"status\":\"ACTIVE\",\"tenant\":\"DEFAULT\"},"
            + "\"protocol\":{\"type\":\"OIDC_RP\",\"endpoints\":{\"callbackWhitelist\":[\"https://a.example.org/cb\"],\"bridge\":\"https://b.example.org/bridge\","
            + "\"apacheGate\":\"https://gw.example.org/sso\",\"ssoDomain\":\"sso.example.org\",\"ssoEntry\":\"/entry\"},"
            + "\"security\":{\"mtlsRequired\":true,\"ipAllowlist\":[\"10.0.0.0/8\"]},"
            + "\"oidc\":{\"redirectUris\":[\"https://rp.example.org/callback\"],\"postLogoutRedirectUris\":[\"https://rp.example.org/\"],"
            + "\"backchannelLogoutUri\":\"https://rp.example.org/bc\",\"clientAuthMethod\":\"CLIENT_SECRET_POST\"},"
            + "\"scim\":{\"enabled\":true,\"baseUrl\":\"https://scim.example.org/v2\",\"credentialRef\":\"vault:scim/svc\",\"groups\":true,"
            + "\"onUnassign\":\"DEACTIVATE\",\"onWithdraw\":\"DELETE\"}},"
            + "\"identity\":{\"subjectScheme\":\"PAIRWISE_HMAC\",\"attributes\":[\"name_masked\",{\"name\":\"email\",\"required\":true},"
            + "{\"name\":\"phone\",\"masking\":\"partial\"},{\"name\":\"plain\",\"required\":null}],"
            + "\"attributeMapping\":{\"name_masked\":\"displayName\",\"email\":\"mail\"}},"
            + "\"policy\":{\"minAuthLevel\":\"L2\",\"policyVersion\":\"1.4\",\"allowedProviders\":[\"MOCK\",\"broker:keycloak\"],"
            + "\"session\":{\"idleMinutes\":20,\"absoluteMinutes\":240,\"concurrent\":1},"
            + "\"maintenance\":[{\"dayOfWeek\":\"SUN\",\"startTime\":\"01:00\",\"endTime\":\"02:00\"}],"
            + "\"rules\":[{\"type\":\"IP_RANGE\",\"params\":{\"cidr\":\"10.0.0.0/8\",\"n\":1}}],\"assignment\":{\"required\":true,\"selfSignup\":false}},"
            + "\"limits\":{\"tps\":50,\"daily\":5000},\"ui\":{\"brandName\":\"브랜드\",\"logoUrl\":\"https://cdn.example.org/logo.png\",\"locale\":\"ko\"},"
            + "\"consent\":{\"enabled\":true,\"includePlatform\":false},\"futureField\":{\"x\":1}}";

    /** 저장되는 모양 — 선언 순서, null 은 빠지고, 속성 선택은 가장 짧은 표기로, masking 은 대문자로, 모르는 속성은 버려진다. */
    private static final String PROFILE_CANONICAL =
            "{\"schemaVersion\":1,\"service\":{\"code\":\"SVC_GOLD\",\"name\":\"골든 서비스\",\"status\":\"ACTIVE\",\"tenant\":\"DEFAULT\"},\"protocol\":{\"type\":\"OIDC_RP\","
            + "\"endpoints\":{\"callbackWhitelist\":[\"https://a.example.org/cb\"],\"bridge\":\"https://b.example.org/bridge\",\"apacheGate\":\"https://gw.example.org/sso\","
            + "\"ssoDomain\":\"sso.example.org\",\"ssoEntry\":\"/entry\"},\"security\":{\"mtlsRequired\":true,\"ipAllowlist\":[\"10.0.0.0/8\"]},"
            + "\"oidc\":{\"redirectUris\":[\"https://rp.example.org/callback\"],\"postLogoutRedirectUris\":[\"https://rp.example.org/\"],"
            + "\"backchannelLogoutUri\":\"https://rp.example.org/bc\",\"clientAuthMethod\":\"CLIENT_SECRET_POST\"},"
            + "\"scim\":{\"enabled\":true,\"baseUrl\":\"https://scim.example.org/v2\",\"credentialRef\":\"vault:scim/svc\",\"groups\":true,\"onUnassign\":\"DEACTIVATE\","
            + "\"onWithdraw\":\"DELETE\"}},\"identity\":{\"subjectScheme\":\"PAIRWISE_HMAC\",\"attributes\":[\"name_masked\",{\"name\":\"email\",\"required\":true},{\"name\":\"phone\","
            + "\"masking\":\"PARTIAL\"},\"plain\"],\"attributeMapping\":{\"name_masked\":\"displayName\",\"email\":\"mail\"}},\"policy\":{\"minAuthLevel\":\"L2\",\"policyVersion\":\"1.4\","
            + "\"allowedProviders\":[\"MOCK\",\"broker:keycloak\"],\"session\":{\"idleMinutes\":20,\"absoluteMinutes\":240,\"concurrent\":1},\"maintenance\":[{\"dayOfWeek\":\"SUN\","
            + "\"startTime\":\"01:00\",\"endTime\":\"02:00\"}],\"rules\":[{\"type\":\"IP_RANGE\",\"params\":{\"cidr\":\"10.0.0.0/8\",\"n\":1}}],"
            + "\"assignment\":{\"required\":true,\"selfSignup\":false}},\"limits\":{\"tps\":50,\"daily\":5000},\"ui\":{\"brandName\":\"브랜드\","
            + "\"logoUrl\":\"https://cdn.example.org/logo.png\",\"locale\":\"ko\"},\"consent\":{\"enabled\":true,\"includePlatform\":false}}";

    @Test
    @DisplayName("서비스 프로파일 — DB(jsonb)에 남는 모양과 왕복(전용 직렬화기 AttributeSelection 포함)")
    void serviceProfile() throws Exception {
        ServiceProfileMapper mapper = new ServiceProfileMapper(web);
        ServiceProfile profile = mapper.fromJson(PROFILE_INPUT);

        assertThat(mapper.toJson(profile)).isEqualTo(PROFILE_CANONICAL);
        assertThat(mapper.toJson(mapper.fromJson(PROFILE_CANONICAL))).isEqualTo(PROFILE_CANONICAL);          // 다시 읽어 써도 같다
        assertThat(mapper.toNode(profile).toString()).isEqualTo(PROFILE_CANONICAL);                          // 트리로 바꿔도 같다
        assertThat(mapper.toJson(mapper.parse(web.readTree(PROFILE_CANONICAL)))).isEqualTo(PROFILE_CANONICAL); // 트리에서 읽어도 같다
        assertThat(mapper.toJson(mapper.fromJson("{\"schemaVersion\":1,\"service\":{\"code\":\"S\"}}")))
                .isEqualTo("{\"schemaVersion\":1,\"service\":{\"code\":\"S\"}}");

        assertThat(profile.identity().attributes()).extracting(ServiceProfile.AttributeSelection::name)
                .containsExactly("name_masked", "email", "phone", "plain");
        assertThat(profile.identity().attributes().get(1).isRequired()).isTrue();
        assertThat(profile.policy().assignment().required()).isTrue();
    }

    @Test
    @DisplayName("Kafka — 발행 직렬화기가 쓰는 이벤트와 소비 역직렬화기가 읽는 이벤트(설치본 기본값은 Kafka 를 끈다)")
    @SuppressWarnings("unchecked")
    void kafkaSerializers() throws Exception {
        KafkaConsumerConfig config = new KafkaConsumerConfig();
        ReflectionTestUtils.setField(config, "bootstrapServers", "localhost:9092");
        for (String field : new String[] {"qimConsumerGroup", "qsignConsumerGroup", "handoffConsumerGroup", "feAdvisoryConsumerGroup",
                "qimMemberConsumerGroup", "qimSpMemberConsumerGroup"}) {
            ReflectionTestUtils.setField(config, field, "g");
        }
        UserEvent event = UserEvent.builder().eventId("evt-3").eventType(UserEvent.TYPE_MERGED).sourceSystem("idem-registry")
                .correlationId("cid-3").qimUserId("user-3").eventVersion(7L).occurredAt(T).userStatus("ACTIVE").changeReason("merge")
                .needsSync(true).mergedIntoQimUserId("user-9").build();
        String golden =
                "{\"eventId\":\"evt-3\",\"eventType\":\"USER_MERGED\",\"sourceSystem\":\"idem-registry\",\"correlationId\":\"cid-3\",\"qimUserId\":\"user-3\","
                + "\"eventVersion\":7,\"occurredAt\":\"2026-12-05T06:00:00.120Z\",\"userStatus\":\"ACTIVE\",\"changeReason\":\"merge\",\"needsSync\":true,\"mergedIntoQimUserId\":\"user-9\"}";

        var valueSerializer = ((DefaultKafkaProducerFactory<String, Object>) config.idoProducerFactory()).getValueSerializer();
        assertThat(new String(valueSerializer.serialize("t", event), StandardCharsets.UTF_8)).isEqualTo(golden);
        assertThat(JsonContractProbe.writes(v -> new String(valueSerializer.serialize("t", v), StandardCharsets.UTF_8)))
                .containsExactlyEntriesOf(JsonContractExpectations.WRITE_ISO_UTF8_BYTES);

        var valueDeserializer = ((DefaultKafkaConsumerFactory<String, UserEvent>) config.qimConsumerFactory()).getValueDeserializer();
        UserEvent back = valueDeserializer.deserialize("t", golden.getBytes(StandardCharsets.UTF_8));
        assertThat(back.getEventId()).isEqualTo("evt-3");
        assertThat(back.getOccurredAt()).isEqualTo(T);
        assertThat(back.isNeedsSync()).isTrue();
        assertThat(back.getMergedIntoQimUserId()).isEqualTo("user-9");

        // 모르는 속성은 버리고, 시각은 초 단위 숫자도 읽는다(다른 판의 발행자와 섞여도 읽힌다)
        UserEvent tolerant = valueDeserializer.deserialize("t",
                "{\"eventId\":\"e\",\"eventType\":\"T\",\"brandNew\":1,\"occurredAt\":1796450400.12}".getBytes(StandardCharsets.UTF_8));
        assertThat(tolerant.getEventId()).isEqualTo("e");
        assertThat(tolerant.getOccurredAt()).isEqualTo(T);
        // 읽지 못하는 메시지는 예외 대신 null 이다(ErrorHandlingDeserializer — 오류는 헤더로 간다)
        assertThat(valueDeserializer.deserialize("t", "not json".getBytes(StandardCharsets.UTF_8))).isNull();
    }
}
