CREATE TABLE IF NOT EXISTS auth_api_key (
 key_id VARCHAR(64) NOT NULL, user_id VARCHAR(64) NOT NULL,
 client_request_id VARCHAR(64) NOT NULL, input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 key_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 prefix VARCHAR(12) NOT NULL, label VARCHAR(64) NOT NULL, permissions JSON NOT NULL, models JSON NOT NULL,
 single_limit DECIMAL(20,6) NOT NULL, daily_limit DECIMAL(20,6) NOT NULL, total_limit DECIMAL(20,6) NOT NULL,
 expires_at BIGINT NOT NULL, state VARCHAR(16) NOT NULL, version BIGINT NOT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(key_id), UNIQUE KEY uq_key_digest(key_digest), UNIQUE KEY uq_key_create(user_id,client_request_id), KEY idx_user_key(user_id,create_time),
 CONSTRAINT fk_key_user FOREIGN KEY(user_id) REFERENCES auth_user(user_id),
 CHECK (single_limit>0 AND single_limit<=daily_limit AND daily_limit<=total_limit),
 CHECK (state IN ('ACTIVE','REVOKED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
