CREATE TABLE IF NOT EXISTS ai_model_offer (
 offer_id VARCHAR(64) NOT NULL, model_id VARCHAR(128) NOT NULL, price_version VARCHAR(64) NOT NULL,
 snapshot_json JSON NOT NULL, starts_at BIGINT NOT NULL, ends_at BIGINT NOT NULL,
 maximum_acceptances INT NOT NULL, maximum_per_user INT NOT NULL, accepted_count INT NOT NULL DEFAULT 0,
 state VARCHAR(16) NOT NULL, published_by VARCHAR(32) NOT NULL,
 PRIMARY KEY(offer_id), UNIQUE KEY uk_offer_price(model_id,price_version), KEY idx_offer_window(model_id,state,starts_at,ends_at),
 CHECK(accepted_count>=0 AND accepted_count<=maximum_acceptances), CHECK(maximum_per_user>0 AND maximum_per_user<=maximum_acceptances)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_offer_acceptance (
 invocation_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, offer_id VARCHAR(64) NOT NULL, accepted_at BIGINT NOT NULL,
 PRIMARY KEY(invocation_id), KEY idx_offer_user(offer_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
