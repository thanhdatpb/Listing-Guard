-- ADR-132: how long the check of a listing took in the run that made it, in milliseconds, for "Chất lượng kiểm". Audits from before this migration have none.
ALTER TABLE workspace_listing_audit ADD COLUMN check_millis INTEGER;
ALTER TABLE workspace_listing_audit ADD CONSTRAINT ck_workspace_listing_audit_millis CHECK (check_millis IS NULL OR check_millis >= 0);
