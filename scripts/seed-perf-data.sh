#!/usr/bin/env bash
# Synthetic data for the Console performance budget (ADR-065): one client "perfsynth" with 30 seller accounts and 100,000 workspace
# listings, a background-audit state for most of them, ten Console accounts and a few thousand checks over the last eight weeks, so the
# list, a listing page and the home page are measured on a table of a realistic size.
#
#   eval "$(scripts/test-db-local.sh)"        # a local PostgreSQL 16 with pgvector and a NEW database (lg_test_*)
#   <start the API once against that database so Flyway makes the schema, e.g. ./mvnw -pl api spring-boot:run>
#   scripts/seed-perf-data.sh                  # reads LG_TEST_JDBC_URL; or --database lg_perf_x --port 54329
#   scripts/measure-console-pages.sh --help    # then measure
#
# What it never does: it writes only rows of the client "perfsynth" (and its children), it refuses a host that is not this machine and a
# database whose name does not start with lg_test_ or lg_perf_, and it never reads or changes the rows of any other client. The text is made
# of invented words ("Synthetic Amber Mug 00042"): no real listing, brand or buyer. Run it again with --replace to delete the client
# "perfsynth" and its rows first.
#
# Options: --host H (default 127.0.0.1), --port N (default 54329), --database D (default: the one of LG_TEST_JDBC_URL), --user U
# (default listingguard), --listings N (100000), --accounts N (30), --checks N (20000), --exported, --replace, -h.
# --exported (ADR-070) also marks the exported and live listings as exported (an `exported_hash` and a time), one in five of them as changed since, and makes the big
# family "PERF-BIG-P" an exported family with 10 changed, 5 added and 3 stopped children: the data of the screen "changes not exported yet".
# --queue (ADR-073) also makes the data of the work queue: two projects with the accounts shared between them (perf-admin leads both, every other person sells in both),
# the two columns of the built-in templates mapped, one finding for every audit whose state says there is one (errors, warnings, and trademark risks of five invented
# marks), and one more cause, the invented catalog mark "Synthetic", on 2,000 children of project "Perf Alpha": the largest preview of a bulk fix.
# --dashboards (ADR-074; with --queue) also makes the history the boards count: 6,000 decided reviews and a pending one for each set that waits, 3,000 exports,
# 3,000 new trademark risks (most of them resolved) and 2,000 verdicts, spread over the last 90 days. The application counts them at its start.
# The password is read from LG_TEST_JDBC_PASSWORD (default listingguard), only for this process.
set -euo pipefail

HOST=127.0.0.1
PORT="${LG_TEST_PGPORT:-54329}"
DB=""
USER_NAME="${LG_TEST_JDBC_USER:-listingguard}"
LISTINGS=100000
ACCOUNTS=30
CHECKS=20000
REPLACE=0
EXPORTED=0
QUEUE=0
DASHBOARDS=0

if [ -n "${LG_TEST_JDBC_URL:-}" ]; then
  # jdbc:postgresql://127.0.0.1:54329/lg_test_20261128_120519
  rest="${LG_TEST_JDBC_URL#jdbc:postgresql://}"
  HOST="${rest%%[:/]*}"
  hostport="${rest%%/*}"
  case "$hostport" in *:*) PORT="${hostport##*:}" ;; esac
  DB="${rest#*/}"
  DB="${DB%%\?*}"
fi

while [ $# -gt 0 ]; do
  case "$1" in
    --host) HOST="${2:?}"; shift ;;
    --port) PORT="${2:?}"; shift ;;
    --database) DB="${2:?}"; shift ;;
    --user) USER_NAME="${2:?}"; shift ;;
    --listings) LISTINGS="${2:?}"; shift ;;
    --accounts) ACCOUNTS="${2:?}"; shift ;;
    --checks) CHECKS="${2:?}"; shift ;;
    --exported) EXPORTED=1 ;;
    --queue) QUEUE=1 ;;
    --dashboards) DASHBOARDS=1 ;;
    --replace) REPLACE=1 ;;
    -h|--help) sed -n '2,/^set -euo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done

case "$HOST" in
  127.0.0.1|localhost|::1) ;;
  *) echo "seed-perf-data: refusing host '$HOST': only this machine (127.0.0.1) is allowed" >&2; exit 1 ;;
esac
[ -n "$DB" ] || { echo "seed-perf-data: no database: run eval \"\$(scripts/test-db-local.sh)\" first or pass --database" >&2; exit 1; }
case "$DB" in
  lg_test_*|lg_perf_*) ;;
  *) echo "seed-perf-data: refusing database '$DB': the name must start with lg_test_ or lg_perf_" >&2; exit 1 ;;
esac
for n in "$LISTINGS" "$ACCOUNTS" "$CHECKS"; do
  case "$n" in ''|*[!0-9]*) echo "seed-perf-data: a count must be a number" >&2; exit 2 ;; esac
done
[ "$ACCOUNTS" -ge 1 ] && [ "$ACCOUNTS" -le 99 ] || { echo "seed-perf-data: --accounts is 1 to 99" >&2; exit 2; }

PSQL="$(command -v psql || true)"
[ -n "$PSQL" ] || PSQL=/usr/lib/postgresql/16/bin/psql
[ -x "$PSQL" ] || { echo "seed-perf-data: psql not found" >&2; exit 1; }
export PGPASSWORD="${LG_TEST_JDBC_PASSWORD:-listingguard}"
sql() { "$PSQL" -h "$HOST" -p "$PORT" -U "$USER_NAME" -d "$DB" -v ON_ERROR_STOP=1 -q "$@"; }

[ "$(sql -At -c "SELECT count(*) FROM information_schema.tables WHERE table_name = 'workspace_listing'")" = "1" ] \
  || { echo "seed-perf-data: the schema is not there: start the API once against $DB so Flyway runs" >&2; exit 1; }

exists="$(sql -At -c "SELECT count(*) FROM client WHERE name = 'perfsynth'")"
if [ "$exists" != "0" ]; then
  if [ "$REPLACE" -ne 1 ]; then
    echo "seed-perf-data: the client perfsynth exists already; use --replace to delete it and its rows first" >&2
    exit 1
  fi
  echo "seed-perf-data: deleting the client perfsynth and its rows" >&2
  sql <<'SQL'
DO $$
DECLARE cid uuid := (SELECT id FROM client WHERE name = 'perfsynth');
BEGIN
  DELETE FROM workspace_listing_audit WHERE client_id = cid;
  DELETE FROM workspace_listing_history WHERE client_id = cid;
  DELETE FROM workspace_listing WHERE client_id = cid;
  DELETE FROM workspace_template WHERE client_id = cid;
  DELETE FROM workspace_account WHERE client_id = cid;
  IF to_regclass('workspace_bulk_run') IS NOT NULL THEN
    DELETE FROM workspace_bulk_run_row WHERE client_id = cid;
    DELETE FROM workspace_bulk_run WHERE client_id = cid;
    DELETE FROM workspace_queue_pref WHERE client_id = cid;
  END IF;
  IF to_regclass('workspace_project') IS NOT NULL THEN
    DELETE FROM workspace_project_member WHERE client_id = cid;
    DELETE FROM workspace_project WHERE client_id = cid;
  END IF;
  DELETE FROM listing_check WHERE client_id = cid;
  DELETE FROM account WHERE client_id = cid;
  DELETE FROM client WHERE id = cid;
END $$;
SQL
fi

echo "seed-perf-data: $LISTINGS listings, $ACCOUNTS seller accounts, $CHECKS checks into $DB ($HOST:$PORT)" >&2
start="$(date +%s)"
sql -v listings="$LISTINGS" -v accounts="$ACCOUNTS" -v checks="$CHECKS" <<'SQL'
BEGIN;

INSERT INTO client (name) VALUES ('perfsynth');

-- Console sign-ins: an ADMIN, a MEMBER and eight people who own listings.
INSERT INTO account (email, client_id, role)
SELECT 'perf-admin@example.test', id, 'ADMIN' FROM client WHERE name = 'perfsynth';
INSERT INTO account (email, client_id, role)
SELECT 'perf-member@example.test', id, 'MEMBER' FROM client WHERE name = 'perfsynth';
INSERT INTO account (email, client_id, role)
SELECT 'perf-owner-' || n || '@example.test', c.id, 'MEMBER' FROM client c, generate_series(1, 8) n WHERE c.name = 'perfsynth';

-- Seller accounts (alternating Amazon and Etsy) and one built-in template each.
INSERT INTO workspace_account (client_id, marketplace, name, brand)
SELECT c.id, CASE WHEN n % 3 = 0 THEN 'ETSY' ELSE 'AMAZON' END, 'Perf Account ' || lpad(n::text, 2, '0'), 'Synthetic Brand ' || n
FROM client c, generate_series(1, :accounts) n WHERE c.name = 'perfsynth';

INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns,
                                header_hash)
SELECT a.client_id, a.id, CASE WHEN a.marketplace = 'ETSY' THEN 'ETSY_FIELDS' ELSE 'AMAZON_BULK' END, 1, 'BUILTIN', 1, 2,
       '[]'::jsonb, '[]'::jsonb, repeat('0', 64)
FROM workspace_account a JOIN client c ON c.id = a.client_id WHERE c.name = 'perfsynth';

-- Listings: a family is a parent and four children. Words are invented.
WITH ctx AS (
  SELECT c.id AS client_id,
         (SELECT array_agg(id ORDER BY name) FROM workspace_account WHERE client_id = c.id) AS accts,
         (SELECT array_agg(id ORDER BY email) FROM account WHERE client_id = c.id AND email LIKE 'perf-owner-%') AS owners
  FROM client c WHERE c.name = 'perfsynth'
), rows AS (
  SELECT g AS n, ctx.client_id,
         ctx.accts[1 + (g % :accounts)] AS account_id,
         ctx.owners[1 + (g % 8)] AS owner_id,
         (g / :accounts) AS seq
  FROM ctx, generate_series(1, :listings) g
), made AS (
  SELECT r.*, 'PERF-' || lpad((1 + (r.n % :accounts))::text, 2, '0') || '-' || lpad(r.seq::text, 6, '0') AS sku,
         (ARRAY['Amber','Cobalt','Linen','Sage','Ivory','Slate','Coral','Olive','Plum','Teal'])[1 + (r.n % 10)] AS w1,
         (ARRAY['Mug','Tote Bag','Poster','Pillow Cover','Candle','Notebook','Apron','Blanket','Tumbler','Print'])[1 + ((r.n / 10) % 10)] AS w2
  FROM rows r
)
INSERT INTO workspace_listing (client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, owner_account_id,
                               status, source, updated_at)
SELECT m.client_id, m.account_id, t.id, m.sku,
       CASE WHEN m.seq % 5 = 0 THEN NULL
            ELSE 'PERF-' || lpad((1 + (m.n % :accounts))::text, 2, '0') || '-' || lpad((m.seq - (m.seq % 5))::text, 6, '0') END,
       CASE WHEN m.seq % 5 = 0 THEN 'PARENT' ELSE 'CHILD' END,
       'Synthetic ' || m.w1 || ' ' || m.w2 || ' ' || lpad(m.n::text, 6, '0'),
       jsonb_build_object('item_sku', m.sku, 'item_name', 'Synthetic ' || m.w1 || ' ' || m.w2 || ' ' || lpad(m.n::text, 6, '0')),
       jsonb_build_object('title', 'Synthetic ' || m.w1 || ' ' || m.w2 || ' ' || lpad(m.n::text, 6, '0'), 'sku', m.sku),
       encode(sha256(convert_to(m.sku, 'UTF8')), 'hex'),
       CASE WHEN m.n % 7 = 0 THEN NULL ELSE m.owner_id END,
       CASE WHEN m.n % 100 < 70 THEN 'DRAFT' WHEN m.n % 100 < 90 THEN 'READY_TO_EXPORT' WHEN m.n % 100 < 97 THEN 'EXPORTED' ELSE 'LIVE' END,
       'IMPORT',
       now() - (m.n % 90) * interval '1 day' - (m.n % 1440) * interval '1 minute'
FROM made m JOIN workspace_template t ON t.account_id = m.account_id AND t.client_id = m.client_id;

-- One big Amazon family (ADR-069): a parent and 65 children with the text of a real listing (a title, five bullets, a description, search terms, a price, a quantity,
-- a colour and a size), in a template of its own that has the columns mapped, so the page of a family has a grid to build. SKUs "PERF-BIG-P" and "PERF-BIG-P-01"...
WITH cid AS (SELECT id FROM client WHERE name = 'perfsynth'),
acct AS (SELECT a.id, a.client_id FROM workspace_account a JOIN cid ON cid.id = a.client_id WHERE a.marketplace = 'AMAZON' ORDER BY a.name LIMIT 1),
tpl AS (
  INSERT INTO workspace_template (client_id, account_id, kind, version, source_format, field_row, first_data_row, header_rows, columns, mapping, header_hash)
  SELECT acct.client_id, acct.id, 'AMAZON_BULK', 2, 'BUILTIN', 1, 2, '[]'::jsonb,
         (SELECT jsonb_agg(jsonb_build_object('index', i - 1, 'key', k, 'header', k) ORDER BY i)
            FROM unnest(ARRAY['item_sku','parent_sku','item_name','bullet_point1','bullet_point2','bullet_point3','bullet_point4','bullet_point5','product_description',
                              'generic_keywords','standard_price','quantity','color_name','size_name']) WITH ORDINALITY AS c(k, i)),
         jsonb_build_object('targets', jsonb_build_object('item_sku','sku','parent_sku','parent_sku','item_name','title','bullet_point1','bullet_points','bullet_point2',
                'bullet_points','bullet_point3','bullet_points','bullet_point4','bullet_points','bullet_point5','bullet_points','product_description','description',
                'generic_keywords','search_terms','standard_price','price','quantity','quantity','color_name','attribute','size_name','attribute'),
                'separators', '{}'::jsonb, 'source', '{}'::jsonb),
         repeat('9', 64)
  FROM acct RETURNING id, client_id, account_id
), big AS (
  SELECT tpl.client_id, tpl.account_id, tpl.id AS template_id, g,
         CASE WHEN g = 0 THEN 'PERF-BIG-P' ELSE 'PERF-BIG-P-' || lpad(g::text, 2, '0') END AS sku,
         (ARRAY['Red','Blue','Green','Black','White','Grey','Pink','Navy'])[1 + (g % 8)] AS color,
         (ARRAY['S','M','L','XL','2XL'])[1 + (g % 5)] AS size
  FROM tpl, generate_series(0, 65) g
)
INSERT INTO workspace_listing (client_id, account_id, template_id, sku, parent_sku, role, title, data, fields, content_hash, owner_account_id, status, source)
SELECT b.client_id, b.account_id, b.template_id, b.sku, CASE WHEN b.g = 0 THEN NULL ELSE 'PERF-BIG-P' END, CASE WHEN b.g = 0 THEN 'PARENT' ELSE 'CHILD' END,
       'Synthetic Jersey ' || b.color || ' ' || b.size,
       jsonb_strip_nulls(jsonb_build_object('item_sku', b.sku, 'parent_sku', CASE WHEN b.g = 0 THEN NULL ELSE 'PERF-BIG-P' END, 'item_name', 'Synthetic Jersey ' || b.color || ' ' || b.size,
              'bullet_point1', 'Soft synthetic fabric that keeps its shape wash after wash, for every season. ' || repeat('Invented words. ', 4),
              'bullet_point2', 'Made up of invented words only, in a cut that fits most people, with a size table. ' || repeat('Invented words. ', 4),
              'bullet_point3', 'Colour ' || b.color || ' and size ' || b.size || '. ' || repeat('Invented words. ', 6),
              'bullet_point4', 'Machine washable at thirty degrees and quick to dry. ' || repeat('Invented words. ', 5),
              'bullet_point5', 'A gift for anyone who likes synthetic things. ' || repeat('Invented words. ', 5),
              'product_description', repeat('A synthetic jersey made of invented words for the measurement of a page. ', 22),
              'generic_keywords', 'synthetic jersey invented words size colour gift shirt sport team fan fabric soft',
              'standard_price', '24.90', 'quantity', '25', 'color_name', b.color, 'size_name', b.size)),
       jsonb_build_object('title', 'Synthetic Jersey ' || b.color || ' ' || b.size, 'sku', b.sku),
       encode(sha256(convert_to(b.sku, 'UTF8')), 'hex'),
       (SELECT id FROM account WHERE client_id = b.client_id AND email = 'perf-owner-1@example.test'), 'DRAFT', 'IMPORT'
FROM big b;

-- The state of the latest background audit of 80% of them.
INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version, trademark_ran, listing_version,
                                     error_count, warning_count, new_count, audited_at)
SELECT l.id, l.client_id, l.account_id,
       CASE WHEN h < 60 THEN 'CLEAN' WHEN h < 75 THEN 'WARNING' WHEN h < 82 THEN 'ERROR' WHEN h < 85 THEN 'NEW_RISK' ELSE 'INCOMPLETE' END,
       l.content_hash, repeat('a', 64), true, 0,
       CASE WHEN h BETWEEN 75 AND 81 THEN 1 ELSE 0 END, CASE WHEN h BETWEEN 60 AND 74 THEN 1 ELSE 0 END, CASE WHEN h BETWEEN 82 AND 84 THEN 1 ELSE 0 END,
       l.updated_at
FROM (SELECT l.*, abs(hashtext(l.sku)) % 100 AS h FROM workspace_listing l JOIN client c ON c.id = l.client_id WHERE c.name = 'perfsynth') l
WHERE l.h < 100 AND abs(hashtext(l.sku || 'x')) % 100 < 80;

-- A few thousand checks over the last eight weeks, for the home page (the health report reads listing_check by client and date).
INSERT INTO listing_check (content_hash, marketplace_code, status, created_at, ruleset_version_id, client_id, pack_id, analysis_version)
SELECT encode(sha256(convert_to('check-' || g, 'UTF8')), 'hex'), 'AMAZON', 'COMPLETED',
       now() - (g % 56) * interval '1 day' - (g % 1440) * interval '1 minute',
       (SELECT id FROM ruleset_version ORDER BY id LIMIT 1), c.id, 'listing-rules', repeat('b', 64)
FROM client c, generate_series(1, :checks) g WHERE c.name = 'perfsynth';

COMMIT;
ANALYZE workspace_listing;
ANALYZE workspace_listing_audit;
ANALYZE workspace_account;
ANALYZE listing_check;
SQL

if [ "$EXPORTED" -eq 1 ]; then
  sql <<'SQL'
BEGIN;
-- ADR-070: what was exported, and what changed since. One in five of the exported and live listings changed after its export.
UPDATE workspace_listing l SET exported_at = l.updated_at - interval '1 day', exported_hash = l.content_hash
  FROM client c WHERE c.id = l.client_id AND c.name = 'perfsynth' AND l.status IN ('EXPORTED', 'LIVE');
UPDATE workspace_listing l SET exported_hash = encode(sha256(convert_to(l.sku || '-old', 'UTF8')), 'hex')
  FROM client c WHERE c.id = l.client_id AND c.name = 'perfsynth' AND l.exported_hash IS NOT NULL AND abs(hashtext(l.sku)) % 5 = 0;
-- the big family was exported whole; since then ten children changed, five were added and three were stopped
UPDATE workspace_listing l SET status = 'EXPORTED', exported_at = now() - interval '2 days', exported_hash = l.content_hash
  FROM client c WHERE c.id = l.client_id AND c.name = 'perfsynth' AND (l.sku = 'PERF-BIG-P' OR l.parent_sku = 'PERF-BIG-P');
UPDATE workspace_listing l SET exported_hash = encode(sha256(convert_to(l.sku || '-old', 'UTF8')), 'hex')
  FROM client c WHERE c.id = l.client_id AND c.name = 'perfsynth' AND l.parent_sku = 'PERF-BIG-P' AND right(l.sku, 2)::int BETWEEN 1 AND 10;
UPDATE workspace_listing l SET exported_hash = NULL, exported_at = NULL, added_at = now() - interval '1 hour'
  FROM client c WHERE c.id = l.client_id AND c.name = 'perfsynth' AND l.parent_sku = 'PERF-BIG-P' AND right(l.sku, 2)::int BETWEEN 11 AND 15;
UPDATE workspace_listing l SET discontinued_at = now() - interval '1 hour'
  FROM client c WHERE c.id = l.client_id AND c.name = 'perfsynth' AND l.parent_sku = 'PERF-BIG-P' AND right(l.sku, 2)::int BETWEEN 16 AND 18;
COMMIT;
ANALYZE workspace_listing;
SQL
fi

if [ "$QUEUE" -eq 1 ]; then
  sql <<'SQL'
BEGIN;
-- ADR-073: two projects, the accounts shared between them; perf-admin leads both and every other person sells in both
INSERT INTO workspace_project (client_id, name, code)
SELECT c.id, v.name, v.code FROM client c, (VALUES ('Perf Alpha', 'PERFA'), ('Perf Beta', 'PERFB')) AS v(name, code) WHERE c.name = 'perfsynth';
UPDATE workspace_account a SET project_id = p.id FROM client c, workspace_project p
 WHERE c.name = 'perfsynth' AND a.client_id = c.id AND p.client_id = c.id AND p.code = CASE WHEN right(a.name, 2)::int % 2 = 0 THEN 'PERFB' ELSE 'PERFA' END;
INSERT INTO workspace_project_member (client_id, project_id, account_id, role)
SELECT p.client_id, p.id, u.id, CASE WHEN u.email = 'perf-admin@example.test' THEN 'LEAD' ELSE 'SELLER' END
FROM workspace_project p JOIN client c ON c.id = p.client_id AND c.name = 'perfsynth' JOIN account u ON u.client_id = c.id;
-- the columns of the built-in Amazon templates, so that a finding of the title has a cell (an Etsy template has the fixed columns of the editor)
UPDATE workspace_template t SET
       columns = '[{"index":0,"key":"item_sku","header":"item_sku"},{"index":1,"key":"item_name","header":"item_name"}]'::jsonb,
       mapping = '{"targets":{"item_sku":"sku","item_name":"title"},"separators":{},"source":{}}'::jsonb
  FROM client c WHERE c.id = t.client_id AND c.name = 'perfsynth' AND t.version = 1 AND t.kind = 'AMAZON_BULK';
-- one finding for every audit whose state says there is one, found up to nine days ago
INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark, message, is_new, first_seen_at)
SELECT au.client_id, au.listing_id, 0,
       CASE WHEN au.state = 'NEW_RISK' THEN 'trademark-risk' ELSE 'listing-rules' END,
       CASE au.state WHEN 'NEW_RISK' THEN 'watchlist_match' WHEN 'ERROR' THEN 'title_length'
            ELSE (ARRAY['title_repeated_words','title_all_caps','description_length'])[1 + abs(hashtext(au.listing_id::text)) % 3] END,
       CASE au.state WHEN 'NEW_RISK' THEN 'high' WHEN 'ERROR' THEN 'error' ELSE 'warning' END,
       CASE WHEN au.state = 'NEW_RISK' THEN 'WATCHLIST' ELSE 'RULE' END, 'title',
       CASE WHEN au.state = 'NEW_RISK' THEN 'Perfmark ' || (1 + abs(hashtext(au.listing_id::text)) % 5) END,
       'Synthetic finding of the performance data', au.state = 'NEW_RISK', now() - (abs(hashtext(au.listing_id::text)) % 10) * interval '1 day'
FROM workspace_listing_audit au JOIN client c ON c.id = au.client_id AND c.name = 'perfsynth' WHERE au.state IN ('ERROR', 'WARNING', 'NEW_RISK');
-- one cause on exactly 2,000 children of "Perf Alpha": the largest preview of a bulk fix (the word is in every synthetic title)
INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark, message, is_new, first_seen_at)
SELECT l.client_id, l.id, 1, 'trademark-risk', 'trademark_match', 'medium', 'CATALOG', 'title', 'Synthetic', 'Synthetic finding of the performance data', false, now()
FROM workspace_listing l JOIN client c ON c.id = l.client_id AND c.name = 'perfsynth'
JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id AND a.marketplace = 'AMAZON'
JOIN workspace_project p ON p.id = a.project_id AND p.client_id = a.client_id AND p.code = 'PERFA'
JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id AND au.state = 'CLEAN'
WHERE l.parent_sku IS NOT NULL AND l.parent_sku <> 'PERF-BIG-P' ORDER BY l.sku LIMIT 2000;
COMMIT;
ANALYZE workspace_listing_finding;
ANALYZE workspace_account;
ANALYZE workspace_template;
ANALYZE workspace_project_member;
SQL
  sql -At -c "SELECT 'findings ' || count(*) FROM workspace_listing_finding f JOIN client c ON c.id = f.client_id WHERE c.name = 'perfsynth'" >&2
fi

if [ "$DASHBOARDS" -eq 1 ]; then
  sql <<'SQL'
CREATE TEMP TABLE perf_sets AS
SELECT row_number() OVER (ORDER BY md5(l.id::text)) AS n, l.id, l.client_id, l.account_id, a.project_id, l.owner_account_id, l.status, l.content_hash
FROM workspace_listing l JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id JOIN client c ON c.id = l.client_id
WHERE c.name = 'perfsynth' AND a.project_id IS NOT NULL AND l.parent_sku IS NULL AND l.deleted_at IS NULL;
CREATE INDEX ON perf_sets (n);
INSERT INTO workspace_review (client_id, project_id, account_id, root_listing_id, from_status, submitted_by, submitted_at, rows_new, rows_changed, outcome, decided_at)
SELECT s.client_id, s.project_id, s.account_id, s.id, 'DRAFT', s.owner_account_id, now() - (g % 90) * interval '1 day' - interval '2 days', 1, 3,
       CASE WHEN g % 5 = 0 THEN 'CHANGES_REQUESTED' ELSE 'APPROVED' END, now() - (g % 90) * interval '1 day' - (g % 40) * interval '1 hour'
FROM generate_series(1, 6000) g JOIN perf_sets s ON s.n = 1 + g % (SELECT count(*) FROM perf_sets);
INSERT INTO workspace_review (client_id, project_id, account_id, root_listing_id, from_status, submitted_by, submitted_at, rows_new, rows_changed)
SELECT client_id, project_id, account_id, id, 'DRAFT', owner_account_id, now() - (n % 200) * interval '1 hour', 1, 3 FROM perf_sets WHERE status = 'IN_REVIEW';
INSERT INTO workspace_export_log (client_id, account_id, template_kind, format, listing_count, exported_by, exported_at, set_count, export_scope)
SELECT s.client_id, s.account_id, 'AMAZON_BULK', 'TXT', 1 + g % 60, s.owner_account_id, now() - (g % 90) * interval '1 day', 1 + g % 7,
       CASE WHEN g % 3 = 0 THEN 'CHANGED' ELSE 'WHOLE' END
FROM generate_series(1, 3000) g JOIN perf_sets s ON s.n = 1 + g % (SELECT count(*) FROM perf_sets);
INSERT INTO workspace_dashboard_risk (client_id, project_id, account_id, listing_id, mark_key, mark, trigger_kind, trigger_version, opened_at, resolved_at, resolution)
SELECT s.client_id, s.project_id, s.account_id, s.id, 'C:perf' || g, 'Perfmark', CASE WHEN g % 4 = 0 THEN 'WATCHLIST' ELSE 'CATALOG' END,
       'perf-catalog-' || (g % 6), now() - (g % 90) * interval '1 day' - interval '3 days',
       CASE WHEN g % 7 <> 0 THEN now() - (g % 90) * interval '1 day' END, CASE WHEN g % 7 <> 0 THEN 'CLEAN' END
FROM generate_series(1, 3000) g JOIN perf_sets s ON s.n = 1 + g % (SELECT count(*) FROM perf_sets);
INSERT INTO workspace_finding_verdict (client_id, listing_id, account_id, input_hash, finding_position, pack_id, rule_id, marketplace, source, finding_level,
                                       analysis_version, verdict, created_at, updated_at)
SELECT s.client_id, s.id, s.owner_account_id, repeat('c', 64), g, 'listing-rules', 'title_length', 'AMAZON', 'RULE', 'warning', repeat('d', 64),
       CASE WHEN g % 4 = 0 THEN 'FALSE_POSITIVE' ELSE 'CORRECT' END, now() - (g % 80) * interval '1 day', now() - (g % 80) * interval '1 day'
FROM generate_series(1, 2000) g JOIN perf_sets s ON s.n = 1 + g % (SELECT count(*) FROM perf_sets) WHERE s.owner_account_id IS NOT NULL;
ANALYZE workspace_review;
ANALYZE workspace_export_log;
ANALYZE workspace_dashboard_risk;
SQL
fi

echo "seed-perf-data: done in $(( $(date +%s) - start )) s" >&2
sql -At -c "SELECT 'listings ' || count(*) FROM workspace_listing l JOIN client c ON c.id = l.client_id WHERE c.name = 'perfsynth'" >&2
sql -At -c "SELECT 'audits ' || count(*) FROM workspace_listing_audit a JOIN client c ON c.id = a.client_id WHERE c.name = 'perfsynth'" >&2
echo "Sign in as perf-admin@example.test (ADMIN) or perf-member@example.test; measure with scripts/measure-console-pages.sh" >&2
