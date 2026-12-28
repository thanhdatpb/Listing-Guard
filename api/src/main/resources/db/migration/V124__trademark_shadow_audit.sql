-- Operator-run experiments. The production audit queue and verification tables never read these rows.
CREATE TABLE trademark_shadow_run (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    comparison_id bigint NOT NULL REFERENCES trademark_catalog_comparison(id),
    client_id uuid NOT NULL,
    account_id uuid NOT NULL,
    project_id uuid,
    experiment text NOT NULL,
    context_key text NOT NULL,
    activation_head bigint NOT NULL,
    serving_observation text NOT NULL,
    state text NOT NULL CHECK (state IN ('CHECKPOINTED','COMPLETE','FAILED','STALE','BLOCKED')),
    reason text,
    attempts integer NOT NULL DEFAULT 0,
    failures integer NOT NULL DEFAULT 0,
    cursor_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (comparison_id, client_id, account_id, experiment)
);

CREATE TABLE trademark_shadow_listing (
    run_id bigint NOT NULL REFERENCES trademark_shadow_run(id) ON DELETE CASCADE,
    listing_id uuid NOT NULL,
    input_stamp text NOT NULL,
    previous_audit_run uuid,
    seller_id uuid,
    selected boolean,
    incomplete boolean,
    affected boolean,
    reference_findings integer,
    matched_findings integer,
    reference_critical integer,
    matched_critical integer,
    unexpected_findings integer,
    result_fingerprint text,
    shadow_fingerprint text,
    PRIMARY KEY (run_id, listing_id)
);

CREATE TABLE trademark_shadow_alert_preview (
    run_id bigint NOT NULL,
    listing_id uuid NOT NULL,
    event_id text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('NEW_CRITICAL','NEW_RELEVANT','CHANGED_EVIDENCE')),
    PRIMARY KEY (run_id, listing_id, event_id),
    FOREIGN KEY (run_id, listing_id) REFERENCES trademark_shadow_listing(run_id, listing_id) ON DELETE CASCADE
);
