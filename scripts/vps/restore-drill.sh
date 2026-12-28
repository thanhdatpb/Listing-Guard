#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
ENV_FILE=${ENV_FILE:-$ROOT/.env}
from_offsite=false
[[ ${1:-} != --from-offsite ]] || from_offsite=true
[[ $# -le 1 && ( $# -eq 0 || $from_offsite == true ) ]] || { echo 'Usage: restore-drill.sh [--from-offsite]' >&2; exit 2; }
[[ -r $ENV_FILE ]] || { echo 'Cannot read .env' >&2; exit 1; }
env_get() { awk -F= -v k="$1" '$1==k { print substr($0,index($0,"=")+1); exit }' "$ENV_FILE" | tr -d '\r' | sed -e 's/^"//' -e 's/"$//'; }
work=$(mktemp -d)
container=listing-guard-restore-drill-$$
cleanup() { docker rm -f "$container" >/dev/null 2>&1 || true; rm -rf -- "$work"; }
trap cleanup EXIT
if $from_offsite; then
  export RESTIC_REPOSITORY RESTIC_PASSWORD_FILE AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY
  RESTIC_REPOSITORY=$(env_get RESTIC_REPOSITORY); RESTIC_PASSWORD_FILE=$(env_get RESTIC_PASSWORD_FILE)
  AWS_ACCESS_KEY_ID=$(env_get AWS_ACCESS_KEY_ID); AWS_SECRET_ACCESS_KEY=$(env_get AWS_SECRET_ACCESS_KEY)
  [[ -n $RESTIC_REPOSITORY && -r $RESTIC_PASSWORD_FILE && -n $AWS_ACCESS_KEY_ID && -n $AWS_SECRET_ACCESS_KEY ]] || exit 1
  restic restore latest --tag listing-guard-pilot --target "$work"
  mapfile -t dumps < <(find "$work" -name 'listing-guard-*.dump' -type f | sort -r)
else
  mapfile -t dumps < <(find "$ROOT/backups" -maxdepth 1 -name 'listing-guard-*.dump' -type f | sort -r)
fi
(( ${#dumps[@]} )) || { echo 'No dump to restore' >&2; exit 1; }
dump=${dumps[0]}
# The image must match the production compose postgres service.
image=$(sed -n '/^  postgres:/,/^  [a-z]/s/^    image: //p' "$ROOT/docker-compose.prod.yml" | head -1)
[[ -n $image ]] || { echo 'Could not find postgres image' >&2; exit 1; }
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')
docker run -d --name "$container" -p "127.0.0.1:$port:5432" -e POSTGRES_PASSWORD=restore-drill-only -e POSTGRES_USER=drill -e POSTGRES_DB=drill "$image" >/dev/null
# The entrypoint's temporary bootstrap server accepts socket connections before the final server starts.
for _ in {1..40}; do
  docker exec "$container" pg_isready -q -h 127.0.0.1 -U drill -d drill && break
  sleep 1
done
if ! readiness=$(docker exec "$container" pg_isready -h 127.0.0.1 -U drill -d drill 2>&1); then
  printf 'Restore drill PostgreSQL did not become ready: %s\n' "$readiness" >&2
  exit 1
fi
docker exec -i "$container" pg_restore -U drill -d drill --no-owner --no-acl < "$dump"
docker exec "$container" psql -U drill -d drill -v ON_ERROR_STOP=1 -At -c \
  "SELECT tablename || ': ' || (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I', tablename), false, true, '')))[1]::text FROM pg_tables WHERE schemaname='public' AND tablename IN ('client','listing','workspace_listing','trademark_catalog_version','trademark_entry','check_run') ORDER BY tablename;"
echo "Restore drill passed on 127.0.0.1:$port"
