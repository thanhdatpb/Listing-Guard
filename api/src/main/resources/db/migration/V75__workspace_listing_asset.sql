-- Mockup and design images of a listing (ADR-081 §1.4). Additive: one new table, no existing column changes. Written only while
-- listing-guard.workspace.assets.enabled is true; while it is false the table stays empty and nothing reads it, so going back needs no reverse migration.
-- Prefixed workspace_ so `workspace purge` and `workspace export` own it. The row holds no file name and no listing text: the bytes are in the AssetStore
-- under object_key, which is made by the server (<client_id>/<listing_id>/<id>), never from what the person sent.
CREATE TABLE workspace_listing_asset (
    id          UUID         PRIMARY KEY,
    client_id   UUID         NOT NULL,
    listing_id  UUID         NOT NULL,
    kind        VARCHAR(8)   NOT NULL,
    storage     VARCHAR(8)   NOT NULL,
    object_key  VARCHAR(200) NOT NULL,
    sha256      CHAR(64)     NOT NULL,
    mime        VARCHAR(16)  NOT NULL,
    bytes       BIGINT       NOT NULL,
    width       INTEGER      NOT NULL,
    height      INTEGER      NOT NULL,
    position    INTEGER      NOT NULL,
    -- the reading of the text on the image (ADR-081 §1.3, ADR-082): not written by this migration's code, so a new row is NONE with no engine and no text
    ocr_status  VARCHAR(16)  NOT NULL DEFAULT 'NONE',
    ocr_engine  VARCHAR(64),
    ocr_text    TEXT,
    created_by  UUID         REFERENCES account (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    -- set when the image is removed; the object is deleted then and ocr_text is emptied, the row stays as the record that it existed
    deleted_at  TIMESTAMPTZ,
    CONSTRAINT fk_workspace_listing_asset_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_listing_asset_kind CHECK (kind IN ('MOCKUP', 'DESIGN')),
    CONSTRAINT ck_workspace_listing_asset_storage CHECK (storage IN ('LOCAL', 'S3')),
    CONSTRAINT ck_workspace_listing_asset_mime CHECK (mime IN ('image/png', 'image/jpeg', 'image/webp')),
    CONSTRAINT ck_workspace_listing_asset_size CHECK (bytes > 0 AND width > 0 AND height > 0 AND position >= 0)
);

CREATE INDEX ix_workspace_listing_asset_listing ON workspace_listing_asset (client_id, listing_id, position) WHERE deleted_at IS NULL;
