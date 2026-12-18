#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
cat > "$tmp/.env" <<'EOF'
API_PORT=18080
TRADEMARK_CATALOG_VERSION=demo-test
LISTING_GUARD_CONSOLE_ENABLED=false
EOF
mkdir "$tmp/bin"
cat > "$tmp/bin/curl" <<'EOF'
#!/usr/bin/env bash
printf '{"status":"UP"}'
EOF
chmod +x "$tmp/bin/curl"
set +e
ENV_FILE="$tmp/.env" PATH="$tmp/bin:$PATH" bash "$ROOT/scripts/vps/pilot-readiness.sh" > "$tmp/out"
status=$?
set -e
[[ $status == 1 ]]
grep -Eq 'PASS +/health is UP' "$tmp/out"
grep -Eq 'FAIL +Pinned trademark catalog is missing or demo' "$tmp/out"
grep -Eq 'FAIL +LISTING_GUARD_CONSOLE_ENABLED must be true' "$tmp/out"
echo 'pilot-readiness-test: PASS'
