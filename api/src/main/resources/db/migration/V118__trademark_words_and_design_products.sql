-- ADR-134: in how many different marks of several words each word of a catalog version stands. A version is counted once, at its import or its activation, or
-- by `admin catalog word-counts`; never by a check. A row of trademark_catalog_word_count says that a version was counted, also when no word reached the
-- smallest count that is kept.
CREATE TABLE trademark_catalog_word_count (
    catalog_version_id BIGINT      PRIMARY KEY REFERENCES trademark_catalog_version (id) ON DELETE CASCADE,
    counted_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE trademark_catalog_word (
    catalog_version_id BIGINT  NOT NULL REFERENCES trademark_catalog_word_count (catalog_version_id) ON DELETE CASCADE,
    word               TEXT    NOT NULL,
    marks              INTEGER NOT NULL CHECK (marks > 0),
    PRIMARY KEY (catalog_version_id, word)
);

-- Append-only like the version and its entries: changed data is a new catalog version. The function is the one of V15.
CREATE TRIGGER trg_trademark_catalog_word_count_immutable BEFORE UPDATE ON trademark_catalog_word_count
    FOR EACH ROW EXECUTE FUNCTION trademark_catalog_immutable();
CREATE TRIGGER trg_trademark_catalog_word_immutable BEFORE UPDATE ON trademark_catalog_word
    FOR EACH ROW EXECUTE FUNCTION trademark_catalog_immutable();

-- The products a person named for a design (ADR-134), product types of the trademark ruleset joined by commas; NULL for none.
ALTER TABLE workspace_design_check ADD COLUMN products VARCHAR(400);
