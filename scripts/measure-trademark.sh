#!/usr/bin/env bash
# measure-trademark.sh — measures the served trademark ruleset on the labelled sets against a real catalog and prints totals only: levels by label,
# findings of a listing, p50 and p95 time, forms sent to the similar search (docs/matching/real-catalog-operator-runbook.md). No mark, serial or owner is printed.
#
#   scripts/measure-trademark.sh --catalog=catalogs/raw/<file>.jsonl
#       a throwaway PostgreSQL in Docker with a memory limit, the catalog imported by the trademark-import job, removed afterwards
#   LG_EVAL_DB_URL=jdbc:postgresql://... LG_EVAL_DB_USER=lg_eval LG_EVAL_DB_PASSWORD=... LG_EVAL_CATALOG_VERSION=... scripts/measure-trademark.sh
#       an existing database (the server), with the read-only role of the runbook
#
# Options:
#   --ruleset=<classpath resource>  default: the one the noise reduction serves (TrademarkNoiseProperties.RULESET)
#   --words=<file>                  the word list of the noise reduction; default: built from SCOWL into target/measure/. Read only when the database holds none
#   --report=<file>                 also write the totals to this file
#   --timed=<n>                     listings timed one by one with nothing cached (default 100, 0 = none)
#   --throughput=<n>                also time one run of n listings (default 0)
# LG_EVAL_CACHE=false times the similar search without the memory of its answers (a ruleset or server before it)
#   --memory=<limit>                memory of the database container (default 3g)
#   --no-build                      use the jars already built
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
WORK=$ROOT/target/measure
CONTAINER=''
JOB_PID=''
CATALOG=''; WORDS=''; REPORT=''; RULESET=''; TIMED=100; THROUGHPUT=0; MEMORY=3g; BUILD=1

die() { echo "measure-trademark: $*" >&2; exit 1; }

for arg in "$@"; do
  case $arg in
    --catalog=*) CATALOG=${arg#*=} ;;
    --words=*) WORDS=${arg#*=} ;;
    --report=*) REPORT=${arg#*=} ;;
    --ruleset=*) RULESET=${arg#*=} ;;
    --timed=*) TIMED=${arg#*=} ;;
    --throughput=*) THROUGHPUT=${arg#*=} ;;
    --memory=*) MEMORY=${arg#*=} ;;
    --no-build) BUILD=0 ;;
    *) sed -n '2,20p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
  esac
done

PROPERTIES=api/src/main/java/com/thanhdatpb/listingguard/api/trademark/TrademarkNoiseProperties.java
RULESET=${RULESET:-$(sed -n 's/.*String RULESET = "\(classpath:[^"]*\)";.*/\1/p' "$PROPERTIES")}
[[ -n $RULESET ]] || die "no served ruleset found in $PROPERTIES: pass --ruleset"
# Windows has a python3 that only opens its app store, so ask the interpreter to run
PYTHON=''
for candidate in python3 python; do
  if "$candidate" -c '' >/dev/null 2>&1; then PYTHON=$candidate; break; fi
done
[[ -n $PYTHON ]] || die "python3 is needed"
mkdir -p "$WORK"

cleanup() {
  if [[ -n $JOB_PID ]]; then kill "$JOB_PID" 2>/dev/null || true; fi
  if [[ -n $CONTAINER ]]; then docker rm -fv "$CONTAINER" >/dev/null 2>&1 || true; fi
  rm -rf "$WORK/catalogs"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

if (( BUILD )); then
  ./mvnw -B -q -pl trademark-scanner -am -Peval-real package -DskipTests
  if [[ -z ${LG_EVAL_DB_URL:-} ]]; then ./mvnw -B -q -pl api -am package -DskipTests -Dskip.web=true; fi
fi
[[ -d trademark-scanner/target/eval-real ]] || die "build first: no trademark-scanner/target/eval-real"

# The list the noise reduction names, built from the pinned SCOWL release; the ruleset refuses any other by its SHA-256.
word_list() {
  local archive=$WORK/scowl-2020.12.07.tar.gz list=$WORK/words/scowl-2020.12.07-s20-min5.txt pinned
  if [[ ! -f $list ]]; then
    pinned=$(sed -n 's/^ARCHIVE_SHA256 = "\([0-9a-f]\{64\}\)"$/\1/p' scripts/build-common-words.py)
    if [[ ! -f $archive ]] || [[ $(sha256sum "$archive" | cut -d' ' -f1) != "$pinned" ]]; then
      curl -fsSL --retry 3 -m 600 -o "$archive" https://downloads.sourceforge.net/project/wordlist/SCOWL/2020.12.07/scowl-2020.12.07.tar.gz
      [[ $(sha256sum "$archive" | cut -d' ' -f1) == "$pinned" ]] || die "the SCOWL archive does not have the pinned SHA-256"
    fi
    "$PYTHON" -I scripts/build-common-words.py "$archive" "$WORK/words" >/dev/null
  fi
  printf '%s' "$list"
}

if [[ -z ${LG_EVAL_DB_URL:-} ]]; then
  [[ -f $CATALOG ]] || die "give --catalog=<file.jsonl>, or LG_EVAL_DB_URL for an existing database"
  [[ -f api/target/listing-guard-api.jar ]] || die "build first: no api/target/listing-guard-api.jar"
  WORDS=${WORDS:-$(word_list)}

  CONTAINER=lg-measure-db-$$
  PASSWORD=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \r\n')
  docker run -d --name "$CONTAINER" --memory="$MEMORY" -e POSTGRES_USER=lg -e POSTGRES_PASSWORD="$PASSWORD" -e POSTGRES_DB=lg \
    -p 127.0.0.1::5432 pgvector/pgvector:pg16 >/dev/null
  # the first start runs initdb on the socket only; TCP answers once the server runs for good
  for _ in $(seq 1 180); do docker exec "$CONTAINER" pg_isready -q -h 127.0.0.1 -U lg -d lg >/dev/null 2>&1 && break; sleep 1; done
  docker exec "$CONTAINER" pg_isready -q -h 127.0.0.1 -U lg -d lg || die "the database did not start"
  PORT=$(docker port "$CONTAINER" 5432/tcp | head -1 | sed 's/.*://' | tr -d '\r')
  URL=jdbc:postgresql://127.0.0.1:$PORT/lg

  mkdir -p "$WORK/catalogs/raw"
  name=$(basename "$CATALOG")
  cp "$CATALOG" "$WORK/catalogs/raw/$name"
  SHA=$(sha256sum "$CATALOG" | cut -d' ' -f1)
  CATALOG_NAME=$name CATALOG_SHA=$SHA REPORT_JSON=$CATALOG.report.json "$PYTHON" -I - > "$WORK/catalogs/manifest.yaml" <<'PY'
import json, os
source = {}
try:
    with open(os.environ["REPORT_JSON"], encoding="utf-8") as report:
        source = json.load(report).get("source") or {}
except OSError:
    pass
value = lambda key, fallback: json.dumps(str(source.get(key) or fallback))
print(f"""catalogs:
  - version: measure
    format_version: jsonl-2
    sources:
      - source_key: uspto
        file: {os.environ['CATALOG_NAME']}
        source_name: {value('source_name', 'local measurement')}
        url: {value('url', 'local file')}
        license: {value('license', 'see the source of the file')}
        source_date: {source.get('source_date') or '2000-01-01'}
        sha256: {os.environ['CATALOG_SHA']}
    filters:
      include_classes: [9, 14, 16, 18, 20, 21, 24, 25, 27, 28]
      include_status: [REGISTERED, PENDING]""")
PY

  echo "[measure] importing the catalog" >&2
  CATALOGS_DIR=$WORK/catalogs DB_URL=$URL DB_USER=lg DB_PASSWORD=$PASSWORD SPRING_PROFILES_ACTIVE=trademark-import \
    java -Xmx1g -jar api/target/listing-guard-api.jar --catalog=measure > "$WORK/import.log" 2>&1 &
  JOB_PID=$!
  VERSION=''
  for _ in $(seq 1 3600); do
    VERSION=$(sed -n 's/.*Trademark catalog version \([^ ]*\) (IMPORTED).*/\1/p' "$WORK/import.log" | head -1)
    if [[ -n $VERSION ]] || ! kill -0 "$JOB_PID" 2>/dev/null; then break; fi
    sleep 2
  done
  [[ -n $VERSION ]] || { tail -n 30 "$WORK/import.log" >&2; die "the import failed; the log is $WORK/import.log"; }
  # the job may stay up after its result line: it is this script's own process
  for _ in $(seq 1 15); do kill -0 "$JOB_PID" 2>/dev/null || break; sleep 1; done
  kill "$JOB_PID" 2>/dev/null || true
  wait "$JOB_PID" 2>/dev/null || true
  JOB_PID=''

  READER_PASSWORD=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \r\n')
  docker exec -i "$CONTAINER" psql -q -v ON_ERROR_STOP=1 -U lg -d lg >/dev/null <<SQL
CREATE ROLE lg_eval LOGIN PASSWORD '$READER_PASSWORD';
GRANT CONNECT ON DATABASE lg TO lg_eval;
GRANT USAGE ON SCHEMA public TO lg_eval;
GRANT SELECT ON trademark_catalog_version, trademark_entry, trademark_catalog_word_count, trademark_catalog_word, common_english_words TO lg_eval;
ALTER ROLE lg_eval SET default_transaction_read_only = on;
ANALYZE trademark_entry;
SQL
  echo "[measure] marks and database size: $(docker exec "$CONTAINER" psql -At -U lg -d lg -c \
    "SELECT records_loaded || ' marks, ' || pg_size_pretty(pg_database_size('lg')) || ' (' || pg_database_size('lg') || ' bytes)' FROM trademark_catalog_version")" >&2
  export LG_EVAL_DB_URL=$URL LG_EVAL_DB_USER=lg_eval LG_EVAL_DB_PASSWORD=$READER_PASSWORD LG_EVAL_CATALOG_VERSION=$VERSION
fi

export LG_EVAL_RULESET=$RULESET LG_EVAL_TIMED=$TIMED LG_EVAL_THROUGHPUT=$THROUGHPUT
if [[ -n $WORDS ]]; then export LG_EVAL_COMMON_WORDS=$WORDS; fi
java -Xmx1g -cp "trademark-scanner/target/eval-real/*" com.thanhdatpb.listingguard.trademark.evalreal.ServedRulesetEval ${REPORT:+"$REPORT"}
