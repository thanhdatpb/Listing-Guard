-- Projects, brands and project roles (ADR-066). Additive: new tables, two nullable columns of workspace_account, and one widened check
-- (the console role OWNER). Nothing is read or written while listing-guard.workspace.projects.enabled is false, and no row exists until
-- the flag is turned on once (the first start with the flag creates the project "Mặc định" and moves the accounts into it).
--
-- Tenant scope is in the schema as in V57: every child points to its parent through (id, client_id), so a row of one client cannot
-- reference a project, brand or seller account of another.

-- The console role OWNER (the CCO of the client: every project, and what a project LEAD does in each). ADMIN keeps its meaning (system
-- configuration); the flag decides whether OWNER has any effect.
ALTER TABLE account DROP CONSTRAINT ck_account_role;
ALTER TABLE account ADD CONSTRAINT ck_account_role CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER'));

-- A project of a client (Happy, Creative, Global, Pilot Website ...): the unit that people are assigned to and whose listings they see.
CREATE TABLE workspace_project (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id   UUID         NOT NULL REFERENCES client (id),
    name        VARCHAR(120) NOT NULL,
    code        VARCHAR(16)  NOT NULL,
    description VARCHAR(500),
    enabled     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_workspace_project_client UNIQUE (id, client_id),
    CONSTRAINT ck_workspace_project_code CHECK (code ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,15}$')
);
CREATE UNIQUE INDEX uq_workspace_project_name ON workspace_project (client_id, lower(name));
CREATE UNIQUE INDEX uq_workspace_project_code ON workspace_project (client_id, lower(code));

-- Typed key-value settings of a project: later changes add keys, never columns (export.permission, review.self-approve ...). The value is
-- text; value_type says how to read it, and the application checks the key against its list of known settings.
CREATE TABLE workspace_project_setting (
    client_id    UUID         NOT NULL,
    project_id   UUID         NOT NULL,
    setting_key  VARCHAR(64)  NOT NULL,
    value_type   VARCHAR(8)   NOT NULL,
    setting_value VARCHAR(500) NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by   UUID         REFERENCES account (id) ON DELETE SET NULL,
    PRIMARY KEY (project_id, setting_key),
    CONSTRAINT fk_workspace_project_setting_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_project_setting_type CHECK (value_type IN ('STRING', 'BOOLEAN', 'INTEGER', 'ENUM'))
);

-- A brand of a project. The short code is what the SKU template of a later change prints; both name and code are unique in the project
-- ignoring case.
CREATE TABLE workspace_brand (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id  UUID         NOT NULL,
    project_id UUID         NOT NULL,
    name       VARCHAR(120) NOT NULL,
    code       VARCHAR(16)  NOT NULL,
    enabled    BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_workspace_brand_client UNIQUE (id, client_id),
    CONSTRAINT uq_workspace_brand_project UNIQUE (id, project_id),
    CONSTRAINT fk_workspace_brand_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_brand_code CHECK (code ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,15}$')
);
CREATE UNIQUE INDEX uq_workspace_brand_name ON workspace_brand (project_id, lower(name));
CREATE UNIQUE INDEX uq_workspace_brand_code ON workspace_brand (project_id, lower(code));

-- Who works in a project and as what. One person may be in several projects with a different role in each.
CREATE TABLE workspace_project_member (
    client_id   UUID         NOT NULL,
    project_id  UUID         NOT NULL,
    account_id  UUID         NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    role        VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_by  UUID         REFERENCES account (id) ON DELETE SET NULL,
    PRIMARY KEY (project_id, account_id),
    CONSTRAINT fk_workspace_project_member_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_project_member_role CHECK (role IN ('SELLER', 'REVIEWER', 'LEAD'))
);
CREATE INDEX ix_workspace_project_member_account ON workspace_project_member (account_id);

-- The seller account belongs to one project and, for Amazon, has exactly one brand of that project (the application requires it once the
-- flag is on; accounts that have none are listed for the lead to assign). The composite keys make a brand of another project, or of
-- another client, impossible. The old free-text column brand stays as it was.
ALTER TABLE workspace_account ADD COLUMN project_id UUID;
ALTER TABLE workspace_account ADD COLUMN brand_id UUID;
ALTER TABLE workspace_account ADD CONSTRAINT fk_workspace_account_project FOREIGN KEY (project_id, client_id)
    REFERENCES workspace_project (id, client_id);
ALTER TABLE workspace_account ADD CONSTRAINT fk_workspace_account_brand FOREIGN KEY (brand_id, project_id)
    REFERENCES workspace_brand (id, project_id);
CREATE INDEX ix_workspace_account_project ON workspace_account (client_id, project_id);
CREATE INDEX ix_workspace_account_brand ON workspace_account (brand_id) WHERE brand_id IS NOT NULL;

-- The watchlist of one project, on top of the client's own (ADR-031): the same shape as trademark_watchlist and its entries, keyed by the
-- project. A scan of a project's listing uses the union; changing this list changes the analysis context of that project's accounts only.
CREATE TABLE workspace_project_watchlist (
    client_id  UUID         NOT NULL,
    project_id UUID         PRIMARY KEY,
    revision   BIGINT       NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    updated_by VARCHAR(80)  NOT NULL,
    CONSTRAINT fk_workspace_project_watchlist_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_project_watchlist_revision CHECK (revision > 0)
);

CREATE TABLE workspace_project_watchlist_entry (
    id            UUID         PRIMARY KEY,
    client_id     UUID         NOT NULL,
    project_id    UUID         NOT NULL REFERENCES workspace_project_watchlist (project_id) ON DELETE CASCADE,
    position      INTEGER      NOT NULL,
    mark          VARCHAR(400) NOT NULL,
    aliases       TEXT[]       NOT NULL DEFAULT '{}',
    nice_classes  INTEGER[]    NOT NULL DEFAULT '{}',
    serial_number VARCHAR(8),
    note          TEXT,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    added_by      VARCHAR(80)  NOT NULL,
    added_at      TIMESTAMPTZ  NOT NULL,
    updated_by    VARCHAR(80)  NOT NULL,
    updated_at    TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_workspace_project_watchlist_entry_position CHECK (position >= 0),
    CONSTRAINT ck_workspace_project_watchlist_entry_serial CHECK (serial_number IS NULL OR serial_number ~ '^[0-9]{8}$'),
    CONSTRAINT uq_workspace_project_watchlist_entry_position UNIQUE (project_id, position)
);

-- The project each person last chose in the console (the switcher), kept per person.
CREATE TABLE workspace_project_pref (
    client_id  UUID         NOT NULL,
    account_id UUID         PRIMARY KEY REFERENCES account (id) ON DELETE CASCADE,
    project_id UUID,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_workspace_project_pref_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id)
);

-- Moving every listing of one person to another: one row per move, for the OWNER's history. Only counts and ids, never a listing's text.
CREATE TABLE workspace_listing_transfer (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id     UUID         NOT NULL,
    project_id    UUID         NOT NULL,
    from_account  UUID         REFERENCES account (id) ON DELETE SET NULL,
    to_account    UUID         REFERENCES account (id) ON DELETE SET NULL,
    moved_by      UUID         REFERENCES account (id) ON DELETE SET NULL,
    listings      INTEGER      NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_workspace_listing_transfer_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_listing_transfer_count CHECK (listings >= 0)
);
CREATE INDEX ix_workspace_listing_transfer_project ON workspace_listing_transfer (client_id, project_id, created_at DESC);
