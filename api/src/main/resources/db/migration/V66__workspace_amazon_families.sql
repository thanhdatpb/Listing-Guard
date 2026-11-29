-- Amazon product families (ADR-069). Additive: no existing column is changed. Used only while listing-guard.workspace.families.enabled is true; with the flag
-- off the three objects below stay empty and unread. Prefixed workspace_ so `workspace purge` and `workspace export` own them.
--
-- A family is not a table. It is the parent row of an Amazon account and the listings that name its SKU as parent_sku: the status and the person responsible of
-- the family are the ones of the parent row (one source of truth), and a change of either is written to every member in one transaction. What this migration adds
-- is only what a family needs to be remembered by: the saves of the family, the id that ties the history rows of one save together, and what a person chose to see.

-- One row for each time a family was saved or its status or person responsible was changed as a whole. The parent SKU (not the parent's id) says which family it
-- is, so the saves of a family whose parent was deleted and made again stay with the family; root_listing_id is the parent row (or, for a family whose parent is
-- missing, its first child) and is what the row hangs on. Counts and ids only, never a cell of a listing.
CREATE TABLE workspace_family_save (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id       UUID         NOT NULL,
    account_id      UUID         NOT NULL,
    parent_sku      VARCHAR(255) NOT NULL,
    root_listing_id UUID         NOT NULL,
    kind            VARCHAR(8)   NOT NULL,
    detail          VARCHAR(32),
    saved_by        UUID         REFERENCES account (id) ON DELETE SET NULL,
    saved_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    changed         INTEGER      NOT NULL DEFAULT 0,
    unchanged       INTEGER      NOT NULL DEFAULT 0,
    CONSTRAINT uq_workspace_family_save_client UNIQUE (id, client_id),
    CONSTRAINT fk_workspace_family_save_account FOREIGN KEY (account_id, client_id) REFERENCES workspace_account (id, client_id),
    CONSTRAINT fk_workspace_family_save_root FOREIGN KEY (root_listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_family_save_kind CHECK (kind IN ('SAVE', 'STATUS', 'OWNER')),
    CONSTRAINT ck_workspace_family_save_counts CHECK (changed >= 0 AND unchanged >= 0)
);
CREATE INDEX ix_workspace_family_save_family ON workspace_family_save (client_id, account_id, parent_sku, saved_at DESC);

-- The history entry of a listing says which family save it belongs to, so the history of a family can show a save as one thing and each child's own difference.
-- The history of a listing is still the history of that listing: it is trimmed to its newest entries (history-keep), so the entry of an old save may be gone.
ALTER TABLE workspace_listing_history ADD COLUMN family_save_id UUID;
ALTER TABLE workspace_listing_history ADD CONSTRAINT fk_workspace_history_family_save
    FOREIGN KEY (family_save_id, client_id) REFERENCES workspace_family_save (id, client_id) ON DELETE SET NULL (family_save_id);
CREATE INDEX ix_workspace_history_family_save ON workspace_listing_history (client_id, family_save_id) WHERE family_save_id IS NOT NULL;

-- What a person chose to see in the console, kept per person: whether the list shows a row for each family or for each listing ("families.view"), and the columns
-- they added to the grid of a family for a template ("families.columns.<template id>"). A value is a short word or a comma-separated list of column keys.
CREATE TABLE workspace_family_pref (
    client_id  UUID         NOT NULL,
    account_id UUID         NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    pref_key   VARCHAR(80)  NOT NULL,
    pref_value VARCHAR(2000) NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, pref_key),
    CONSTRAINT ck_workspace_family_pref_key CHECK (pref_key LIKE 'families.%')
);
CREATE INDEX ix_workspace_family_pref_client ON workspace_family_pref (client_id);
