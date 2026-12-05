plugins {
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    java
}

dependencies {
    implementation(project(":idem-common"))

    // Web / Validation / Actuator
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-restclient")   // 2.0: RestTemplateBuilder (Boot 4 에서 모듈 분리)
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // Data
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")   // 2.0: @DataJpaTest·TestEntityManager (Boot 4 테스트 모듈)
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.postgresql:postgresql")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")

    // Kafka (PoC 전용 — 운영 시 제거 예정)
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // Resilience4j — IdO Verify API Circuit Breaker / Retry
    implementation("io.github.resilience4j:resilience4j-spring-boot4:2.4.0")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")

    // Jackson (HMAC 서명 검증용 ObjectMapper)
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    // Test
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(testFixtures(project(":idem-common")))   // 2.0 PR-2.0-1b: 직렬화 계약 탐침(JsonContractProbe)
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation("com.h2database:h2")
    testImplementation("org.wiremock:wiremock-standalone:3.10.0")   // S6 PR-2: 표준 OIDC RP 테스트(OP 스텁)
}

description = "기관 연계 OIDC 클라이언트 스텁 — IdO Webhook 수신 / Verify API 호출 / 기관 세션 관리 (설계서 14~16장)"
