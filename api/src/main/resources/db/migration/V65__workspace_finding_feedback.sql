-- Feedback on the findings of the listing workspace (ADR-068 §5). Additive: one new table, nothing else changes.
--
-- finding_verdict (V37) addresses a finding by the id of a retained check result, which a workspace finding does not have: the audit of a listing
-- (V58) is replaced at every audit. A workspace finding is addressed by the listing, the hash of the content that was audited, the pack, the rule
-- and the finding's position in that audit. No text of the listing is stored: only the address, what was copied of the finding when the verdict
-- was given, the verdict and the reviewer's own note. The listing is the parent: a deleted listing and `workspace purge` remove its verdicts.
CREATE TABLE workspace_finding_verdict (
    id                BIGSERIAL    PRIMARY KEY,
    client_id         UUID         NOT NULL,
    listing_id        UUID         NOT NULL,
    account_id        UUID         NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    input_hash        CHAR(64)     NOT NULL,
    finding_position  INTEGER      NOT NULL,
    pack_id           VARCHAR(32)  NOT NULL,
    rule_id           VARCHAR(64)  NOT NULL,
    marketplace       VARCHAR(16)  NOT NULL,
    source            VARCHAR(12)  NOT NULL,
    finding_level     VARCHAR(8)   NOT NULL,
    analysis_version  CHAR(64)     NOT NULL,
    verdict           VARCHAR(16)  NOT NULL,
    note              TEXT,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_workspace_finding_verdict_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_finding_verdict_pack CHECK (pack_id IN ('listing-rules', 'trademark-risk', 'clone-leftover')),
    CONSTRAINT ck_workspace_finding_verdict_source CHECK (source IN ('RULE', 'CATALOG', 'CONTEXT', 'WATCHLIST')),
    CONSTRAINT ck_workspace_finding_verdict_level CHECK (finding_level IN ('error', 'warning', 'info', 'high', 'medium')),
    CONSTRAINT ck_workspace_finding_verdict_verdict CHECK (verdict IN ('CORRECT', 'FALSE_POSITIVE', 'NOT_USEFUL')),
    CONSTRAINT ck_workspace_finding_verdict_note CHECK (note IS NULL OR char_length(note) BETWEEN 1 AND 280),
    CONSTRAINT ck_workspace_finding_verdict_position CHECK (finding_position >= 0),
    CONSTRAINT ck_workspace_finding_verdict_time CHECK (updated_at >= created_at)
);

-- One verdict per reviewer per finding; a second answer updates the row (INSERT ... ON CONFLICT ... DO UPDATE).
CREATE UNIQUE INDEX uq_workspace_finding_verdict
    ON workspace_finding_verdict (client_id, listing_id, input_hash, pack_id, rule_id, finding_position, account_id);

-- The page of a listing reads the verdicts of one reviewer on one listing; the rule profile page counts a project's verdicts by time.
CREATE INDEX ix_workspace_finding_verdict_reviewer ON workspace_finding_verdict (client_id, account_id, listing_id);
CREATE INDEX ix_workspace_finding_verdict_updated ON workspace_finding_verdict (client_id, updated_at);
