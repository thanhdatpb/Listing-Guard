-- "Kiểm thiết kế" (ADR-111): a design picture checked before any listing exists. Additive: one new table, and one widened check (the project role
-- DESIGNER). Nothing is read or written while listing-guard.workspace.design-check.enabled is false.

-- A person of a project who only checks designs: no listing, account, list or setting of the project is theirs to see.
ALTER TABLE workspace_project_member DROP CONSTRAINT ck_workspace_project_member_role;
ALTER TABLE workspace_project_member ADD CONSTRAINT ck_workspace_project_member_role CHECK (role IN ('SELLER', 'REVIEWER', 'LEAD', 'DESIGNER'));

-- One design and what was found in it. The picture is kept like the pictures of listings (V79): its bytes in the asset folder under three ids, never a
-- file name. The text read from it and the text the person typed go through the trademark path of design_text and image_ocr (ADR-104, ADR-105); the
-- findings are what that path said at checked_at.
CREATE TABLE workspace_design_check (
    id             UUID         PRIMARY KEY,
    client_id      UUID         NOT NULL,
    project_id     UUID         NOT NULL,
    uploaded_by    UUID         REFERENCES account (id) ON DELETE SET NULL,
    name           VARCHAR(120) NOT NULL,
    -- the marketplace whose scanner reads the text: a design has no listing yet, so the person says which one it is for
    marketplace    VARCHAR(8)   NOT NULL,
    storage        VARCHAR(8)   NOT NULL,
    object_key     VARCHAR(200) NOT NULL,
    sha256         VARCHAR(64)  NOT NULL,
    mime           VARCHAR(16)  NOT NULL,
    bytes          BIGINT       NOT NULL,
    width          INTEGER      NOT NULL,
    height         INTEGER      NOT NULL,
    -- the reading of the text on the picture (ADR-104); null until the job has read it
    ocr_status     VARCHAR(12),
    ocr_engine     VARCHAR(255),
    ocr_text       VARCHAR(10000),
    -- the text the person says is printed on the design (ADR-105), line breaks kept; null for none
    typed_text     VARCHAR(2000),
    findings       JSONB        NOT NULL DEFAULT '[]'::jsonb,
    level          VARCHAR(8)   NOT NULL,
    -- false when the trademark part did not run in full or the picture was not read in full: such a design is never OK
    complete       BOOLEAN      NOT NULL,
    checked_at     TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_workspace_design_check_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_design_check_marketplace CHECK (marketplace IN ('AMAZON', 'ETSY')),
    CONSTRAINT ck_workspace_design_check_storage CHECK (storage IN ('LOCAL', 'S3')),
    CONSTRAINT ck_workspace_design_check_mime CHECK (mime IN ('image/jpeg', 'image/png')),
    CONSTRAINT ck_workspace_design_check_size CHECK (bytes > 0 AND width > 0 AND height > 0),
    CONSTRAINT ck_workspace_design_check_ocr CHECK (ocr_status IS NULL OR ocr_status IN ('DONE', 'EMPTY', 'INCOMPLETE', 'FAILED')),
    CONSTRAINT ck_workspace_design_check_level CHECK (level IN ('FIX', 'WATCH', 'OK') AND (complete OR level <> 'OK')),
    CONSTRAINT ck_workspace_design_check_findings CHECK (jsonb_typeof(findings) = 'array')
);
-- the list of a project, newest first, and the list of one person's own checks
CREATE INDEX ix_workspace_design_check_project ON workspace_design_check (client_id, project_id, created_at DESC);
CREATE INDEX ix_workspace_design_check_uploader ON workspace_design_check (client_id, uploaded_by, created_at DESC);
-- the reading job: the oldest picture nobody has read
CREATE INDEX ix_workspace_design_check_unread ON workspace_design_check (created_at, id) WHERE ocr_status IS NULL;
