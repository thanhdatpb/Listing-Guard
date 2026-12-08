-- Additive shadow risk scorer evidence columns (ADR-092, ADR-093).
-- Nullable when listing-guard.trademark.scorer.enabled is false.

ALTER TABLE trademark_check
    ADD COLUMN data_versions JSONB;

ALTER TABLE trademark_check_finding
    ADD COLUMN risk_score INTEGER,
    ADD COLUMN proposed_risk_level VARCHAR(16),
    ADD COLUMN risk_reasons JSONB,
    ADD COLUMN floor_reason VARCHAR(64);
