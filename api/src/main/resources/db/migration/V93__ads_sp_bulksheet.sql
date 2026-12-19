-- Local Sponsored Products plans, never performance data. ADR-097.
CREATE TABLE ads_template (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL,
 schema JSONB NOT NULL, created_by UUID REFERENCES account(id) ON DELETE SET NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(id,client_id,account_id),
 FOREIGN KEY(account_id,client_id) REFERENCES workspace_account(id,client_id)
);
CREATE INDEX ix_ads_template_account ON ads_template(client_id,account_id,created_at DESC);
CREATE TABLE ads_policy (
 client_id UUID NOT NULL, account_id UUID NOT NULL, policy JSONB NOT NULL,
 PRIMARY KEY(client_id,account_id),
 FOREIGN KEY(account_id,client_id) REFERENCES workspace_account(id,client_id)
);
CREATE TABLE ads_batch (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL,
 template_id UUID NOT NULL, name VARCHAR(200) NOT NULL, marketplace VARCHAR(32) NOT NULL,
 status VARCHAR(16) NOT NULL CHECK(status IN ('DRAFT','EXPORTED')),
 version BIGINT NOT NULL DEFAULT 1, created_by UUID REFERENCES account(id) ON DELETE SET NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(), export_index JSONB,
 UNIQUE(id,client_id,account_id),
 FOREIGN KEY(account_id,client_id) REFERENCES workspace_account(id,client_id),
 FOREIGN KEY(template_id,client_id,account_id) REFERENCES ads_template(id,client_id,account_id)
);
CREATE INDEX ix_ads_batch_account ON ads_batch(client_id,account_id,created_at DESC);
CREATE TABLE ads_campaign (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 position INTEGER NOT NULL CHECK(position >= 0), operation VARCHAR(10) NOT NULL CHECK(operation IN ('CREATE','UPDATE')),
 campaign VARCHAR(1000) NOT NULL, ad_group VARCHAR(1000), sku VARCHAR(1000), keyword VARCHAR(1000), match_type VARCHAR(200),
 negative BOOLEAN NOT NULL DEFAULT false, bid NUMERIC, budget NUMERIC,
 start_date DATE, end_date DATE, targeting VARCHAR(10) CHECK(targeting IN ('AUTO','MANUAL')),
 bidding_strategy VARCHAR(200), state VARCHAR(10) CHECK(state IN ('ENABLED','PAUSED','ARCHIVED')),
 UNIQUE(batch_id,position),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE INDEX ix_ads_campaign_batch ON ads_campaign(client_id,account_id,batch_id);
CREATE TABLE ads_ad_group (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 position INTEGER NOT NULL CHECK(position >= 0), operation VARCHAR(10) NOT NULL CHECK(operation IN ('CREATE','UPDATE')),
 campaign VARCHAR(1000) NOT NULL, ad_group VARCHAR(1000), sku VARCHAR(1000), keyword VARCHAR(1000), match_type VARCHAR(200),
 negative BOOLEAN NOT NULL DEFAULT false, bid NUMERIC, budget NUMERIC,
 start_date DATE, end_date DATE, targeting VARCHAR(10) CHECK(targeting IN ('AUTO','MANUAL')),
 bidding_strategy VARCHAR(200), state VARCHAR(10) CHECK(state IN ('ENABLED','PAUSED','ARCHIVED')),
 UNIQUE(batch_id,position),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE INDEX ix_ads_ad_group_batch ON ads_ad_group(client_id,account_id,batch_id);
CREATE TABLE ads_product_ad (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 position INTEGER NOT NULL CHECK(position >= 0), operation VARCHAR(10) NOT NULL CHECK(operation IN ('CREATE','UPDATE')),
 campaign VARCHAR(1000) NOT NULL, ad_group VARCHAR(1000), sku VARCHAR(1000), keyword VARCHAR(1000), match_type VARCHAR(200),
 negative BOOLEAN NOT NULL DEFAULT false, bid NUMERIC, budget NUMERIC,
 start_date DATE, end_date DATE, targeting VARCHAR(10) CHECK(targeting IN ('AUTO','MANUAL')),
 bidding_strategy VARCHAR(200), state VARCHAR(10) CHECK(state IN ('ENABLED','PAUSED','ARCHIVED')),
 UNIQUE(batch_id,position),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE INDEX ix_ads_product_ad_batch ON ads_product_ad(client_id,account_id,batch_id);
CREATE TABLE ads_keyword (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 position INTEGER NOT NULL CHECK(position >= 0), operation VARCHAR(10) NOT NULL CHECK(operation IN ('CREATE','UPDATE')),
 campaign VARCHAR(1000) NOT NULL, ad_group VARCHAR(1000), sku VARCHAR(1000), keyword VARCHAR(1000), match_type VARCHAR(200),
 negative BOOLEAN NOT NULL DEFAULT false, bid NUMERIC, budget NUMERIC,
 start_date DATE, end_date DATE, targeting VARCHAR(10) CHECK(targeting IN ('AUTO','MANUAL')),
 bidding_strategy VARCHAR(200), state VARCHAR(10) CHECK(state IN ('ENABLED','PAUSED','ARCHIVED')),
 UNIQUE(batch_id,position),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE INDEX ix_ads_keyword_batch ON ads_keyword(client_id,account_id,batch_id);
CREATE TABLE ads_entity_index (
 client_id UUID NOT NULL, account_id UUID NOT NULL, identity TEXT NOT NULL,
 entity VARCHAR(16) NOT NULL CHECK(entity IN ('CAMPAIGN','AD_GROUP','PRODUCT_AD','KEYWORD')), negative BOOLEAN NOT NULL,
 campaign TEXT NOT NULL, ad_group TEXT NOT NULL, keyword TEXT NOT NULL, match_type TEXT NOT NULL, sku TEXT NOT NULL,
 campaign_id TEXT NOT NULL, ad_group_id TEXT NOT NULL, entity_id TEXT NOT NULL, state TEXT NOT NULL,
 PRIMARY KEY(client_id,account_id,identity),
 FOREIGN KEY(account_id,client_id) REFERENCES workspace_account(id,client_id)
);
CREATE TABLE ads_export_log (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 campaign_count INTEGER NOT NULL, row_count INTEGER NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE TABLE ads_upload_result (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 created_by UUID REFERENCES account(id) ON DELETE SET NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(id,client_id,account_id),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE TABLE ads_upload_result_row (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, result_id UUID NOT NULL,
 file_row INTEGER NOT NULL, row_id UUID, code VARCHAR(200) NOT NULL, message VARCHAR(2000) NOT NULL,
 resolution VARCHAR(16) NOT NULL CHECK(resolution IN ('MATCHED','UNMATCHED','AMBIGUOUS')),
 FOREIGN KEY(result_id,client_id,account_id) REFERENCES ads_upload_result(id,client_id,account_id) ON DELETE CASCADE
);
