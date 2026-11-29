-- Family SKU patterns, added variations, family export and unexported changes (ADR-070). Additive: no existing column changes meaning. Used only while
-- listing-guard.workspace.families.variations.enabled is true; with the flag off the two columns stay null, the table stays empty and nothing reads them.
-- Prefixed workspace_ so `workspace purge` and `workspace export` own them.

-- When a child was added to a family that already exists (the "add children" step of the family page), and when a child was stopped. Both are marks, not state: a
-- child is "new" while it was added and has not been exported yet (no exported_hash), and "stopped" while it was stopped after its last export. Nothing here holds
-- text of a listing. A stopped child is never deleted: the row, its history and its SKU stay.
ALTER TABLE workspace_listing ADD COLUMN added_at TIMESTAMPTZ;
ALTER TABLE workspace_listing ADD COLUMN discontinued_at TIMESTAMPTZ;

-- The screen "changes not exported yet" and the export of a family read the listings that were exported at least once, and the children added since: two partial
-- indexes keep those reads to those rows, which are a fraction of the table while most of it is draft.
CREATE INDEX ix_workspace_listing_exported ON workspace_listing (client_id, account_id, COALESCE(parent_sku, sku)) WHERE deleted_at IS NULL AND exported_hash IS NOT NULL;
CREATE INDEX ix_workspace_listing_added ON workspace_listing (client_id, account_id, COALESCE(parent_sku, sku)) WHERE deleted_at IS NULL AND added_at IS NOT NULL;

-- The number of the next set of a project, a brand and a month: the {SEQ:n} of the parent pattern. One row for each month a brand made a set in. It is read and written
-- under the lock of the row (SELECT ... FOR UPDATE after the row is made), so two people making a set at the same moment never get the same number; the SKU is
-- still checked against the account before it is written. Counts and ids only.
CREATE TABLE workspace_sku_counter (
    client_id  UUID         NOT NULL,
    project_id UUID         NOT NULL,
    brand_id   UUID         NOT NULL,
    period     CHAR(6)      NOT NULL,
    next_value INTEGER      NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, brand_id, period),
    CONSTRAINT fk_workspace_sku_counter_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_sku_counter_brand FOREIGN KEY (brand_id, project_id) REFERENCES workspace_brand (id, project_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_sku_counter_period CHECK (period ~ '^[0-9]{6}$'),
    CONSTRAINT ck_workspace_sku_counter_value CHECK (next_value >= 1)
);
CREATE INDEX ix_workspace_sku_counter_client ON workspace_sku_counter (client_id);

-- The history of a family now also says that children were added and that a child was stopped.
ALTER TABLE workspace_family_save DROP CONSTRAINT ck_workspace_family_save_kind;
ALTER TABLE workspace_family_save ADD CONSTRAINT ck_workspace_family_save_kind CHECK (kind IN ('SAVE', 'STATUS', 'OWNER', 'ADD', 'STOP'));
