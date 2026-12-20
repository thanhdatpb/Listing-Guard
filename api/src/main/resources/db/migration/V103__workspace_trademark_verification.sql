-- Only an audit that verified the applicable inputs against the active catalog can set this proof.
-- Existing results keep their current legacy meaning. Strict projects require a new audit.
ALTER TABLE workspace_listing_audit ADD COLUMN trademark_verification_key VARCHAR(64);
