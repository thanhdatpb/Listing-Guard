-- Text on the pictures of a listing, counted in its check (ADR-104). Additive.
-- readings_hash says what the pictures of a listing are and what was read on them (id, bytes, status and text, in order); null for a listing without a picture.
-- The audit keeps the hash it was made with: one that differs from the listing's is not current, like an audit of older text.
ALTER TABLE workspace_listing ADD COLUMN readings_hash CHAR(64);
ALTER TABLE workspace_listing_audit ADD COLUMN readings_hash CHAR(64);
-- the picture a finding of the field image_ocr is about; null for every other finding
ALTER TABLE workspace_listing_finding ADD COLUMN asset_id UUID;
-- the pictures that nobody has read yet, oldest first
CREATE INDEX ix_workspace_listing_asset_unread ON workspace_listing_asset (created_at, id) WHERE deleted_at IS NULL AND ocr_status IS NULL;
-- the listings that already have pictures: their stored audits did not look at them
UPDATE workspace_listing l SET readings_hash = (SELECT encode(sha256(convert_to(string_agg(a.id::text || ' ' || a.sha256 || ' ' || COALESCE(a.ocr_status, '-') || ' '
        || encode(sha256(convert_to(COALESCE(a.ocr_text, ''), 'UTF8')), 'hex'), ',' ORDER BY a.position, a.id), 'UTF8')), 'hex')
    FROM workspace_listing_asset a WHERE a.client_id = l.client_id AND a.listing_id = l.id AND a.deleted_at IS NULL)
WHERE EXISTS (SELECT 1 FROM workspace_listing_asset a WHERE a.client_id = l.client_id AND a.listing_id = l.id AND a.deleted_at IS NULL);
