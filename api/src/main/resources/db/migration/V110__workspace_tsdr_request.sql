-- "Kiểm tra trạng thái USPTO" (ADR-113): a person asks for the TSDR status of one mark a finding names, and a worker of the API
-- asks the USPTO. Additive: one new table and one column. Nothing is written while listing-guard.trademark.tsdr.recheck.enabled
-- is false.
--
-- Privacy: a request holds the serial number (public register data) and who asked; no text, SKU, file name or listing id. The
-- answers are stored like those of the job (tsdr_status, V34), under a LIVE run marked as requested.

CREATE TABLE workspace_tsdr_request (
    id            BIGSERIAL    PRIMARY KEY,
    client_id     UUID         NOT NULL REFERENCES client (id),
    serial_number VARCHAR(8)   NOT NULL,
    requested_by  UUID         REFERENCES account (id) ON DELETE SET NULL,
    -- keep in sync with com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrRecheckStore
    status        VARCHAR(8)   NOT NULL DEFAULT 'QUEUED',
    attempts      INTEGER      NOT NULL DEFAULT 0,
    -- while RUNNING: until when the worker that took the request keeps it; after that it is taken again (a crashed worker)
    lease_until   TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL,
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT ck_workspace_tsdr_request_serial CHECK (serial_number ~ '^[0-9]{8}$'),
    CONSTRAINT ck_workspace_tsdr_request_status CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    CONSTRAINT ck_workspace_tsdr_request_lease CHECK ((status = 'RUNNING') = (lease_until IS NOT NULL)),
    CONSTRAINT ck_workspace_tsdr_request_attempts CHECK (attempts >= 0)
);

-- One open request per serial number, whoever asked: the answer is public register data and serves every client.
CREATE UNIQUE INDEX uq_workspace_tsdr_request_open ON workspace_tsdr_request (serial_number) WHERE status IN ('QUEUED', 'RUNNING');
-- the hourly limit of a person
CREATE INDEX ix_workspace_tsdr_request_person ON workspace_tsdr_request (requested_by, created_at);
-- the data commands of a client
CREATE INDEX ix_workspace_tsdr_request_client ON workspace_tsdr_request (client_id);
-- the worker takes the oldest open request first
CREATE INDEX ix_workspace_tsdr_request_waiting ON workspace_tsdr_request (created_at, id) WHERE status IN ('QUEUED', 'RUNNING');

-- A run of the worker that answered what people asked for. What it stored is shown next to a finding; it is never used to decide a
-- level, an alert or anything else (the job's answers are, as before).
ALTER TABLE tsdr_status_run ADD COLUMN requested BOOLEAN NOT NULL DEFAULT FALSE;
