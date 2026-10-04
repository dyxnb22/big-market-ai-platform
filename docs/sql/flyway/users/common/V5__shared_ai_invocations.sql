CREATE TABLE IF NOT EXISTS ai_invocation (
 invocation_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL,
 request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, key_id VARCHAR(64) DEFAULT NULL,
 state VARCHAR(24) NOT NULL, request_json JSON NOT NULL, model_snapshot JSON NOT NULL, asset_request JSON NOT NULL,
 asset_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 result_json JSON DEFAULT NULL, measured_json JSON DEFAULT NULL, error_code VARCHAR(64) DEFAULT NULL,
 accepted_at BIGINT NOT NULL, execution_deadline BIGINT NOT NULL, settled_at BIGINT NOT NULL DEFAULT 0,
 fact_dispatched BOOLEAN NOT NULL DEFAULT FALSE,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,invocation_id), UNIQUE KEY uq_ai_request(user_id,request_id),
 KEY idx_ai_recovery(state,execution_deadline), KEY idx_ai_bills(user_id,accepted_at), KEY idx_ai_facts(state,fact_dispatched,settled_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_provider_attempt (
 user_id VARCHAR(32) NOT NULL, invocation_id VARCHAR(64) NOT NULL, attempt_no INT NOT NULL,
 state VARCHAR(24) NOT NULL, provider_request_id VARCHAR(128) DEFAULT NULL,
 usage_json JSON DEFAULT NULL, currency VARCHAR(8) NOT NULL, actual_cost DECIMAL(20,6) DEFAULT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,invocation_id,attempt_no), CHECK(attempt_no=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_settlement_outbox (
 user_id VARCHAR(32) NOT NULL, invocation_id VARCHAR(64) NOT NULL, state VARCHAR(16) NOT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), PRIMARY KEY(user_id,invocation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_stream_chunk (
 user_id VARCHAR(32) NOT NULL, invocation_id VARCHAR(64) NOT NULL, sequence_no BIGINT NOT NULL,
 content MEDIUMTEXT NOT NULL, create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,invocation_id,sequence_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
