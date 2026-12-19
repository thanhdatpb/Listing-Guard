-- Hints a leader writes for an error code of Amazon (ADR-101). Nothing is seeded: a hint comes from a real case.
-- project_id NULL: the hint holds for the whole client.
CREATE TABLE workspace_error_hint (
    id               BIGSERIAL     PRIMARY KEY,
    client_id        UUID          NOT NULL REFERENCES client (id),
    project_id       UUID,
    scope            VARCHAR(20)   NOT NULL,
    error_code       VARCHAR(255)  NOT NULL,
    message_contains VARCHAR(500),
    hint             VARCHAR(2000) NOT NULL,
    author           UUID          REFERENCES account (id) ON DELETE SET NULL,
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_workspace_error_hint_project FOREIGN KEY (project_id, client_id) REFERENCES workspace_project (id, client_id),
    CONSTRAINT ck_workspace_error_hint_scope CHECK (scope IN ('FLAT_FILE_REPORT', 'ADS_RESULTS'))
);
CREATE INDEX ix_workspace_error_hint_client ON workspace_error_hint (client_id, scope);

-- The state of each produced file: the latest report of an export, and the person who exported an ads file.
CREATE INDEX ix_workspace_feed_report_export ON workspace_feed_report (client_id, export_log_id, uploaded_at DESC, id DESC)
    WHERE export_log_id IS NOT NULL;
ALTER TABLE ads_export_log ADD COLUMN exported_by UUID REFERENCES account (id) ON DELETE SET NULL;
