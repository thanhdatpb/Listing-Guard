-- measure-listings.sql — read by scripts/vps/measure-listings.sh (ADR-137). Totals of the stored checks of every listing that is not deleted and not
-- discontinued, by level, by part of the check and by cause, and by the place where the trademark findings that hold a listing stand (ADR-144).
--
-- Nothing is kept. The transaction ends with ROLLBACK, so the role it makes for itself never exists outside it: no database dump holds it. That role
-- cannot sign in and can read only the columns counted here, so no title, SKU, mark, message, shop name or client name can be in the output.
BEGIN ISOLATION LEVEL REPEATABLE READ;
SET LOCAL statement_timeout = '240s';
SET LOCAL lock_timeout = '5s';
CREATE ROLE lg_measure_tmp NOLOGIN;
GRANT USAGE ON SCHEMA public TO lg_measure_tmp;
GRANT SELECT (id, client_id, account_id, content_hash, readings_hash, deleted_at, discontinued_at) ON workspace_listing TO lg_measure_tmp;
GRANT SELECT (id, client_id, marketplace) ON workspace_account TO lg_measure_tmp;
GRANT SELECT (listing_id, client_id, run_id, trademark_reason, content_hash, readings_hash, error_count, warning_count, catalog_version) ON workspace_listing_audit TO lg_measure_tmp;
GRANT SELECT (listing_id, client_id, pack, rule_id, level, source, field) ON workspace_listing_finding TO lg_measure_tmp;
GRANT SELECT (id, client_id, ruleset_versions) ON workspace_audit_run TO lg_measure_tmp;
SET LOCAL ROLE lg_measure_tmp;
SET TRANSACTION READ ONLY;
-- the measurement
WITH listed AS (
    SELECT l.id, l.client_id, a.marketplace, au.run_id, au.catalog_version,
        CASE WHEN au.listing_id IS NULL THEN 'never'
             WHEN au.trademark_reason IS NULL OR au.trademark_reason IN ('UNAVAILABLE', 'INCOMPLETE')
                  OR au.content_hash IS DISTINCT FROM l.content_hash OR au.readings_hash IS DISTINCT FROM l.readings_hash THEN 'unchecked'
             WHEN au.error_count > 0 THEN 'fix' WHEN au.warning_count > 0 THEN 'watch' ELSE 'ok' END AS level
    FROM workspace_listing l
    JOIN workspace_account a ON a.id = l.account_id AND a.client_id = l.client_id
    LEFT JOIN workspace_listing_audit au ON au.listing_id = l.id AND au.client_id = l.client_id
    WHERE l.deleted_at IS NULL AND l.discontinued_at IS NULL),
judged AS (SELECT * FROM listed WHERE level IN ('fix', 'watch', 'ok')),
-- what holds each listing with a whole answer, one row for a cause
found AS (
    SELECT j.marketplace, j.id, f.pack, f.rule_id, f.source,
        bool_or(f.level IN ('error', 'high')) AS fix, bool_or(f.level IN ('warning', 'medium')) AS watch
    FROM judged j JOIN workspace_listing_finding f ON f.listing_id = j.id AND f.client_id = j.client_id
    GROUP BY j.marketplace, j.id, f.pack, f.rule_id, f.source),
-- the two parts of the check, as "Chất lượng kiểm" shows them: the trademark check, and every other pack
parts AS (
    SELECT marketplace, id, (pack = 'trademark-risk') AS trademark, bool_or(fix) AS fix, bool_or(watch) AS watch
    FROM found GROUP BY marketplace, id, (pack = 'trademark-risk')),
-- ADR-144: where the trademark findings stand that hold a listing: 0 title or tags, 1 description or bullet points, 2 printed text, 3 any other field. Only the
-- name of the field is read. A listing held by two of them is 4; only the findings of its highest trademark level count
placed AS (
    SELECT j.marketplace, j.id, f.level IN ('error', 'high') AS fix,
        CASE WHEN f.field = 'title' OR f.field = 'tags' OR f.field LIKE 'tags[%' THEN 0
             WHEN f.field = 'description' OR f.field = 'bullet_points' OR f.field LIKE 'bullet_points[%' THEN 1
             WHEN f.field IN ('design_text', 'image_ocr') THEN 2 ELSE 3 END AS place
    FROM judged j JOIN workspace_listing_finding f ON f.listing_id = j.id AND f.client_id = j.client_id
    WHERE f.pack = 'trademark-risk' AND f.level IN ('error', 'high', 'warning', 'medium')),
top AS (SELECT marketplace, id, bool_or(fix) AS fix FROM placed GROUP BY marketplace, id),
held AS (
    SELECT t.marketplace, t.id, t.fix, CASE WHEN count(DISTINCT p.place) > 1 THEN 4 ELSE min(p.place) END AS place
    FROM top t JOIN placed p ON p.marketplace = t.marketplace AND p.id = t.id AND p.fix = t.fix
    GROUP BY t.marketplace, t.id, t.fix),
blocks(block, marketplace, name) AS (VALUES (0, NULL, 'Tất cả'), (1, 'ETSY', 'Etsy'), (2, 'AMAZON', 'Amazon')),
counts AS (
    SELECT b.block, b.name, count(l.id) AS listings,
        count(*) FILTER (WHERE l.level IN ('fix', 'watch', 'ok')) AS judged,
        count(*) FILTER (WHERE l.level = 'fix') AS fix,
        count(*) FILTER (WHERE l.level = 'watch') AS watch,
        count(*) FILTER (WHERE l.level = 'ok') AS ok,
        count(*) FILTER (WHERE l.level = 'unchecked') AS unchecked,
        count(*) FILTER (WHERE l.level = 'never') AS never
    FROM blocks b LEFT JOIN listed l ON b.marketplace IS NULL OR l.marketplace = b.marketplace
    GROUP BY b.block, b.name),
part_counts AS (
    SELECT b.block, t.trademark, count(*) FILTER (WHERE p.fix) AS fix, count(*) FILTER (WHERE p.watch AND NOT p.fix) AS watch
    FROM blocks b
    CROSS JOIN (VALUES (true), (false)) t(trademark)
    LEFT JOIN parts p ON p.trademark = t.trademark AND (b.marketplace IS NULL OR p.marketplace = b.marketplace)
    GROUP BY b.block, t.trademark),
causes AS (
    SELECT b.block, f.pack, f.rule_id, f.source, count(*) FILTER (WHERE f.fix) AS fix, count(*) FILTER (WHERE f.watch AND NOT f.fix) AS watch
    FROM blocks b JOIN found f ON f.marketplace = b.marketplace
    GROUP BY b.block, f.pack, f.rule_id, f.source
    HAVING bool_or(f.fix) OR bool_or(f.watch)),
versions AS (
    -- a listing checked at once when it was saved has no run
    SELECT coalesce(r.ruleset_versions, 'kiểm ngay khi lưu') AS rulesets, coalesce(j.catalog_version, 'không có') AS catalog, count(*) AS listings
    FROM judged j LEFT JOIN workspace_audit_run r ON r.id = j.run_id AND r.client_id = j.client_id
    GROUP BY 1, 2),
lines(block, part, one, two, line) AS (
    SELECT block, 1, 0, 0::bigint, format('%s: %s listing', name, listings) FROM counts WHERE listings > 0 OR block = 0
    UNION ALL
    SELECT block, 2, 0, 0, format('  đã kiểm đủ %s: Cần sửa ngay %s%s, Nên xem %s%s, Ổn %s%s', judged,
        fix, CASE WHEN judged > 0 THEN format(' (%s%%)', round(100.0 * fix / judged)) ELSE '' END,
        watch, CASE WHEN judged > 0 THEN format(' (%s%%)', round(100.0 * watch / judged)) ELSE '' END,
        ok, CASE WHEN judged > 0 THEN format(' (%s%%)', round(100.0 * ok / judged)) ELSE '' END)
    FROM counts WHERE listings > 0
    UNION ALL
    SELECT block, 3, 0, 0, format('  chưa kiểm xong %s, chưa kiểm lần nào %s', unchecked, never) FROM counts WHERE listings > 0
    UNION ALL
    SELECT c.block, 4, CASE WHEN p.trademark THEN 0 ELSE 1 END, 0,
        format('  %s: Cần sửa ngay %s%s, Nên xem %s%s', CASE WHEN p.trademark THEN 'Kiểm nhãn hiệu' ELSE 'Trường thiếu và quy tắc sàn' END,
            p.fix, CASE WHEN c.judged > 0 THEN format(' (%s%%)', round(100.0 * p.fix / c.judged)) ELSE '' END,
            p.watch, CASE WHEN c.judged > 0 THEN format(' (%s%%)', round(100.0 * p.watch / c.judged)) ELSE '' END)
    FROM counts c JOIN part_counts p ON p.block = c.block WHERE c.listings > 0
    UNION ALL
    SELECT b.block, 4, CASE WHEN v.fix THEN 2 ELSE 3 END, 0,
        format('  kiểm nhãn hiệu giữ ở "%s": chỉ title/tags %s, chỉ mô tả/gạch đầu dòng %s, chỉ chữ in %s, chỉ chỗ khác %s, hơn một chỗ %s',
            CASE WHEN v.fix THEN 'Cần sửa ngay' ELSE 'Nên xem' END,
            count(h.id) FILTER (WHERE h.place = 0), count(h.id) FILTER (WHERE h.place = 1), count(h.id) FILTER (WHERE h.place = 2),
            count(h.id) FILTER (WHERE h.place = 3), count(h.id) FILTER (WHERE h.place = 4))
    FROM blocks b CROSS JOIN (VALUES (true), (false)) v(fix)
    LEFT JOIN held h ON h.marketplace = b.marketplace AND h.fix = v.fix
    WHERE b.marketplace IS NOT NULL AND EXISTS (SELECT 1 FROM listed l WHERE l.marketplace = b.marketplace)
    GROUP BY b.block, v.fix
    UNION ALL
    SELECT DISTINCT block, 5, 0, 0, '  Theo nhóm nguyên nhân (số listing):' FROM causes
    UNION ALL
    SELECT block, 6, CASE WHEN pack = 'trademark-risk' THEN 0 ELSE 1 END, row_number() OVER (PARTITION BY block ORDER BY fix DESC, watch DESC, pack, rule_id, source),
        format('    %s: Cần sửa ngay %s, Nên xem %s',
            CASE WHEN pack = 'trademark-risk' THEN format('nhãn hiệu, %s [%s]', rule_id, source) ELSE format('%s/%s', pack, rule_id) END, fix, watch)
    FROM causes
    UNION ALL
    SELECT 9, 0, 0, 0, 'Listing đã kiểm đủ, theo ruleset và catalog của lượt kiểm:' WHERE EXISTS (SELECT 1 FROM versions)
    UNION ALL
    SELECT 9, 1, 0, row_number() OVER (ORDER BY listings DESC, rulesets, catalog), format('  %s; catalog=%s: %s', rulesets, catalog, listings) FROM versions)
SELECT line FROM lines ORDER BY block, part, one, two;
ROLLBACK;
