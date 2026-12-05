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
    implementation("org.springframework.boot:spring-boot-starter-data-redis")

    // ── DB 드라이버 ──────────────────────────────────────────────────────────
    // D1(2026-09-21): MariaDB → PostgreSQL. 코어 제품은 DB 엔진 1종(PostgreSQL 16, hub 와 같은 인스턴스의 qim 스키마).
    // MariaDB 드라이버·Flyway 플러그인은 기존 설치의 1 릴리스 호환(spring profile `mariadb`)을 위해 runtimeOnly 로만 남긴다.
    implementation("org.postgresql:postgresql")
    runtimeOnly("org.mariadb.jdbc:mariadb-java-client")

    // ── Flyway ───────────────────────────────────────────────────────────────
    // 벤더별 스크립트: db/migration/{vendor} (postgresql = 기준선 V1, mariadb = 종전 V1~V9 이력)
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.flywaydb:flyway-mysql")

    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // ── 테스트 ───────────────────────────────────────────────────────────────
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(testFixtures(project(":idem-common")))   // 2.0 PR-2.0-1b: 직렬화 계약 탐침(JsonContractProbe)
    testImplementation("org.springframework.kafka:spring-kafka-test")
    // H2 는 PostgreSQL 호환 모드(MODE=PostgreSQL) — Testcontainers 없는 슬라이스 테스트용
    testImplementation("com.h2database:h2")
}
