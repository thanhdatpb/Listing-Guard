-- Disclosure of AI-generated people in images. contains_ai_person is what the uploader declared (NULL = not declared); the other three are what the file's own
-- metadata said, read from its bytes (NULL = a row from before this migration, not read yet). Nothing is judged from pixels.
ALTER TABLE workspace_listing_asset
    ADD COLUMN contains_ai_person BOOLEAN,
    ADD COLUMN ai_tag_present     BOOLEAN,
    ADD COLUMN ai_source_type     VARCHAR(64),
    ADD COLUMN ai_c2pa            BOOLEAN;

ALTER TABLE image_check_item
    ADD COLUMN contains_ai_person BOOLEAN,
    ADD COLUMN ai_tag_present     BOOLEAN,
    ADD COLUMN ai_source_type     VARCHAR(64),
    ADD COLUMN ai_c2pa            BOOLEAN;
