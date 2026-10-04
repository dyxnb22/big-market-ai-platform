-- Independent reuse evidence is separate from accepted submissions and rewards.
ALTER TABLE platform_audit MODIFY object_id VARCHAR(128) NOT NULL;
CREATE TABLE IF NOT EXISTS contribution_reuse (
  reuse_id VARCHAR(64) NOT NULL,
  contribution_id VARCHAR(64) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  input_hash CHAR(64) NOT NULL,
  evidence JSON NOT NULL,
  state VARCHAR(24) NOT NULL DEFAULT 'PENDING',
  version INT NOT NULL DEFAULT 1,
  reviewer VARCHAR(32) DEFAULT NULL,
  review_evidence VARCHAR(2000) DEFAULT NULL,
  submitted_at BIGINT NOT NULL,
  reviewed_at BIGINT DEFAULT NULL,
  PRIMARY KEY (reuse_id),
  UNIQUE KEY uk_reuse_request (user_id,request_id),
  UNIQUE KEY uk_reuse_user_case (user_id,contribution_id),
  KEY idx_reuse_review (state,submitted_at),
  KEY idx_reuse_case (contribution_id,state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS support_completion_use (
  contribution_id VARCHAR(64) NOT NULL,
  application_id VARCHAR(64) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  PRIMARY KEY(contribution_id),
  UNIQUE KEY uk_completion_application(application_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
