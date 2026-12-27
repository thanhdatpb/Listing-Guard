-- ADR-145: a key may say which person is calling, and a small log of the reviews asked from a chat.

ALTER TABLE api_key ADD COLUMN names_caller BOOLEAN NOT NULL DEFAULT FALSE;

-- One row for each review and each short list of ideas. No listing text, no title, no matched word. Kept 90 days.
CREATE TABLE listing_review (
    id               UUID         PRIMARY KEY,
    client_id        UUID         NOT NULL REFERENCES client (id),
    caller           VARCHAR(254),
    tool             VARCHAR(32)  NOT NULL,
    marketplace_code VARCHAR(16)  NOT NULL,
    level            VARCHAR(8)   NOT NULL CHECK (level IN ('NOW', 'WATCH', 'OK')),
    completeness     VARCHAR(12)  NOT NULL CHECK (completeness IN ('COMPLETE', 'INCOMPLETE')),
    cause_count      INTEGER      NOT NULL CHECK (cause_count >= 0),
    created_at       TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_listing_review_created ON listing_review (created_at);

-- The causes that no stored check holds (the printed text), so that a false alarm about one can be reported: the rule and its
-- level, never the words.
CREATE TABLE listing_review_cause (
    review_id        UUID         NOT NULL REFERENCES listing_review (id) ON DELETE CASCADE,
    position         INTEGER      NOT NULL CHECK (position >= 0),
    rule_id          VARCHAR(64)  NOT NULL,
    catalog_match    BOOLEAN      NOT NULL,
    risk             VARCHAR(16)  NOT NULL,
    analysis_version VARCHAR(100) NOT NULL,
    ruleset_version  VARCHAR(64)  NOT NULL,
    catalog_version  VARCHAR(100),
    PRIMARY KEY (review_id, position)
);
