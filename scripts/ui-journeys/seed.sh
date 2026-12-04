#!/usr/bin/env bash
# Augment the performance fixture with the four UX roles, a pending review and a heavy family.
set -euo pipefail
scripts_dir="$(cd "$(dirname "$0")/.." && pwd)"
url="${LG_TEST_JDBC_URL#jdbc:}"
[[ "$url" =~ ^postgresql://127\.0\.0\.1:[0-9]+/lg_(test|perf)_[a-zA-Z0-9_]+$ ]] || {
  echo "Dùng cơ sở dữ liệu tổng hợp cục bộ từ scripts/test-db-local.sh." >&2
  exit 1
}
"$scripts_dir/seed-perf-data.sh" --listings 300 --accounts 4 --checks 500 --queue --dashboards --exported
export PGPASSWORD="$LG_TEST_JDBC_PASSWORD"
psql "$url" -U "$LG_TEST_JDBC_USER" -v ON_ERROR_STOP=1 <<'SQL'
BEGIN;
CREATE TEMP VIEW ux_client AS SELECT id FROM client WHERE name = 'perfsynth';

UPDATE account SET role = 'OWNER' WHERE client_id IN (SELECT id FROM ux_client) AND email = 'perf-admin@example.test';
UPDATE workspace_project_member m SET role = CASE WHEN a.email = 'perf-owner-2@example.test' THEN 'REVIEWER' ELSE 'LEAD' END
FROM account a, ux_client c WHERE m.client_id = c.id AND a.id = m.account_id
    AND a.email IN ('perf-owner-2@example.test', 'perf-owner-3@example.test');
DELETE FROM workspace_project_member m USING workspace_project p, account a, ux_client c
WHERE m.client_id = c.id AND p.id = m.project_id AND a.id = m.account_id
    AND a.email = 'perf-owner-3@example.test' AND p.code = 'PERFA';

INSERT INTO workspace_project (client_id, name, code)
SELECT c.id, p.name, p.code FROM ux_client c
CROSS JOIN (VALUES ('Perf Gamma', 'PERFG'), ('Perf Delta', 'PERFD')) AS p(name, code);
UPDATE workspace_account a SET project_id = p.id
FROM workspace_project p, ux_client c
WHERE a.client_id = c.id AND p.client_id = c.id
    AND (a.name, p.code) IN (('Perf Account 03', 'PERFG'), ('Perf Account 04', 'PERFD'));
UPDATE workspace_dashboard_risk r SET project_id = a.project_id
FROM workspace_account a, ux_client c WHERE r.client_id = c.id AND r.account_id = a.id;
UPDATE workspace_review r SET project_id = a.project_id
FROM workspace_account a, ux_client c WHERE r.client_id = c.id AND r.account_id = a.id;

-- Set the template hash to the header used by workbook.py (WorkspaceJson.rowsHash).
UPDATE workspace_template t
SET header_hash = (
    SELECT encode(sha256(convert_to(string_agg(col ->> 'header', chr(1) ORDER BY ord), 'UTF8')), 'hex')
    FROM jsonb_array_elements(t.columns) WITH ORDINALITY AS cells(col, ord)
), field_row = 3, first_data_row = 4
FROM workspace_account a, ux_client c
WHERE t.client_id = c.id AND a.id = t.account_id AND a.name = 'Perf Account 01' AND t.version = 2;

-- Give the heavy family a single actionable cause. A history row is required by Undo.
CREATE TEMP VIEW ux_family AS
SELECT l.* FROM workspace_listing l JOIN ux_client c ON c.id = l.client_id
WHERE l.sku = 'PERF-BIG-P' OR l.parent_sku = 'PERF-BIG-P';
UPDATE workspace_listing SET status = 'DRAFT', approved_hash = NULL, exported_hash = NULL, discontinued_at = NULL
WHERE id IN (SELECT id FROM ux_family);
DELETE FROM workspace_listing_finding WHERE listing_id IN (SELECT id FROM ux_family);
INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version,
    trademark_ran, trademark_reason, listing_version, error_count, warning_count, new_count, audited_at)
SELECT id, client_id, account_id, 'NEW_RISK', content_hash, repeat('a', 64), true, 'RAN', version, 0, 0, 1, updated_at
FROM ux_family
ON CONFLICT (listing_id) DO UPDATE SET state = 'NEW_RISK', trademark_reason = 'RAN', error_count = 0, warning_count = 0, new_count = 1;
INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark,
    message, is_new, first_seen_at)
SELECT client_id, id, 0, 'trademark-risk', 'trademark_match', 'high', 'CATALOG', 'title', 'Synthetic',
    'Phát hiện tổng hợp trong tiêu đề', true, now() - interval '9 days'
FROM ux_family;
INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, owner_account_id, changed_at)
SELECT client_id, id, version, 'IMPORT', data, fields, status, owner_account_id, updated_at FROM ux_family;

UPDATE workspace_listing_audit SET trademark_reason = 'RAN'
WHERE client_id IN (SELECT id FROM ux_client) AND state = 'CLEAN';

-- The lead works in the second project. Give its catalog group both findings and Undo history.
CREATE TEMP VIEW ux_lead AS
SELECT l.* FROM workspace_listing l JOIN ux_client c ON c.id = l.client_id
JOIN workspace_account a ON a.id = l.account_id JOIN workspace_project p ON p.id = a.project_id
WHERE p.code = 'PERFB' AND l.parent_sku IS NOT NULL;
DELETE FROM workspace_listing_finding WHERE listing_id IN (SELECT id FROM ux_lead);
INSERT INTO workspace_listing_audit (listing_id, client_id, account_id, state, input_hash, analysis_version,
    trademark_ran, trademark_reason, listing_version, error_count, warning_count, new_count, audited_at)
SELECT id, client_id, account_id, 'NEW_RISK', content_hash, repeat('a', 64), true, 'RAN', version, 0, 0, 1, updated_at
FROM ux_lead ON CONFLICT (listing_id) DO UPDATE
SET state = 'NEW_RISK', trademark_reason = 'RAN', error_count = 0, warning_count = 0, new_count = 1;
INSERT INTO workspace_listing_finding (client_id, listing_id, position, pack, rule_id, level, source, field, mark,
    message, is_new, first_seen_at)
SELECT client_id, id, 0, 'trademark-risk', 'trademark_match', 'high', 'CATALOG', 'title', 'Synthetic',
    'Phát hiện tổng hợp trong tiêu đề', true, now() - interval '9 days' FROM ux_lead;
INSERT INTO workspace_listing_history (client_id, listing_id, version, change_kind, data, fields, status, owner_account_id, changed_at)
SELECT client_id, id, version, 'IMPORT', data, fields, status, owner_account_id, updated_at FROM ux_lead;

-- Mark the initial account scans complete. Subsequent file and edit operations enqueue real audits.
INSERT INTO workspace_audit_run (client_id, account_id, reason, status, finished_at)
SELECT a.client_id, a.id, 'MANUAL', 'DONE', now() FROM workspace_account a JOIN ux_client c ON c.id = a.client_id;

-- The reviewer needs a different set, waiting on arrival and with an editable title cell.
WITH candidate AS (
    SELECT l.id, l.sku, l.account_id FROM workspace_listing l
    JOIN ux_client c ON c.id = l.client_id
    JOIN workspace_account a ON a.id = l.account_id
    JOIN workspace_listing_audit au ON au.listing_id = l.id
    WHERE a.marketplace = 'AMAZON' AND l.role = 'PARENT' AND l.sku <> 'PERF-BIG-P'
        AND au.state = 'CLEAN'
        AND NOT EXISTS (
            SELECT 1 FROM workspace_listing child
            LEFT JOIN workspace_listing_audit child_audit ON child_audit.listing_id = child.id
            WHERE child.account_id = l.account_id AND child.parent_sku = l.sku AND child.discontinued_at IS NULL
                AND child_audit.state IS DISTINCT FROM 'CLEAN'
        )
    ORDER BY l.sku LIMIT 1
), pending AS (
    UPDATE workspace_listing l SET status = 'IN_REVIEW', approved_hash = NULL
    FROM candidate WHERE l.id = candidate.id OR (l.account_id = candidate.account_id AND l.parent_sku = candidate.sku)
    RETURNING l.*
)
INSERT INTO workspace_review (client_id, project_id, account_id, root_listing_id, from_status, submitted_by,
    submitted_at, rows_new, rows_changed)
SELECT l.client_id, a.project_id, l.account_id, l.id, 'DRAFT', l.owner_account_id, now(), 1, 0
FROM pending l JOIN workspace_account a ON a.id = l.account_id WHERE l.role = 'PARENT';

-- The fixture's standard fields are ASCII strings (sku, title). Canonical encoding follows AuditHasher.
UPDATE workspace_listing_audit au SET input_hash = encode(sha256(convert_to(
    format('{3:sku="%s:%s";5:title="%s:%s";}', length(l.sku), l.sku, length(l.title), l.title), 'UTF8')), 'hex')
FROM workspace_listing l JOIN ux_client c ON c.id = l.client_id
WHERE au.listing_id = l.id AND l.status = 'IN_REVIEW';
COMMIT;
SQL
