-- Sponsored Brands and Sponsored Display beside Sponsored Products (ADR-102). Everything stored before is Sponsored Products.
ALTER TABLE ads_template ADD COLUMN product VARCHAR(2) NOT NULL DEFAULT 'SP' CHECK(product IN ('SP','SB','SD'));
ALTER TABLE ads_batch ADD COLUMN product VARCHAR(2) NOT NULL DEFAULT 'SP' CHECK(product IN ('SP','SB','SD'));

-- A download of one product replaces only the index of that product.
ALTER TABLE ads_entity_index ADD COLUMN product VARCHAR(2) NOT NULL DEFAULT 'SP' CHECK(product IN ('SP','SB','SD'));
ALTER TABLE ads_entity_index DROP CONSTRAINT ads_entity_index_pkey;
ALTER TABLE ads_entity_index ADD PRIMARY KEY(client_id,account_id,product,identity);
ALTER TABLE ads_entity_index DROP CONSTRAINT ads_entity_index_entity_check;
ALTER TABLE ads_entity_index ADD CONSTRAINT ads_entity_index_entity_check CHECK(entity IN ('CAMPAIGN','AD_GROUP','PRODUCT_AD','KEYWORD','TARGET'));

-- The typed fields of SB and SD rows: IDs and text only, never a picture or a video.
ALTER TABLE ads_campaign ADD COLUMN extra JSONB;
ALTER TABLE ads_ad_group ADD COLUMN extra JSONB;
ALTER TABLE ads_product_ad ADD COLUMN extra JSONB;
ALTER TABLE ads_keyword ADD COLUMN extra JSONB;

-- Product, category and audience targets, shaped as the other rows of a plan.
CREATE TABLE ads_target (
 id UUID PRIMARY KEY, client_id UUID NOT NULL, account_id UUID NOT NULL, batch_id UUID NOT NULL,
 position INTEGER NOT NULL CHECK(position >= 0), operation VARCHAR(10) NOT NULL CHECK(operation IN ('CREATE','UPDATE')),
 campaign VARCHAR(1000) NOT NULL, ad_group VARCHAR(1000), sku VARCHAR(1000), keyword VARCHAR(1000), match_type VARCHAR(200),
 negative BOOLEAN NOT NULL DEFAULT false, bid NUMERIC, budget NUMERIC,
 start_date DATE, end_date DATE, targeting VARCHAR(10) CHECK(targeting IN ('AUTO','MANUAL')),
 bidding_strategy VARCHAR(200), state VARCHAR(10) CHECK(state IN ('ENABLED','PAUSED','ARCHIVED')), extra JSONB,
 UNIQUE(batch_id,position),
 FOREIGN KEY(batch_id,client_id,account_id) REFERENCES ads_batch(id,client_id,account_id) ON DELETE CASCADE
);
CREATE INDEX ix_ads_target_batch ON ads_target(client_id,account_id,batch_id);
