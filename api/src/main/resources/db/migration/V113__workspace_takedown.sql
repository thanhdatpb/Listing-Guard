-- Designs and listings a marketplace took down, and the likeness of pictures (ADR-119). Additive: three new tables, one constraint and one index on tables that
-- exist. Nothing is read or written while listing-guard.workspace.takedowns.enabled is false.

ALTER TABLE workspace_design_check ADD CONSTRAINT uq_workspace_design_check_client UNIQUE (id, client_id);

-- "Đã bị gỡ": what a lead says happened to one listing or one design check. Appended, never changed: a mistake is taken back by a new row that names the first
-- in undoes. No notice is kept, only the reason and a short note. told_at is not part of what was said: the job sets it once, when it has asked for a new audit
-- of the listings with a picture like it.
CREATE TABLE workspace_takedown (
    id              UUID         NOT NULL,
    client_id       UUID         NOT NULL,
    listing_id      UUID,
    design_check_id UUID,
    -- null in the three columns of a row that takes another one back
    reason          VARCHAR(12),
    taken_down_on   DATE,
    marketplace     VARCHAR(8),
    note            VARCHAR(300),
    undoes          UUID,
    recorded_by     UUID         REFERENCES account (id) ON DELETE SET NULL,
    recorded_at     TIMESTAMPTZ  NOT NULL,
    told_at         TIMESTAMPTZ,
    CONSTRAINT pk_workspace_takedown PRIMARY KEY (id),
    CONSTRAINT uq_workspace_takedown_client UNIQUE (id, client_id),
    -- taken back once
    CONSTRAINT uq_workspace_takedown_undoes UNIQUE (undoes),
    CONSTRAINT fk_workspace_takedown_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id),
    CONSTRAINT fk_workspace_takedown_design FOREIGN KEY (design_check_id, client_id) REFERENCES workspace_design_check (id, client_id),
    CONSTRAINT fk_workspace_takedown_undoes FOREIGN KEY (undoes, client_id) REFERENCES workspace_takedown (id, client_id),
    CONSTRAINT ck_workspace_takedown_subject CHECK (num_nonnulls(listing_id, design_check_id) = 1),
    CONSTRAINT ck_workspace_takedown_reason CHECK (reason IN ('TRADEMARK', 'COPYRIGHT', 'LIKENESS', 'OTHER')),
    CONSTRAINT ck_workspace_takedown_marketplace CHECK (marketplace IN ('AMAZON', 'ETSY')),
    CONSTRAINT ck_workspace_takedown_row CHECK (CASE WHEN undoes IS NULL THEN num_nulls(reason, taken_down_on, marketplace) = 0
                                                     ELSE num_nonnulls(reason, taken_down_on, marketplace, note) = 0 END)
);
CREATE INDEX ix_workspace_takedown_listing ON workspace_takedown (client_id, listing_id) WHERE listing_id IS NOT NULL;
CREATE INDEX ix_workspace_takedown_design ON workspace_takedown (client_id, design_check_id) WHERE design_check_id IS NOT NULL;
CREATE INDEX ix_workspace_takedown_untold ON workspace_takedown (recorded_at, id) WHERE told_at IS NULL;

-- The pictures that were taken down with it, as they were then: a picture removed from the listing later is still compared with.
CREATE TABLE workspace_takedown_picture (
    client_id   UUID        NOT NULL,
    takedown_id UUID        NOT NULL,
    -- workspace_listing_asset.id or workspace_design_check.id
    picture_id  UUID        NOT NULL,
    sha256      VARCHAR(64) NOT NULL,
    CONSTRAINT pk_workspace_takedown_picture PRIMARY KEY (takedown_id, picture_id),
    CONSTRAINT fk_workspace_takedown_picture FOREIGN KEY (takedown_id, client_id) REFERENCES workspace_takedown (id, client_id)
);
CREATE INDEX ix_workspace_takedown_picture_client ON workspace_takedown_picture (client_id, sha256);

-- What a picture looks like in 64 bits, and mirrored; one row for the same bytes. Made by a job from the kept pictures, old and new.
CREATE TABLE workspace_picture_hash (
    client_id UUID        NOT NULL,
    sha256    VARCHAR(64) NOT NULL,
    -- how the hash is made; two versions are never compared
    version   VARCHAR(32) NOT NULL,
    -- EMPTY: nothing on the picture stands out from its ground; FAILED: it could not be read
    status    VARCHAR(8)  NOT NULL,
    hash      BIGINT,
    mirrored  BIGINT,
    hashed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_workspace_picture_hash PRIMARY KEY (client_id, sha256),
    CONSTRAINT ck_workspace_picture_hash_status CHECK (status IN ('DONE', 'EMPTY', 'FAILED')),
    CONSTRAINT ck_workspace_picture_hash_value CHECK (CASE WHEN status = 'DONE' THEN num_nulls(hash, mirrored) = 0 ELSE num_nonnulls(hash, mirrored) = 0 END)
);
-- the listings that hold a picture just made comparable
CREATE INDEX ix_workspace_listing_asset_sha256 ON workspace_listing_asset (client_id, sha256) WHERE deleted_at IS NULL;
