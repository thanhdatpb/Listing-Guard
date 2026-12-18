#!/usr/bin/env bash
set -euo pipefail

ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
ENV_FILE=${ENV_FILE:-$ROOT/.env}
[[ -r $ENV_FILE ]] || { echo 'Cannot read .env' >&2; exit 1; }

env_get() {
  awk -v key="$1" 'BEGIN { FS="=" } $1==key { sub(/\r$/, "", $0); print substr($0, index($0,"=")+1); exit }' "$ENV_FILE" | sed -e 's/^"//' -e 's/"$//'
}

health_url=$(env_get HEALTHCHECK_BACKUP_URL)
on_exit() {
  local status=$?
  if [[ -n $health_url ]]; then
    if (( status == 0 )); then
      curl -fsS -m 10 --retry 3 --output /dev/null "$health_url" || status=1
    else
      curl -fsS -m 10 --retry 3 --output /dev/null "${health_url%/}/fail" || true
    fi
  fi
  exit "$status"
}
trap on_exit EXIT

export RESTIC_REPOSITORY RESTIC_PASSWORD_FILE AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY
RESTIC_REPOSITORY=$(env_get RESTIC_REPOSITORY)
RESTIC_PASSWORD_FILE=$(env_get RESTIC_PASSWORD_FILE)
AWS_ACCESS_KEY_ID=$(env_get AWS_ACCESS_KEY_ID)
AWS_SECRET_ACCESS_KEY=$(env_get AWS_SECRET_ACCESS_KEY)
[[ -n $RESTIC_REPOSITORY && -r $RESTIC_PASSWORD_FILE && -n $AWS_ACCESS_KEY_ID && -n $AWS_SECRET_ACCESS_KEY ]] || {
  echo 'Restic repository, password file, or S3 credentials missing' >&2; exit 1;
}
command -v restic >/dev/null || { echo 'restic is not installed' >&2; exit 1; }
shopt -s nullglob
dumps=("$ROOT"/backups/listing-guard-*.dump)
(( ${#dumps[@]} )) || { echo 'No local database dump' >&2; exit 1; }
IFS=$'\n' sorted=($(printf '%s\n' "${dumps[@]}" | sort -r)); unset IFS
latest=${sorted[0]}
paths=("$latest")
asset_archive=${latest%.dump}.assets.tar
[[ ! -f $asset_archive ]] || paths+=("$asset_archive")
assets_dir=$(env_get LISTING_GUARD_WORKSPACE_ASSETS_DIRECTORY)
if [[ -n $assets_dir ]]; then
  if [[ -d $assets_dir ]]; then
    paths+=("$assets_dir")
  elif [[ ! -f $asset_archive ]]; then
    echo 'Configured assets directory and matching assets archive are missing' >&2; exit 1
  fi
fi
restic snapshots --json >/dev/null 2>&1 || restic init
restic backup --tag listing-guard-pilot "${paths[@]}"
restic forget --tag listing-guard-pilot --keep-daily 7 --keep-weekly 4 --keep-monthly 3 --prune
