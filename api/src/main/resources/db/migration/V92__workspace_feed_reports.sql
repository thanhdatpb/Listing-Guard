-- Imported Processing Report messages. Uploaded bytes are never stored.
CREATE TABLE workspace_feed_report (
    id BIGSERIAL PRIMARY KEY,
    client_id UUID NOT NULL REFERENCES client (id),
    account_id UUID NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    layout VARCHAR(24) NOT NULL,
    row_count INTEGER NOT NULL,
    error_count INTEGER NOT NULL,
    warning_count INTEGER NOT NULL,
    unmatched_count INTEGER NOT NULL,
    uploaded_by UUID REFERENCES account (id) ON DELETE SET NULL,
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    export_log_id BIGINT REFERENCES workspace_export_log (id) ON DELETE SET NULL,
    CONSTRAINT uq_workspace_feed_report_client UNIQUE (id, client_id),
    CONSTRAINT fk_workspace_feed_report_account FOREIGN KEY (account_id, client_id) REFERENCES workspace_account (id, client_id),
    CONSTRAINT ck_workspace_feed_report_layout CHECK (layout IN ('ROW_PER_MESSAGE', 'RETURNED_TEMPLATE')),
    CONSTRAINT ck_workspace_feed_report_counts CHECK (row_count >= 0 AND error_count >= 0 AND warning_count >= 0 AND unmatched_count >= 0)
);
CREATE INDEX ix_workspace_feed_report_account ON workspace_feed_report (client_id, account_id, uploaded_at DESC, id DESC);

CREATE TABLE workspace_feed_report_row (
    id BIGSERIAL PRIMARY KEY,
    client_id UUID NOT NULL,
    report_id BIGINT NOT NULL,
    sku VARCHAR(255) NOT NULL,
    severity VARCHAR(8) NOT NULL,
    code VARCHAR(255),
    raw_message VARCHAR(4000) NOT NULL,
    field_name VARCHAR(255),
    listing_id UUID,
    matched_content_hash VARCHAR(128),
    CONSTRAINT fk_workspace_feed_row_report FOREIGN KEY (report_id, client_id) REFERENCES workspace_feed_report (id, client_id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_feed_row_listing FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE SET NULL (listing_id),
    CONSTRAINT ck_workspace_feed_row_severity CHECK (severity IN ('ERROR', 'WARNING', 'INFO'))
);
CREATE INDEX ix_workspace_feed_row_listing ON workspace_feed_report_row (client_id, listing_id, report_id DESC) WHERE listing_id IS NOT NULL;
CREATE INDEX ix_workspace_feed_row_report ON workspace_feed_report_row (client_id, report_id);
