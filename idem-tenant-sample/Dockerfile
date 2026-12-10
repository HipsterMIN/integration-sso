# ============================================================
# Agency-Stub — Dockerfile
# 유관기관 OIDC 클라이언트 시뮬레이터
# 멀티스테이지 빌드: Gradle 빌드 → JRE 런타임 이미지
#
# 빌드 명령 (프로젝트 루트에서):
#   ./gradlew :idem-tenant-sample:bootJar -x test
#   docker build -f idem-tenant-sample/Dockerfile -t idem-tenant-sample:latest .
# ============================================================

# ── Stage 1: Build ───────────────────────────────────────────
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

# Gradle Wrapper + 빌드 스크립트 먼저 복사 (레이어 캐시 최적화)
COPY gradlew .
COPY gradle/ gradle/
COPY settings.gradle.kts .
COPY build.gradle.kts .
# Lombok 설정도 빌드 입력이다 — @Jacksonized 가 Jackson 3(tools.jackson) 애너테이션을 만들게 한다.
# 빠지면 Lombok 이 Jackson 2 의 것을 만들어 컴파일이 깨진다(2.0 PR-2.0-1b-3. DockerBuildInputsGuardTest 가 지킨다).
COPY lombok.config .
# 저장소의 일시 오류(Maven Central 429 등)에 Gradle 호출을 다시 시도한다 — 진짜 실패는 바로 끝난다(2.0 fix-7. DockerBuildInputsGuardTest 가 지킨다)
COPY scripts/ci/gradle-retry.sh /usr/local/bin/gradle-retry.sh

# settings.gradle.kts include() 한 모든 모듈의 빌드 스크립트 — Gradle 설정 평가에 필요.
COPY idem-common/build.gradle.kts idem-common/
COPY idem-gate/build.gradle.kts          idem-gate/
COPY idem-registry/build.gradle.kts            idem-registry/
COPY idem-hub/build.gradle.kts             idem-hub/
COPY idem-authz/build.gradle.kts          idem-authz/
COPY editions/idem-kr-portal/build.gradle.kts editions/idem-kr-portal/
COPY idem-tenant-sample/build.gradle.kts     idem-tenant-sample/
COPY idem-sdk-java/build.gradle.kts idem-sdk-java/
COPY idem-relay/build.gradle.kts idem-relay/
COPY plugins/idem-plugin-mock-auth/build.gradle.kts plugins/idem-plugin-mock-auth/
COPY plugins/idem-plugin-nice-oacx/build.gradle.kts plugins/idem-plugin-nice-oacx/
COPY plugins/idem-plugin-anyid/build.gradle.kts plugins/idem-plugin-anyid/
COPY editions/idem-kr-hub/build.gradle.kts editions/idem-kr-hub/
COPY editions/idem-kr-registry/build.gradle.kts editions/idem-kr-registry/

# 소스 복사 (목표 모듈 + 의존 idem-common 만)
COPY idem-common/src/ idem-common/src/
COPY idem-tenant-sample/src/ idem-tenant-sample/src/

RUN chmod +x gradlew && \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :idem-tenant-sample:bootJar -x test --no-daemon --parallel

# ── Stage 2: Runtime ─────────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine AS runtime
# 1.1.6 G2-19: 런타임 단계는 apk upgrade 로 alpine 패키지 수정을 빌드 때 받는다(libexpat CVE-2026-77214, 2026-10-21 Trivy) — CI 는 이 단계를 캐시하지 않는다(no-cache-filters)
RUN apk upgrade --no-cache
WORKDIR /app

# 보안: non-root 사용자
RUN addgroup -S -g 1001 agency && adduser -S -u 1001 agency -G agency   # 1.0.1: 숫자 UID (K8s runAsNonRoot)
USER 1001:1001

# 빌드 산출물 복사
COPY --from=builder /workspace/idem-tenant-sample/build/libs/idem-tenant-sample-*.jar app.jar

# Actuator health probe 포트
EXPOSE 8084

# JVM 최적화 옵션
ENV JAVA_OPTS="-Xms256m -Xmx512m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 \
               -Djava.security.egd=file:/dev/./urandom \
               -Dfile.encoding=UTF-8 -Duser.timezone=UTC"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
