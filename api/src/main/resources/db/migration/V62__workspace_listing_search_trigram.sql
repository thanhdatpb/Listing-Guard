-- Console UI foundation and performance budget (ADR-065): trigram indexes for the search box of the listing list, and an index of the new risks for the menu.
-- The list filters with `sku ILIKE '%q%' OR title ILIKE '%q%'` (WorkspaceListings), which no btree serves: every search read the whole table of
-- the client (about 95 ms for 100,000 listings; it grows with the table). A GIN index on pg_trgm answers a pattern of three letters or more
-- from the index (0.3 ms on the same table, see the ADR). The extension is already there since V15 (the trademark catalog); the statement is
-- repeated so this migration does not depend on that one having run on a database that was built without it.
--
-- Additive: no column or table changes, no query changes meaning. The indexes cover the live rows only (deleted_at IS NULL), the rows every
-- list reads. They take a few seconds to build for a table of a few hundred thousand listings and block writes to workspace_listing while
-- they do (an import or an edit waits); the workspace is off by default and writes in bursts, so this is a plain, transactional build and
-- not CONCURRENTLY (which would need the two-step pattern of V26/V27). A pattern shorter than three letters has no trigram: PostgreSQL then
-- scans the table as before, still inside the budget at 100,000 listings.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX ix_workspace_listing_sku_trgm ON workspace_listing USING gin (sku gin_trgm_ops) WHERE deleted_at IS NULL;
CREATE INDEX ix_workspace_listing_title_trgm ON workspace_listing USING gin (title gin_trgm_ops) WHERE deleted_at IS NULL;

-- The menu of the workspace mode shows "new risk: n" on every page (ADR-064). It counted the audit state of every listing of the client (a group by over all of them: about
-- 70 ms for 100,000 listings, on every page); the new risks are a few percent of them, and this index holds only those, so the count reads a few thousand entries at most.
CREATE INDEX ix_workspace_listing_audit_new_risk ON workspace_listing_audit (client_id, listing_id) WHERE state = 'NEW_RISK';
