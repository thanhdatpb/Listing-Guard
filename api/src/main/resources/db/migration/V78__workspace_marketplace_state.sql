ALTER TABLE workspace_listing
    ADD COLUMN marketplace_item_id TEXT,
    ADD COLUMN store_account_name TEXT,
    ADD COLUMN live_status TEXT,
    ADD COLUMN live_status_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_workspace_listing_live_status CHECK (live_status IN ('DRAFT', 'EXPORTED', 'LIVE', 'SUPPRESSED'));
