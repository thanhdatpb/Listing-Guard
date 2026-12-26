-- App checks alone have a listing owner. Shared public results keep their full lifetime.
ALTER TABLE workspace_listing_audit ADD COLUMN app_check_id uuid;
ALTER TABLE trademark_check ADD COLUMN app_listing_id uuid,
    ADD COLUMN omitted_information jsonb;
CREATE INDEX ix_trademark_check_listing ON trademark_check (client_id, app_listing_id, created_at DESC)
    WHERE app_listing_id IS NOT NULL;
