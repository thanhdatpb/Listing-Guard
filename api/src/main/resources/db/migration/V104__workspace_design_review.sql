-- Human review of the printed design (ADR-107). Additive; nothing existing changes meaning.
-- The seller's statement that the design has no printed text. It holds only for the pictures it was made about (images_hash).
CREATE TABLE workspace_design_declaration (
    listing_id  UUID        PRIMARY KEY,
    client_id   UUID        NOT NULL,
    images_hash CHAR(64)    NOT NULL,
    declared_by UUID        REFERENCES account (id) ON DELETE SET NULL,
    declared_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_workspace_design_declaration_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE
);
-- Append-only: what a person confirmed or took back, with the text and the pictures they confirmed.
CREATE TABLE workspace_design_review (
    id          BIGSERIAL   PRIMARY KEY,
    client_id   UUID        NOT NULL,
    listing_id  UUID        NOT NULL,
    identity    CHAR(64)    NOT NULL,
    outcome     VARCHAR(10) NOT NULL,
    design_text TEXT,
    no_text     BOOLEAN     NOT NULL,
    images      TEXT        NOT NULL,
    decided_by  UUID        REFERENCES account (id) ON DELETE SET NULL,
    decided_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_workspace_design_review_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_design_review_outcome CHECK (outcome IN ('CONFIRMED', 'REVOKED'))
);
CREATE INDEX ix_workspace_design_review_listing ON workspace_design_review (client_id, listing_id, id DESC);
