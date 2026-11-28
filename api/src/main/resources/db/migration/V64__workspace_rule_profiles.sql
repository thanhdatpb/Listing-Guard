-- Project rule profiles (ADR-067). Additive: new tables, one nullable column of workspace_listing_audit and one widened check (the finding level 'info').
-- Nothing is read or written while listing-guard.workspace.rule-profiles.enabled is false, and no row exists until the flag is turned on once
-- (the first start with the flag seeds a profile for each project; a new project is seeded when it is created).
--
-- Tenant scope is in the schema as in V57 and V63: every child points to its project through (project_id, client_id), so a row of one client cannot
-- reference a project of another. No table holds the text of a listing: a reason is the words of the person who changed a level.

-- One profile per project: its version moves by one with every change (a level, an allowlist entry, a copy). The analysis key of the
-- project's accounts holds it, so changing it audits that project's listings again and no other project's.
CREATE TABLE workspace_rule_profile (
    project_id UUID        PRIMARY KEY,
    client_id  UUID        NOT NULL,
    version    INTEGER     NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID        REFERENCES account (id) ON DELETE SET NULL,
    CONSTRAINT uq_workspace_rule_profile_client UNIQUE (project_id, client_id),
    CONSTRAINT fk_workspace_rule_profile_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_rule_profile_version CHECK (version >= 1)
);
CREATE INDEX ix_workspace_rule_profile_client ON workspace_rule_profile (client_id);

-- The effective level of a rule in a project. rule_key is pack:marketplace:ruleId (listing-rules:AMAZON:title_length). A project is seeded with
-- one row for each rule of the catalog at its default level; reason is null for a default and the person's words after a change.
CREATE TABLE workspace_rule_level (
    project_id UUID         NOT NULL,
    client_id  UUID         NOT NULL,
    rule_key   VARCHAR(160) NOT NULL,
    level      VARCHAR(8)   NOT NULL,
    reason     VARCHAR(300),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by UUID         REFERENCES account (id) ON DELETE SET NULL,
    PRIMARY KEY (project_id, rule_key),
    CONSTRAINT fk_workspace_rule_level_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_rule_level_level CHECK (level IN ('OFF', 'INFO', 'WARNING', 'ERROR'))
);
CREATE INDEX ix_workspace_rule_level_client ON workspace_rule_level (client_id);

-- A trademark mark that one project does not want reported (a catalog mark; never a watchlist entry). The reason is required; a removed entry
-- stays, with who removed it and when, so the history can be read.
CREATE TABLE workspace_rule_allow (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id UUID         NOT NULL,
    client_id  UUID         NOT NULL,
    mark_norm  VARCHAR(255) NOT NULL,
    mark_label VARCHAR(255) NOT NULL,
    reason     VARCHAR(300) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by UUID         REFERENCES account (id) ON DELETE SET NULL,
    removed_at TIMESTAMPTZ,
    removed_by UUID         REFERENCES account (id) ON DELETE SET NULL,
    CONSTRAINT fk_workspace_rule_allow_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_rule_allow_reason CHECK (char_length(btrim(reason)) > 0)
);
CREATE UNIQUE INDEX uq_workspace_rule_allow_active ON workspace_rule_allow (project_id, mark_norm) WHERE removed_at IS NULL;
CREATE INDEX ix_workspace_rule_allow_client ON workspace_rule_allow (client_id, project_id);

-- The history, append only: what changed, from what to what, why, by whom and the profile version it made.
CREATE TABLE workspace_rule_event (
    id              BIGSERIAL    PRIMARY KEY,
    project_id      UUID         NOT NULL,
    client_id       UUID         NOT NULL,
    kind            VARCHAR(12)  NOT NULL,
    rule_key        VARCHAR(160),
    mark_label      VARCHAR(255),
    from_level      VARCHAR(8),
    to_level        VARCHAR(8),
    reason          VARCHAR(300),
    profile_version INTEGER      NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by      UUID         REFERENCES account (id) ON DELETE SET NULL,
    CONSTRAINT fk_workspace_rule_event_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_rule_event_kind CHECK (kind IN ('SEED', 'LEVEL', 'ALLOW_ADD', 'ALLOW_REMOVE', 'COPY')),
    CONSTRAINT ck_workspace_rule_event_from CHECK (from_level IS NULL OR from_level IN ('OFF', 'INFO', 'WARNING', 'ERROR')),
    CONSTRAINT ck_workspace_rule_event_to CHECK (to_level IS NULL OR to_level IN ('OFF', 'INFO', 'WARNING', 'ERROR'))
);
CREATE INDEX ix_workspace_rule_event_project ON workspace_rule_event (client_id, project_id, id DESC);

-- The version of the project's profile that an audit applied (null: the audit was made without profiles). The gate holds a listing back
-- while this differs from the project's current version: it never decides on levels the project no longer has.
ALTER TABLE workspace_listing_audit ADD COLUMN rule_profile_version INTEGER;

-- An INFO finding is shown in the table of findings and never counts, marks or blocks.
ALTER TABLE workspace_listing_finding DROP CONSTRAINT ck_workspace_listing_finding_level;
ALTER TABLE workspace_listing_finding ADD CONSTRAINT ck_workspace_listing_finding_level CHECK (level IN ('error', 'warning', 'high', 'medium', 'info'));
