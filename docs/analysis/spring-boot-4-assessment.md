# Spring Boot 4 이행 영향 평가 (2026-10-13, 1.1.2 기준)

> **2026-12-05**: 1단계를 실행했다 — 대상 판은 평가 때의 4.1.1 이 아니라 착수 시점의 최신 **4.2.0** 이다. 평가와 달라진 것·평가가 보지 못한 것·검증은 **§8**. 아래 §0~§7 은 평가 당시의 기록으로 둔다.

취약점 점검 1회차(`docs/certification/vulnerability-review-2026-10.md` §4·§6)가 남긴 숙제다. Spring Framework 6.2 줄기가 OSS 에서 닫혀 1.1.2 는 **억제 17건(만료 2027-01-31)** 을 안고 있고, OSS 수정판은 전부 Spring Boot 4 줄기(Framework 7.0.9·Reactor Netty 1.3.7·Spring Data JPA 4.x)에만 있다. 이 문서는 "언제·어떻게 Spring Boot 4 로 가는가" 를 2026-11 점검 회차에서 결정할 수 있게, 1.1.2 코드를 Spring Boot 4.1.1 에 실제로 올려 본 결과와 영향 범위·단계 계획·권고를 적는다.

## 0. 요약

| 항목 | 결과 |
|---|---|
| 대상 | Spring Boot **4.1.1**(2026-10 현재 최신; 4.0.8 은 4.0 줄기) — Framework 7.0.9·Security 7.1.1·Data 2026.0.1·Kafka 4.1.1·Jackson 3.1.5·Tomcat 11·Netty 4.2·Hibernate 7.4·Flyway 12.4·Testcontainers 2.0·JUnit 6 |
| 시험 컴파일(1.1.2 코드 그대로 + 빌드 파일만 교체) | 두 번 돌렸다. ① idem-common 에서 멈춤 — Boot 4 가 Kafka·Flyway 자동 구성을 기술별 모듈로 옮겨 패키지가 사라짐(16 오류). ② 그 둘만 고치자 **코어 main 코드는 registry·authz·relay·플러그인 3종이 그대로 컴파일**됐고, hub·gate·tenant-sample 은 사라진 `spring-boot-starter-aop` 때문에 의존성 해석에서 멈췄으며(코드 오류 아님), kr-registry 는 Flyway customizer 패키지 1건. 테스트 코드는 `@DataJpaTest`·`AutoConfigureTestDatabase` 패키지 이동(registry 38건)·`NoResourceFoundException` 생성자 변경(authz)·Kafka 자동 구성 패키지(common) |
| 가장 큰 일 | **Jackson 3**(`tools.jackson`): databind/core import 154 파일(hub 89), `ObjectMapper` 152 파일 371곳, `JsonNode` 32 파일, `ObjectMapper` 빈 3개(gate·hub·tenant-sample)와 `Jackson2ObjectMapperBuilder`/`MappingJackson2*` 3 파일. 컴파일은 Jackson 2 가 전이로 남아 통과하지만 **런타임의 HTTP 메시지 변환은 Jackson 3 로 바뀌어 우리 `ObjectMapper` 빈 설정(날짜·null·미지 속성)이 더는 응답에 적용되지 않는다** — 1단계는 `spring-boot-jackson2`(deprecated) 로 공존, 2단계에서 패키지 이행 |
| 생태계 | 전부 Boot 4 판이 있다: Redisson 4.8.0(4.6.0 부터 Boot 4.1·Data Redis 4.1 통합), Resilience4j `spring-boot4` 2.4.0, springdoc 3.1.1, networknt json-schema-validator 3.0.8(Jackson 3), Testcontainers 2.0.5. 없는 것: jjwt(0.13.0) 의 Jackson 3 모듈 → `jjwt-gson` 로 교체 또는 Jackson 2 공존 |
| Spring Security | 코어는 Spring Security 를 쓰지 않는다(0 파일 — 관리 세션·내부 API 키·HMAC 은 자체 구현) → Security 7 영향 없음(카탈로그의 미사용 oauth2 스타터 선언만 정리) |
| 공수(추정) | 1단계(Boot 4.1 + Jackson 2 공존) 2~3주, 2단계(Jackson 3 패키지 이행 + 직렬화 골든 테스트) 1~2주, 리허설(설치본 스모크·K8s·IT·캡처 스크립트) 1주 — AI 작업 기준, 사용자 리허설 1회 |
| 권고 | **GS 시험 일정이 정한다**(플랜 §4: 시험 중엔 보안·결함만). 사전 검토 전에 끝낼 수 있으면 **1.2 로 이행해 1.2 를 시험 대상으로**, 아니면 1.1.x 로 시험하고 인증 뒤 2.0 에서 개명과 함께 이행하되 억제 만료를 2027-06-30 으로 늘리고 월 1회 전제 조건을 재확인한다. 결정은 2026-11 회차 |

## 1. 왜 지금 보는가

- Spring Framework 6.2.x 의 2026-08-20 이후 권고는 전부 "6.2.20 Enterprise 전용 / OSS 7.0.9" 다. 1회차에서 전제 조건이 없음을 확인해 억제했지만(17건), 매달 같은 종류가 더 나오고 억제 목록이 길어질수록 "전제 조건 없음" 을 코드로 묶는 가드도 길어진다. OWASP 게이트는 억제 파일로만 통과한다.
- Reactor Netty 1.2(CVE-2026-47874)·Spring Data JPA 3.5(CVE-2026-47834)도 같은 구조다. Spring Boot 3.5 자체는 아직 OSS 패치(3.5.16)를 받지만 그 안의 Framework 가 멈췄다.
- 억제 만료일 2027-01-31 은 "그 전에 결정하라" 는 뜻이지 "그 전에 이행하라" 가 아니다 — 연장은 가능하되 근거(전제 조건 재확인)를 매 회차 새로 적어야 한다.

## 2. 대상 버전과 BOM 차이

| 구성 | 1.1.2 (Boot 3.5.16 + 덮어쓰기) | Boot 4.1.1 BOM | 비고 |
|---|---|---|---|
| Spring Framework | 6.2.19 | **7.0.9** | 억제 17건 전부 해소 |
| Spring Security | 6.5.11(미사용) | 7.1.1 | 영향 없음 |
| Spring Data | 2025.0.13(JPA 3.5.13) | **2026.0.1**(JPA 4.1) | CVE-2026-47834 해소, Hibernate 7.4 |
| Spring Kafka / kafka-clients | 3.3.16 / 3.9.2 | 4.1.1 / 4.2.1 | 브로커 CP 7.6.1(Kafka 3.6) 은 클라이언트 4.x 가 지원(≥2.1) |
| Jackson | 2.21.7 | **3.1.5**(`tools.jackson`) + `spring-boot-jackson2` 공존 모듈(deprecated) | §4.1 |
| Tomcat / Servlet | 10.1.60 / 6.0 | 11.0.24 / **6.1** | 덮어쓰기 7종은 전부 사라진다 |
| Netty / Reactor | 4.1.139 / 2024.0.18(Reactor Netty 1.2.18) | 4.2.17 / 2025.0.7(**1.3.7**) | CVE-2026-47874 해소 |
| Hibernate / Flyway | 6.6.53 / 11.8.0(고정) | **7.4.5** / 12.4.0 + `spring-boot-starter-flyway` | 마이그레이션 SQL 은 그대로, Hibernate 7 동작 차이 확인 |
| Micrometer / OTel | 1.15.12 / 1.49.0 | 1.17.1 / 1.62.0 | 스타터 이름 변경(`starter-micrometer-metrics`·`starter-opentelemetry`) |
| Testcontainers / JUnit | 1.20.4(고정) / 5.12 | 2.0.5 / **6.0.3** | IT 베이스 클래스 손질 |
| httpclient5/httpcore5·pgjdbc·log4j·commons-lang3 | 5.6.4/5.4.4·42.7.14·2.25.5·3.18.0 | 5.6.4/5.4.3·42.7.13·2.25.5·3.20.0 | 덮어쓰기 없이 BOM 이 맞춘다 |
| Java / Gradle | 21 / 9.5 | 17+ / 8.14+ | 변경 없음 |

## 3. 생태계 의존성 호환

| 라이브러리 | 1.1.2 | Boot 4 판 | 메모 |
|---|---|---|---|
| Redisson(분산 락, hub·nice-oacx) | 3.52.0 | **4.8.0** — 4.6.0 "Spring Boot 4.1.0 integration·Spring Data Redis 4.1.0 integration", `redisson-spring-data-41`, Jackson 3 코덱(4.1.0+) | 메이저 올림(3→4) — 릴리스 노트의 breaking change 확인 |
| Resilience4j | `spring-boot3` 2.2.0 | **`spring-boot4` 2.4.0** | 스타터 이름만 바뀜(hub·gate·tenant-sample·kr-hub·nice-oacx) |
| springdoc(authz) | `webmvc-api` 2.8.17 | **3.1.1** | |
| jjwt(hub·kr-hub) | 0.13.0 + `jjwt-jackson` | Jackson 3 모듈 없음 | `jjwt-gson`(0.13.0) 로 교체하거나 Jackson 2 공존 |
| networknt json-schema-validator(hub 프로파일 스키마) | 1.5.9(Jackson 2) | **3.0.8**(Jackson 3) | 2단계에서 |
| Flyway | 11.8.0 고정 | 12.4.0(BOM) + `spring-boot-starter-flyway` | 8개 빌드 파일 |
| Testcontainers | 1.20.4 고정 | 2.0.5 | 5 파일(IntegrationTestBase·Kafka 컨테이너) — 2.0 API |
| WireMock(테스트) | 3.10.0(Jackson 2) | 4.0 은 beta | 3.x 유지(테스트 의존, Jackson 2 공존) |
| java-uuid-generator·MapStruct·Lombok | 5.1.0·1.6.3 | 그대로 | |
| 벤더 SDK(KR 에디션 vendor-libs: NICE/OACX·AnyID) | Jackson 2 사용 여부 미확인 | — | 저장소 밖 jar — 1단계의 Jackson 2 공존이 안전망 |

## 4. 코드 영향 범위 (1.1.2, main·test 합계)

### 4.1 Jackson 3 (가장 큰 덩어리)

| 지표 | 수치 |
|---|---|
| `com.fasterxml.jackson.(databind|core|datatype|module)` import | **154 파일 250곳** — hub 89·gate 16·플러그인 11·tenant-sample 10·registry 7·kr-hub 7·relay 6·authz 4·common 2·kr-registry 2 (SDK 0 — Jackson 미사용) |
| `ObjectMapper` 사용 | 152 파일 371곳 |
| `JsonNode` / `JsonProcessingException` | 32 파일 158곳 / 9 파일 32곳 |
| `ObjectMapper` `@Bean` | 3 (gate `QSignWebConfig`, hub `IdoWebConfig`, tenant-sample `AgencyWebConfig`) + `Jackson2ObjectMapperBuilder`·`MappingJackson2*` 3 파일 |
| `spring.jackson.*` 설정 | 21 파일 51줄(`serialization.write-dates-as-timestamps`·`time-zone`·`deserialization.*`) — Boot 4 는 `spring.jackson.json.*` 로 옮기고 Jackson 2 설정은 `spring.jackson2.*` |
| 어노테이션(`com.fasterxml.jackson.annotation`) | 54 파일 — Jackson 3 에서도 패키지 유지 |

시험 컴파일에서 드러난 사실: Jackson 2 가 전이(spring-kafka·json-schema-validator·jjwt-jackson)로 남아 **컴파일은 그대로 통과**한다. 그러나 Boot 4 의 자동 구성은 Jackson 3 `JsonMapper` 로 HTTP 메시지 변환을 하므로, 우리 `ObjectMapper` 빈의 날짜·시간대·미지 속성 정책이 응답·요청 JSON 에 더는 적용되지 않는다(웹훅 봉투·감사 열·콘솔 응답의 호환이 깨질 수 있다). 따라서:

- **1단계**: `spring-boot-jackson2`(deprecated, `spring.jackson2.*`) 로 Jackson 2 자동 구성을 되살려 지금 동작을 유지한다. 코드 변경 없음.
- **2단계**: import 를 `tools.jackson.*` 로, `ObjectMapper` 빈 3개를 `JsonMapper`(builder) 로, `JsonProcessingException` 을 `JacksonException` 으로, `Jackson2ObjectMapperBuilder` 를 `JsonMapper.Builder` customizer 로 바꾸고 `spring.jackson.use-jackson2-defaults` 없이 직렬화 골든 테스트(웹훅 봉투·감사 행·기관 API 응답·프로파일 JSON)로 호환을 증명한다.

### 4.2 Boot 4 모듈화·이름 변경 (시험 컴파일이 실제로 잡은 것)

| 항목 | 1.1.2 | Boot 4 | 범위 |
|---|---|---|---|
| 자동 구성 패키지 | `org.springframework.boot.autoconfigure.kafka.*`·`.flyway.*` | `org.springframework.boot.kafka.autoconfigure.*`·`org.springframework.boot.flyway.autoconfigure.*` + 모듈 `spring-boot-kafka`·`spring-boot-flyway` | common 2 클래스(`KafkaOptionalAutoConfiguration`·`LegacySchemaRenameAutoConfiguration`), kr-registry 1(`FlywayConfigurationCustomizer`), common 테스트 1 |
| AOP 스타터 | `spring-boot-starter-aop` | **`spring-boot-starter-aspectj`**(aop 스타터 삭제) | hub·gate·tenant-sample·kr-hub 빌드 파일 — 의존성 해석에서 멈춘 원인 |
| 웹 스타터 | `spring-boot-starter-web`(classic 으로 남음) | `spring-boot-starter-webmvc` 권장 | 11 빌드 파일 14곳 |
| Flyway | `flyway-core` 직접 | `spring-boot-starter-flyway` | 8 빌드 파일 |
| 테스트 슬라이스 | `org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest`·`...jdbc.AutoConfigureTestDatabase` | `spring-boot-data-jpa-test`·`spring-boot-jdbc-test` 모듈의 새 패키지 | registry 테스트 38 오류(5 파일), `@DataJpaTest` 5 파일·`@WebMvcTest` 5 파일 |
| `@SpringBootTest` | MockMvc·TestRestTemplate 자동 제공 | `@AutoConfigureMockMvc`·`@AutoConfigureTestRestTemplate` 명시 | `@SpringBootTest` 3 파일, `TestRestTemplate` 17 파일 |
| `@MockBean`·`@SpyBean` | 이미 `@MockitoBean`(4 파일) | 삭제됨 | 영향 없음 |
| `NoResourceFoundException` | (HttpMethod, path) | (HttpMethod, path, servletPath) | authz 테스트 1 |
| `EnvironmentPostProcessor` | `org.springframework.boot.env.*` | `org.springframework.boot.EnvironmentPostProcessor`(옛 인터페이스 deprecated) | 16 파일 42곳 — 1단계에선 그대로, 2단계에서 이동 |
| Actuator | — | liveness·readiness 기본 켜짐(이미 켬), `management.tracing.enabled` → `management.tracing.export.enabled`(3 파일) | 설정만 |
| Nullability | — | Framework 7 JSpecify, `org.springframework.lang.Nullable` 지원 제거 | `@Nullable`/`@NonNull` 3 파일 9곳 |
| Undertow·Jersey·Spring Session Hazelcast/Mongo | 미사용 | 삭제 | 영향 없음 |

### 4.3 영향 없는 것

- Spring Security(0 파일), JUnit 4(0), `javax.*`(0), Spring Retry `@Retryable`(0 — Resilience4j 사용), Testcontainers `@ServiceConnection`(0), Kafka Streams(0).
- RestTemplate(74 파일)·`HttpComponentsClientHttpRequestFactory`(2)·`WebMvcConfigurer`/`HandlerInterceptor`(6) — Framework 7 에서 유지.
- SDK(`idem-sdk-java`): Spring 비의존(Java 8) — 테스트 의존성(`junit-platform-launcher 1.11.4` 고정)이 루트 BOM(JUnit 6) 과 충돌해 시험 컴파일에서 해석 오류 → SDK 테스트 스택은 독립 유지(`-x` 로 제외했다). 이행 때 SDK 의 JUnit 버전을 별도로 올린다.

## 5. 시험 컴파일 기록 (2026-10-13, 로컬)

빌드 파일만 바꿨다: 루트 플러그인·BOM 4.1.1, 덮어쓰기 7종 제거, Resilience4j `spring-boot4` 2.4.0, springdoc 3.1.1, (2회차) common 에 `spring-boot-kafka`·`spring-boot-flyway` compileOnly + 자동 구성 import 2곳. 코드는 손대지 않았고 결과만 적고 **전부 되돌렸다**(커밋 없음).

| 회차 | 결과 |
|---|---|
| 1 | `idem-common:compileJava` 16 오류(Kafka·Flyway 자동 구성 패키지 이동) — 여기서 멈춰 나머지 모듈은 시도되지 않음. SDK 테스트 클래스패스는 JUnit 플랫폼 버전 충돌로 해석 실패 |
| 2 | main: registry·authz·relay·플러그인 3종 **통과**, hub·gate·tenant-sample 은 `spring-boot-starter-aop` 없음(의존성 해석, 코드 오류 아님), kr-registry 2 오류(Flyway customizer 패키지), kr-hub 는 hub 가 멈춰 미시도. test: registry 38(JPA 테스트 슬라이스 패키지), authz 2(`NoResourceFoundException`), common 2(Kafka 자동 구성 패키지) |

읽는 법: Boot 4 의 **모듈화가 1차 장벽**이고(빌드 파일·import 수준, 하루 분량), 코드 수준의 큰 일은 Jackson 3 뿐이다. 3회차(aop → aspectj, 테스트 패키지 교체)까지 가면 hub 본체의 컴파일 결과를 볼 수 있다 — 1단계 착수 때 첫 작업.

## 6. 단계 계획과 공수

| 단계 | 내용 | 검증 | 공수(AI) |
|---|---|---|---|
| 0 | 현상 유지(1.1.x): 억제 17건, 월 1회 전제 조건 재확인, 2027-01-31 전에 연장 여부 결정 → **2026-10-29 D10: 2.0 으로, 만료 2027-06-30 연장(PR-1.2-1)** | 점검 회차 | 회차당 반나절 |
| 1 | **Boot 4.1 + Jackson 2 공존**: 빌드 파일(스타터 이름·aspectj·flyway·redisson 4.8·resilience4j·springdoc·testcontainers 2·JUnit 6), 자동 구성 패키지 3곳, 테스트 슬라이스·`@SpringBootTest` 보강, `NoResourceFoundException`, 속성 이름(`management.tracing.export.enabled`·`spring.jackson2.*`), Hibernate 7 차이(ID 생성·쿼리·`@Entity` 20), Kafka 4 클라이언트, SDK JUnit 분리 | 단위 1,844 + IT 61 + CI 스모크 ①~⑧c + K8s 리허설 + 캡처 스크립트 2종 + OWASP 게이트(억제 17건 제거) | 2~3주 |
| 2 | **Jackson 3 패키지 이행**: 154 파일 import, `ObjectMapper` 빈 3 → `JsonMapper`, 예외 타입, builder customizer, networknt 3.x, jjwt-gson; `spring-boot-jackson2` 제거 | 직렬화 골든 테스트(웹훅 봉투·감사 행·기관 API·프로파일 JSON·콘솔 응답) + 위 전체 | 1~2주 |
| 3 | 리허설: 오프라인 번들 → 설치 → 1.1.x 에서 업그레이드 → 스모크·백업/복구 — 설치 매뉴얼 업그레이드 절차 갱신 | 사용자 환경 1회 | 1주 + 사용자 1일 |

위험: 벤더 SDK(Jackson 2 의존 가능성 — 1단계 공존이 안전망), Hibernate 7 의 조용한 동작 차이(쿼리 플랜·ID 생성·`@Transactional` 경계 — IT 가 잡는다), Kafka 4 클라이언트 ↔ 브로커 3.6(지원 범위 안), Testcontainers 2 API, Redisson 4 메이저, GS 시험 중 버전 변경 금지(플랜 §4).

## 7. 권고와 결정 사항 (2026-11 회차)

1. **GS 일정 기준**: 시험원 사전 검토 전까지 4~6주가 있으면 1단계+2단계를 **1.2** 로 묶어 시험 대상을 1.2 로 올린다(억제 0, Framework 7). 없으면 1.1.x 로 시험을 치르고 **2.0**(API 개명·`LegacyNames` 제거, 플랜 §6)에서 이행한다.
2. 2.0 에서 이행할 경우: 억제 만료를 2027-06-30 으로 늘리고, 매 회차 가드 테스트 토큰과 전제 조건을 재확인하며, Spring 6.2 의 새 CVE 는 같은 절차로 분류한다. 수정판 없는 CRITICAL(전제 조건이 있는 것)이 나오면 그때는 즉시 1단계를 당긴다.
3. 어느 쪽이든 **1단계의 첫 작업은 시험 컴파일 3회차**(aspectj·테스트 패키지)로 hub 본체 결과를 얻는 것이다 — 반나절.
4. 사용자 결정: (a) 1.2 vs 2.0, (b) Jackson 3 이행을 1.2 안에 넣을지(공존으로 1.2 를 내고 2.0 에서 패키지 이행도 가능), (c) SDK 의 JUnit/테스트 스택 분리 방식.

## 8. 1단계 실행 기록 (2026-12-05, Spring Boot 4.2.0 — PR-2.0-1a)

2.0 의 첫 일로 1단계(Boot 4 + Jackson 2 공존)를 했다(플랜 §6 #1, D10). §7-3 의 "시험 컴파일 3회차"는 따로 하지 않고 이 작업의 첫 걸음으로 흡수했다. §6 의 3단계("1.1.x 에서 업그레이드" 리허설)는 하지 않는다 — 설치한 곳이 없다(D14).

### 8.1 평가(4.1.1)와 달라진 것

| 항목 | 평가(4.1.1) | 실행(4.2.0) |
|---|---|---|
| BOM | Framework 7.0.9 · Security 7.1.1 · Kafka 4.1.1 · Jackson 3.1.5 · Flyway 12.4 | Framework 7.1.0 · Security 7.2.0 · spring-kafka 4.2.0(kafka-clients 4.4.0) · Jackson 3.1.8 + Jackson 2 2.21.8 · Flyway 12.11.0 · Hibernate 7.4.15 · Tomcat 11.0.27 · Netty 4.2.20 · Reactor Netty 1.4.0 · Micrometer 1.18.0 · OpenTelemetry 1.68.0 · JUnit 6.1.3 · Testcontainers 2.0.5 |
| BOM 속성 덮어쓰기 | 7종 제거 | 8종 제거(1.1.2 뒤에 commons-lang3 가 늘었다) — 부트 jar 안의 실제 판이 전부 덮어쓴 값 이상임을 확인. `lz4-java`·`snappy-java` 고정은 유지(kafka-clients 4.4.0 의 전이 값이 수정판 아래) |
| `EnvironmentPostProcessor` | 옛 인터페이스는 deprecated — 2단계에서 이동 | 4.2 에서 **삭제**됐다 — 1단계에서 옮겼다(클래스 4 + `spring.factories` 3) |
| 추적 | `management.tracing.enabled` → `management.tracing.export.enabled` | 더해서 `management.otlp.tracing.*` → `management.opentelemetry.tracing.export.otlp.*`(옛 키는 묶이지 않는다). 자동 구성이 `spring-boot-micrometer-tracing-opentelemetry` 로 갔다 — 이 모듈이 없으면 `Tracer` 빈이 없어 hub 컨텍스트가 뜨지 않는다 |
| 이미지 | (다루지 않음) | `layertools` jar 모드 삭제(4.1) → `-Djarmode=tools … extract --layers --launcher`. 층 구조와 진입점은 같다 |
| springdoc | 3.1.1 | 3.2.1 |
| SDK | "이행 때 JUnit 을 따로 올린다" | 올리지 않았다 — SDK 는 Java 8 대상이고 JUnit 6 은 Java 17 부터다. 이 모듈에서만 `junit-jupiter.version` 을 5.11.4 로 되돌린다 |

### 8.2 평가가 보지 못한 것 — 실행에서 나온 것

1. **`RestTemplate` 이 Jackson 3 을 고른다** — Framework 7 의 `new RestTemplate()` 은 클래스패스에 두 Jackson 이 다 있으면 Jackson 3 변환기를 넣는다. 평가는 MVC 응답만 짚었다. `Jackson2Http.pin(...)` 으로 20곳을 고정했고 WebClient 두 곳은 Jackson 2 코덱을 등록했다.
2. **MVC 변환기의 기본값을 yml 로 줄 수 없다** — `spring.http.converters.preferred-json-mapper=jackson2` 를 main `application.yml` 에 적어도 hub·KR hub 의 통합 테스트에는 닿지 않는다(테스트의 `application.yml` 이 같은 이름으로 가린다). idem-common 의 `Jackson2CoexistenceEnvironmentPostProcessor` 가 가장 낮은 우선순위 기본값으로 넣는다.
3. **Framework 7 에서 없어진 API**: `UriComponentsBuilder.fromHttpUrl`(hub 4곳), `HttpHeaders.containsKey`(테스트), `NoResourceFoundException` 생성자(평가에 있음).
4. **Boot 4 패키지 이동이 더 있다**: 헬스 API(`boot.actuate.health` → `boot.health.contributor`·`boot.health.actuate.endpoint`, hub 3 클래스), `RestTemplateBuilder`(`boot.restclient`), `TestRestTemplate`(`boot.resttestclient` + `@AutoConfigureTestRestTemplate`).
5. **kafka-clients 4.4**: `org.apache.kafka.common.record.*` 일부가 `record.internal` 로(압축 코덱 테스트만 닿는다).
6. **Spring Data Redis 4**: `ValueOperations.set/setIfAbsent` 의 오버로드가 늘어 Mockito `any()` 가 모호해진다(테스트 2).
7. **`spring-boot-starter-opentelemetry` 는 쓰면 안 된다** — `micrometer-registry-otlp` 를 함께 가져와 hub 가 지표를 1분마다 OTLP 로 밀어낸다(종전에 없던 발신). 단위·통합 테스트는 잡지 못했고 실스택 리허설의 hub 로그(`Publishing metrics for OtlpMeterRegistry`)에서 보였다. 추적 모듈 하나로 좁혔다.
8. **`RestTemplate`·`TestRestTemplate` 이 제거 예정으로 표시됐다**(Framework 7.1·Boot 4.2) — 컴파일 경고가 main·test 에 수백 건이다. `RestClient`·`RestTestClient` 로의 이행은 이 이행의 범위 밖에 두고 따로 잡는다. spring-kafka 의 `JsonSerializer`/`JsonDeserializer`, Spring Data Redis 의 Jackson 2 직렬화기도 같은 표시다 — 2단계에서 바꾼다.

### 8.3 검증

| 무엇 | 결과 |
|---|---|
| 로컬 전체 테스트(`test` + `integrationTest`, Docker) | **1,955건 실패 0** — 단위 1,880 + 통합 75(hub 65·KR hub 7·gate 3), 건너뜀 10(tenant-sample E2E). 1.2.0 은 1,954 였다(+3 공존 장치 테스트, −2 지운 가드) |
| 실스택 리허설 — 호스트 프로세스(Keycloak 26.8.2 배포본 + 부트 jar 넷, prod 프로파일, 빈 DB 새 설치) | 기동 30~33초 · 설치본 스모크 76 ✅(1.2 와 같다) · SLO 프로브 13/13 · Keycloak 중계 로그인 프로브 7/7 · 앱 로그 ERROR 0 · 기동 경고는 1.2.0 과 같다(Flyway 의 "already exists" 14건·Hibernate dialect·springdoc) |
| 추적 내보내기 | OTLP 수신 대역(4318)에 `/v1/traces` 16건, `/v1/metrics`·`/v1/logs` 0건 — 새 속성 키가 묶이고 지표는 나가지 않는다 |
| 이미지 구조 | 새 추출 명령으로 푼 gate(층 4개) 를 `org.springframework.boot.loader.launch.JarLauncher` 로 띄워 Tomcat 초기화·Flyway 의 DB 접속 시도까지 확인. 이미지 빌드 자체는 CI |
| Trivy 0.76.1(DB 2026-12-05, 억제 파일 없이, 전 등급) | 부트 jar 8종·패키지 1,195개(서로 다른 것 221) — **0건** |
| Kafka(브로커 `cp-kafka:7.6.1` = Kafka 3.6, 설치본 기본값은 끔) | kafka-clients 4.4.0 으로 gate 의 발행이 닿고 hub 가 소비·오프셋 커밋(1건). 그 이상은 아래 기존 결함에 막힌다 |

Kafka 를 켠 구성에서 나온 것은 Boot 4 와 무관한 **기존 결함**이다(Boot 3.5 로 만든 1.1.7 jar 를 같은 DB·브로커에 띄워 대조 — 플랜 §8): registry 의 트랜잭션 매니저, relay 의 데이터소스 접두 불일치와 ShedLock `LockProvider` 중복, gate 의 되풀이 발행. Kafka 를 켠 스모크는 두 jar 가 같은 자리(Handoff 로그인의 registry 조회)에서 36 ✅ 1 ❌ 로 멈춘다.

하지 않은 것: 콘솔 캡처 스크립트 2종(2단계의 골든 테스트와 함께) · MariaDB 에서의 Flyway 12·Hibernate 7(테스트가 PostgreSQL 뿐이다) · tenant-sample 의 실기동(E2E 는 건너뛰는 설정 그대로다).

### 8.4 2단계(PR-2.0-1b)로 넘기는 것

- `com.fasterxml.jackson` import: main 143·test 74 파일(1a 뒤 측정). 그중 52 는 애너테이션(`com.fasterxml.jackson.annotation` — Jackson 3 도 같은 패키지)만 써서 손대지 않는다.
- 걷어낼 공존 장치: `spring-boot-jackson2`, `spring.jackson2.*`(authz·registry), `Jackson2Http`(20곳), `Jackson2CoexistenceEnvironmentPostProcessor`, WebClient 코덱 2곳, 테스트의 `MappingJackson2HttpMessageConverter` 2곳, `lombok.config` 의 `jacksonVersion`.
- 직렬화기: spring-kafka `JsonSerializer`/`JsonDeserializer` → `JacksonJson*`, Redis `GenericJackson2JsonRedisSerializer`(5 클래스) → Jackson 3 판. **저장된 데이터와 맞는지**(Redis 의 세션·티켓, 아웃박스 payload)가 골든 테스트의 대상이다 — 설치한 곳은 없지만 운영 중 교체를 가정한 왕복은 지킨다.
- networknt json-schema-validator 3.x, jjwt 의 직렬화 모듈.

## 9. 2단계 준비 — Jackson 2.21.8 ↔ 3.1.8 실측 차이와 골든 테스트 (2026-12-05, PR-2.0-1b-1)

> 2단계는 PR 셋으로 나눴다: **1b-1 골든 테스트**(9.1·9.2) → **1b-2 준비 리팩터링**(9.3 — Jackson 2 위에서 매퍼 생성과 트리 읽기를 한곳으로, 동작 보존) → **1b-3 전환**(9.4). 셋 다 2026-12-05 에 끝났다.

### 9.1 실측 차이

두 판의 jar 를 같은 입력으로 돌려 쟀다(기본 매퍼끼리 — `new ObjectMapper()` ↔ `JsonMapper.builder().build()`). 오른쪽 칸은 지금의 제품 코드 기준이다.

| 무엇 | Jackson 2.21.8 | Jackson 3.1.8 | 제품에 닿는가 |
|---|---|---|---|
| 객체(클래스·record) 속성 순서 | 선언 순서 | **알파벳 순** | 닿는다 — 응답·웹훅·저장 JSON 전부. 전환 때 끈다 |
| Map 항목 순서 | 넣은 순서 | 넣은 순서 | 같다(웹훅 봉투·감사 metadata 는 `LinkedHashMap` 이다) |
| 시각 쓰기 기본값 | 숫자 | ISO-8601 문자열 | 우리 매퍼는 전부 ISO 로 쓰게 해 두었다 — 같다 |
| `Duration` | 초 단위 숫자 `90.000000000`(시각을 문자열로 쓰게 해도 그렇다) | `"PT1M30S"` | 직렬화되는 타입에 `Duration` 필드가 없다(main 전수 확인). Spring Boot 자동 구성(registry·authz)은 2 에서도 ISO 다 |
| `java.util.Date` 의 UTC 표기 | `+00:00` | `Z` | 직렬화되는 타입에 `Date` 가 없다 |
| enum | 이름 | `toString()` | main 에 `toString()` 을 재정의한 enum 이 없다 — 같다 |
| 모르는 속성 | **실패** | 버린다 | 닿는다 — 웹 매퍼·Kafka 소비자는 지금도 버리게 해 두었지만, Redis 직렬화기로 타입을 줘서 읽는 쪽은 지금 실패한다(`READ_STRICT`). 전환 때 구성마다 종전대로 맞춘다 |
| 원시 타입(`int`·`boolean`)에 null | 0·false | **실패** | 닿는다 — 전환 때 종전대로 맞춘다 |
| 문서 뒤의 토큰(`{..} 쓰레기`) | 앞의 것만 읽는다 | **실패** | 닿는다 — 전환 때 종전대로 맞춘다 |
| 트리: null 노드의 `asText()` | `"null"` | `""` | 닿는다 — `.asText(` 가 96곳이다. 1b-2 의 도우미가 뜻을 고정한다 |
| 트리: 객체·배열 노드의 `asText()` | `""` | **예외** | 위와 같다 |
| 트리: 바꿀 수 없는 값의 `asInt()`·`asLong()`·`asBoolean()` | 0·false | **예외** | 위와 같다 |
| 트리: 문자열이 아닌 노드의 `textValue()` | null | **예외** | 위와 같다 |
| 트리: `fieldNames()` | 있다 | 없다(`propertyNames()`) | 컴파일에서 잡힌다 |
| `readTree("")` | 빈(missing) 노드 | 빈 노드 | 같다 |
| 애너테이션 패키지 | `com.fasterxml.jackson.annotation` | 같은 패키지 | 52 파일은 손대지 않는다 |

Spring Boot 4.2 에는 `spring.jackson.use-jackson2-defaults`(기본 false)가 있다 — Boot 가 자동 구성하는 매퍼(registry·authz)에만 듣는다. 손으로 만드는 매퍼는 공장에서 하나씩 맞춘다.

### 9.2 골든 테스트가 고정한 것

- **탐침** `JsonContractProbe`(idem-common 테스트 픽스처): 매퍼 타입을 모르는 함수 둘("값 → JSON", "JSON → 타입")로 쓰기 17·읽기 62 표본을 돌린다. 기대값 `JsonContractExpectations` 는 제품의 매퍼 구성으로 돌린 출력이다.
- **매퍼 구성별 기대값**

| 구성 | 어디 | 쓰기 | 읽기 |
|---|---|---|---|
| 웹 매퍼 | hub `IdoWebConfig` · gate `QSignWebConfig` · tenant-sample `AgencyWebConfig` · hub `HandoffLoginRequestStore` | `WRITE_ISO` | `READ_LENIENT` |
| Spring Boot 자동 구성 | registry · authz(각 앱의 `application.yml`) | `WRITE_BOOT` | `READ_LENIENT` |
| Redis 직렬화기 | hub `redisTemplate`·캐시 4종 · registry `qimRedisTemplate` | `WRITE_ISO_UTF8_BYTES` | `READ_STRICT_REDIS` |
| Redis 직렬화기(Spring 기본 — 매퍼를 넘기지 않는다) | gate `redisTemplate` | 문자열은 JSON 문자열, 객체는 `@class` 와 함께 | 왕복 |
| Kafka 생산자 | hub · gate · registry | `WRITE_ISO_UTF8_BYTES` | — |
| Kafka 소비자 | hub · gate · tenant-sample | — | 느슨하다(깨진 값은 null) |
| 상태 저장용 매퍼 | `KeycloakStateEntry` · `IdoOidcStateEntry` · `AdminSessionStore` · `AccessDecisionCache` | 값의 정확한 JSON | 왕복 |
| 외부 호출의 변환기(1b-2 에서 추가) | `HttpClientJson` — RestTemplate 19곳 · WebClient 2곳 | `WRITE_HTTP_CLIENT` — **시각은 숫자(초.나노), 날짜·일시는 배열** | `READ_LENIENT` |

- **값의 정확한 JSON**: 도메인 이벤트 7종 표본 9개 · `HandoffTicket` 2개(idem-common), 서비스 프로파일 정규 JSON(hub), 이벤트 피드 응답(registry·authz), 탈퇴 요청(registry).
- **HTTP 결선**: hub 통합 테스트가 전체 컨텍스트의 MVC JSON 변환기를 같은 탐침에 건다. 나머지 앱은 전체 컨텍스트 테스트가 없다 — 전환 PR 에서 실스택 응답을 앞뒤로 대조한다(8.3 에서 미룬 콘솔 캡처 스크립트 2종도 그때).
- **고정만 하고 고치지 않은 기존 결함**: hub `IdoOidcStateEntry.fromJson` 은 항상 실패한다(`@Builder` 에 `@Jacksonized` 없음). hub 가 Keycloak 을 직접 부르는 방식에서만 쓰이고 2.0 에서 Keycloak 과 함께 지워진다.

### 9.3 준비 리팩터링이 모은 것 (PR-2.0-1b-2)

전환 PR 이 바꿀 곳을 줄이려고, 판에 따라 달라지는 두 지점을 Jackson 2 위에서 먼저 한곳으로 모았다(동작 보존 — 9.2 의 골든 테스트가 그대로 통과한다).

- **`JsonMappers`**(idem-common): 매퍼를 만드는 18곳이 받는 구성 셋 — `lenient()` 8곳 · `strict()` 6곳 · `plain()` 4곳. 전환 때 이 클래스의 안쪽만 Jackson 3 빌더로 바꾸고 9.1 의 "전환 때 종전대로 맞춘다" 항목을 여기서 맞춘다.
- **`JsonNodes`**(idem-common): 트리에서 값을 꺼내는 110곳(hub · gate · tenant-sample · AnyID 플러그인)이 거친다. 아래가 `JsonNodesContractTest` 가 고정한 뜻이고, 괄호 안이 Jackson 3 의 같은 이름 메서드가 내는 답이다(실측).

| 노드 | `asText()` | `asText("d")` | `asInt(-1)` | `asBoolean()` |
|---|---|---|---|---|
| 문자열 `"str"` | `str` | `str` | -1 | false (**예외**) |
| 숫자 문자열 `"17"` · `" 17 "` · `"1.5"` | 그대로 | 그대로 | 17 · 17 (**-1**) · 1 (**-1**) | false (**예외**) |
| `"true"` | `true` | `true` | -1 | true |
| 정수 `42` | `42` | `42` | 42 | true |
| long `9000000000` | 그대로 | 그대로 | 410065408 — 잘린다 (**-1**) | true |
| 실수 `1.5` | `1.5` | `1.5` | 1 | false (**예외**) |
| 불리언 `true` | `true` | `true` | 1 (**-1**) | true |
| JSON null | `null` (**빈 문자열**) | `d` | -1 | false |
| 객체 · 배열 | 빈 문자열 (**예외**) | 빈 문자열 (**`d`**) | -1 | false (**예외**) |
| 없는 값 | 빈 문자열 | `d` | -1 | false |

노드 종류 32가지 가운데 26가지에서 답이 갈린다. 전환 때 `JsonNodes` 의 안쪽을 Jackson 3 API 로 다시 쓰고 같은 테스트를 통과시킨다.

- **`HttpClientJson`**(idem-common — 1a 의 `Jackson2Http` 와 WebClient 코덱 2곳을 모아 이름을 판과 무관하게 바꿨다): 외부 호출의 JSON 변환기. 1b-1 의 골든 테스트가 보지 않던 곳이다. 재 보니 1.x 의 외부 호출은 Spring 기본 변환기라 **요청 본문의 시각을 ISO 문자열이 아니라 숫자로 쓴다**(`Instant` → `1796450400.123456789`, `LocalDateTime` → `[2026,12,5,15,0]`) — 앱의 매퍼(ISO)와 다르다. 속성 순서(선언 순서)·null·읽기(느슨)는 같다. Jackson 3 의 기본 변환기로 넘어가면 시각 표기와 속성 순서가 함께 바뀐다. 전환 때 이 클래스의 안쪽만 바꾸고 `HttpClientJsonContractTest` 를 그대로 통과시킨다.
- **가드** `JsonUsageGuardTest`: 제품 코드(모든 `src/main/java`)가 매퍼를 직접 만들거나 트리 접근자를 직접 부르면 실패한다.
- **남긴 것**: JSON null 이 `"null"` 문자열이 되는 Jackson 2 의 동작도 그대로 옮겼다 — 호출부가 바라는 바가 아닐 수 있다. 전환과 섞지 않고 따로 본다.

### 9.4 전환 결과 (PR-2.0-1b-3, Jackson 3.1.8)

- **계약 테스트**: 9.2·9.3 의 테스트가 기대값을 고치지 않고 통과한다. 미리 재 본 대로다 — `JsonMapper.builderWithJackson2Defaults()` 에 시각 ISO 만 더한 매퍼가 쓰기 17·읽기 62 표본에서 차이 0, 프레임워크 기본 변환기로 두면 외부 호출의 요청 본문 표본 17개 중 13개가 달라진다.
- **실스택 앞뒤 대조**(같은 DB·Redis·Keycloak 위에서 앱 jar 만 바꿔 읽기 전용 API 의 응답 본문을 비교)

| 회차 | 응답 수 | 바이트 단위로 같음 | 가변 값만(시각·추적 ID — 표기 모양은 같다) | actuator 헬스의 속성 순서 | 그 밖 |
|---|---|---|---|---|---|
| 1 (스모크 뒤) | 104 | 89 | 10 | 4 | 1 — 그 사이에 늘어난 집계 값 |
| 2 (콘솔 시드 뒤, 본문 87 KB) | 138 | 123 | 10 | 4 | 1 — `Map.of` 로 만든 항목의 순서(Jackson 과 무관, 실행마다 다르다) |

- **달라진 것은 actuator 뿐이다**: Spring Boot 가 actuator 용으로 따로 만드는 매퍼는 Jackson 3 기본값(알파벳 순)이다. `/actuator/health` 가 `{"groups":[…],"status":"UP"}` 로 나온다 — 값은 같고, 순서에 기대는 소비자는 없다(HEALTHCHECK 는 부분 문자열, 스모크는 `jq`, k6 는 `JSON.parse`).
- **이미지 빌드에서만 깨진 것 — `lombok.config`**: PR 의 첫 CI 에서 앱 이미지 7종의 빌드가 `package com.fasterxml.jackson.databind.annotation does not exist` 로 실패했다. Dockerfile 이 루트에서 `gradlew`·`gradle/`·`settings.gradle.kts`·`build.gradle.kts` 만 복사해 이미지 빌드의 Lombok 은 설정 없이 돌았고, `@Jacksonized` 가 Jackson 2 애너테이션을 만들었다. Gradle 빌드(로컬·CI 의 단위 테스트 잡)는 설정을 읽으므로 통과한다 — 로컬 리허설이 Gradle 로 만든 jar 를 써서 놓쳤다. Dockerfile 에 `COPY lombok.config .` 를 넣고 `DockerBuildInputsGuardTest` 로 고정했다.
- **부트 jar**: registry·authz·gate 에서 Jackson 2 `databind` 가 사라졌다. hub 에는 `jjwt-jackson`·json-schema-validator 1.5.9 가 끌고 오는 것이 남는다(우리 코드는 쓰지 않는다).
- **넘긴 것**: json-schema-validator 3.x(위반 메시지 문구가 바뀐다) · jjwt 의 Jackson 2 의존 · JSON null 이 `"null"` 이 되는 트리 읽기 · `Map.of` 응답의 순서 · Kafka 를 켠 구성(브로커를 붙여 보지 않았다 — 기존 결함으로 그 구성 자체가 뜨지 않는다, 플랜 §8).
