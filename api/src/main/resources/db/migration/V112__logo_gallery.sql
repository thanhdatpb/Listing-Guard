-- The gallery of logos a picture is compared with (ADR-118). Additive: two new tables, no other table changes. Nothing is read or written while
-- listing-guard.workspace.logo-gallery.enabled is false and the logo-gallery job is not run.

-- One drawing of the register an operator chose. No picture is kept, only its vector. Not of a client: like the catalog, it is the same for everyone.
CREATE TABLE logo_gallery (
    serial    VARCHAR(8)   NOT NULL,
    label     VARCHAR(80)  NOT NULL,
    -- as the register names it; it can be a person, so it is never logged or shown
    owner     VARCHAR(255) NOT NULL,
    -- the Nice classes, with a space between
    classes   VARCHAR(160) NOT NULL DEFAULT '',
    -- of the bytes of the drawing the vector was made from
    sha256    VARCHAR(64)  NOT NULL,
    -- FILE: a picture in catalogs/raw/logos; TSDR: asked from the USPTO
    source    VARCHAR(4)   NOT NULL,
    -- the pinned image model; only vectors of one model are compared
    model     VARCHAR(255) NOT NULL,
    embedding vector(768)  NOT NULL,
    added_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_logo_gallery PRIMARY KEY (serial),
    CONSTRAINT ck_logo_gallery_serial CHECK (serial ~ '^[0-9]{8}$'),
    CONSTRAINT ck_logo_gallery_source CHECK (source IN ('FILE', 'TSDR'))
);

-- The vectors of the parts of one picture and the logos they are nearest to. The vectors are kept so that a logo added later needs no new look at any picture.
-- A row is of a picture of a listing or of a design check, with no foreign key, like workspace_picture_look.
CREATE TABLE workspace_picture_vector (
    client_id     UUID          NOT NULL,
    picture_id    UUID          NOT NULL,
    sha256        VARCHAR(64)   NOT NULL,
    model         VARCHAR(255)  NOT NULL,
    embeddings    vector(768)[] NOT NULL,
    -- the state of the gallery the picture was compared with last; null while it was not
    compared_with VARCHAR(32),
    -- the nearest logos, whether or not they reach a threshold: [{"serial", "label", "score"}]
    logos         JSONB         NOT NULL DEFAULT '[]'::jsonb,
    CONSTRAINT pk_workspace_picture_vector PRIMARY KEY (client_id, picture_id),
    CONSTRAINT ck_workspace_picture_vector_logos CHECK (jsonb_typeof(logos) = 'array')
);
