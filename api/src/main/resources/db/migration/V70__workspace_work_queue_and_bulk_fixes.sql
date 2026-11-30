-- Risk-ordered work queue, impact preview and verified bulk fixes (ADR-073). Additive: no column changes meaning and every stored row still passes every
-- constraint. Written only while listing-guard.workspace.queue.enabled is true; otherwise the new columns stay null and the new tables stay empty and unread.
-- Prefixed workspace_ so `workspace purge` and `workspace export` own the tables. No column holds a cell of a listing.

-- 1. When a finding first appeared on its listing, carried from one audit to the next while the finding is the same (ADR-073 §3: the age of a group of work).
ALTER TABLE workspace_listing_finding ADD COLUMN first_seen_at TIMESTAMPTZ;

-- 2. How many "false positive" verdicts the rule had, counted as the page of the rule profile counts them, when a person changed its level (ADR-073 §8).
ALTER TABLE workspace_rule_event ADD COLUMN false_positives INTEGER;
ALTER TABLE workspace_rule_event ADD CONSTRAINT ck_workspace_rule_event_false_positives CHECK (false_positives IS NULL OR false_positives >= 0);

-- 3. One row for each bulk fix a person applied: who, when, which operation and what it came to. find_text and replace_text are the words the person typed
--    into the operation (a phrase to replace or remove, or the value to fill in); they are shown on the page of the run and never written to a log.
CREATE TABLE workspace_bulk_run (
    id            UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id     UUID          NOT NULL,
    project_id    UUID          NOT NULL,
    operation     VARCHAR(16)   NOT NULL,
    find_text     VARCHAR(300),
    replace_text  VARCHAR(2000),
    whole_word    BOOLEAN       NOT NULL DEFAULT TRUE,
    ignore_case   BOOLEAN       NOT NULL DEFAULT TRUE,
    column_name   VARCHAR(255),
    rule_id       VARCHAR(64),
    group_key     VARCHAR(255),
    created_by    UUID          REFERENCES account (id) ON DELETE SET NULL,
    created_at    TIMESTAMPTZ   NOT NULL,
    undo_until    TIMESTAMPTZ   NOT NULL,
    status        VARCHAR(8)    NOT NULL DEFAULT 'APPLIED',
    sets_changed  INTEGER       NOT NULL DEFAULT 0,
    rows_changed  INTEGER       NOT NULL DEFAULT 0,
    rows_clean    INTEGER       NOT NULL DEFAULT 0,
    rows_findings INTEGER       NOT NULL DEFAULT 0,
    rows_skipped  INTEGER       NOT NULL DEFAULT 0,
    undone_at     TIMESTAMPTZ,
    undone_by     UUID          REFERENCES account (id) ON DELETE SET NULL,
    rows_restored INTEGER       NOT NULL DEFAULT 0,
    CONSTRAINT uq_workspace_bulk_run_client UNIQUE (id, client_id),
    CONSTRAINT fk_workspace_bulk_run_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_bulk_run_operation CHECK (operation IN ('REPLACE', 'DELETE', 'FILL', 'SUGGESTION')),
    CONSTRAINT ck_workspace_bulk_run_status CHECK (status IN ('APPLIED', 'UNDONE')),
    CONSTRAINT ck_workspace_bulk_run_counts CHECK (sets_changed >= 0 AND rows_changed >= 0 AND rows_clean >= 0 AND rows_findings >= 0
        AND rows_skipped >= 0 AND rows_restored >= 0)
);
CREATE INDEX ix_workspace_bulk_run_project ON workspace_bulk_run (client_id, project_id, created_at DESC);

-- One row for each listing a run tried to write: what it did, the version before it and the content it wrote (so an undo only restores a listing nobody
-- changed since), what the test of the new text said, and what an undo did. Ids, codes, counts and a hash only.
CREATE TABLE workspace_bulk_run_row (
    client_id       UUID        NOT NULL,
    run_id          UUID        NOT NULL,
    listing_id      UUID        NOT NULL,
    root_listing_id UUID        NOT NULL,
    outcome         VARCHAR(8)  NOT NULL,
    skip_reason     VARCHAR(16),
    before_version  BIGINT,
    after_hash      CHAR(64),
    result          VARCHAR(12),
    errors          INTEGER     NOT NULL DEFAULT 0,
    warnings        INTEGER     NOT NULL DEFAULT 0,
    new_findings    INTEGER     NOT NULL DEFAULT 0,
    undo_outcome    VARCHAR(12),
    PRIMARY KEY (run_id, listing_id),
    CONSTRAINT fk_workspace_bulk_row_run FOREIGN KEY (run_id, client_id) REFERENCES workspace_bulk_run (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_bulk_row_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_bulk_row_outcome CHECK (outcome IN ('CHANGED', 'SKIPPED')),
    CONSTRAINT ck_workspace_bulk_row_skip CHECK ((outcome = 'SKIPPED') = (skip_reason IS NOT NULL)),
    CONSTRAINT ck_workspace_bulk_row_changed CHECK (outcome = 'SKIPPED' OR (before_version IS NOT NULL AND after_hash IS NOT NULL)),
    CONSTRAINT ck_workspace_bulk_row_undo CHECK (undo_outcome IS NULL OR undo_outcome IN ('RESTORED', 'EDITED', 'FORBIDDEN', 'GONE', 'NO_VERSION'))
);
CREATE INDEX ix_workspace_bulk_row_listing ON workspace_bulk_run_row (client_id, listing_id);

-- 4. The history of a listing says which run wrote it, and a family's own history gets one save of kind BULK (UNDO for its undo) that points at the run.
ALTER TABLE workspace_listing_history ADD COLUMN bulk_run_id UUID;
ALTER TABLE workspace_listing_history ADD CONSTRAINT fk_workspace_history_bulk_run
    FOREIGN KEY (bulk_run_id, client_id) REFERENCES workspace_bulk_run (id, client_id) ON DELETE SET NULL (bulk_run_id);
CREATE INDEX ix_workspace_history_bulk_run ON workspace_listing_history (client_id, bulk_run_id) WHERE bulk_run_id IS NOT NULL;
ALTER TABLE workspace_family_save ADD COLUMN bulk_run_id UUID;
ALTER TABLE workspace_family_save ADD CONSTRAINT fk_workspace_family_save_bulk_run
    FOREIGN KEY (bulk_run_id, client_id) REFERENCES workspace_bulk_run (id, client_id) ON DELETE SET NULL (bulk_run_id);
ALTER TABLE workspace_family_save DROP CONSTRAINT ck_workspace_family_save_kind;
ALTER TABLE workspace_family_save ADD CONSTRAINT ck_workspace_family_save_kind CHECK (kind IN ('SAVE', 'STATUS', 'OWNER', 'ADD', 'STOP', 'BULK', 'UNDO'));

-- 5. Where the Console opens for a person who sells in a project: the queue (the default, no row) or the home page.
CREATE TABLE workspace_queue_pref (
    account_id UUID        PRIMARY KEY REFERENCES account (id) ON DELETE CASCADE,
    client_id  UUID        NOT NULL REFERENCES client (id),
    start_page VARCHAR(8)  NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_workspace_queue_pref_page CHECK (start_page IN ('QUEUE', 'HOME'))
);
CREATE INDEX ix_workspace_queue_pref_client ON workspace_queue_pref (client_id);

-- 6. The queue reads the rows of the sets that are not drafts (ADR-073 §10).
CREATE INDEX ix_workspace_listing_not_draft ON workspace_listing (client_id, account_id) WHERE deleted_at IS NULL AND status <> 'DRAFT';
-- and when its newest result was made, an account at a time.
CREATE INDEX ix_workspace_listing_audit_recent ON workspace_listing_audit (client_id, account_id, audited_at);
