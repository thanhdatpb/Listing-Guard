-- Import-time aggregate. NULL denotes an older import without this measurement.
ALTER TABLE trademark_catalog_version ADD COLUMN eligible_records INTEGER
    CHECK (eligible_records BETWEEN 0 AND records_loaded);

-- Keep published audit findings when a different catalog replaces the current audit.
CREATE TABLE workspace_catalog_audit_history (
    client_id UUID NOT NULL,
    listing_id UUID NOT NULL,
    audited_at TIMESTAMPTZ NOT NULL,
    catalog_version VARCHAR(255) NOT NULL,
    state VARCHAR(12) NOT NULL,
    acknowledged_at TIMESTAMPTZ,
    findings JSONB NOT NULL,
    PRIMARY KEY (client_id, listing_id, audited_at, catalog_version),
    FOREIGN KEY (listing_id, client_id) REFERENCES workspace_listing (id, client_id) ON DELETE CASCADE
);

-- Read the previous findings before the audit store replaces them in the same transaction.
CREATE FUNCTION workspace_archive_catalog_audit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO workspace_catalog_audit_history (client_id, listing_id, audited_at, catalog_version, state, acknowledged_at, findings)
    SELECT OLD.client_id, OLD.listing_id, OLD.audited_at, OLD.catalog_version, OLD.state, OLD.ack_at,
           COALESCE(jsonb_agg(to_jsonb(f) - 'client_id' - 'listing_id' - 'id' ORDER BY f.position), '[]'::jsonb)
    FROM workspace_listing_finding f
    WHERE f.client_id = OLD.client_id AND f.listing_id = OLD.listing_id
    ON CONFLICT DO NOTHING;
    RETURN NEW;
END
$$;
CREATE TRIGGER workspace_archive_catalog_audit BEFORE UPDATE OF catalog_version ON workspace_listing_audit
FOR EACH ROW WHEN (OLD.catalog_version IS NOT NULL AND OLD.catalog_version IS DISTINCT FROM NEW.catalog_version)
EXECUTE FUNCTION workspace_archive_catalog_audit();
