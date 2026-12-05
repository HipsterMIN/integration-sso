plugins {
    `java-library`
    `java-test-fixtures`   // 2.0 PR-2.0-1b: 직렬화 계약 탐침(JsonContractProbe) — 모든 모듈의 테스트가 같은 기대값을 쓴다
}

dependencies {
    // S9 PR-2: 개명 5단계 스키마 자동 rename(FlywayMigrationStrategy) — Flyway 를 쓰는 앱에서만 활성 (compileOnly)
    compileOnly("org.flywaydb:flyway-core")
    compileOnly("org.springframework.boot:spring-boot-autoconfigure")
    compileOnly("org.springframework.boot:spring-boot-flyway")   // 2.0: Flyway 자동 구성이 기술별 모듈로 갔다(LegacySchemaRenameAutoConfiguration)

    api("org.springframework.boot:spring-boot-starter-webmvc")
    api("org.springframework.boot:spring-boot-starter-validation")
    api("org.springframework.boot:spring-boot-starter-kafka")
    // 2.0 1단계: Boot 4 의 기본은 Jackson 3 이다 — Jackson 2 ObjectMapper 자동 구성(spring.jackson2.*)을 되살린다. 2단계(Jackson 3 이행)에서 지운다
    api("org.springframework.boot:spring-boot-jackson2")
    api("com.fasterxml.jackson.core:jackson-databind")
    api("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    // 2.0 PR-2.0-1b: HttpClientJson 이 WebClient 의 JSON 코덱을 고정한다 — 코덱 클래스가 reactor 타입을 쓴다. WebClient 를 쓰는 모듈(KR hub·NICE 플러그인)만 런타임에 갖는다
    compileOnly("io.projectreactor:reactor-core")
    testImplementation("io.projectreactor:reactor-core")   // HttpClientJsonContractTest 가 코덱을 직접 돌린다
    api("org.apache.commons:commons-lang3")

    // UUID v7 — 시간 정렬 가능 ID (RFC 9562). Java 21 환경에서는 JDK 미지원이므로 라이브러리 사용
    // idem-common에 api로 선언 → 모든 서브프로젝트에서 추가 의존성 없이 사용 가능
    api("com.fasterxml.uuid:java-uuid-generator:5.1.0")

    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // 테스트 픽스처(src/testFixtures) — 표본 타입이 Lombok(@Data·@Jacksonized)을 쓴다. Jackson 은 main 의 api 로 온다
    testFixturesCompileOnly("org.projectlombok:lombok")
    testFixturesAnnotationProcessor("org.projectlombok:lombok")
}
