CREATE TABLE IF NOT EXISTS resource_product (
 product_id VARCHAR(64) NOT NULL, version INT NOT NULL, title VARCHAR(128) NOT NULL,
 model_id VARCHAR(128) NOT NULL, physical_id VARCHAR(64) NOT NULL, allowance_units DECIMAL(20,6) NOT NULL,
 price_credit DECIMAL(20,6) NOT NULL, duration_days INT NOT NULL, maximum_grants INT NOT NULL,
 held_grants INT NOT NULL DEFAULT 0, granted_count INT NOT NULL DEFAULT 0,
 estimated_cost_per_grant DECIMAL(20,6) NOT NULL, currency VARCHAR(8) NOT NULL,
 estimated_supply_budget DECIMAL(20,6) NOT NULL, state VARCHAR(16) NOT NULL,
 PRIMARY KEY(product_id,version), CHECK(held_grants>=0 AND granted_count>=0 AND held_grants+granted_count<=maximum_grants),
 CHECK(allowance_units>0 AND price_credit>=0 AND duration_days BETWEEN 1 AND 90),
 CHECK(estimated_cost_per_grant*maximum_grants<=estimated_supply_budget)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS resource_exchange (
 exchange_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL,
 product_id VARCHAR(64) NOT NULL, product_version INT NOT NULL, kind VARCHAR(16) NOT NULL,
 source_id VARCHAR(64) NOT NULL, state VARCHAR(24) NOT NULL, grant_request JSON NOT NULL,
 accepted_at BIGINT NOT NULL, credit_order_id VARCHAR(64) DEFAULT NULL,
 PRIMARY KEY(exchange_id), UNIQUE KEY uk_exchange_request(user_id,request_id), UNIQUE KEY uk_exchange_source(kind,source_id),
 KEY idx_exchange_pending(state,accepted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS support_application (
 application_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL,
 input_hash CHAR(64) NOT NULL, title VARCHAR(128) NOT NULL, kind VARCHAR(16) NOT NULL, goal VARCHAR(4000) NOT NULL,
 evidence VARCHAR(8000) NOT NULL, renewal_of VARCHAR(64) DEFAULT NULL, completion_contribution VARCHAR(64) DEFAULT NULL,
 state VARCHAR(24) NOT NULL, version INT NOT NULL, submitted_at BIGINT NOT NULL,
 reviewer VARCHAR(32) DEFAULT NULL, review_evidence VARCHAR(2000) DEFAULT NULL, exchange_id VARCHAR(64) DEFAULT NULL,
 PRIMARY KEY(application_id), UNIQUE KEY uk_support_request(user_id,request_id), UNIQUE KEY uk_support_renewal(renewal_of),
 KEY idx_support_review(state,submitted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
