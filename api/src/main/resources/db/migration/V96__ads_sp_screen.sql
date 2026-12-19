-- ADR-100: the screen of Sponsored Products. Assignment and the chosen bid level of a batch, and the suggested bids a person exported by hand.
ALTER TABLE ads_batch ADD COLUMN assigned_to UUID REFERENCES account(id) ON DELETE SET NULL;
ALTER TABLE ads_batch ADD COLUMN bid_level VARCHAR(16) CHECK(bid_level IN ('LOW','SUGGESTED','HIGH'));

-- Keywords and numbers only; keyword_key and match_key are the normalized forms used for the lookup.
CREATE TABLE ads_bid_suggestion (
 client_id UUID NOT NULL, account_id UUID NOT NULL,
 keyword_key VARCHAR(200) NOT NULL, match_key VARCHAR(40) NOT NULL,
 keyword VARCHAR(200) NOT NULL, match_type VARCHAR(40) NOT NULL,
 low NUMERIC, suggested NUMERIC, high NUMERIC,
 uploaded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 PRIMARY KEY(client_id,account_id,keyword_key,match_key),
 FOREIGN KEY(account_id,client_id) REFERENCES workspace_account(id,client_id)
);
