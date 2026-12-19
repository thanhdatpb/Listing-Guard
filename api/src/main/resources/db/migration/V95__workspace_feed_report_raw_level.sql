-- The label of a report row whose level is not a known one (ADR-098). Such a row is stored as WARNING; NULL means the level was recognised.
ALTER TABLE workspace_feed_report_row ADD COLUMN raw_level VARCHAR(255);
