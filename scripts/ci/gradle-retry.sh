#!/bin/sh
# 이미지 빌드 안의 Gradle 호출을 감싼다 — 저장소(Maven Central · Gradle 플러그인 포털)의 일시 오류면 쉬었다가 다시 한다.
#
# 왜: CI 의 "Docker Build Check" 가 Maven Central 의 429(Too Many Requests)로 여러 번 실패했다(2026-12 에 네 번 —
#     실패한 잡만 재실행하면 통과했다). 받은 것은 Gradle 캐시(BuildKit cache mount)에 남으므로 다시 하면 이어서 받는다.
# 컴파일 오류 같은 진짜 실패는 다시 하지 않는다 — 출력에 일시 오류의 표시가 있을 때만 다시 한다.
#
#   usage: gradle-retry.sh <명령...>
#   환경:  GRADLE_RETRY_MAX(기본 4 — 시도 횟수)  GRADLE_RETRY_WAIT(기본 20 — 첫 대기 초, 시도마다 두 배)
# busybox sh(alpine)에서 돈다 — bash 문법을 쓰지 않는다.
max=${GRADLE_RETRY_MAX:-4}
wait=${GRADLE_RETRY_WAIT:-20}
attempt=1
log=$(mktemp)
trap 'rm -f "$log"' EXIT
while :; do
    "$@" > "$log" 2>&1
    rc=$?
    cat "$log"
    [ "$rc" -eq 0 ] && exit 0
    if [ "$attempt" -ge "$max" ]; then
        echo "[gradle-retry] 시도 $attempt/$max 실패 (종료 코드 $rc) — 더 하지 않는다" >&2
        exit "$rc"
    fi
    if ! grep -qE 'status code 429|Too Many Requests|Received status code 5[0-9][0-9]|Read timed out|Connect timed out|Connection reset|Connection timed out' "$log"; then
        exit "$rc"
    fi
    echo "[gradle-retry] 시도 $attempt/$max 이 저장소의 일시 오류로 실패했다 — ${wait}초 뒤 다시 한다" >&2
    sleep "$wait"
    attempt=$((attempt + 1))
    wait=$((wait * 2))
done
