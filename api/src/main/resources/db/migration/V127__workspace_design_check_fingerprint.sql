-- AI-MM01: what a design check was compared with (catalog and trademark ruleset), so that its evidence is not shown as current after
-- either changed. Both are null for a check made before; catalog_version is also null when no catalog was served.
ALTER TABLE workspace_design_check
    ADD COLUMN catalog_version VARCHAR(100),
    ADD COLUMN ruleset_version VARCHAR(100);
