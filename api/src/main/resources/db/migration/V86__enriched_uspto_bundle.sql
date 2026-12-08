-- Enriched USPTO data bundle tables and extra mark columns (ADR-092, ADR-093).
-- Additive only: new nullable columns on trademark_entry plus append-only versioned tm_* reference tables.

ALTER TABLE trademark_entry
    ADD COLUMN drawing_code SMALLINT,
    ADD COLUMN register VARCHAR(16),
    ADD CONSTRAINT ck_trademark_entry_drawing_code CHECK (drawing_code IS NULL OR drawing_code BETWEEN 1 AND 6),
    ADD CONSTRAINT ck_trademark_entry_register CHECK (register IS NULL OR register IN ('PRINCIPAL', 'SUPPLEMENTAL', 'UNKNOWN'));

CREATE TABLE tm_data_bundle (
    id                 BIGSERIAL    PRIMARY KEY,
    version            VARCHAR(64)  NOT NULL UNIQUE,
    catalog_version    VARCHAR(64)  NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    embedding_model_id VARCHAR(128) NOT NULL,
    manifest_sha256    CHAR(64)     NOT NULL,
    code_verification  JSONB        NOT NULL DEFAULT '{}'::jsonb,
    imported_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE tm_data_bundle_source (
    bundle_id    BIGINT       NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    source_key   VARCHAR(32)  NOT NULL,
    name         VARCHAR(256) NOT NULL,
    url          VARCHAR(512) NOT NULL,
    revision     VARCHAR(128) NOT NULL,
    license      VARCHAR(200) NOT NULL,
    retrieved_at DATE         NOT NULL,
    sha256       CHAR(64)     NOT NULL,
    PRIMARY KEY (bundle_id, source_key)
);

CREATE TABLE tm_text_stats (
    bundle_id              BIGINT           NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    normalized             TEXT             NOT NULL,
    live_serial_count      INTEGER          NOT NULL CHECK (live_serial_count >= 1),
    distinct_owner_count   INTEGER          CHECK (distinct_owner_count IS NULL OR distinct_owner_count >= 0),
    nice_class_count       SMALLINT         NOT NULL CHECK (nice_class_count BETWEEN 1 AND 45),
    dictionary_word        BOOLEAN,
    word_zipf              DOUBLE PRECISION CHECK (word_zipf IS NULL OR (word_zipf >= 0 AND word_zipf <= 10)),
    char_length            INTEGER          NOT NULL CHECK (char_length >= 1),
    word_count             SMALLINT         NOT NULL CHECK (word_count >= 1),
    distinctiveness_tier   VARCHAR(16)      NOT NULL CHECK (distinctiveness_tier IN ('STRONG', 'ORDINARY', 'WEAK')),
    distinctiveness_reason VARCHAR(64)      NOT NULL,
    PRIMARY KEY (bundle_id, normalized)
);

CREATE TABLE tm_owner_stats (
    bundle_id             BIGINT      NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    owner_id              VARCHAR(64) NOT NULL,
    normalized_owner_name TEXT        NOT NULL,
    live_portfolio_size   INTEGER     NOT NULL CHECK (live_portfolio_size >= 0),
    opposition_count      INTEGER     NOT NULL DEFAULT 0 CHECK (opposition_count >= 0),
    cancellation_count    INTEGER     NOT NULL DEFAULT 0 CHECK (cancellation_count >= 0),
    PRIMARY KEY (bundle_id, owner_id)
);

CREATE TABLE tm_owner (
    bundle_id             BIGINT      NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    serial_no             VARCHAR(32) NOT NULL,
    owner_id              VARCHAR(64) NOT NULL,
    normalized_owner_name TEXT        NOT NULL,
    raw_owner_name        TEXT        NOT NULL,
    PRIMARY KEY (bundle_id, serial_no, owner_id)
);
CREATE INDEX idx_tm_owner_bundle_owner ON tm_owner (bundle_id, owner_id);

CREATE TABLE tm_disclaimer (
    id              BIGSERIAL   PRIMARY KEY,
    bundle_id       BIGINT      NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    serial_no       VARCHAR(32) NOT NULL,
    disclaimed_text TEXT        NOT NULL
);
CREATE INDEX idx_tm_disclaimer_bundle_serial ON tm_disclaimer (bundle_id, serial_no);

CREATE TABLE tm_goods_text (
    text_sha256 CHAR(64) PRIMARY KEY,
    goods_text  TEXT     NOT NULL
);

CREATE TABLE tm_goods (
    bundle_id   BIGINT      NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    serial_no   VARCHAR(32) NOT NULL,
    nice_class  SMALLINT    NOT NULL CHECK (nice_class BETWEEN 1 AND 45),
    text_sha256 CHAR(64)    NOT NULL REFERENCES tm_goods_text (text_sha256),
    PRIMARY KEY (bundle_id, serial_no, nice_class, text_sha256)
);
CREATE INDEX idx_tm_goods_bundle_serial ON tm_goods (bundle_id, serial_no);

CREATE TABLE tm_serial_meta (
    bundle_id            BIGINT      NOT NULL REFERENCES tm_data_bundle (id) ON DELETE CASCADE,
    serial_no            VARCHAR(32) NOT NULL,
    normalized           TEXT        NOT NULL,
    drawing_code         SMALLINT    CHECK (drawing_code IS NULL OR drawing_code BETWEEN 1 AND 6),
    register             VARCHAR(16) CHECK (register IS NULL OR register IN ('PRINCIPAL', 'SUPPLEMENTAL', 'UNKNOWN')),
    design_code_count    INTEGER     NOT NULL DEFAULT 0 CHECK (design_code_count >= 0),
    prior_mark_count     INTEGER     NOT NULL DEFAULT 0 CHECK (prior_mark_count >= 0),
    classification_count INTEGER     NOT NULL DEFAULT 0 CHECK (classification_count >= 0),
    opposition_count     INTEGER     NOT NULL DEFAULT 0 CHECK (opposition_count >= 0),
    cancellation_count   INTEGER     NOT NULL DEFAULT 0 CHECK (cancellation_count >= 0),
    PRIMARY KEY (bundle_id, serial_no)
);
CREATE INDEX idx_tm_serial_meta_bundle_norm ON tm_serial_meta (bundle_id, normalized);
