-- Tenant-scoped knowledge extends the existing policy corpus. Legacy public corpus readers filter out these rows.
ALTER TABLE policy_document
    ADD COLUMN knowledge_client_id UUID REFERENCES client (id),
    ADD COLUMN knowledge_project_id UUID,
    ADD COLUMN knowledge_key VARCHAR(64),
    ADD COLUMN knowledge_domain VARCHAR(40),
    ADD COLUMN knowledge_authority VARCHAR(24),
    ADD COLUMN knowledge_approval VARCHAR(8),
    ADD COLUMN knowledge_reviewer VARCHAR(64),
    ADD COLUMN knowledge_effective_on DATE,
    ADD COLUMN knowledge_expires_on DATE,
    ADD COLUMN knowledge_retired_on DATE,
    ADD COLUMN knowledge_topic VARCHAR(32),
    ADD COLUMN knowledge_product VARCHAR(64),
    ADD COLUMN knowledge_brand_key CHAR(64),
    ADD COLUMN knowledge_disposition VARCHAR(24),
    ADD CONSTRAINT fk_policy_knowledge_project FOREIGN KEY (knowledge_project_id, knowledge_client_id)
        REFERENCES workspace_project (id, client_id),
    ADD CONSTRAINT ck_policy_knowledge_scope CHECK (knowledge_project_id IS NULL OR knowledge_client_id IS NOT NULL),
    ADD CONSTRAINT ck_policy_knowledge_identity CHECK (
        (knowledge_client_id IS NULL AND left(source_file, 3) <> 'kb:' AND knowledge_key IS NULL)
        OR (knowledge_client_id IS NOT NULL AND left(source_file, 3) = 'kb:' AND knowledge_key IS NOT NULL
            AND version ~ '^[0-9]{10}$' AND knowledge_effective_on IS NOT NULL
            AND knowledge_domain IS NOT NULL AND knowledge_authority IS NOT NULL AND knowledge_approval IS NOT NULL
            AND knowledge_topic IS NOT NULL AND knowledge_disposition IS NOT NULL)),
    ADD CONSTRAINT ck_policy_knowledge_domain CHECK (knowledge_domain IN (
        'MARKETPLACE_POLICY', 'IP_REFERENCE', 'INTERNAL_SOP', 'TAKEDOWN_CASE', 'REVIEW_DECISION', 'FALSE_POSITIVE_FEEDBACK',
        'BRAND_GUIDANCE', 'PRODUCT_GUIDANCE', 'SELLER_TRAINING', 'REMEDIATION_EXAMPLE')),
    ADD CONSTRAINT ck_policy_knowledge_authority CHECK (knowledge_authority IN (
        'OFFICIAL_SOURCE', 'APPROVED_INTERNAL_SOP', 'REVIEWED_HISTORICAL_CASE', 'EMPLOYEE_FEEDBACK', 'UNVERIFIED_NOTE', 'SYNTHETIC_FIXTURE')),
    ADD CONSTRAINT ck_policy_knowledge_approval CHECK (knowledge_approval IN ('PENDING', 'APPROVED')
        AND (knowledge_approval <> 'APPROVED' OR knowledge_reviewer IS NOT NULL)),
    ADD CONSTRAINT ck_policy_knowledge_topic CHECK (knowledge_topic IN (
        'ORDINARY_USAGE', 'BRAND_REFERENCE', 'PRODUCT_RELEVANCE', 'PRINTED_TEXT', 'EVIDENCE_GAP',
        'TAKEDOWN', 'REMEDIATION')),
    ADD CONSTRAINT ck_policy_knowledge_disposition CHECK (knowledge_disposition IN ('CHECK', 'ACCEPTED_IN_CASE', 'REJECTED_IN_CASE')),
    ADD CONSTRAINT ck_policy_knowledge_brand CHECK (knowledge_brand_key IS NULL OR (knowledge_brand_key ~ '^[0-9a-f]{64}$'
        AND knowledge_domain = 'BRAND_GUIDANCE' AND knowledge_topic = 'BRAND_REFERENCE')),
    ADD CONSTRAINT ck_policy_knowledge_dates CHECK (knowledge_expires_on IS NULL OR knowledge_expires_on > knowledge_effective_on);

CREATE UNIQUE INDEX uq_policy_knowledge_revision
    ON policy_document (knowledge_client_id, marketplace_code, knowledge_project_id, knowledge_key, version)
    NULLS NOT DISTINCT WHERE knowledge_client_id IS NOT NULL;

CREATE INDEX idx_policy_knowledge_scope_topic
    ON policy_document (knowledge_client_id, marketplace_code, knowledge_topic, knowledge_project_id)
    WHERE knowledge_approval = 'APPROVED';

ALTER TABLE policy_chunk ALTER COLUMN embedding DROP NOT NULL;
