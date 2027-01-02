-- AI-INT04: the model an attempt asked for, and what was wrong with what the vendor reported or answered. A code, never content.
ALTER TABLE llm_attempt ADD COLUMN model VARCHAR(255);
ALTER TABLE llm_attempt ADD COLUMN anomaly VARCHAR(32);
