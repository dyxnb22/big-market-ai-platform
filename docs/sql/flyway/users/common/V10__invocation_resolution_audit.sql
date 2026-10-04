CREATE TABLE IF NOT EXISTS ai_resolution_audit (
 user_id VARCHAR(32) NOT NULL, invocation_id VARCHAR(64) NOT NULL, resolution_id VARCHAR(64) NOT NULL,
 actor VARCHAR(32) NOT NULL, evidence VARCHAR(2000) NOT NULL, evidence_hash CHAR(64) NOT NULL,
 outcome VARCHAR(32) NOT NULL, resolved_result JSON DEFAULT NULL, resolved_at BIGINT NOT NULL,
 PRIMARY KEY(user_id,invocation_id), UNIQUE KEY uk_resolution_request(user_id,resolution_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
