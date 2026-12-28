-- Extend the V32 journal. NULL manifest fields on legacy/collection-only runs mean no reviewed coverage.
ALTER TABLE uspto_sync_run
    ADD COLUMN source_identity text NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN source_revision text,
    ADD COLUMN source_watermark date,
    ADD COLUMN manifest_sha256 text CHECK (manifest_sha256 ~ '^[0-9a-f]{64}$'),
    ADD COLUMN last_successful_stage text CHECK (last_successful_stage IN ('DOWNLOADED','VALIDATED','CONVERTED','IMPORTED')),
    ADD COLUMN attempt_number integer NOT NULL DEFAULT 1 CHECK (attempt_number > 0),
    ADD COLUMN failure_reason text,
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now();
