-- Each reservation consumes a request in every applicable scope, even if the upstream usage stays unknown.
CREATE TABLE llm_budget_daily (
    usage_day DATE NOT NULL,
    scope VARCHAR(96) NOT NULL,
    requests INTEGER NOT NULL CHECK (requests > 0),
    PRIMARY KEY (usage_day, scope)
);

CREATE TABLE llm_provider_runtime (
    provider_id VARCHAR(64) PRIMARY KEY,
    cool_until TIMESTAMPTZ
);

CREATE TABLE llm_attempt (
    usage_day DATE NOT NULL,
    id UUID NOT NULL,
    client_id UUID REFERENCES client (id) ON DELETE SET NULL,
    purpose VARCHAR(32) NOT NULL,
    provider_id VARCHAR(64) NOT NULL,
    route_position SMALLINT NOT NULL CHECK (route_position > 0),
    reserved_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    -- What the request was reserved for: the input estimated as UTF-8 bytes / 4 and the output ceiling asked for. Not measured use.
    estimated_input_tokens INTEGER NOT NULL CHECK (estimated_input_tokens >= 0),
    max_output_tokens INTEGER NOT NULL CHECK (max_output_tokens > 0),
    outcome VARCHAR(24) NOT NULL DEFAULT 'RESERVED' CHECK (outcome IN
        ('RESERVED', 'UNSENT', 'OK', 'TIMEOUT', 'CANCELLED', 'RATE_LIMIT', 'BAD_STATUS',
         'INVALID_OUTPUT', 'REFUSED', 'TRUNCATED')),
    elapsed_ms BIGINT CHECK (elapsed_ms >= 0),
    input_tokens INTEGER CHECK (input_tokens >= 0),
    output_tokens INTEGER CHECK (output_tokens >= 0),
    estimated_usd NUMERIC(24, 12) CHECK (estimated_usd >= 0),
    confirmed_usd NUMERIC(24, 12) CHECK (confirmed_usd >= 0),
    PRIMARY KEY (usage_day, id),
    CHECK ((input_tokens IS NULL) = (output_tokens IS NULL))
);

CREATE INDEX ix_llm_attempt_provider_time ON llm_attempt (provider_id, reserved_at);
CREATE INDEX ix_llm_attempt_client ON llm_attempt (client_id) WHERE client_id IS NOT NULL;
