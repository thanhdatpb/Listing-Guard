-- A reason a person wrote stays valid as long as what it is about is there (ADR-127). Additive: one column on the verdicts of ADR-068, one on the findings of the
-- latest audit, a wider list of packs and one index. The old key of a verdict stays as it is, so an older version of the application still writes into this table.

ALTER TABLE workspace_finding_verdict
    -- what the verdict is about, whatever version of the check says it and wherever it stands: SHA-256 of the listing, the pack, the rule, the field or picture and
    -- the words or the mark. A hash only, never a text of the listing. NULL in a row written before this, until the stored audit it was given on fills it
    ADD COLUMN fingerprint CHAR(64),
    ADD CONSTRAINT ck_workspace_finding_verdict_fingerprint CHECK (fingerprint ~ '^[0-9a-f]{64}$');

-- a "Nên xem" of the template of Amazon, of a picture like a design that was taken down and of something drawn on a picture is kept with a reason as well
ALTER TABLE workspace_finding_verdict DROP CONSTRAINT ck_workspace_finding_verdict_pack;
ALTER TABLE workspace_finding_verdict
    ADD CONSTRAINT ck_workspace_finding_verdict_pack CHECK (pack_id IN ('listing-rules', 'trademark-risk', 'clone-leftover', 'template-requirements',
        'taken-down-designs', 'design-objects'));

-- the rows that still wait for their fingerprint
CREATE INDEX ix_workspace_finding_verdict_waiting ON workspace_finding_verdict (id) WHERE fingerprint IS NULL;

-- what a finding is about when neither its field nor a mark says it: the key of the column of a template, or the design that was taken down. Never a text of the listing
ALTER TABLE workspace_listing_finding ADD COLUMN about VARCHAR(255);
