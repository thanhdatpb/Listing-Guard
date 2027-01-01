-- ADR-146: reserved tokens per budget scope, and what a vendor reported or refused on an attempt. Numbers only.
ALTER TABLE llm_budget_daily ADD COLUMN tokens BIGINT NOT NULL DEFAULT 0 CHECK (tokens >= 0);
ALTER TABLE llm_attempt ADD COLUMN reasoning_tokens INTEGER CHECK (reasoning_tokens >= 0);
ALTER TABLE llm_attempt ADD COLUMN http_status SMALLINT CHECK (http_status BETWEEN 100 AND 599);
