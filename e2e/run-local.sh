#!/usr/bin/env bash
# Docker 없이 E2E 실행(이미 Chromium이 설치된 환경용). 사용: PW_EXECUTABLE=/path/to/chromium e2e/run-local.sh [playwright 인자...]
# 앱은 e2e/run.sh와 같이 임시 DATA_DIR·테스트 포트로 띄우고 끝나면 종료한다.
set -euo pipefail
cd "$(dirname "$0")/.."

PORT="${E2E_PORT:-18093}"
JAR="build/libs/app.jar"
[ -f "$JAR" ] || { echo "먼저 ./gradlew bootJar 를 실행하세요." >&2; exit 2; }
[ -d node_modules/@playwright/test ] || { echo "먼저 npm ci 를 실행하세요." >&2; exit 2; }

DATA="$(mktemp -d "${TMPDIR:-/tmp}/e2e-data.XXXXXX")"
env SERVER_ADDRESS=127.0.0.1 SERVER_PORT="$PORT" DATA_DIR="$DATA" SPRING_PROFILES_ACTIVE=demo \
  java -jar "$JAR" >"$DATA/app.log" 2>&1 &
APP_PID=$!
cleanup() {
  kill "$APP_PID" 2>/dev/null || true
  wait "$APP_PID" 2>/dev/null || true
  rm -rf "$DATA"
}
trap cleanup EXIT

ready=0
for _ in $(seq 1 120); do
  if curl -sf "http://127.0.0.1:$PORT/actuator/health" >/dev/null 2>&1; then ready=1; break; fi
  sleep 1
done
if [ "$ready" != 1 ]; then echo "앱이 기동하지 않았습니다." >&2; tail -30 "$DATA/app.log" >&2; exit 3; fi

E2E_BASE_URL="http://127.0.0.1:$PORT" npx playwright test -c playwright.config.cjs --trace off "$@"
