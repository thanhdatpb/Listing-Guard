-- Synthetic catalog metadata, including inconsistent states the normal importer rejects.
CREATE ROLE readiness_reader LOGIN;
CREATE ROLE readiness_denied LOGIN;
GRANT SELECT ON trademark_catalog_version, trademark_catalog_activation,
    trademark_catalog_source, trademark_entry, uspto_sync_run TO readiness_reader;

INSERT INTO trademark_catalog_version
    (version, label, source_name, source_reference, source_license, source_date, file_sha256, format_version,
     filters_json, pack_id, normalization_version, normalization_hash,
     records_read, records_filtered, records_merged, records_loaded)
VALUES
    ('fixture-valid', 'fixture', 'Synthetic', 'local-fixture', 'Synthetic', '2026-10-01', repeat('a', 64),
     'jsonl-2', '{}', 'trademark-risk', 'synthetic', repeat('a', 64), 4, 0, 1, 3),
    ('fixture-partial', 'fixture', 'Synthetic', 'local-fixture', 'Synthetic', '2026-10-02', repeat('b', 64),
     'jsonl-2', '{}', 'trademark-risk', 'synthetic', repeat('a', 64), 5, 0, 1, 4),
    ('fixture-empty', 'fixture', 'Synthetic', 'local-fixture', 'Synthetic', '2026-10-03', repeat('c', 64),
     'jsonl-2', '{}', 'trademark-risk', 'synthetic', repeat('a', 64), 0, 0, 0, 0),
    ('demo-fixture', 'fixture', 'Synthetic', 'local-fixture', 'Synthetic', '2026-10-04', repeat('d', 64),
     'jsonl-2', '{}', 'trademark-risk', 'synthetic', repeat('a', 64), 1, 0, 0, 1);

INSERT INTO trademark_catalog_source (catalog_version_id, source_name, url, license, source_date, sha256)
SELECT id, source_name, 'https://example.invalid/fixture', source_license, source_date, file_sha256
FROM trademark_catalog_version;

INSERT INTO trademark_entry (catalog_version_id, normalized, display, nice_classes, status, source_ids)
SELECT v.id, m.normalized, m.normalized, ARRAY[21]::smallint[], m.status, m.ids
FROM trademark_catalog_version v
JOIN (VALUES
    ('fixture-valid', 'zonqora', 'REGISTERED', ARRAY['S-1']),
    ('fixture-valid', 'xyrpella', 'PENDING', ARRAY['S-2']),
    ('fixture-valid', 'draxelix', 'EXPIRED', ARRAY['S-1']),
    ('fixture-partial', 'zonqora', 'REGISTERED', ARRAY['S-1']),
    ('demo-fixture', 'zonqora', 'REGISTERED', ARRAY['S-1'])
) AS m(version, normalized, status, ids) ON m.version = v.version;

INSERT INTO trademark_catalog_activation (catalog_version_id, catalog_version, reason)
SELECT id, version, 'MANUAL' FROM trademark_catalog_version WHERE version = 'fixture-valid';
