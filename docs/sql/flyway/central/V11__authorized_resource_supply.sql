CREATE TABLE IF NOT EXISTS supplier_physical_identity (
 credential_fingerprint CHAR(64) NOT NULL, resource_id VARCHAR(64) NOT NULL,
 PRIMARY KEY(credential_fingerprint), UNIQUE KEY uk_physical_identity(resource_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS contributed_resource (
 resource_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL,
 input_hash CHAR(64) NOT NULL, physical_id VARCHAR(64) NOT NULL, label VARCHAR(128) NOT NULL,
 base_url VARCHAR(512) NOT NULL, encrypted_secret TEXT NOT NULL, authorization_evidence VARCHAR(4000) NOT NULL,
 state VARCHAR(16) NOT NULL, version INT NOT NULL, submitted_at BIGINT NOT NULL, reviewer VARCHAR(32) DEFAULT NULL,
 review_evidence VARCHAR(2000) DEFAULT NULL, starts_at BIGINT DEFAULT NULL, ends_at BIGINT DEFAULT NULL,
 feedback_rule JSON DEFAULT NULL, feedback_rate DECIMAL(20,6) DEFAULT NULL,
 PRIMARY KEY(resource_id), UNIQUE KEY uk_resource_request(user_id,request_id), KEY idx_resource_review(state,submitted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS resource_feedback_intent (
 invocation_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, resource_id VARCHAR(64) NOT NULL,
 contributor VARCHAR(32) NOT NULL, maximum_tokens BIGINT NOT NULL, accepted_at BIGINT NOT NULL,
 rule_snapshot JSON NOT NULL, rate DECIMAL(20,6) NOT NULL, maximum_credit DECIMAL(20,6) NOT NULL,
 reward_intent VARCHAR(64) NOT NULL, state VARCHAR(16) NOT NULL, claim_id VARCHAR(32) DEFAULT NULL,
 PRIMARY KEY(invocation_id), KEY idx_feedback_recovery(state,accepted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
