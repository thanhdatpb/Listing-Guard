-- Trademark noise reduction (ADR-082 §1.1). Additive: one new table of reference data that belongs to no client. A list version is added once by
-- `admin catalog common-words` and never changed; a ruleset names the version it uses and the SHA-256 of its words. Read only while
-- listing-guard.trademark.noise-reduction.enabled is on.
CREATE TABLE common_english_words (
    list_version VARCHAR(64) NOT NULL,
    word         VARCHAR(64) NOT NULL,
    CONSTRAINT pk_common_english_words PRIMARY KEY (list_version, word)
);
