-- Portfolio and project dashboards (ADR-074). Additive: no column changes meaning and every stored row still passes every constraint. Written only while
-- listing-guard.workspace.dashboards.enabled is true; otherwise the new tables stay empty and unread and the new columns stay null.
-- Prefixed workspace_ so `workspace purge` and `workspace export` own the tables. Ids, codes, counts, marks and times only: no cell of a listing.

-- 1. The counts the boards read, one row for each seller account, day, metric, dimension and person. A gauge (how things stand) is written for the day it was
--    counted; a flow (what happened) is written on the day it happened, in the time zone of the dashboards. A set is an Amazon family or one Etsy listing.
--    owner_id is the person the count belongs to (the person responsible for the set, the sender of a review, the one who exported); all zeros for nobody.
CREATE TABLE workspace_dashboard_count (
    client_id  UUID         NOT NULL,
    project_id UUID         NOT NULL,
    account_id UUID         NOT NULL,
    day        DATE         NOT NULL,
    metric     VARCHAR(24)  NOT NULL,
    dim        VARCHAR(255) NOT NULL DEFAULT '',
    owner_id   UUID         NOT NULL,
    value      BIGINT       NOT NULL,
    PRIMARY KEY (account_id, day, metric, dim, owner_id),
    CONSTRAINT fk_workspace_dashboard_count_account FOREIGN KEY (account_id, client_id) REFERENCES workspace_account (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_dashboard_count_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_dashboard_count_value CHECK (value >= 0)
);
CREATE INDEX ix_workspace_dashboard_count_read ON workspace_dashboard_count (client_id, project_id, day);

-- 2. When the counts of an account were made, and the day its gauges are of.
CREATE TABLE workspace_dashboard_state (
    account_id   UUID        PRIMARY KEY,
    client_id    UUID        NOT NULL,
    project_id   UUID        NOT NULL,
    snapshot_day DATE        NOT NULL,
    computed_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_workspace_dashboard_state_account FOREIGN KEY (account_id, client_id) REFERENCES workspace_account (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_dashboard_state_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE
);
CREATE INDEX ix_workspace_dashboard_state_client ON workspace_dashboard_state (client_id);

-- 3. The groups of the work queue (ADR-073) of each project over time: a row is open while the queue has the group and is resolved when it no longer does, at the
--    time the counts were made again. The queue keeps no history of its own.
CREATE TABLE workspace_dashboard_group (
    id          BIGSERIAL    PRIMARY KEY,
    client_id   UUID         NOT NULL,
    project_id  UUID         NOT NULL,
    kind        VARCHAR(8)   NOT NULL,
    cause       VARCHAR(400) NOT NULL,
    tier        VARCHAR(20)  NOT NULL,
    opened_at   TIMESTAMPTZ  NOT NULL,
    resolved_at TIMESTAMPTZ,
    CONSTRAINT fk_workspace_dashboard_group_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX uq_workspace_dashboard_group_open ON workspace_dashboard_group (project_id, kind, cause) WHERE resolved_at IS NULL;
CREATE INDEX ix_workspace_dashboard_group_read ON workspace_dashboard_group (client_id, project_id, resolved_at);

-- 4. How many open groups touch each account, brand and seller of a project (a group counts once for each of them, so the rows do not add up to the project).
CREATE TABLE workspace_dashboard_breakdown (
    client_id  UUID       NOT NULL,
    project_id UUID       NOT NULL,
    scope      VARCHAR(8) NOT NULL,
    scope_id   UUID       NOT NULL,
    groups     INTEGER    NOT NULL,
    PRIMARY KEY (project_id, scope, scope_id),
    CONSTRAINT fk_workspace_dashboard_breakdown_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_dashboard_breakdown_scope CHECK (scope IN ('ACCOUNT', 'BRAND', 'SELLER'))
);
CREATE INDEX ix_workspace_dashboard_breakdown_client ON workspace_dashboard_breakdown (client_id);

-- 5. One row each time a mark became a new risk of a listing (a catalog or a watchlist changed), until the listing no longer has the mark (CLEAN), somebody opened
--    the block of the listing with a reason (OPENED) or the listing was removed (REMOVED). The findings of a listing are replaced at every audit, so the time
--    from the news to the answer can be measured only from this table.
CREATE TABLE workspace_dashboard_risk (
    id              BIGSERIAL    PRIMARY KEY,
    client_id       UUID         NOT NULL,
    project_id      UUID         NOT NULL,
    account_id      UUID         NOT NULL,
    listing_id      UUID         NOT NULL,
    mark_key        VARCHAR(300) NOT NULL,
    mark            VARCHAR(255),
    trigger_kind    VARCHAR(10)  NOT NULL,
    trigger_version VARCHAR(255) NOT NULL DEFAULT '',
    opened_at       TIMESTAMPTZ  NOT NULL,
    resolved_at     TIMESTAMPTZ,
    resolution      VARCHAR(8),
    CONSTRAINT uq_workspace_dashboard_risk UNIQUE (listing_id, mark_key, opened_at),
    CONSTRAINT fk_workspace_dashboard_risk_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_dashboard_risk_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_dashboard_risk_trigger CHECK (trigger_kind IN ('CATALOG', 'WATCHLIST')),
    CONSTRAINT ck_workspace_dashboard_risk_resolution CHECK ((resolved_at IS NULL) = (resolution IS NULL) AND (resolution IS NULL OR resolution IN ('CLEAN', 'OPENED', 'REMOVED')))
);
CREATE INDEX ix_workspace_dashboard_risk_read ON workspace_dashboard_risk (client_id, project_id, opened_at);
CREATE INDEX ix_workspace_dashboard_risk_account ON workspace_dashboard_risk (client_id, account_id) WHERE resolved_at IS NULL;

-- 6. What an export was, for the boards: how many sets it held and, for an export of families (ADR-070), whether it was whole sets or only what changed.
ALTER TABLE workspace_export_log ADD COLUMN set_count INTEGER;
ALTER TABLE workspace_export_log ADD COLUMN export_scope VARCHAR(10);
ALTER TABLE workspace_export_log ADD CONSTRAINT ck_workspace_export_set_count CHECK (set_count IS NULL OR set_count >= 0);

-- 7. The flows are counted again from these, an account at a time.
CREATE INDEX ix_workspace_review_account ON workspace_review (client_id, account_id, submitted_at);
