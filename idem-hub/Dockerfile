# ════════════════════════════════════════════════════════════════════════════
# idem-hub — Dockerfile (코어 core · KR 에디션 kr)
# S8-T6: Docker 멀티스테이지 빌드 최적화
#
# 주요 개선사항:
#   1. Gradle 빌드 캐시 마운트 (BuildKit --mount=type=cache)
#   2. Spring Boot Layered JAR → 레이어별 COPY (변경 적은 레이어 캐시 활용)
#   3. OCI 이미지 레이블 표준 (org.opencontainers.image.*)
#   4. HEALTHCHECK 내장
#   5. 빌드 ARG (APP_VERSION, GIT_SHA) 주입 지원
#
# 빌드:
#   DOCKER_BUILDKIT=1 docker build -t idem-hub:latest -f idem-hub/Dockerfile .
#   DOCKER_BUILDKIT=1 docker build \
#     --build-arg APP_VERSION=1.0.0 \
#     --build-arg GIT_SHA=$(git rev-parse --short HEAD) \
#     -t idem-hub:1.0.0 -f idem-hub/Dockerfile .
# ════════════════════════════════════════════════════════════════════════════

# ── 빌드 인수 ────────────────────────────────────────────────────────────────
ARG JAVA_VERSION=21
ARG APP_VERSION=latest
ARG GIT_SHA=unknown
ARG BUILD_DATE=unknown
ARG GRADLE_VERSION=9.5

# ── Stage 0: 벤더 SDK (KR 에디션, S9 PR-3) ───────────────────────────────────
# 벤더 SDK jar 는 저장소에 없다(S5). KR 이미지를 만들 때 BuildKit 이름 붙은 컨텍스트로 넣는다:
#   DOCKER_BUILDKIT=1 docker build --build-arg IDEM_EDITION=kr \
#     --build-context vendor-libs=$HOME/.idem/vendor-libs -t idem-hub:1.0.0-kr -f idem-hub/Dockerfile .
# 컨텍스트를 안 주면 아래 빈 스테이지가 쓰여 벤더 패키지는 컴파일에서 빠진다(플러그인 build.gradle.kts 의 "없음 → 제외").
FROM scratch AS vendor-libs
COPY infra/docker/vendor-libs-empty/ /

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
# 벤더 SDK jar 는 저장소에 없다 (S5a·S5b). KR 에디션 이미지는 Stage 0 의 vendor-libs 컨텍스트로 넣는다 (S9 PR-3).

# Gradle Wrapper 실행 권한 + 의존성 사전 다운로드
# BuildKit 캐시 마운트: ~/.gradle 재사용으로 빌드 시간 단축
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :idem-hub:dependencies --no-daemon --quiet || true

# ── Stage 2: Build ────────────────────────────────────────────────────────────
FROM deps AS builder

# S8-a 에디션 선택: core(기본) = idem-hub bootJar, kr = editions/idem-kr-hub bootJar (코어 + SMES 회원 개념)
ARG IDEM_EDITION=core

# 소스 복사 (의존성 레이어와 분리 — 소스 변경 시 이 레이어부터 재빌드)
COPY idem-common/src/ idem-common/src/
COPY idem-hub/src/ idem-hub/src/
COPY editions/idem-kr-hub/src/ editions/idem-kr-hub/src/
COPY plugins/idem-plugin-mock-auth/src/ plugins/idem-plugin-mock-auth/src/
COPY plugins/idem-plugin-nice-oacx/src/ plugins/idem-plugin-nice-oacx/src/
COPY plugins/idem-plugin-anyid/src/ plugins/idem-plugin-anyid/src/

# 벤더 SDK (Stage 0) — 플러그인이 -PvendorLibsDir 로 읽는다
COPY --from=vendor-libs / /workspace/vendor-libs/

# Layered JAR 빌드 (Spring Boot 2.3+ 기본 지원)
RUN --mount=type=cache,target=/root/.gradle \
    if [ "$IDEM_EDITION" = "kr" ]; then MODULE=idem-kr-hub; MODULE_DIR=editions/idem-kr-hub; else MODULE=idem-hub; MODULE_DIR=idem-hub; fi && \
    echo "IDEM_EDITION=$IDEM_EDITION -> :$MODULE:bootJar (vendor-libs: $(ls /workspace/vendor-libs | grep -c '\.jar$' || true) jar)" && \
    sh /usr/local/bin/gradle-retry.sh ./gradlew :$MODULE:bootJar \
        -PvendorLibsDir=/workspace/vendor-libs \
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

# OCI 이미지 레이블 (표준 메타데이터)
ARG APP_VERSION
ARG GIT_SHA
ARG BUILD_DATE
LABEL org.opencontainers.image.title="Idem Platform — IdO Service" \
      org.opencontainers.image.description="IdO (Identity Orchestrator) — Handoff·Auth·Rate Limiter 서비스" \
      org.opencontainers.image.version="${APP_VERSION}" \
      org.opencontainers.image.revision="${GIT_SHA}" \
      org.opencontainers.image.created="${BUILD_DATE}" \
      org.opencontainers.image.source="https://github.com/HipsterMIN/integration-sso" \
      org.opencontainers.image.vendor="Idem" \
      org.opencontainers.image.licenses="Apache-2.0"

WORKDIR /app

# 보안: 전용 non-root 사용자 생성
# 1.0.1 (3차 점검 H4): 숫자 UID/GID 1001 — K8s runAsNonRoot 는 이름 사용자를 검증하지 못한다(Helm 차트 appDefaults.runAsUser 와 같다)
RUN addgroup -S -g 1001 idem-hub && \
    adduser -S -u 1001 idem-hub -G idem-hub -h /app -s /sbin/nologin && \
    # 1.1: 감사 WAL 폴백 디렉터리 — 볼륨 마운트 지점을 앱 사용자 소유로 미리 만든다(named volume 이 소유권을 이어받는다)
    mkdir -p /app/data/audit-wal && chown -R idem-hub:idem-hub /app/data && \
    # 헬스체크용 curl 설치
    apk upgrade --no-cache && \
    apk add --no-cache curl

# Spring Boot Layered JAR 레이어 순서대로 복사
# (변경 빈도 낮은 레이어 → 높은 레이어 순서 — 캐시 효율 극대화)
COPY --from=builder --chown=idem-hub:idem-hub /workspace/layers/dependencies/          ./
COPY --from=builder --chown=idem-hub:idem-hub /workspace/layers/spring-boot-loader/    ./
COPY --from=builder --chown=idem-hub:idem-hub /workspace/layers/snapshot-dependencies/ ./
COPY --from=builder --chown=idem-hub:idem-hub /workspace/layers/application/           ./

USER 1001:1001

# 서비스 포트 (Actuator 포함)
EXPOSE 8083

# JVM 최적화 옵션
# - G1GC: 낮은 GC 중단 시간 보장 (Handoff SLO p95 < 2000ms)
# - MaxRAMPercentage: 컨테이너 메모리 한도 자동 인식 (K8s 친화적)
# - NativeMemoryTracking: 메모리 진단 지원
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

# Spring Boot Layered JAR 진입점 (org.springframework.boot.loader.launch.JarLauncher)
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]

# 헬스체크: 30초 후 시작, 10초 간격, 3회 실패 시 unhealthy
HEALTHCHECK --interval=10s \
            --timeout=5s \
            --start-period=30s \
            --retries=3 \
    CMD curl -sf http://localhost:8083/actuator/health | \
        grep -q '"status":"UP"' || exit 1
