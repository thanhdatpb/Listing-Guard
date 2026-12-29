-- Reviewed third-party evidence for the existing V122 projection. XML and historical snapshots keep NULL.
ALTER TABLE trademark_catalog_snapshot ADD COLUMN hf_evidence jsonb;
