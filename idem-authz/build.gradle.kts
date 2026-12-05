plugins {
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    java
}

dependencies {
    implementation(project(":idem-common"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-registry-prometheus")   // 1.1.1 G1-4: /actuator/prometheus (종전에는 노출 설정만 있고 레지스트리가 없어 404)
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")   // 2.0: @DataJpaTest·TestEntityManager (Boot 4 테스트 모듈)
    // 1.1.2: UI 스타터(swagger-ui 5.21 webjar — 번들 DOMPurify 3.2.4 의 XSS CVE 20건, OWASP run 38062705804)를 API 전용 스타터로.
    //        OpenAPI JSON(/api-docs)은 그대로, Swagger UI 화면은 내지 않는다(운영 매뉴얼·스모크·콘솔 어디서도 쓰지 않았다).
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.2.1")
    implementation("org.postgresql:postgresql")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(testFixtures(project(":idem-common")))   // 2.0 PR-2.0-1b: 직렬화 계약 탐침(JsonContractProbe)
    testImplementation("com.h2database:h2")
}
