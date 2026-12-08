-- Wikidata CC0 famous entities for bundle part 2 (ADR-093 section 3).
-- Enforcement (CourtListener / Schedule A) remains blocked per ADR-021 and ADR-093 section 4.

CREATE TABLE famous_entity (
    id                 BIGSERIAL   PRIMARY KEY,
    bundle_id          BIGINT      NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    bundle_version     VARCHAR(64) NOT NULL,
    wikidata_id        VARCHAR(32) NOT NULL,
    label              TEXT        NOT NULL,
    normalized_label   TEXT        NOT NULL,
    aliases            TEXT[]      NOT NULL DEFAULT '{}',
    normalized_aliases TEXT[]      NOT NULL DEFAULT '{}',
    kind               VARCHAR(32) NOT NULL CHECK (kind IN ('BRAND', 'CHARACTER', 'FRANCHISE', 'SPORTS_TEAM', 'CELEBRITY')),
    UNIQUE (bundle_id, wikidata_id)
);

CREATE INDEX idx_famous_entity_bundle_norm ON famous_entity (bundle_id, normalized_label);
CREATE INDEX idx_famous_entity_aliases_gin ON famous_entity USING GIN (normalized_aliases);
