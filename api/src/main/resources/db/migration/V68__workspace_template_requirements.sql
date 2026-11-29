-- Template requirements: the required columns and valid values an account's own template file states (ADR-071). Additive: no existing column changes meaning.
-- Used only while listing-guard.workspace.template-requirements.enabled is true; with the flag off these tables stay empty, nothing reads them, and the one new column
-- of workspace_listing_audit stays null. Prefixed workspace_ so `workspace purge` and `workspace export` own them. No table here holds the text of a listing: a row is
-- about a column of a template (its header as the file wrote it), a level word of the file, a list of valid values of the template, and the words of the person who
-- marked a column by hand.

-- One row for each template version that was read: how much of the file was understood, and the version of its requirements. The version goes up with every change
-- that can change a result (a new reading, a manual mark); it is part of the analysis version of the template's listings and decides whether the gate still trusts an audit.
CREATE TABLE workspace_template_requirement_set (
    template_id        UUID         PRIMARY KEY,
    client_id          UUID         NOT NULL,
    version            INTEGER      NOT NULL DEFAULT 1,
    -- READ: the file was read; NO_FILE: the template has no workbook (a text table, the built-in Etsy template); FAILED: the workbook could not be read
    status             VARCHAR(8)   NOT NULL,
    read_at            TIMESTAMPTZ  NOT NULL,
    definition_sheet   VARCHAR(255),
    valid_values_sheet VARCHAR(255),
    column_count       INTEGER      NOT NULL DEFAULT 0,
    with_level         INTEGER      NOT NULL DEFAULT 0,
    unmatched          INTEGER      NOT NULL DEFAULT 0,
    unknown            INTEGER      NOT NULL DEFAULT 0,
    with_list          INTEGER      NOT NULL DEFAULT 0,
    definition_names   INTEGER      NOT NULL DEFAULT 0,
    -- names the definition sheet lists that no column carries (a sample) and the lists the file declares that were not read (codes), both jsonb arrays of text
    unmatched_names    JSONB        NOT NULL DEFAULT '[]'::jsonb,
    unreadable_lists   JSONB        NOT NULL DEFAULT '[]'::jsonb,
    updated_at         TIMESTAMPTZ  NOT NULL,
    updated_by         UUID,
    CONSTRAINT fk_workspace_tpl_req_set_template FOREIGN KEY (template_id, client_id) REFERENCES workspace_template (id, client_id),
    CONSTRAINT ck_workspace_tpl_req_set_status CHECK (status IN ('READ', 'NO_FILE', 'FAILED')),
    CONSTRAINT ck_workspace_tpl_req_set_version CHECK (version >= 1)
);
CREATE INDEX ix_workspace_tpl_req_set_client ON workspace_template_requirement_set (client_id);

-- One row for each column of a template that has a level or a list of valid values (a column with neither has no row). `level` is the level now in force (null: the
-- file does not say); `file_level` and `raw_text` are what the file said, kept when a person marked the column by hand, so clearing the mark restores them.
CREATE TABLE workspace_template_requirement (
    template_id        UUID         NOT NULL,
    client_id          UUID         NOT NULL,
    column_key         TEXT         NOT NULL,
    column_index       INTEGER      NOT NULL,
    level              VARCHAR(12),
    source             VARCHAR(6)   NOT NULL,
    raw_text           VARCHAR(255),
    file_level         VARCHAR(12),
    matched_by         VARCHAR(5),
    definition_sheet   VARCHAR(255),
    applies_to_parent  BOOLEAN      NOT NULL DEFAULT FALSE,
    valid_values       JSONB,
    values_source      VARCHAR(12),
    values_sheet       VARCHAR(255),
    reason             VARCHAR(300),
    -- a mark carried from the template's previous version waits for a person to confirm it
    needs_confirm      BOOLEAN      NOT NULL DEFAULT FALSE,
    carried_from       INTEGER,
    updated_by         UUID,
    updated_at         TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (template_id, column_key),
    CONSTRAINT fk_workspace_tpl_req_set FOREIGN KEY (template_id) REFERENCES workspace_template_requirement_set (template_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_tpl_req_template FOREIGN KEY (template_id, client_id) REFERENCES workspace_template (id, client_id),
    CONSTRAINT ck_workspace_tpl_req_level CHECK (level IS NULL OR level IN ('REQUIRED', 'CONDITIONAL', 'RECOMMENDED', 'OPTIONAL', 'UNKNOWN')),
    CONSTRAINT ck_workspace_tpl_req_file_level CHECK (file_level IS NULL OR file_level IN ('REQUIRED', 'CONDITIONAL', 'RECOMMENDED', 'OPTIONAL', 'UNKNOWN')),
    CONSTRAINT ck_workspace_tpl_req_source CHECK (source IN ('READ', 'MANUAL')),
    CONSTRAINT ck_workspace_tpl_req_matched CHECK (matched_by IS NULL OR matched_by IN ('FIELD', 'LABEL')),
    CONSTRAINT ck_workspace_tpl_req_values_source CHECK (values_source IS NULL OR values_source IN ('VALIDATION', 'VALID_VALUES')),
    -- a manual mark always carries its reason
    CONSTRAINT ck_workspace_tpl_req_manual_reason CHECK (source = 'READ' OR (reason IS NOT NULL AND length(btrim(reason)) > 0))
);
CREATE INDEX ix_workspace_tpl_req_client ON workspace_template_requirement (client_id, template_id);

-- The history of the requirements of a template, append only: a reading, a manual mark and its clearing, a mark carried to a new version, its confirmation, and a mark
-- dropped because its column is no longer there. The reason is the words of the person.
CREATE TABLE workspace_template_requirement_event (
    id                  BIGSERIAL    PRIMARY KEY,
    client_id           UUID         NOT NULL,
    template_id         UUID         NOT NULL,
    column_key          TEXT,
    kind                VARCHAR(8)   NOT NULL,
    level_from          VARCHAR(12),
    level_to            VARCHAR(12),
    reason              VARCHAR(300),
    requirement_version INTEGER      NOT NULL,
    by_account          UUID,
    at                  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_workspace_tpl_req_event_template FOREIGN KEY (template_id, client_id) REFERENCES workspace_template (id, client_id),
    CONSTRAINT ck_workspace_tpl_req_event_kind CHECK (kind IN ('READ', 'MANUAL', 'CLEAR', 'CARRY', 'CONFIRM', 'DROP', 'PARENT'))
);
CREATE INDEX ix_workspace_tpl_req_event ON workspace_template_requirement_event (client_id, template_id, id DESC);

-- The version of the template's requirements that an audit applied (null when the template had none, or the flag was off). The gate trusts an audit only while it is the
-- current one, as it does for the version of a project's rule profile (ADR-067).
ALTER TABLE workspace_listing_audit ADD COLUMN template_requirements_version INTEGER;
