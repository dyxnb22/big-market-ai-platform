CREATE TABLE IF NOT EXISTS workflow_resume_audit (
  audit_id VARCHAR(64) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  recovery_owner VARCHAR(16) NOT NULL,
  object_id VARCHAR(64) NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  actor VARCHAR(32) NOT NULL,
  evidence VARCHAR(2000) NOT NULL,
  input_hash CHAR(64) NOT NULL,
  resumed_at BIGINT NOT NULL,
  PRIMARY KEY (audit_id),
  UNIQUE KEY uk_resume_command (user_id,recovery_owner,object_id,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
