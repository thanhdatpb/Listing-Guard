-- Where each line read from a picture stands on it (ADR-123), for the numbered marks of "Kiểm thiết kế" and of the pictures of a listing. Additive: one nullable
-- column on two tables, [[left, top, right, bottom], ...] in pixels, one for each line of ocr_text in its order. A picture read before this has none and shows no
-- marks on its text until it is read again.
ALTER TABLE workspace_listing_asset
    ADD COLUMN ocr_boxes JSONB,
    ADD CONSTRAINT ck_workspace_listing_asset_ocr_boxes CHECK (ocr_boxes IS NULL OR jsonb_typeof(ocr_boxes) = 'array');
ALTER TABLE workspace_design_check
    ADD COLUMN ocr_boxes JSONB,
    ADD CONSTRAINT ck_workspace_design_check_ocr_boxes CHECK (ocr_boxes IS NULL OR jsonb_typeof(ocr_boxes) = 'array');
