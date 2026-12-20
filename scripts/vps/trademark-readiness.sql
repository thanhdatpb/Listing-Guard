BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '5s';
SET LOCAL lock_timeout = '1s';
SET LOCAL search_path = pg_catalog, public;
SET LOCAL timezone = 'UTC';

-- Keep the inventory independent of the application process's cached runtime snapshot.
WITH latest_import AS (
    SELECT version, imported_at FROM public.trademark_catalog_version ORDER BY id DESC LIMIT 1
), activation AS (
    SELECT catalog_version_id, catalog_version, activated_at, reason
    FROM public.trademark_catalog_activation ORDER BY id DESC LIMIT 1
), selected AS (
    SELECT v.* FROM public.trademark_catalog_version v
    WHERE CASE :'mode'
        WHEN 'FOLLOW_ACTIVATION' THEN v.id = (SELECT catalog_version_id FROM activation)
        WHEN 'PINNED' THEN v.version = :'version'
        ELSE false
    END
), sources AS (
    SELECT count(*) AS files, min(source_date) AS earliest, max(source_date) AS latest
    FROM public.trademark_catalog_source WHERE catalog_version_id = (SELECT id FROM selected)
), sync AS (
    SELECT status, finished_at, input_files, files_failed, records_written
    FROM public.uspto_sync_run
    WHERE catalog_version_id = (SELECT id FROM selected)
      AND status IN ('IMPORTED', 'ACTIVATED', 'NO_CHANGE') AND finished_at IS NOT NULL
    ORDER BY id DESC LIMIT 1
)
SELECT json_build_object(
    'latest_imported_version', (SELECT version FROM latest_import),
    'latest_imported_at', (SELECT imported_at FROM latest_import),
    'latest_activated_version', (SELECT catalog_version FROM activation),
    'latest_activated_at', (SELECT activated_at FROM activation),
    'latest_activation_reason', (SELECT reason FROM activation),
    'resolved_catalog_version', (SELECT version FROM selected),
    'metadata_exists', EXISTS (SELECT 1 FROM selected),
    'has_entries', EXISTS (SELECT 1 FROM public.trademark_entry WHERE catalog_version_id = (SELECT id FROM selected)),
    'imported_at', (SELECT imported_at FROM selected),
    'declared_source_date', (SELECT source_date FROM selected),
    'source_age_days', CURRENT_DATE - (SELECT source_date FROM selected),
    'catalog_age_days', CURRENT_DATE - (SELECT imported_at::date FROM selected),
    'source_file_count', sources.files,
    'earliest_file_source_date', sources.earliest,
    'latest_file_source_date', sources.latest,
    'format_version', (SELECT format_version FROM selected),
    'normalization_pack', (SELECT pack_id FROM selected),
    'normalizer_version', (SELECT normalization_version FROM selected),
    'normalization_hash', (SELECT trim(normalization_hash) FROM selected),
    'import_records_read', (SELECT records_read FROM selected),
    'import_records_filtered', (SELECT records_filtered FROM selected),
    'import_records_merged', (SELECT records_merged FROM selected),
    'import_records_loaded', (SELECT records_loaded FROM selected),
    'sync', (SELECT row_to_json(sync) FROM sync),
    'pg_trgm_installed', EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm')
) FROM sources;

\if :deep
SET LOCAL statement_timeout = '30s';
WITH selected AS (
    SELECT v.id FROM public.trademark_catalog_version v
    WHERE CASE :'mode'
        WHEN 'FOLLOW_ACTIVATION' THEN v.id = (
            SELECT catalog_version_id FROM public.trademark_catalog_activation ORDER BY id DESC LIMIT 1
        )
        WHEN 'PINNED' THEN v.version = :'version'
        ELSE false
    END
) SELECT json_build_object(
    'total_records', count(*),
    'eligible_records', count(*) FILTER (WHERE btrim(normalized) <> '' AND cardinality(nice_classes) > 0
                                         AND status IN ('REGISTERED', 'PENDING')),
    'status_counts', json_build_object(
        'REGISTERED', count(*) FILTER (WHERE status = 'REGISTERED'),
        'PENDING', count(*) FILTER (WHERE status = 'PENDING'),
        'EXPIRED', count(*) FILTER (WHERE status = 'EXPIRED'),
        'CANCELLED', count(*) FILTER (WHERE status = 'CANCELLED')
    ),
    'missing_normalized_marks', count(*) FILTER (WHERE normalized IS NULL OR btrim(normalized) = ''),
    'missing_class_information', count(*) FILTER (WHERE nice_classes IS NULL OR cardinality(nice_classes) = 0
                                                   OR array_position(nice_classes, NULL) IS NOT NULL),
    'missing_status_information', count(*) FILTER (WHERE status IS NULL OR btrim(status) = '')
) FROM public.trademark_entry WHERE catalog_version_id = (SELECT id FROM selected);

WITH selected AS (
    SELECT v.id FROM public.trademark_catalog_version v
    WHERE CASE :'mode'
        WHEN 'FOLLOW_ACTIVATION' THEN v.id = (
            SELECT catalog_version_id FROM public.trademark_catalog_activation ORDER BY id DESC LIMIT 1
        )
        WHEN 'PINNED' THEN v.version = :'version'
        ELSE false
    END
), duplicates AS (
    SELECT 1 FROM public.trademark_entry e CROSS JOIN LATERAL unnest(e.source_ids) AS source(id)
    WHERE e.catalog_version_id = (SELECT id FROM selected)
    GROUP BY source.id HAVING count(*) > 1
)
SELECT json_build_object('duplicate_record_identifiers', count(*)) FROM duplicates;
\endif
ROLLBACK;
