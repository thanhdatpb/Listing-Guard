#!/usr/bin/env bash
# smoke-check-test.sh — minimal test for scripts/vps/smoke-check.sh, no Docker, no Java.
# Starts a fake API (python3, loopback only) and a fake `psql`, then runs the smoke
# check with a key, without a key, and against a failing /health, and checks the
# exit code, the per-step table and that the key is never printed.
#
#   bash scripts/vps/smoke-check-test.sh
#   SMOKE_CHECK_KEEP_TMP=1 bash scripts/vps/smoke-check-test.sh   # keep the temp dir for inspection
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
SCRIPT=$ROOT/scripts/vps/smoke-check.sh
PORT=${LG_SMOKE_TEST_PORT:-18231}
TMP=$(mktemp -d "${TMPDIR:-/tmp}/smoke-check-test.XXXXXX")
trap 'kill ${SERVER_PID:-} 2>/dev/null || true; [[ -z ${SMOKE_CHECK_KEEP_TMP:-} ]] && rm -rf "$TMP"' EXIT

# Fake repo: only the migration directory matters to the Flyway step.
mkdir -p "$TMP/repo/api/src/main/resources/db/migration"
touch "$TMP/repo/api/src/main/resources/db/migration/V83__test.sql" \
      "$TMP/repo/api/src/main/resources/db/migration/V84__test.sql"

# Fake psql: the database is at the largest migration.
mkdir -p "$TMP/bin"
cat > "$TMP/bin/psql" <<'EOF'
#!/usr/bin/env bash
# Fake psql for smoke-check-test.sh: answers the Flyway version query with V84.
echo 84
EOF
chmod +x "$TMP/bin/psql"

cat > "$TMP/fake-api.py" <<'EOF'
import json, os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

KEY = "test-key-123"
MODE = os.environ.get("FAKE_MODE", "ok")

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass
    def _json(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def do_GET(self):
        if self.path == "/health":
            if MODE == "bad-health":
                self._json(500, {"status": "DOWN", "reason": "database unavailable"})
            else:
                self._json(200, {"status": "UP"})
        elif self.path == "/api/v1/capabilities":
            if self.headers.get("X-API-Key") == KEY:
                self._json(200, {"packs": []})
            else:
                self._json(401, {"code": "unauthorized"})
        elif self.path == "/":
            if MODE == "root-signed-in":
                self.send_response(302)
                self.send_header("Location", "/app/")
                self.send_header("Content-Length", "0")
                self.end_headers()
            elif MODE == "root-404":
                self._json(404, {"code": "not-found"})
            elif MODE == "root-strange":
                self.send_response(302)
                self.send_header("Location", "/elsewhere")
                self.send_header("Content-Length", "0")
                self.end_headers()
            else:
                self.send_response(200)
                self.send_header("Content-Type", "text/html")
                self.send_header("Content-Length", "5")
                self.end_headers()
                self.wfile.write(b"<html")
        elif self.path == "/app/":
            if MODE == "app-login":
                self.send_response(302)
                self.send_header("Location", "/login?access=denied")
                self.send_header("Content-Length", "0")
                self.end_headers()
            elif MODE == "app-root":
                self.send_response(302)
                self.send_header("Location", "/?next=%2Fapp%2F")
                self.send_header("Content-Length", "0")
                self.end_headers()
            elif MODE == "app-root-absolute":
                self.send_response(303)
                self.send_header("Location", f"http://{self.headers['Host']}/?next=%2Fapp%2F")
                self.send_header("Content-Length", "0")
                self.end_headers()
            elif MODE == "app-404":
                self._json(404, {"code": "not-found"})
            elif MODE == "app-500":
                self._json(500, {"code": "server-error"})
            elif MODE == "app-strange":
                self.send_response(302)
                self.send_header("Location", "/elsewhere")
                self.send_header("Content-Length", "0")
                self.end_headers()
            else:
                self.send_response(200)
                self.send_header("Content-Type", "text/html")
                self.send_header("Content-Length", "5")
                self.end_headers()
                self.wfile.write(b"<html")
        elif self.path == "/console/":
            self.send_response(302)
            self.send_header("Location", "/login")
            self.send_header("Content-Length", "0")
            self.end_headers()
        else:
            self._json(404, {"code": "not-found"})
    def do_POST(self):
        if self.path == "/api/v1/checks":
            length = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(length) or b"{}")
            if self.headers.get("X-API-Key") != KEY:
                self._json(401, {"code": "unauthorized"})
            elif body.get("marketplace") != "ETSY":
                self._json(400, {"code": "invalid-request"})
            else:
                self._json(200, {"status": "COMPLETED", "rulesetVersion": "etsy-2026-12"})
        else:
            self._json(404, {"code": "not-found"})

ThreadingHTTPServer(("127.0.0.1", int(os.environ["FAKE_PORT"])), Handler).serve_forever()
EOF

FAKE_PORT=$PORT python3 "$TMP/fake-api.py" > "$TMP/fake-api.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 50); do curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 0.2; done

run_smoke() {   # $1 env file, $2 label: runs the smoke check, prints its output to $TMP/<label>.out
  local env_file=$1 label=$2
  set +e
  PATH="$TMP/bin:$PATH" LG_REPO="$TMP/repo" bash "$SCRIPT" --env "$env_file" --base "http://127.0.0.1:$PORT" > "$TMP/$label.out" 2>&1
  local code=$?
  set -e
  echo "$code" > "$TMP/$label.code"
  cat "$TMP/$label.out"
}

check() {   # $1 description, $2.. command: fail the test when the command fails
  local desc=$1; shift
  if "$@" >/dev/null 2>&1; then echo "ok - $desc"; else echo "FAIL - $desc" >&2; exit 1; fi
}

# 1. With a key: every step passes.
cat > "$TMP/with-key.env" <<EOF
API_PORT=$PORT
LG_SMOKE_API_KEY=test-key-123
LISTING_GUARD_APP_WEB_ENABLED=true
POSTGRES_USER=listingguard
POSTGRES_DB=listingguard
POSTGRES_PASSWORD=test
EOF
run_smoke "$TMP/with-key.env" with-key
check "exit 0 with a key" test "$(cat "$TMP/with-key.code")" = 0
check "health passes" grep -q '/health.*ĐẠT' "$TMP/with-key.out"
check "capabilities without a key passes" grep -q 'không key.*ĐẠT' "$TMP/with-key.out"
check "capabilities with a key passes" grep -q 'có key.*ĐẠT' "$TMP/with-key.out"
check "root sign-in page passes without a session" grep -q '^/ .*ĐẠT.*200 (sign-in page)' "$TMP/with-key.out"
check "app passes" grep -q '/app/.*ĐẠT' "$TMP/with-key.out"
check "console passes" grep -q '/console/.*ĐẠT' "$TMP/with-key.out"
check "checks passes with rulesetVersion" grep -q 'POST /api/v1/checks.*ĐẠT.*etsy-2026-12' "$TMP/with-key.out"
check "flyway passes" grep -q 'Flyway trong DB.*ĐẠT.*V84' "$TMP/with-key.out"
check "key is never printed" bash -c "! grep -q 'test-key-123' '$TMP/with-key.out'"

# 2. Without a key: key steps are skipped, the rest passes, exit 0.
cat > "$TMP/without-key.env" <<EOF
API_PORT=$PORT
LISTING_GUARD_APP_WEB_ENABLED=true
POSTGRES_USER=listingguard
POSTGRES_DB=listingguard
POSTGRES_PASSWORD=test
EOF
run_smoke "$TMP/without-key.env" without-key
check "exit 0 without a key" test "$(cat "$TMP/without-key.code")" = 0
check "key steps are skipped" grep -q 'có key.*bỏ qua' "$TMP/without-key.out"
check "checks step is skipped" grep -q 'POST /api/v1/checks.*bỏ qua' "$TMP/without-key.out"
check "health still passes" grep -q '/health.*ĐẠT' "$TMP/without-key.out"

# 3. Failing /health: exit 1.
kill $SERVER_PID 2>/dev/null || true
FAKE_PORT=$PORT FAKE_MODE=bad-health python3 "$TMP/fake-api.py" > "$TMP/fake-api-bad.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 50); do curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 0.2; done
run_smoke "$TMP/with-key.env" bad-health
check "exit 1 on failing health" test "$(cat "$TMP/bad-health.code")" = 1
check "health fails" grep -q '/health.*HỎNG' "$TMP/bad-health.out"

# 4. /app/ các trường hợp: 200, 302 về /login?access=denied (ĐẠT); 404, 500, 302 về nơi lạ (HỎNG).
run_app_case() {   # $1 mode, $2 mã mong đợi, $3 chữ trong chi tiết
  local mode=$1 want=$2 detail=$3
  kill $SERVER_PID 2>/dev/null || true
  FAKE_PORT=$PORT FAKE_MODE="$mode" python3 "$TMP/fake-api.py" > "$TMP/fake-api-app.log" 2>&1 &
  SERVER_PID=$!
  for _ in $(seq 1 50); do curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 0.2; done
  run_smoke "$TMP/with-key.env" "app-$mode"
  if [[ $want == 0 ]]; then
    check "app $mode exit 0" test "$(cat "$TMP/app-$mode.code")" = 0
    check "app $mode ĐẠT" grep -q "/app/.*ĐẠT" "$TMP/app-$mode.out"
  else
    check "app $mode exit 1" test "$(cat "$TMP/app-$mode.code")" = 1
    check "app $mode HỎNG" grep -q "/app/.*HỎNG" "$TMP/app-$mode.out"
  fi
  if [[ -n $detail ]]; then
    check "app $mode chi tiết '$detail'" grep -q "$detail" "$TMP/app-$mode.out"
  fi
}

run_app_case ok 0 "200"
run_app_case app-login 0 "/login?access=denied"
run_app_case app-root 0 "/?next=%2Fapp%2F"
run_app_case app-root-absolute 0 "/?next=%2Fapp%2F"
run_app_case app-404 1 ""
run_app_case app-500 1 ""
run_app_case app-strange 1 ""

# 5. The public root accepts the sign-in page or an already signed-in redirect to /app/.
run_root_case() {
  local mode=$1 want=$2 detail=$3
  kill "$SERVER_PID" 2>/dev/null || true
  FAKE_PORT=$PORT FAKE_MODE="$mode" python3 "$TMP/fake-api.py" > "$TMP/fake-api-root.log" 2>&1 &
  SERVER_PID=$!
  for _ in $(seq 1 50); do curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 0.2; done
  run_smoke "$TMP/with-key.env" "root-$mode"
  check "root $mode exit $want" test "$(cat "$TMP/root-$mode.code")" = "$want"
  if [[ $want == 0 ]]; then
    check "root $mode ĐẠT" grep -q '^/ .*ĐẠT' "$TMP/root-$mode.out"
  else
    check "root $mode HỎNG" grep -q '^/ .*HỎNG' "$TMP/root-$mode.out"
  fi
  if [[ -n $detail ]]; then
    check "root $mode chi tiết '$detail'" grep -q "$detail" "$TMP/root-$mode.out"
  fi
}

run_root_case root-signed-in 0 "/app/"
run_root_case root-404 1 "404"
run_root_case root-strange 1 "/elsewhere"

echo "smoke-check-test: all checks passed"
