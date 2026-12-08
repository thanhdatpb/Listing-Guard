-- Safe contexts of a watchlist entry (FP-1, ADR-088). Additive: new columns and a new table, nothing existing changes.
--
-- A safe context is a phrase the entry does not apply inside ("không áp dụng khi nằm trong"): the checker skips a
-- match that lies inside one. match_type says how the phrase matches: WORD_BOUNDARY (the phrase occurs as a run of
-- whole words containing the match) is the default; SUBSTRING (the phrase occurs as a raw substring of the normalized
-- field containing the match) must be chosen explicitly. Both the client's list and the lists of its projects
-- (ADR-066) have the same shape and the same rules, so both entry tables gain the columns.
ALTER TABLE trademark_watchlist_entry
    ADD COLUMN safe_contexts TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN match_type VARCHAR(16) NOT NULL DEFAULT 'WORD_BOUNDARY',
    ADD CONSTRAINT ck_trademark_watchlist_entry_match_type CHECK (match_type IN ('WORD_BOUNDARY', 'SUBSTRING'));
ALTER TABLE workspace_project_watchlist_entry
    ADD COLUMN safe_contexts TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN match_type VARCHAR(16) NOT NULL DEFAULT 'WORD_BOUNDARY',
    ADD CONSTRAINT ck_workspace_project_watchlist_entry_match_type CHECK (match_type IN ('WORD_BOUNDARY', 'SUBSTRING'));

-- The history of safe-context changes: who changed them, when, and the reason, which is required. One row per change
-- of one entry's safe contexts or match type, with the list as it stands after the change. No foreign key to the
-- entry: an entry removed by a whole-list replacement keeps its history, as a verdict keeps its finding (ADR-034).
-- project_id is null for the client's own list.
CREATE TABLE trademark_watchlist_entry_history (
    id            BIGSERIAL    PRIMARY KEY,
    client_id     UUID         NOT NULL REFERENCES client (id),
    project_id    UUID         REFERENCES workspace_project (id),
    entry_id      UUID         NOT NULL,
    changed_by    VARCHAR(80)  NOT NULL,
    changed_at    TIMESTAMPTZ  NOT NULL,
    reason        TEXT         NOT NULL,
    safe_contexts TEXT[]       NOT NULL DEFAULT '{}',
    match_type    VARCHAR(16)  NOT NULL DEFAULT 'WORD_BOUNDARY',
    CONSTRAINT ck_trademark_watchlist_entry_history_reason CHECK (char_length(reason) BETWEEN 1 AND 500),
    CONSTRAINT ck_trademark_watchlist_entry_history_match_type CHECK (match_type IN ('WORD_BOUNDARY', 'SUBSTRING'))
);

-- The history of one entry, newest first.
CREATE INDEX idx_watchlist_entry_history_entry_changed
    ON trademark_watchlist_entry_history (client_id, entry_id, changed_at DESC);
