#!/usr/bin/env bash
# Manual test of the maintenance mode of deploy/compose.yml (needs docker, curl, jq).
#   ./deploy/test-maintenance.sh
# NODESTEAD_IMAGE overrides the server image (default: the public image),
# NODESTEAD_PORT the published port (default 8080).
set -euo pipefail

cd "$(dirname "$0")"
port="${NODESTEAD_PORT:-8080}"
url="http://localhost:${port}/api/status"
tmp="$(mktemp -d)"
export NODESTEAD_MAINTENANCE_DIR="$tmp/maintenance" NODESTEAD_CONFIG_DIR="$tmp/config" NODESTEAD_PORT="$port"
export NODESTEAD_APK_DIR="$tmp/apk" NODESTEAD_DATA_DIR="$tmp/data"
mkdir -p "$NODESTEAD_MAINTENANCE_DIR" "$NODESTEAD_CONFIG_DIR" "$NODESTEAD_APK_DIR" "$NODESTEAD_DATA_DIR"
chmod 777 "$NODESTEAD_DATA_DIR"   # writable for the server user (uid 10001)
compose=(docker compose -f compose.yml -p nodestead-test)

cleanup() {
  "${compose[@]}" down --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$tmp"
}
trap cleanup EXIT

fail() { echo "FAIL: $*" >&2; exit 1; }

# Waits until $url (or the URL given as second argument) answers with the expected status code;
# stores the body in $body.
expect_status() {
  local expected="$1" target="${2:-$url}" code=""
  for _ in $(seq 1 60); do
    code="$(curl -s -o "$tmp/body" -D "$tmp/headers" -w '%{http_code}' "$target" || true)"
    [[ "$code" == "$expected" ]] && { body="$(cat "$tmp/body")"; return 0; }
    sleep 1
  done
  fail "expected $expected from $target, got '$code'"
}

expect_maintenance() {
  local message="$1"
  grep -qi '^content-type: application/json' "$tmp/headers" || fail "503 is not application/json"
  local expected
  expected="$(jq -cn --arg m "$message" '{maintenance: {active: true, message: $m, until: null}}')"
  [[ "$(jq -c . <<<"$body")" == "$expected" ]] || fail "unexpected body: $body (expected $expected)"
}

echo "1. stack up -> 200"
"${compose[@]}" up -d
expect_status 200

echo "1a. /downloads/app through the proxy from localhost (private) -> 200, no app yet"
expect_status 200 "http://localhost:${port}/downloads/app"
grep -q "No app available yet" <<<"$body" || fail "unexpected download page: $body"

echo "1b. POST /internal/invitations through the proxy -> 404 from the proxy, not forwarded to the server"
for path in /internal/invitations /INTERNAL/invitations //internal/invitations /internal; do
  code="$(curl -s -o "$tmp/body" -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
    -H 'X-Forwarded-For: 127.0.0.1' -d '{"role":"admin"}' "http://localhost:${port}${path}" || true)"
  [[ "$code" == "404" ]] || fail "expected 404 for POST $path, got '$code'"
  [[ "$(cat "$tmp/body")" == "Not found." ]] || fail "unexpected body for POST $path: $(cat "$tmp/body")"
done
# The server logs every call it handles ("<status>: POST - <path> in …").
"${compose[@]}" logs server >"$tmp/server.log" 2>&1
if grep -qi 'POST - /*internal' "$tmp/server.log"; then fail "an internal request reached the server"; fi

echo "2. server stopped -> 503 with default message"
"${compose[@]}" stop server
expect_status 503
expect_maintenance "The server is under maintenance, please try again shortly."

echo "3. server running + maintenance file -> 503 with file content"
"${compose[@]}" start server
expect_status 200
printf '  Updating "drivers" \\ back soon\n\n' >"$NODESTEAD_MAINTENANCE_DIR/maintenance"
expect_status 503
expect_maintenance 'Updating "drivers" \ back soon'

echo "4. empty maintenance file -> 503 with default message"
: >"$NODESTEAD_MAINTENANCE_DIR/maintenance"
expect_status 503
expect_maintenance "The server is under maintenance, please try again shortly."

echo "5. maintenance file removed -> 200"
rm "$NODESTEAD_MAINTENANCE_DIR/maintenance"
expect_status 200

echo "6. stack down"
"${compose[@]}" down
echo "PASS"
