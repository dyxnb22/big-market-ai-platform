CREATE TABLE IF NOT EXISTS ai_tool_task (
 task_id VARCHAR(64) NOT NULL, user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL, input_hash CHAR(64) NOT NULL,
 question VARCHAR(4000) NOT NULL, model_snapshot JSON NOT NULL, asset_request JSON NOT NULL, asset_hash CHAR(64) NOT NULL,
 state VARCHAR(24) NOT NULL, completion_state VARCHAR(16) DEFAULT NULL, cancel_requested BOOLEAN NOT NULL DEFAULT false, maximum_output INT NOT NULL,
 accepted_at BIGINT NOT NULL, execution_deadline BIGINT NOT NULL, charged_credit DECIMAL(20,6) DEFAULT NULL,
 charged_entitlement DECIMAL(20,6) DEFAULT NULL, result TEXT DEFAULT NULL, settled_at BIGINT DEFAULT NULL,
 PRIMARY KEY(task_id), UNIQUE KEY uk_tool_request(user_id,request_id), KEY idx_tool_recover(state,execution_deadline)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_tool_step (
 user_id VARCHAR(32) NOT NULL, task_id VARCHAR(64) NOT NULL, step_no INT NOT NULL, invocation_id VARCHAR(64) NOT NULL,
 state VARCHAR(24) NOT NULL, request_json JSON DEFAULT NULL, result_json JSON DEFAULT NULL, measured_json JSON DEFAULT NULL,
 attempt_no INT NOT NULL DEFAULT 0, started_at BIGINT DEFAULT NULL, resolved_by VARCHAR(32) DEFAULT NULL,
 evidence VARCHAR(2000) DEFAULT NULL, evidence_hash CHAR(64) DEFAULT NULL,
 PRIMARY KEY(user_id,task_id,step_no), UNIQUE KEY uk_tool_invocation(invocation_id), CHECK(step_no BETWEEN 1 AND 3), CHECK(attempt_no BETWEEN 0 AND 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS ai_tool_outbox (
 user_id VARCHAR(32) NOT NULL, task_id VARCHAR(64) NOT NULL, state VARCHAR(16) NOT NULL,
 PRIMARY KEY(user_id,task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
