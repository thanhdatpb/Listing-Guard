-- Listing levels, phrase history and "listings using this phrase" (ADR-096). Additive.

-- 1. The content an audit looked at. The list of listings says "not checked" for a listing whose content changed since its audit, without
--    computing the input hash of every listing; listing_version cannot say that, because a status or owner change raises it too.
ALTER TABLE workspace_listing_audit ADD COLUMN content_hash CHAR(64);
UPDATE workspace_listing_audit a SET content_hash = l.content_hash FROM workspace_listing l
 WHERE l.id = a.listing_id AND l.client_id = a.client_id
   AND (l.version = a.listing_version OR EXISTS (SELECT 1 FROM workspace_listing_history h
        WHERE h.listing_id = l.id AND h.version = a.listing_version AND h.data = l.data));

-- 2. One row for each phrase of a keyword check of the app. Kept for listing-guard.phrase-screening.history-retention-days and then deleted.
CREATE TABLE phrase_check_history (
    id              BIGSERIAL    PRIMARY KEY,
    client_id       UUID         NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    account_id      UUID         NOT NULL,
    phrase          TEXT         NOT NULL CHECK (char_length(phrase) <= 500),
    level           VARCHAR(10)  NOT NULL CHECK (level IN ('FIX', 'WATCH', 'OK', 'UNCHECKED')),
    marketplace     VARCHAR(32)  NOT NULL,
    catalog_version VARCHAR(128),
    catalog_date    DATE,
    checked_at      TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_phrase_check_history_client ON phrase_check_history (client_id, checked_at DESC, id DESC);
CREATE INDEX ix_phrase_check_history_checked ON phrase_check_history (checked_at);
CREATE INDEX ix_phrase_check_history_phrase_trgm ON phrase_check_history USING gin (phrase gin_trgm_ops);

-- 3. The search of listing text for a phrase (the text of the standard fields, and the text read from the pictures).
CREATE INDEX ix_workspace_listing_fields_trgm ON workspace_listing USING gin ((fields::text) gin_trgm_ops) WHERE deleted_at IS NULL;
CREATE INDEX ix_workspace_listing_asset_ocr_trgm ON workspace_listing_asset USING gin (ocr_text gin_trgm_ops) WHERE deleted_at IS NULL;
