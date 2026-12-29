-- Additive to the detached journal. Null means the original experiment did not measure these values.
ALTER TABLE trademark_shadow_listing
    ADD COLUMN extended_affected boolean,
    ADD COLUMN evidence_expected integer,
    ADD COLUMN evidence_found integer,
    ADD COLUMN metadata_expected integer,
    ADD COLUMN metadata_found integer,
    ADD COLUMN risk_expected integer,
    ADD COLUMN risk_found integer,
    ADD COLUMN candidate_reason text,
    ADD COLUMN candidate_field text,
    ADD COLUMN candidate_nanos bigint,
    ADD COLUMN picture_sql_nanos bigint,
    ADD COLUMN full_a_nanos bigint,
    ADD COLUMN full_b_nanos bigint,
    ADD COLUMN candidate_scan_nanos bigint,
    ADD CONSTRAINT ck_shadow_candidate_reason CHECK (candidate_reason IN (
        'NONE', 'COMPACT', 'FUZZY', 'EVENT_LIMIT_FULL_SCOPE', 'UNREVIEWED_SCANNER_FULL_SCOPE',
        'CUSTOMIZATION', 'UNREAD_OCR', 'OCR_RESTORATION', 'FUZZY_BUDGET'));

ALTER TABLE trademark_shadow_run
    ADD COLUMN candidate_sql_calls integer,
    ADD COLUMN candidate_sql_nanos bigint,
    ADD COLUMN evidence_sql_calls integer,
    ADD COLUMN evidence_sql_nanos bigint,
    ADD COLUMN batch_nanos bigint;
