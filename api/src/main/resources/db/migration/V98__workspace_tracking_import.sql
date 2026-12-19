-- The import of the company's listing tracking sheet: what the sheet says about a listing, and the column and value maps a project confirmed.
ALTER TABLE workspace_listing
    ADD COLUMN design_ref    VARCHAR(2000),
    ADD COLUMN tracking_note VARCHAR(4000),
    ADD COLUMN posted_on     DATE;

-- One map per project (the zero id: no project). Keys are normalized header texts and cell values; no listing text, SKU or name.
CREATE TABLE workspace_tracking_map (
    client_id     UUID        NOT NULL REFERENCES client (id),
    project_key   UUID        NOT NULL,
    columns       JSONB       NOT NULL,
    status_values JSONB       NOT NULL,
    live_values   JSONB       NOT NULL,
    updated_by    UUID        REFERENCES account (id) ON DELETE SET NULL,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (client_id, project_key)
);
