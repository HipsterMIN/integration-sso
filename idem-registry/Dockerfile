# ════════════════════════════════════════════════════════════════════════════
# Q-IM — Dockerfile (최적화 v2.0)
# S8-T6: Docker 멀티스테이지 빌드 최적화
#
# 주요 개선사항:
#   1. Gradle 빌드 캐시 마운트 (BuildKit --mount=type=cache)
#   2. Spring Boot Layered JAR → 레이어별 COPY
#   3. OCI 이미지 레이블 표준
#   4. HEALTHCHECK 내장
#   5. 빌드 ARG (APP_VERSION, GIT_SHA) 주입 지원
#
# 빌드:
#   DOCKER_BUILDKIT=1 docker build -t idem-registry:latest -f idem-registry/Dockerfile .
# ════════════════════════════════════════════════════════════════════════════

# ── 빌드 인수 ────────────────────────────────────────────────────────────────
ARG JAVA_VERSION=21
ARG APP_VERSION=latest
ARG GIT_SHA=unknown
ARG BUILD_DATE=unknown

# ── Stage 1: Dependency Layer ────────────────────────────────────────────────
FROM eclipse-temurin:${JAVA_VERSION}-jdk-alpine AS deps
WORKDIR /workspace

ENV GRADLE_USER_HOME=/root/.gradle
ENV GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.parallel=true"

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
# (목표 모듈 외의 src 는 Stage 2 에서 복사하지 않으므로 컨텍스트 크기는 최소화됨.)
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

RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :idem-registry:dependencies --no-daemon --quiet || true

# ── Stage 2: Build ────────────────────────────────────────────────────────────
FROM deps AS builder

# S8-a 에디션 선택: core(기본) = idem-registry bootJar, kr = editions/idem-kr-registry bootJar (코어 + SMES 회원 개념)
ARG IDEM_EDITION=core

COPY idem-common/src/ idem-common/src/
COPY idem-registry/src/ idem-registry/src/
COPY editions/idem-kr-registry/src/ editions/idem-kr-registry/src/

RUN --mount=type=cache,target=/root/.gradle \
    if [ "$IDEM_EDITION" = "kr" ]; then MODULE=idem-kr-registry; MODULE_DIR=editions/idem-kr-registry; else MODULE=idem-registry; MODULE_DIR=idem-registry; fi && \
    echo "IDEM_EDITION=$IDEM_EDITION -> :$MODULE:bootJar" && \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :$MODULE:bootJar \
        -x test \
        --no-daemon \
        --parallel \
        --build-cache && \
    mkdir -p /workspace/layers && \
    java -Djarmode=tools \
         -jar /workspace/$MODULE_DIR/build/libs/$MODULE-*.jar \
         extract --layers --launcher --destination /workspace/layers

# ── Stage 3: Runtime ─────────────────────────────────────────────────────────
FROM eclipse-temurin:${JAVA_VERSION}-jre-alpine AS runtime
# 1.1.6 G2-19: 런타임 단계는 apk upgrade 로 alpine 패키지 수정을 빌드 때 받는다(libexpat CVE-2026-77214, 2026-10-21 Trivy) — CI 는 이 단계를 캐시하지 않는다(no-cache-filters)

ARG APP_VERSION
ARG GIT_SHA
ARG BUILD_DATE
LABEL org.opencontainers.image.title="Idem Platform — Q-IM Service" \
      org.opencontainers.image.description="Q-IM (Identity Management) — 회원 정보 관리 및 CI 저장 서비스" \
      org.opencontainers.image.version="${APP_VERSION}" \
      org.opencontainers.image.revision="${GIT_SHA}" \
      org.opencontainers.image.created="${BUILD_DATE}" \
      org.opencontainers.image.source="https://github.com/HipsterMIN/integration-sso" \
      org.opencontainers.image.vendor="Idem" \
      org.opencontainers.image.licenses="Apache-2.0"

WORKDIR /app

# 1.0.1 (3차 점검 H4): 숫자 UID/GID 1001 — K8s runAsNonRoot 는 이름 사용자를 검증하지 못한다(Helm 차트 appDefaults.runAsUser 와 같다)
RUN addgroup -S -g 1001 qim && \
    adduser -S -u 1001 qim -G qim -h /app -s /sbin/nologin && \
    apk upgrade --no-cache && \
    apk add --no-cache curl

# Spring Boot Layered JAR 레이어 순서 복사
COPY --from=builder --chown=qim:qim /workspace/layers/dependencies/          ./
COPY --from=builder --chown=qim:qim /workspace/layers/spring-boot-loader/    ./
COPY --from=builder --chown=qim:qim /workspace/layers/snapshot-dependencies/ ./
COPY --from=builder --chown=qim:qim /workspace/layers/application/           ./

USER 1001:1001

EXPOSE 8082

ENV JAVA_OPTS="\
    -XX:+UseG1GC \
    -XX:MaxGCPauseMillis=200 \
    -XX:MaxRAMPercentage=75.0 \
    -XX:InitialRAMPercentage=50.0 \
    -XX:+ExitOnOutOfMemoryError \
    -Djava.security.egd=file:/dev/./urandom \
    -Dfile.encoding=UTF-8 \
    -Duser.timezone=Asia/Seoul \
    -Dspring.backgroundpreinitializer.ignore=true"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]

HEALTHCHECK --interval=10s \
            --timeout=5s \
            --start-period=30s \
            --retries=3 \
    CMD curl -sf http://localhost:8082/actuator/health | \
        grep -q '"status":"UP"' || exit 1
