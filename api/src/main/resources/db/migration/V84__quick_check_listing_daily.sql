CREATE TABLE quick_check_listing_daily (
    client_id uuid NOT NULL REFERENCES client(id) ON DELETE CASCADE,
    check_day date NOT NULL,
    marketplace_code text NOT NULL,
    total_rows bigint NOT NULL CHECK (total_rows >= 0),
    ready_rows bigint NOT NULL CHECK (ready_rows >= 0),
    blocked_rows bigint NOT NULL CHECK (blocked_rows >= 0),
    fixes_applied bigint NOT NULL CHECK (fixes_applied >= 0),
    CHECK (ready_rows <= total_rows AND blocked_rows <= total_rows),
    PRIMARY KEY (client_id, check_day, marketplace_code)
);
