#!/usr/bin/env bash
# Measures the main pages of the Console with curl (ADR-065): signs in, then asks each page N times and prints the time to the first byte
# (curl's time_starttransfer: what the server spent), the size of the HTML and its compressed size, the JavaScript the page loads, and p50 and p95.
# The budget it checks (docs/deploy-readiness.md):
#   the list of the workspace (100,000 listings)  p95 < 500 ms     a listing page  p95 < 400 ms     the home page  p95 < 800 ms
#   HTML < 150 KB                                  JavaScript of a page < 30 KB, transferred (compressed)
#
#   eval "$(scripts/test-db-local.sh)"            # a local PostgreSQL with a NEW database
#   <start the API on the dev profile against it: it writes the sign-in link to its log>
#   scripts/seed-perf-data.sh                      # 100,000 listings, 30 accounts (never a real client)
#   scripts/measure-console-pages.sh --url http://localhost:8099 --log server.log
#
# Sign-in is the one of the development profile (the magic link in the log of the server, "Development sign-in link"), the way the browser tests sign in.
# Nothing is sent but to --url, and --url must be this machine (localhost or 127.0.0.1): a measurement is not a probe of someone else's server.
#
# Options: --url URL (default http://localhost:8080), --log FILE (the server log, required), --email E (default perf-admin@example.test),
# --runs N (default 20), --warmup N (default 3 requests per page, not counted), --strict (exit 1 when a budget is missed), -h.
# Output: a table, and with --csv FILE the same rows as CSV.
set -euo pipefail

URL="http://localhost:8080"
LOG=""
EMAIL="perf-admin@example.test"
RUNS=20
WARMUP=3
STRICT=0
CSV=""
while [ $# -gt 0 ]; do
  case "$1" in
    --url) URL="${2:?}"; shift ;;
    --log) LOG="${2:?}"; shift ;;
    --email) EMAIL="${2:?}"; shift ;;
    --runs) RUNS="${2:?}"; shift ;;
    --warmup) WARMUP="${2:?}"; shift ;;
    --csv) CSV="${2:?}"; shift ;;
    --strict) STRICT=1 ;;
    -h|--help) sed -n '2,/^set -euo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done
URL="${URL%/}"
case "$URL" in
  http://localhost:*|http://127.0.0.1:*|http://localhost|http://127.0.0.1) ;;
  *) echo "measure-console-pages: --url must be this machine (localhost or 127.0.0.1)" >&2; exit 1 ;;
esac
[ -n "$LOG" ] && [ -f "$LOG" ] || { echo "measure-console-pages: --log must be the log file of the server (it holds the sign-in link)" >&2; exit 1; }

JAR="$(mktemp)"
TMP="$(mktemp -d)"
trap 'rm -rf "$JAR" "$TMP"' EXIT

csrf_of() { sed -n 's/.*name="_csrf"[^>]*value="\([^"]*\)".*/\1/p;s/.*value="\([^"]*\)"[^>]*name="_csrf".*/\1/p' | head -1; }

# --- sign in with the link of the development profile
before_lines="$(wc -l < "$LOG")"
token="$(curl -s -c "$JAR" -b "$JAR" "$URL/login" | csrf_of)"
curl -s -o /dev/null -c "$JAR" -b "$JAR" --data-urlencode "email=$EMAIL" --data-urlencode "_csrf=$token" "$URL/login/forgot"
link=""
for _ in $(seq 1 40); do
  link="$(tail -n +"$((before_lines + 1))" "$LOG" | sed -n 's/.*Development sign-in link: \([^ ]*\).*/\1/p' | tail -1)"
  [ -n "$link" ] && break
  sleep 0.5
done
[ -n "$link" ] || { echo "measure-console-pages: no sign-in link in $LOG (is the server on the dev profile, and is $EMAIL a console account?)" >&2; exit 1; }
verify_page="$(curl -s -c "$JAR" -b "$JAR" "$link")"
login_token="$(printf '%s' "$verify_page" | sed -n 's/.*name="token"[^>]*value="\([^"]*\)".*/\1/p' | head -1)"
login_csrf="$(printf '%s' "$verify_page" | csrf_of)"
code="$(curl -s -o /dev/null -w '%{http_code}' -c "$JAR" -b "$JAR" --data-urlencode "token=$login_token" --data-urlencode "password=synthetic-password-1" --data-urlencode "confirm=synthetic-password-1" --data-urlencode "_csrf=$login_csrf" "$URL/login/verify")"
[ "$code" = "302" ] || { echo "measure-console-pages: sign-in failed (HTTP $code)" >&2; exit 1; }

# --- the pages: name|path|budget in ms (0: none)
# the link of a row may carry the query of the list (ADR-068), so the address ends at the first "?" or quote. With the Workbench on (ADR-081) the rows link to
# it; the rows below measure the page of the listing, so only the id is taken from the link.
listing_link='s#.*href="/console/\(workspace/listings\|workbench\)/\([0-9a-f-]\{36\}\)[?"].*#/console/workspace/listings/\2#p'
first_listing="$(curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL/console/workspace?view=rows" | sed -n "$listing_link" | head -1)"
# an Etsy listing is always on the unified page (ADR-068); the page of an Amazon parent or child is the older one
first_etsy="$(curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL/console/workspace?marketplace=ETSY" | sed -n "$listing_link" | head -1)"
# the big family of the seed (ADR-069): a parent and 65 children; its page is the page of the family, and a child's address goes there
first_family="$(curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL/console/workspace?q=PERF-BIG-P&view=family" | sed -n 's#.*href="\(/console/workspace/families/[0-9a-f-]*\)[?"].*#\1#p' | head -1)"
last_page="$(curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL/console/workspace?view=family" | sed -n 's/.*class="lg-small lg-text-muted">[^<]* \([0-9]*\)<\/span>.*/\1/p' | head -1)"
# the "Template requirements" tab (ADR-071): the first template of the accounts page that has the link (the flag of ADR-071 on); in the seed this is a
# template with no Excel file, so the tab shows its columns without values read from a file
first_requirements="$(curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL/console/workspace/accounts" | sed -n 's#.*href="\(/console/workspace/templates/[0-9a-f-]*/requirements\)["?].*#\1#p' | head -1)"
# the first project of the portfolio (ADR-074), for the board of one project
first_project="$(curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL/console/workspace/dashboard?project=all" | sed -n 's#.*href="\(/console/workspace/dashboard?project=[0-9a-f-]\{36\}\)&amp;days=30".*#\1\&days=30#p' | head -1)"
PAGES=(
  "home|/console|800"
  "workspace-list|/console/workspace|500"
  "workspace-list-search|/console/workspace?q=amber+mug|500"
  "workspace-list-filtered|/console/workspace?status=READY_TO_EXPORT&marketplace=AMAZON|500"
  "workspace-list-deep|/console/workspace?page=$(( ${last_page:-2000} - 1 ))|500"
  "workspace-listing|${first_listing:-/console/workspace}|400"
  "workspace-listing-from-list|${first_listing:-/console/workspace}?nav=1&status=DRAFT|400"
  "workspace-listing-etsy|${first_etsy:-/console/workspace}|400"
  "workspace-listing-etsy-from-list|${first_etsy:-/console/workspace}?nav=1&marketplace=ETSY|400"
  "workspace-listing-etsy-whole-list|${first_etsy:-/console/workspace}?nav=1|400"
  "workspace-list-by-listing|/console/workspace?view=rows|500"
  "workspace-list-by-family|/console/workspace?view=family|500"
  "workspace-list-search-by-family|/console/workspace?q=amber+mug&view=family|500"
  "workspace-list-family-child-search|/console/workspace?q=PERF-BIG-P-33&view=family|500"
  "workspace-family-65|${first_family:-/console/workspace}|600"
  "workspace-changes|/console/workspace/changes|500"
  "workspace-family-export-dialog-65|/console/workspace/families/export?member=${first_family##*/}|1000"
  "workspace-template-requirements|${first_requirements:-/console/workspace/accounts}|0"
  # the review (ADR-072): the queue, and the page of the first set that waits for it (the set of the seed with 65 children, when it waits)
  "workspace-review-queue|/console/workspace/review|500"
  "workspace-review-page-65|${first_family/families/review}|700"
  # the work queue (ADR-073; the server needs its flag, the data the seed's --queue): every project, one level of it, the person's own work, and the count of the menu
  "work-queue|/console/workspace/queue?project=all&scope=all|500"
  "work-queue-one-level|/console/workspace/queue?project=all&scope=all&tier=ERROR|500"
  "work-queue-mine|/console/workspace/queue?project=all&scope=mine|500"
  "work-queue-badge|/console/workspace/queue/badge|500"
  # the boards (ADR-074): 404 while they are off; the board of one project needs its id, read from the portfolio
  "dashboard-portfolio|/console/workspace/dashboard?project=all&days=30|800"
  "dashboard-portfolio-90|/console/workspace/dashboard?project=all&days=90|800"
  "dashboard-project|${first_project:-/console/workspace/dashboard}|800"
  "dashboard-report|/console/workspace/dashboard/report?project=all&days=90|800"
  "workspace-accounts|/console/workspace/accounts|0"
  "history|/console/history|0"
  "stats|/console/stats|0"
  "api-keys|/console/api-keys|0"
)

percentile() { # percentile P of the numbers on stdin (nearest rank)
  sort -n | awk -v p="$1" '{ a[NR] = $1 } END { i = int((p / 100) * NR); if ((p / 100) * NR > i) i++; if (i < 1) i = 1; printf "%.0f", a[i] }'
}

printf '%-26s %6s %8s %8s %9s %9s %9s %s\n' page status p50_ms p95_ms html_KB gzip_KB js_gzKB budget
rows=""
missed=0
for entry in "${PAGES[@]}"; do
  IFS='|' read -r name path budget <<<"$entry"
  for _ in $(seq 1 "$WARMUP"); do curl -s -o /dev/null -b "$JAR" -H 'Accept-Encoding: gzip' "$URL$path"; done
  : > "$TMP/times"
  status=""
  gz=0
  for _ in $(seq 1 "$RUNS"); do
    read -r t size status < <(curl -s -o /dev/null -b "$JAR" -H 'Accept-Encoding: gzip' -w '%{time_starttransfer} %{size_download} %{http_code}\n' "$URL$path")
    awk -v t="$t" 'BEGIN { printf "%.1f\n", t * 1000 }' >> "$TMP/times"
    gz="$size"
  done
  curl -s -b "$JAR" -H 'Accept-Encoding: identity' "$URL$path" -o "$TMP/page.html"
  html="$(wc -c < "$TMP/page.html")"
  # the scripts the page asks for, their transferred (compressed) size
  js=0
  for src in $(sed -n 's/.*<script[^>]* src="\([^"]*\)".*/\1/p' "$TMP/page.html" | sort -u); do
    case "$src" in http*) continue ;; esac
    n="$(curl -s -o /dev/null -b "$JAR" -H 'Accept-Encoding: gzip' -w '%{size_download}' "$URL$src")"
    js=$((js + n))
  done
  p50="$(percentile 50 < "$TMP/times")"
  p95="$(percentile 95 < "$TMP/times")"
  verdict="-"
  if [ "$budget" -gt 0 ]; then
    if [ "$p95" -lt "$budget" ]; then verdict="ok (<$budget ms)"; else verdict="OVER (>= $budget ms)"; missed=1; fi
  fi
  [ "$html" -lt 153600 ] || { verdict="$verdict HTML>150KB"; missed=1; }
  [ "$js" -lt 30720 ] || { verdict="$verdict JS>30KB"; missed=1; }
  printf '%-26s %6s %8s %8s %9s %9s %9s %s\n' "$name" "$status" "$p50" "$p95" "$((html / 1024))" "$((gz / 1024))" "$((js / 1024))" "$verdict"
  rows="$rows$name,$path,$status,$p50,$p95,$html,$gz,$js,$verdict\n"
done
if [ -n "$CSV" ]; then
  { echo "page,path,status,p50_ms,p95_ms,html_bytes,gzip_bytes,js_gzip_bytes,verdict"; printf '%b' "$rows"; } > "$CSV"
fi
echo "runs per page: $RUNS (after $WARMUP warm-up requests), time_starttransfer, gzip on; the server and the database run on this machine"
[ "$STRICT" -eq 0 ] || exit "$missed"
