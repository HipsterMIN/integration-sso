# ════════════════════════════════════════════════════════════════════════════
# idem-relay — Dockerfile (v1.0)
# PR-A1: SI 운영 배포 — Transactional Outbox 분산 릴레이 배치 컨테이너화
#
# 설계 포인트:
#   1. idem-hub/idem-registry Dockerfile과 동일한 multi-stage layered JAR 패턴
#   2. ShedLock 분산 락 기반 → 다중 Pod 배포 시 자동 페일오버
#   3. Multi-DataSource (PostgreSQL/MariaDB) 드라이버 모두 포함
#   4. 외부 기관 Webhook/Provisioning HTTP 호출용 curl + (옵션) mTLS truststore
#   5. Spring Boot Layered JAR — 변경 적은 레이어 캐시 활용
#
# 빌드:
#   DOCKER_BUILDKIT=1 docker build \
#     -t idem-relay:latest \
#     -f idem-relay/Dockerfile .
#
#   DOCKER_BUILDKIT=1 docker build \
#     --build-arg APP_VERSION=1.0.0 \
#     --build-arg GIT_SHA=$(git rev-parse --short HEAD) \
#     --build-arg BUILD_DATE=$(date -u +%Y-%m-%dT%H:%M:%SZ) \
#     -t idem-relay:1.0.0 \
#     -f idem-relay/Dockerfile .
# ════════════════════════════════════════════════════════════════════════════

# ── 빌드 인수 ────────────────────────────────────────────────────────────────
ARG JAVA_VERSION=21
ARG APP_VERSION=latest
ARG GIT_SHA=unknown
ARG BUILD_DATE=unknown

# ── Stage 1: Dependency Layer ────────────────────────────────────────────────
# Gradle 의존성만 다운로드 → 소스 변경 시 재다운로드 방지
FROM eclipse-temurin:${JAVA_VERSION}-jdk-alpine AS deps
WORKDIR /workspace

# BuildKit 캐시 마운트를 위한 환경 변수
ENV GRADLE_USER_HOME=/root/.gradle
ENV GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.parallel=true"

# Gradle Wrapper + 빌드 스크립트만 먼저 복사 (소스 변경과 분리)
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

# Gradle Wrapper 실행 권한 + 의존성 사전 다운로드
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :idem-relay:dependencies --no-daemon --quiet || true

# ── Stage 2: Build ────────────────────────────────────────────────────────────
FROM deps AS builder

# 소스 복사 (의존성 레이어와 분리 — 소스 변경 시 이 레이어부터 재빌드)
COPY idem-common/src/ idem-common/src/
COPY idem-relay/src/ idem-relay/src/

# Layered JAR 빌드 (Spring Boot 2.3+ 기본 지원)
RUN --mount=type=cache,target=/root/.gradle \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :idem-relay:bootJar \
        -x test \
        --no-daemon \
        --parallel \
        --build-cache && \
    # JAR 레이어 추출 (레이어별 Docker COPY 최적화)
    mkdir -p /workspace/layers && \
    java -Djarmode=tools \
         -jar /workspace/idem-relay/build/libs/idem-relay-*.jar \
         extract --layers --launcher --destination /workspace/layers

# ── Stage 3: Runtime ─────────────────────────────────────────────────────────
FROM eclipse-temurin:${JAVA_VERSION}-jre-alpine AS runtime
# 1.1.6 G2-19: 런타임 단계는 apk upgrade 로 alpine 패키지 수정을 빌드 때 받는다(libexpat CVE-2026-77214, 2026-10-21 Trivy) — CI 는 이 단계를 캐시하지 않는다(no-cache-filters)

# OCI 이미지 레이블 (표준 메타데이터)
ARG APP_VERSION
ARG GIT_SHA
ARG BUILD_DATE
LABEL org.opencontainers.image.title="Idem Platform — Outbox Relay Batch" \
      org.opencontainers.image.description="Transactional Outbox 분산 릴레이 배치 — ShedLock 기반 단일 인스턴스 보장, idem-hub/idem-registry/idem-gate 멀티 DataSource 릴레이" \
      org.opencontainers.image.version="${APP_VERSION}" \
      org.opencontainers.image.revision="${GIT_SHA}" \
      org.opencontainers.image.created="${BUILD_DATE}" \
      org.opencontainers.image.source="https://github.com/HipsterMIN/integration-sso" \
      org.opencontainers.image.vendor="Idem" \
      org.opencontainers.image.licenses="Apache-2.0"

WORKDIR /app

# 보안: 전용 non-root 사용자 생성
# 추가 패키지:
#   - curl: HEALTHCHECK용
#   - ca-certificates: 외부 기관 Webhook HTTPS 검증 (provisioning, webhook 릴레이)
#   - tzdata: Asia/Seoul 타임존 설정 (Outbox claimed_at 시각 정합성)
# 1.0.1 (3차 점검 H4): 숫자 UID/GID 1001 — K8s runAsNonRoot 는 이름 사용자를 검증하지 못한다(Helm 차트 appDefaults.runAsUser 와 같다)
RUN addgroup -S -g 1001 batch && \
    adduser -S -u 1001 batch -G batch -h /app -s /sbin/nologin && \
    apk upgrade --no-cache && \
    apk add --no-cache curl ca-certificates tzdata && \
    cp /usr/share/zoneinfo/Asia/Seoul /etc/localtime && \
    echo "Asia/Seoul" > /etc/timezone

# Spring Boot Layered JAR 레이어 순서대로 복사
# (변경 빈도 낮은 레이어 → 높은 레이어 순서 — 캐시 효율 극대화)
COPY --from=builder --chown=batch:batch /workspace/layers/dependencies/          ./
COPY --from=builder --chown=batch:batch /workspace/layers/spring-boot-loader/    ./
COPY --from=builder --chown=batch:batch /workspace/layers/snapshot-dependencies/ ./
COPY --from=builder --chown=batch:batch /workspace/layers/application/           ./

USER 1001:1001

# Actuator 포트 (application.yml: server.port=8090)
EXPOSE 8090

# JVM 최적화 옵션 (idem-hub와 동일 패턴)
# - G1GC: 낮은 GC 중단 시간 (배치 폴링 500ms 주기 → 짧은 STW 필수)
# - MaxRAMPercentage: 컨테이너 메모리 한도 자동 인식 (K8s 친화적)
# - 배치는 idem-hub 대비 메모리 사용량 낮음 → InitialRAMPercentage=40
ENV JAVA_OPTS="\
    -XX:+UseG1GC \
    -XX:MaxGCPauseMillis=200 \
    -XX:MaxRAMPercentage=75.0 \
    -XX:InitialRAMPercentage=40.0 \
    -XX:+ExitOnOutOfMemoryError \
    -Djava.security.egd=file:/dev/./urandom \
    -Dfile.encoding=UTF-8 \
    -Duser.timezone=Asia/Seoul \
    -Dspring.backgroundpreinitializer.ignore=true"

# Spring Boot Layered JAR 진입점
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]

# 헬스체크: ShedLock Redis/JDBC 연결 + DataSource 3개 모두 검사
# - start-period 60s: 배치 부팅 시 멀티 DataSource 초기화 + Flyway V19 마이그레이션 대기
# - interval 15s: idem-hub(10s)보다 길게 — 배치는 즉시성 요구도 낮음
HEALTHCHECK --interval=15s \
            --timeout=5s \
            --start-period=60s \
            --retries=3 \
    CMD curl -sf http://localhost:8090/actuator/health/liveness | \
        grep -q '"status":"UP"' || exit 1
