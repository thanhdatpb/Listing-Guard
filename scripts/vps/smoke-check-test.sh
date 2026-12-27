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
    def _redirect(self, code, location):
        self.send_response(code)
        self.send_header("Location", location)
        self.send_header("Content-Length", "0")
        self.end_headers()
    def _html(self):
        self.send_response(200)
        self.send_header("Content-Type", "text/html")
        self.send_header("Content-Length", "5")
        self.end_headers()
        self.wfile.write(b"<html")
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
            origin = f"http://{self.headers['Host']}"
            redirects = {
                "root-signed-in": (302, "/app/"),
                "root-app-absolute": (303, origin + "/app/?state=fixture-redirect-query"),
                "root-console": (302, "/console/"),
                "root-strange": (302, "/elsewhere?next=/app/&state=fixture-redirect-query"),
                "root-external": (302, "https://example.test/app/"),
            }
            if MODE in redirects:
                self._redirect(*redirects[MODE])
            elif MODE in ("root-404", "root-500"):
                self._json(int(MODE[-3:]), {"code": "error"})
            else:
                self._html()
        elif self.path == "/app/":
            origin = f"http://{self.headers['Host']}"
            redirects = {
                "app-login": (302, "/login?access=denied"),
                "app-legacy-login": (302, origin + "/console/login?state=fixture-redirect-query"),
                "app-root": (302, "/?next=%2Fapp%2F&state=fixture-redirect-query"),
                "app-root-absolute": (303, origin + "/?next=%2Fapp%2F"),
                "app-strange": (302, "/elsewhere"),
                "app-strange-path": (302, "/login/extra"),
                "app-strange-query": (302, "/elsewhere?next=/login&state=fixture-redirect-query"),
                "app-external": (302, "https://example.test/login?state=fixture-redirect-query"),
                "app-external-relative": (302, "//example.test/"),
                "app-other-port": (302, "http://127.0.0.1:1/login"),
            }
            if MODE in redirects:
                self._redirect(*redirects[MODE])
            elif MODE in ("app-404", "app-500"):
                self._json(int(MODE[-3:]), {"code": "error"})
            else:
                self._html()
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

# 4. Sign-in routes must stay on the same origin and match a supported path.
run_route_case() {
  local route=$1 mode=$2 want=$3 detail=$4 env_file=${5:-"$TMP/with-key.env"}
  local label="${mode}-${env_file##*/}" result
  kill "$SERVER_PID" 2>/dev/null || true
  FAKE_PORT=$PORT FAKE_MODE="$mode" python3 "$TMP/fake-api.py" > "$TMP/fake-api-route.log" 2>&1 &
  SERVER_PID=$!
  for _ in $(seq 1 50); do curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 0.2; done
  run_smoke "$env_file" "$label"
  check "$mode exit $want" test "$(cat "$TMP/$label.code")" = "$want"
  if [[ $want == 0 ]]; then result=ĐẠT; else result=HỎNG; fi
  check "$route $mode $result" grep -q "^$route .*$result.*$detail" "$TMP/$label.out"
  check "$mode keeps API key and redirect query out of the report" bash -c '! grep -Eq "test-key-123|fixture-redirect-query" "$1"' _ "$TMP/$label.out"
}

run_route_case /app/ ok 0 '200'
run_route_case /app/ app-login 0 '302.*(/login)'
run_route_case /app/ app-legacy-login 0 '302.*(/console/login)'
run_route_case /app/ app-root 0 '302.*(/)'
run_route_case /app/ app-root-absolute 0 '303.*(/)'
run_route_case /app/ app-404 1 '404'
run_route_case /app/ app-500 1 '500'
for mode in app-strange app-strange-path app-strange-query app-external app-external-relative app-other-port; do
  run_route_case /app/ "$mode" 1 'đích không hợp lệ'
done

run_route_case / root-signed-in 0 '302.* /app/'
run_route_case / root-app-absolute 0 '303.* /app/'
run_route_case / root-404 1 '404'
run_route_case / root-500 1 '500'
run_route_case / root-strange 1 'đích không hợp lệ'
run_route_case / root-external 1 'đích không hợp lệ'
run_route_case / root-console 1 'đích không hợp lệ'

sed 's/LISTING_GUARD_APP_WEB_ENABLED=true/LISTING_GUARD_APP_WEB_ENABLED=false/' "$TMP/with-key.env" > "$TMP/app-off.env"
run_route_case / root-console 0 '302.* /console/' "$TMP/app-off.env"
check "app probe skipped with APP_WEB off" grep -q '^/app/ .*bỏ qua.*APP_WEB tắt' "$TMP/root-console-app-off.env.out"

# 5. The MCP server (ADR-145): asked only when the .env names its public host, and it must answer 401 without a sign-in.
check "mcp step skipped when it is off" grep -q '^MCP /mcp.*bỏ qua' "$TMP/with-key.out"
printf 'services:\n  mcp:\n' > "$TMP/repo/docker-compose.prod.yml"
cat > "$TMP/bin/docker" <<'EOF'
#!/usr/bin/env bash
# Fake docker: the container of the MCP server answers what the test says, the database is at V84.
case "$*" in
  *"exec -T mcp"*) printf '%s' "${FAKE_MCP_CODE:-401}" ;;
  *"exec -T postgres"*) echo 84 ;;
  *) exit 1 ;;
esac
EOF
chmod +x "$TMP/bin/docker"
{ cat "$TMP/with-key.env"; echo 'LISTING_GUARD_MCP_PUBLIC_HOST=mcp.example.test'; } > "$TMP/mcp.env"
kill "$SERVER_PID" 2>/dev/null || true
FAKE_PORT=$PORT python3 "$TMP/fake-api.py" > "$TMP/fake-api-mcp.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 50); do curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 0.2; done
run_smoke "$TMP/mcp.env" mcp-refused
check "exit 0 when /mcp refuses" test "$(cat "$TMP/mcp-refused.code")" = 0
check "mcp step passes on 401" grep -q '^MCP /mcp.*ĐẠT.*401' "$TMP/mcp-refused.out"
export FAKE_MCP_CODE=200
run_smoke "$TMP/mcp.env" mcp-open
unset FAKE_MCP_CODE
check "exit 1 when /mcp lets a stranger in" test "$(cat "$TMP/mcp-open.code")" = 1
check "mcp step fails on 200" grep -q '^MCP /mcp.*HỎNG.*200' "$TMP/mcp-open.out"

echo "smoke-check-test: all checks passed"
