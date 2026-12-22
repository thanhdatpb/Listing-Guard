-- The objects looked for in design and mock-up pictures (ADR-112). Additive: two new tables, no other table changes. Nothing is read or written while
-- listing-guard.workspace.design-objects.enabled is false. No foreign key points at a picture: a row is of a picture of a listing or of a design check, and it
-- holds codes, scores and answers only.

-- What the model saw in one picture: the best score of every object of the list, whether or not it reaches its threshold, so that a threshold can be changed
-- without looking again. A row of another list version counts as not looked at.
CREATE TABLE workspace_picture_look (
    client_id    UUID         NOT NULL,
    -- workspace_listing_asset.id or workspace_design_check.id
    picture_id   UUID         NOT NULL,
    source       VARCHAR(8)   NOT NULL,
    sha256       VARCHAR(64)  NOT NULL,
    -- FAILED: the picture could not be looked at; it is never "Ổn"
    status       VARCHAR(8)   NOT NULL,
    list_version VARCHAR(64)  NOT NULL,
    model        VARCHAR(255),
    objects      JSONB        NOT NULL DEFAULT '[]'::jsonb,
    looked_at    TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_workspace_picture_look PRIMARY KEY (client_id, picture_id),
    CONSTRAINT ck_workspace_picture_look_source CHECK (source IN ('LISTING', 'DESIGN')),
    CONSTRAINT ck_workspace_picture_look_status CHECK (status IN ('DONE', 'FAILED')),
    CONSTRAINT ck_workspace_picture_look_objects CHECK (jsonb_typeof(objects) = 'array')
);

-- What a person answered about one object of one picture, who and when. Appended, never changed: the latest counts. An answer counts only for the bytes it was
-- given for (sha256) and the list whose questions it answers.
CREATE TABLE workspace_picture_answer (
    id           UUID         PRIMARY KEY,
    client_id    UUID         NOT NULL,
    picture_id   UUID         NOT NULL,
    sha256       VARCHAR(64)  NOT NULL,
    list_version VARCHAR(64)  NOT NULL,
    code         VARCHAR(40)  NOT NULL,
    -- {"question code": true|false}, every question of the object
    answers      JSONB        NOT NULL,
    answered_by  UUID         REFERENCES account (id) ON DELETE SET NULL,
    answered_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_workspace_picture_answer_answers CHECK (jsonb_typeof(answers) = 'object')
);
CREATE INDEX ix_workspace_picture_answer_latest ON workspace_picture_answer (client_id, picture_id, code, answered_at DESC);
