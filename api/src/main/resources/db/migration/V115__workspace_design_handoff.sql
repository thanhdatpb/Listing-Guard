-- The versions of a design, and giving a checked one to a seller (ADR-124). Additive: seven columns on the design checks and one new table. A design made before is
-- its own first and only version, given to nobody. Nothing is read or written while listing-guard.workspace.design-check.enabled is false.

ALTER TABLE workspace_design_check
    -- the id of the first version; null in the first version itself
    ADD COLUMN design_id UUID,
    ADD COLUMN version INTEGER NOT NULL DEFAULT 1,
    -- the version the lists show; the older ones stay as they were
    ADD COLUMN newest BOOLEAN NOT NULL DEFAULT TRUE,
    -- whether the trademark part ran in full over the texts there were (complete also asks for the picture to be read); null for a check made before this
    ADD COLUMN trademark_ran BOOLEAN,
    -- where this version stands with a seller, null when it was never given; how it came there is in workspace_design_step
    ADD COLUMN handoff VARCHAR(12),
    ADD COLUMN given_to UUID REFERENCES account (id) ON DELETE SET NULL,
    ADD COLUMN handoff_at TIMESTAMPTZ,
    ADD CONSTRAINT fk_workspace_design_check_design FOREIGN KEY (design_id, client_id) REFERENCES workspace_design_check (id, client_id),
    ADD CONSTRAINT uq_workspace_design_check_version UNIQUE (design_id, version),
    ADD CONSTRAINT ck_workspace_design_check_version CHECK (CASE WHEN design_id IS NULL THEN version = 1 ELSE version > 1 END),
    ADD CONSTRAINT ck_workspace_design_check_handoff CHECK (handoff IN ('GIVEN', 'USED', 'RETURNED', 'TAKEN_BACK')),
    ADD CONSTRAINT ck_workspace_design_check_handoff_at CHECK ((handoff IS NULL) = (handoff_at IS NULL) AND (handoff IS NOT NULL OR given_to IS NULL));
-- one newest version of a design
CREATE UNIQUE INDEX uq_workspace_design_check_newest ON workspace_design_check ((COALESCE(design_id, id))) WHERE newest;
-- what a seller was given, and what came back to a designer
CREATE INDEX ix_workspace_design_check_given ON workspace_design_check (client_id, given_to, handoff_at DESC) WHERE handoff IN ('GIVEN', 'USED');
CREATE INDEX ix_workspace_design_check_returned ON workspace_design_check (client_id, uploaded_by) WHERE newest AND handoff = 'RETURNED';

-- What happened to a design, step by step: a new version, the reason a "Nên xem" stays, a person's word for the text of a picture no machine read, giving it to a
-- seller, using it in a listing, giving it back, taking it back. Appended, never changed. mailed_at is no part of a step: the job that sends the e-mails sets it
-- once. The first version has no row: its check says who sent it and when.
CREATE TABLE workspace_design_step (
    id         BIGINT       GENERATED ALWAYS AS IDENTITY,
    client_id  UUID         NOT NULL,
    -- the first version of the design, and the version the step is about
    design_id  UUID         NOT NULL,
    check_id   UUID         NOT NULL,
    kind       VARCHAR(12)  NOT NULL,
    actor_id   UUID         REFERENCES account (id) ON DELETE SET NULL,
    -- the seller it was given to, or who had it
    seller_id  UUID         REFERENCES account (id) ON DELETE SET NULL,
    -- the listing it was attached to
    listing_id UUID,
    -- what a reason is about: a mark, an object, a part of the check that did not run
    subject    VARCHAR(200),
    -- the reason, or what the seller wrote when giving the design back; shown to the people of the design, never logged
    note       VARCHAR(500),
    created_at TIMESTAMPTZ  NOT NULL,
    mailed_at  TIMESTAMPTZ,
    CONSTRAINT pk_workspace_design_step PRIMARY KEY (id),
    CONSTRAINT fk_workspace_design_step_design FOREIGN KEY (design_id, client_id) REFERENCES workspace_design_check (id, client_id),
    CONSTRAINT fk_workspace_design_step_check FOREIGN KEY (check_id, client_id) REFERENCES workspace_design_check (id, client_id),
    CONSTRAINT fk_workspace_design_step_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id),
    CONSTRAINT ck_workspace_design_step_kind CHECK (kind IN ('VERSION', 'REASON', 'CONFIRMED', 'GIVEN', 'USED', 'RETURNED', 'TAKEN_BACK')),
    CONSTRAINT ck_workspace_design_step_subject CHECK ((kind = 'REASON') = (subject IS NOT NULL)),
    CONSTRAINT ck_workspace_design_step_listing CHECK ((kind = 'USED') = (listing_id IS NOT NULL)),
    CONSTRAINT ck_workspace_design_step_note CHECK ((kind IN ('REASON', 'RETURNED')) = (note IS NOT NULL) AND (note IS NULL OR btrim(note) <> ''))
);
CREATE INDEX ix_workspace_design_step_design ON workspace_design_step (client_id, design_id, id);
CREATE INDEX ix_workspace_design_step_check ON workspace_design_step (client_id, check_id);
-- the e-mails that were not sent
CREATE INDEX ix_workspace_design_step_unmailed ON workspace_design_step (created_at, id) WHERE mailed_at IS NULL AND kind IN ('GIVEN', 'RETURNED');
