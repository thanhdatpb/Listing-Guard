ALTER TABLE personalization_screening_finding
    DROP CONSTRAINT ck_personalization_screening_finding_match_type;

ALTER TABLE personalization_screening_finding
    ALTER COLUMN match_type TYPE VARCHAR(32);

ALTER TABLE personalization_screening_finding
    ADD CONSTRAINT ck_personalization_screening_finding_match_type
    CHECK (match_type IS NULL OR match_type IN
        ('EXACT', 'PHRASE', 'FUZZY', 'CONTEXT', 'PLURAL', 'SOUND_ALIKE', 'WORD_ORDER_VARIANT'));
