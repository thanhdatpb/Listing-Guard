-- The text printed on the product, typed by the seller as in the approved design file (ADR-105). Additive.
-- Null means none. It is part of content_hash only when it is set, so no stored hash changes here.
ALTER TABLE workspace_listing ADD COLUMN design_text TEXT CONSTRAINT ck_workspace_listing_design_text CHECK (char_length(design_text) <= 2000);
ALTER TABLE workspace_listing_history ADD COLUMN design_text TEXT;
