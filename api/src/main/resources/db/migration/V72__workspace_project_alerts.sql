-- Trademark alerts by project (ADR-077 §5). Additive: four new tables, no existing column changes. Written only while listing-guard.workspace.alerts.mode
-- is "project" (with the audit and the projects on); in the "legacy" mode the tables stay empty and unread, so going back needs no reverse migration.
-- Prefixed workspace_ so `workspace purge` and `workspace export` own them. A row holds ids, codes, times, the mark and the few words of the listing that
-- matched it, never a title or a description.

-- 1. One mark or watchlist entry that touches more listings of a project in one day than the threshold: the lead and the owner are told once for the group.
CREATE TABLE workspace_alert_group (
    id            UUID         PRIMARY KEY,
    client_id     UUID         NOT NULL,
    project_id    UUID         NOT NULL,
    subject_kind  VARCHAR(12)  NOT NULL,
    subject       VARCHAR(400) NOT NULL,
    mark_label    VARCHAR(255) NOT NULL,
    -- the day in the zone of the console
    opened_on     DATE         NOT NULL,
    listing_count INTEGER      NOT NULL,
    opened_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_workspace_alert_group_day UNIQUE (client_id, project_id, subject_kind, subject, opened_on),
    CONSTRAINT fk_workspace_alert_group_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_alert_group_kind CHECK (subject_kind IN ('CATALOG', 'WATCHLIST')),
    CONSTRAINT ck_workspace_alert_group_count CHECK (listing_count > 0)
);

-- 2. One alert for each pair of a listing and a subject (a catalog mark in match form, or a watchlist entry). opened_at starts again when an alert is
--    reopened: a delivery older than it no longer counts as told.
CREATE TABLE workspace_alert (
    id                 UUID         PRIMARY KEY,
    client_id          UUID         NOT NULL,
    project_id         UUID         NOT NULL,
    listing_id         UUID         NOT NULL,
    subject_kind       VARCHAR(12)  NOT NULL,
    subject            VARCHAR(400) NOT NULL,
    mark_norm          VARCHAR(400) NOT NULL,
    watchlist_entry_id UUID,
    mark_label         VARCHAR(255) NOT NULL,
    -- the words of the listing that matched, as written and in match form; the field and the span, null when the position is not known
    phrase             VARCHAR(255) NOT NULL,
    phrase_norm        VARCHAR(400) NOT NULL,
    field              VARCHAR(64),
    span_start         INTEGER,
    span_end           INTEGER,
    level              VARCHAR(8)   NOT NULL,
    urgency            VARCHAR(8)   NOT NULL DEFAULT 'FIX_NOW',
    mark_status        VARCHAR(16),
    mark_status_date   DATE,
    status             VARCHAR(16)  NOT NULL DEFAULT 'NEW',
    group_id           UUID         REFERENCES workspace_alert_group (id) ON DELETE SET NULL,
    -- the input hash of the audit the alert was last seen in: another one at the end says somebody changed the listing
    input_hash         VARCHAR(64)  NOT NULL,
    catalog_version    VARCHAR(255),
    opened_at          TIMESTAMPTZ  NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    resolved_at        TIMESTAMPTZ,
    resolved_by        UUID         REFERENCES account (id) ON DELETE SET NULL,
    resolution_note    VARCHAR(255),
    CONSTRAINT uq_workspace_alert_subject UNIQUE (client_id, listing_id, subject_kind, subject),
    CONSTRAINT fk_workspace_alert_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_alert_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_alert_kind CHECK (subject_kind IN ('CATALOG', 'WATCHLIST')),
    CONSTRAINT ck_workspace_alert_level CHECK (level IN ('error', 'warning', 'high', 'medium')),
    CONSTRAINT ck_workspace_alert_urgency CHECK (urgency IN ('FIX_NOW', 'WATCH')),
    CONSTRAINT ck_workspace_alert_status CHECK (status IN ('NEW', 'IN_PROGRESS', 'FIXED', 'FALSE_POSITIVE', 'ACCEPTED'))
);
CREATE INDEX ix_workspace_alert_project ON workspace_alert (client_id, project_id, status);
CREATE INDEX ix_workspace_alert_group_member ON workspace_alert (group_id) WHERE group_id IS NOT NULL;

-- 3. What each person was sent. One row for each alert or group, person and kind: sending the same kind again after a reopening moves its time.
CREATE TABLE workspace_alert_delivery (
    id           BIGSERIAL   PRIMARY KEY,
    client_id    UUID        NOT NULL REFERENCES client (id),
    alert_id     UUID        REFERENCES workspace_alert (id) ON DELETE CASCADE,
    group_id     UUID        REFERENCES workspace_alert_group (id) ON DELETE CASCADE,
    recipient_id UUID        NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    channel      VARCHAR(8)  NOT NULL DEFAULT 'EMAIL',
    kind         VARCHAR(10) NOT NULL,
    sent_at      TIMESTAMPTZ NOT NULL,
    -- the day in the zone of the console
    sent_on      DATE        NOT NULL,
    CONSTRAINT uq_workspace_alert_delivery UNIQUE NULLS NOT DISTINCT (alert_id, group_id, recipient_id, kind),
    CONSTRAINT ck_workspace_alert_delivery_target CHECK ((alert_id IS NULL) <> (group_id IS NULL)),
    CONSTRAINT ck_workspace_alert_delivery_channel CHECK (channel IN ('EMAIL')),
    CONSTRAINT ck_workspace_alert_delivery_kind CHECK (kind IN ('IMMEDIATE', 'DIGEST', 'REMINDER', 'OVERDUE', 'ESCALATED'))
);
CREATE INDEX ix_workspace_alert_delivery_recipient ON workspace_alert_delivery (client_id, recipient_id, sent_on);

-- 4. "False positive": asked by who sees the alert, confirmed or refused by a lead of the project or the owner. A confirmed row silences the set
--    (mark, phrase, project) and stays when its alert is deleted with its listing.
CREATE TABLE workspace_alert_dismissal (
    id           UUID         PRIMARY KEY,
    client_id    UUID         NOT NULL,
    project_id   UUID         NOT NULL,
    alert_id     UUID         REFERENCES workspace_alert (id) ON DELETE SET NULL,
    mark_norm    VARCHAR(400) NOT NULL,
    phrase_norm  VARCHAR(400) NOT NULL,
    level        VARCHAR(8)   NOT NULL,
    reason       VARCHAR(500) NOT NULL,
    requested_by UUID         REFERENCES account (id) ON DELETE SET NULL,
    requested_at TIMESTAMPTZ  NOT NULL,
    confirmed_by UUID         REFERENCES account (id) ON DELETE SET NULL,
    confirmed_at TIMESTAMPTZ,
    rejected_by  UUID         REFERENCES account (id) ON DELETE SET NULL,
    rejected_at  TIMESTAMPTZ,
    CONSTRAINT fk_workspace_alert_dismissal_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id) ON DELETE CASCADE,
    CONSTRAINT ck_workspace_alert_dismissal_end CHECK (confirmed_at IS NULL OR rejected_at IS NULL)
);
-- one open request for an alert
CREATE UNIQUE INDEX uq_workspace_alert_dismissal_open ON workspace_alert_dismissal (alert_id) WHERE confirmed_at IS NULL AND rejected_at IS NULL;
CREATE INDEX ix_workspace_alert_dismissal_set ON workspace_alert_dismissal (client_id, project_id, mark_norm, phrase_norm) WHERE confirmed_at IS NOT NULL;
