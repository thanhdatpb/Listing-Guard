-- The XML importer retains the filtered, pre-merge projection only for reviewed snapshots.
CREATE TABLE trademark_catalog_snapshot (
    catalog_id bigint PRIMARY KEY REFERENCES trademark_catalog_version(id) ON DELETE CASCADE,
    source_identity text NOT NULL,
    source_revision text NOT NULL,
    watermark date NOT NULL,
    manifest_sha256 text NOT NULL CHECK (manifest_sha256 ~ '^[0-9a-f]{64}$'),
    comparison_scope text NOT NULL CHECK (comparison_scope ~ '^[0-9a-f]{64}$'),
    coverage_prefix jsonb NOT NULL,
    records bigint NOT NULL DEFAULT 0,
    complete boolean NOT NULL DEFAULT false
);

CREATE TABLE trademark_catalog_snapshot_record (
    catalog_id bigint NOT NULL REFERENCES trademark_catalog_snapshot(catalog_id) ON DELETE CASCADE,
    serial text COLLATE "C" NOT NULL CHECK (serial ~ '^[0-9]{8}$'),
    evidence jsonb NOT NULL,
    PRIMARY KEY (catalog_id, serial)
);

-- Retention may delete catalogs after a comparison. Preserve immutable version/evidence and the preview history.
CREATE TABLE trademark_catalog_comparison (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    schema_version integer NOT NULL,
    previous_version text NOT NULL,
    candidate_version text NOT NULL,
    previous_evidence jsonb,
    candidate_evidence jsonb,
    status text NOT NULL CHECK (status IN ('RUNNING', 'CHECKPOINTED', 'BLOCKED', 'FAILED', 'COMPLETE')),
    reason text,
    attempts integer NOT NULL DEFAULT 1,
    cursor_serial text COLLATE "C" NOT NULL DEFAULT '',
    compared bigint NOT NULL DEFAULT 0,
    added bigint NOT NULL DEFAULT 0,
    changed bigint NOT NULL DEFAULT 0,
    removed bigint NOT NULL DEFAULT 0,
    duplicates bigint NOT NULL DEFAULT 0,
    working_millis bigint NOT NULL DEFAULT 0,
    status_transitions jsonb NOT NULL DEFAULT '{}'::jsonb,
    observed_activation_id bigint,
    observed_activation_version text,
    observed_activation_reason text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (schema_version, previous_version, candidate_version)
);

-- A comparison and source serial identify one event. The SHA-256 id is stable across replay and installations.
CREATE TABLE trademark_catalog_change_preview (
    comparison_id bigint NOT NULL REFERENCES trademark_catalog_comparison(id),
    serial text COLLATE "C" NOT NULL,
    event_id text NOT NULL CHECK (event_id ~ '^[0-9a-f]{64}$'),
    change_types text[] NOT NULL CHECK (cardinality(change_types) > 0),
    changed_fields text[] NOT NULL,
    previous_fingerprint text,
    candidate_fingerprint text,
    previous_evidence jsonb,
    candidate_evidence jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (comparison_id, serial)
);
