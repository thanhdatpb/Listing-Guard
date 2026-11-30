-- Listing review workflow (ADR-072). Additive: no column changes meaning and every stored row still passes every constraint. Used only while the review is on
-- (the projects, the families and the listing page are on, and the project's review.required is not "false"); otherwise the new columns stay null, the new tables
-- stay empty and nothing reads them. Prefixed workspace_ so `workspace purge` and `workspace export` own the tables.

-- 1. Three more statuses a listing may have: waiting for a reviewer, sent back with comments, approved. The columns are widened (CHANGES_REQUESTED has 17
--    letters); widening a VARCHAR rewrites no row. The status of a family is still the one of its parent row, and the other members follow it (ADR-069).
ALTER TABLE workspace_listing ALTER COLUMN status TYPE VARCHAR(24);
ALTER TABLE workspace_listing_history ALTER COLUMN status TYPE VARCHAR(24);
ALTER TABLE workspace_listing DROP CONSTRAINT ck_workspace_listing_status;
ALTER TABLE workspace_listing ADD CONSTRAINT ck_workspace_listing_status CHECK (status IN ('DRAFT', 'READY_TO_EXPORT', 'IN_REVIEW', 'CHANGES_REQUESTED', 'APPROVED', 'EXPORTED', 'LIVE'));

-- 2. What was approved, row by row, the way exported_hash says what was exported (V61): the content hash at the approval, when and by whom. A row whose
--    content_hash is not its approved_hash has not been approved as it is now.
ALTER TABLE workspace_listing ADD COLUMN approved_hash CHAR(64);
ALTER TABLE workspace_listing ADD COLUMN approved_at TIMESTAMPTZ;
ALTER TABLE workspace_listing ADD COLUMN approved_by UUID REFERENCES account (id) ON DELETE SET NULL;

-- 3. One row for each time a family (or a listing that stands alone) was sent to review. It is not a second status: the status is the one of the root listing,
--    and this row says who sent it and when, and how it ended; the figures of the review are read from here (waiting time, rounds sent back, sets and rows
--    approved by reviewer and by project). Counts, ids and times only, never a cell of a listing.
CREATE TABLE workspace_review (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id       UUID         NOT NULL,
    project_id      UUID         NOT NULL,
    account_id      UUID         NOT NULL,
    root_listing_id UUID         NOT NULL,
    from_status     VARCHAR(24)  NOT NULL,
    submitted_by    UUID         REFERENCES account (id) ON DELETE SET NULL,
    submitted_at    TIMESTAMPTZ  NOT NULL,
    rows_new        INTEGER      NOT NULL,
    rows_changed    INTEGER      NOT NULL,
    outcome         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    decided_by      UUID         REFERENCES account (id) ON DELETE SET NULL,
    decided_at      TIMESTAMPTZ,
    rows_approved   INTEGER      NOT NULL DEFAULT 0,
    comment_count   INTEGER      NOT NULL DEFAULT 0,
    bulk            BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_workspace_review_client UNIQUE (id, client_id),
    CONSTRAINT fk_workspace_review_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_review_account FOREIGN KEY (account_id, client_id) REFERENCES workspace_account (id, client_id),
    CONSTRAINT fk_workspace_review_root FOREIGN KEY (root_listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_review_outcome CHECK (outcome IN ('PENDING', 'APPROVED', 'CHANGES_REQUESTED', 'WITHDRAWN')),
    CONSTRAINT ck_workspace_review_decided CHECK ((outcome = 'PENDING') = (decided_at IS NULL)),
    CONSTRAINT ck_workspace_review_counts CHECK (rows_new >= 0 AND rows_changed >= 0 AND rows_approved >= 0 AND comment_count >= 0)
);
-- a set waits once at a time
CREATE UNIQUE INDEX uq_workspace_review_pending ON workspace_review (root_listing_id) WHERE outcome = 'PENDING';
-- the queue: the sets that wait, by project, the oldest first
CREATE INDEX ix_workspace_review_queue ON workspace_review (client_id, project_id, submitted_at) WHERE outcome = 'PENDING';
CREATE INDEX ix_workspace_review_root ON workspace_review (client_id, root_listing_id, submitted_at DESC);
CREATE INDEX ix_workspace_review_decided ON workspace_review (client_id, project_id, decided_at) WHERE decided_at IS NOT NULL;

-- 4. What a person wrote about a set, about one of its rows, or about one cell of a row (column_key), at the version of the row they read. An answer points at
--    the comment it answers. The words are the person's; they are shown, exported and purged with the client's data, and never written to a log.
CREATE TABLE workspace_review_comment (
    id              UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id       UUID          NOT NULL,
    project_id      UUID          NOT NULL,
    root_listing_id UUID          NOT NULL,
    listing_id      UUID,
    column_key      VARCHAR(255),
    review_id       UUID,
    reply_to        UUID,
    author_id       UUID          REFERENCES account (id) ON DELETE SET NULL,
    body            VARCHAR(2000) NOT NULL,
    listing_version BIGINT,
    created_at      TIMESTAMPTZ   NOT NULL,
    resolved_at     TIMESTAMPTZ,
    resolved_by     UUID          REFERENCES account (id) ON DELETE SET NULL,
    CONSTRAINT uq_workspace_review_comment_client UNIQUE (id, client_id),
    CONSTRAINT fk_workspace_review_comment_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_review_comment_root FOREIGN KEY (root_listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_review_comment_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_review_comment_review FOREIGN KEY (review_id, client_id) REFERENCES workspace_review (id, client_id) ON DELETE SET NULL (review_id),
    CONSTRAINT fk_workspace_review_comment_reply FOREIGN KEY (reply_to, client_id) REFERENCES workspace_review_comment (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_review_comment_cell CHECK (column_key IS NULL OR listing_id IS NOT NULL),
    CONSTRAINT ck_workspace_review_comment_body CHECK (length(btrim(body)) > 0)
);
CREATE INDEX ix_workspace_review_comment_root ON workspace_review_comment (client_id, root_listing_id, created_at);
CREATE INDEX ix_workspace_review_comment_open ON workspace_review_comment (client_id, root_listing_id) WHERE resolved_at IS NULL AND reply_to IS NULL;

-- 5. The sentences a project's reviewers use often.
CREATE TABLE workspace_review_template (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id  UUID         NOT NULL,
    project_id UUID         NOT NULL,
    body       VARCHAR(500) NOT NULL,
    created_by UUID         REFERENCES account (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_workspace_review_template_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_review_template_body CHECK (length(btrim(body)) > 0)
);
CREATE INDEX ix_workspace_review_template_project ON workspace_review_template (client_id, project_id, created_at);

-- 6. What a person is told in the Console: their set was approved or sent back, or a set that waited for them was taken back. Ids, counts and times only. emailed_at
--    is set once the grouped e-mail that told it has been sent.
CREATE TABLE workspace_notification (
    id              BIGSERIAL    PRIMARY KEY,
    client_id       UUID         NOT NULL,
    recipient_id    UUID         NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    project_id      UUID         NOT NULL,
    root_listing_id UUID         NOT NULL,
    kind            VARCHAR(20)  NOT NULL,
    actor_id        UUID         REFERENCES account (id) ON DELETE SET NULL,
    row_count       INTEGER      NOT NULL DEFAULT 0,
    comment_count   INTEGER      NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL,
    read_at         TIMESTAMPTZ,
    emailed_at      TIMESTAMPTZ,
    CONSTRAINT fk_workspace_notification_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_notification_root FOREIGN KEY (root_listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_notification_kind CHECK (kind IN ('APPROVED', 'CHANGES_REQUESTED', 'WITHDRAWN'))
);
CREATE INDEX ix_workspace_notification_person ON workspace_notification (client_id, recipient_id, created_at DESC);
CREATE INDEX ix_workspace_notification_unread ON workspace_notification (recipient_id) WHERE read_at IS NULL;
CREATE INDEX ix_workspace_notification_unsent ON workspace_notification (client_id, recipient_id) WHERE emailed_at IS NULL;

-- 7. What a person chose about the e-mails of the review: the grouped e-mail of their own sets (on unless switched off) and the daily summary of the sets that
--    wait for a reviewer (off unless switched on). digest_sent_on keeps the summary to one a day.
CREATE TABLE workspace_review_pref (
    account_id     UUID        PRIMARY KEY REFERENCES account (id) ON DELETE CASCADE,
    client_id      UUID        NOT NULL REFERENCES client (id),
    email_enabled  BOOLEAN     NOT NULL DEFAULT TRUE,
    daily_digest   BOOLEAN     NOT NULL DEFAULT FALSE,
    digest_sent_on DATE,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_workspace_review_pref_client ON workspace_review_pref (client_id);
