plugins {
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    java
}

dependencies {
    implementation(project(":idem-common"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // 2.0 PR-2.0-2b: Spring Security — 자체 발급 엔진(ADR-016)의 토대. 지금은 "전부 통과" 체인 하나뿐이고(GateSecurityConfig)
    // 발급 엔드포인트의 체인은 2c 에서 올린다. 이 의존성만 넣고 체인을 두지 않으면 gate 의 모든 경로가 401 이 된다.
    implementation("org.springframework.boot:spring-boot-starter-security")
    // 2.0 PR-2.0-2c-2: 발급 엔진(Spring Security authorization server) — 지금 쓰는 것은 JwtEncoder 계약과 JWKS(Nimbus)뿐이고
    // 엔드포인트의 체인은 2c-4 에서 올린다. idem.gate.issuer.enabled(기본 false) 뒤에 있다.
    // starter 의 자동 구성은 쓰지 않는다(QSignApplication 이 뺀다 — 발급 엔진의 구성은 전부 gate.issuer 의 구성 클래스에 있다).
    // 그렇다고 starter 대신 라이브러리(org.springframework.security:spring-security-oauth2-authorization-server)를 직접 넣지 말 것:
    // 그 POM 이 spring-core 의 commons-logging 을 제외하고, 첫 단계 의존성이 되면 dependency-management 플러그인이 그 제외를 gate 전체에 적용한다.
    // 테스트는 전부 통과하고(테스트 클래스패스에는 다른 길로 들어온다) bootJar 만 뜨지 않는다 — NoClassDefFoundError: org/apache/commons/logging/LogFactory.
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-authorization-server")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-registry-prometheus")   // 1.1.1 G1-4: /actuator/prometheus (종전에는 노출 설정만 있고 레지스트리가 없어 404)
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")   // 2.0: @DataJpaTest·TestEntityManager (Boot 4 테스트 모듈)
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.postgresql:postgresql")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // Resilience4j — Circuit Breaker (외부 IdP 연동, 설계서 11.6.5절)
    implementation("io.github.resilience4j:resilience4j-spring-boot4:2.4.0")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")

    // JWT 검증: Java 표준 라이브러리만 사용 (java.security.Signature, java.security.KeyFactory)
    // Keycloak JWKS RS256 검증 시 외부 JWT 라이브러리 불필요 — jjwt 의존성 제거됨

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(testFixtures(project(":idem-common")))   // 2.0 PR-2.0-1b: 직렬화 계약 탐침(JsonContractProbe)
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation("com.h2database:h2")
    testImplementation("org.wiremock:wiremock-standalone:3.10.0")   // S6: OIDC 프런트(Keycloak·hub 스텁)
}

// ── 1.1.4 G2-10: Testcontainers 통합 테스트(PostgreSQL, @Tag("integration")) — 단위 테스트(test)에서 제외,
//    `./gradlew :idem-gate:integrationTest` 로 실행(Docker 필요). hub 의 integrationTest 와 같은 규칙(CI 는 돌리지 않고 로컬 push 전에)
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("integration")
    }
}

tasks.register<Test>("integrationTest") {
    description = "Testcontainers 기반 통합 테스트 실행 (PostgreSQL — auth_result jsonb 바인딩)"
    group       = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath       = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("integration")
    }
    if (System.getenv("DOCKER_UNAVAILABLE") == "true") {
        enabled = false
        logger.lifecycle("⚠️  DOCKER_UNAVAILABLE=true — integrationTest 비활성화")
    }
}
