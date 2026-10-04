CREATE TABLE IF NOT EXISTS platform_reward_intent (
 intent_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, budget_id VARCHAR(64) NOT NULL,
 input_hash CHAR(64) NOT NULL, maximum_credit DECIMAL(20,6) NOT NULL, rule_snapshot JSON NOT NULL,
 state VARCHAR(16) NOT NULL, claim_id VARCHAR(32) DEFAULT NULL, accepted_at BIGINT NOT NULL,
 PRIMARY KEY(intent_id), CHECK(maximum_credit>=0), CHECK(state IN ('HELD','CONVERTED','RELEASED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS platform_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT, actor VARCHAR(32) NOT NULL, object_type VARCHAR(32) NOT NULL,
 object_id VARCHAR(64) NOT NULL, action VARCHAR(32) NOT NULL, object_version INT NOT NULL,
 evidence VARCHAR(2000) NOT NULL, occurred_at BIGINT NOT NULL, PRIMARY KEY(audit_id), KEY idx_platform_audit(object_type,object_id,audit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS contribution_theme (
 theme_id VARCHAR(64) NOT NULL, version INT NOT NULL, title VARCHAR(128) NOT NULL, requirements VARCHAR(2000) NOT NULL,
 starts_at BIGINT NOT NULL, ends_at BIGINT NOT NULL, maximum_accepted INT NOT NULL, accepted_count INT NOT NULL DEFAULT 0,
 state VARCHAR(16) NOT NULL, PRIMARY KEY(theme_id,version), CHECK(accepted_count>=0 AND accepted_count<=maximum_accepted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_contribution (
 contribution_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL,
 input_hash CHAR(64) NOT NULL, artifact_hash CHAR(64) NOT NULL, title VARCHAR(128) NOT NULL,
 evidence JSON NOT NULL, public_consent BOOLEAN NOT NULL, theme_id VARCHAR(64) DEFAULT NULL, theme_version INT DEFAULT NULL,
 state VARCHAR(24) NOT NULL, version INT NOT NULL, submitted_at BIGINT NOT NULL,
 reviewer VARCHAR(32) DEFAULT NULL, review_evidence VARCHAR(2000) DEFAULT NULL, reviewed_at BIGINT DEFAULT NULL,
 rule_snapshot JSON DEFAULT NULL, reward_intent VARCHAR(64) DEFAULT NULL, reward_claim VARCHAR(32) DEFAULT NULL,
 reputation_applied BOOLEAN NOT NULL DEFAULT false,
 PRIMARY KEY(contribution_id), UNIQUE KEY uk_contribution_request(user_id,request_id), UNIQUE KEY uk_contribution_artifact(user_id,artifact_hash),
 KEY idx_contribution_pending(state,submitted_at), KEY idx_contribution_owner(user_id,submitted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS user_reputation (
 user_id VARCHAR(32) NOT NULL, accepted_count INT NOT NULL DEFAULT 0, PRIMARY KEY(user_id), CHECK(accepted_count>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS contribution_month_limit (
 user_id VARCHAR(32) NOT NULL, month_key CHAR(6) NOT NULL, accepted_count INT NOT NULL DEFAULT 0,
 PRIMARY KEY(user_id,month_key), CHECK(accepted_count>=0 AND accepted_count<=3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
