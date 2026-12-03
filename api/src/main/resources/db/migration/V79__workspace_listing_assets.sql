-- The mock-up and design pictures of a stored listing (ADR-081 §1.4). Additive: one new table. The bytes are not in the database: a row names an object of
-- the asset store (a local folder; later object storage). Written only while listing-guard.workspace.assets.enabled is on. Prefixed workspace_ so
-- `workspace purge` and `workspace export` own it. A row never holds a file name of the person who uploaded the picture.
CREATE TABLE workspace_listing_asset (
    id          UUID         PRIMARY KEY,
    client_id   UUID         NOT NULL,
    listing_id  UUID         NOT NULL,
    kind        VARCHAR(8)   NOT NULL,
    storage     VARCHAR(8)   NOT NULL,
    object_key  VARCHAR(200) NOT NULL,
    sha256      VARCHAR(64)  NOT NULL,
    mime        VARCHAR(16)  NOT NULL,
    bytes       BIGINT       NOT NULL,
    width       INTEGER      NOT NULL,
    height      INTEGER      NOT NULL,
    position    INTEGER      NOT NULL,
    -- the reading of the text on the picture (ADR-082 §2); null until it was read
    ocr_status  VARCHAR(12),
    ocr_engine  VARCHAR(255),
    ocr_text    VARCHAR(10000),
    created_by  UUID         REFERENCES account (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    deleted_at  TIMESTAMPTZ,
    CONSTRAINT fk_workspace_listing_asset_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_listing_asset_kind CHECK (kind IN ('MOCKUP', 'DESIGN')),
    CONSTRAINT ck_workspace_listing_asset_storage CHECK (storage IN ('LOCAL', 'S3')),
    CONSTRAINT ck_workspace_listing_asset_mime CHECK (mime IN ('image/jpeg', 'image/png')),
    CONSTRAINT ck_workspace_listing_asset_size CHECK (bytes > 0 AND width > 0 AND height > 0 AND position >= 0),
    CONSTRAINT ck_workspace_listing_asset_ocr CHECK (ocr_status IS NULL OR ocr_status IN ('DONE', 'EMPTY', 'INCOMPLETE', 'FAILED'))
);
-- the pictures of a listing that are still there, and no picture twice
CREATE UNIQUE INDEX uq_workspace_listing_asset_picture ON workspace_listing_asset (client_id, listing_id, kind, sha256) WHERE deleted_at IS NULL;
CREATE INDEX ix_workspace_listing_asset_listing ON workspace_listing_asset (client_id, listing_id);
