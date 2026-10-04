CREATE TABLE IF NOT EXISTS workflow_recovery (
 recovery_owner VARCHAR(32) NOT NULL, object_id VARCHAR(64) NOT NULL, attempts INT NOT NULL DEFAULT 0,
 next_at BIGINT NOT NULL DEFAULT 0, manual_pending BOOLEAN NOT NULL DEFAULT false,
 last_error VARCHAR(128) DEFAULT NULL, PRIMARY KEY(recovery_owner,object_id), CHECK(attempts BETWEEN 0 AND 8)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_tool_owner (
 user_id VARCHAR(32) NOT NULL, active_task VARCHAR(64) DEFAULT NULL, PRIMARY KEY(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
