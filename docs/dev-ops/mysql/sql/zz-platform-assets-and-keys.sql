USE `big_market`;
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

USE `big_market_01`;
DROP PROCEDURE IF EXISTS ensure_credit_reserved_column;
DELIMITER $$
CREATE PROCEDURE ensure_credit_reserved_column()
BEGIN
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user_credit_account' AND column_name='reserved_amount') THEN
  ALTER TABLE user_credit_account ADD COLUMN reserved_amount DECIMAL(20,6) NOT NULL DEFAULT 0 COMMENT 'Holding; never included in spendable balance';
 END IF;
END$$
DELIMITER ;
CALL ensure_credit_reserved_column();
DROP PROCEDURE IF EXISTS ensure_credit_reserved_column;

CREATE TABLE IF NOT EXISTS user_game_account (
 user_id VARCHAR(32) NOT NULL, available_amount DECIMAL(20,6) NOT NULL DEFAULT 0,
 reserved_amount DECIMAL(20,6) NOT NULL DEFAULT 0,
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id), CHECK(available_amount>=0 AND reserved_amount>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS game_credit_order (
 id BIGINT NOT NULL AUTO_INCREMENT, user_id VARCHAR(32) NOT NULL, business_no VARCHAR(64) NOT NULL,
 amount DECIMAL(20,6) NOT NULL, trade_type VARCHAR(24) NOT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(id), UNIQUE KEY uq_game_source(user_id,business_no), KEY idx_game_history(user_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS asset_reservation (
 user_id VARCHAR(32) NOT NULL, operation_id VARCHAR(64) NOT NULL, business_no VARCHAR(64) NOT NULL,
 input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, owner VARCHAR(16) NOT NULL,
 credit DECIMAL(20,6) NOT NULL, game_credit DECIMAL(20,6) NOT NULL,
 charged_credit DECIMAL(20,6) NOT NULL DEFAULT 0, charged_game_credit DECIMAL(20,6) NOT NULL DEFAULT 0,
 credit_order_id VARCHAR(64) DEFAULT NULL, state VARCHAR(16) NOT NULL,
 key_id VARCHAR(64) DEFAULT NULL, key_version BIGINT DEFAULT NULL, window_key VARCHAR(8) DEFAULT NULL,
 accepted_at BIGINT NOT NULL, ready_until BIGINT NOT NULL, reason VARCHAR(128) DEFAULT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,operation_id), UNIQUE KEY uq_asset_business(user_id,business_no),
 KEY idx_asset_expiry(state,ready_until),
 CHECK(credit>=0 AND game_credit>=0 AND charged_credit>=0 AND charged_game_credit>=0),
 CHECK(charged_credit<=credit AND charged_game_credit<=game_credit),
 CHECK(state IN ('ACCEPTED','READY','ACTIVE','SETTLED','CANCELLED','EXPIRED','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS account_key_window (
 user_id VARCHAR(32) NOT NULL, key_id VARCHAR(64) NOT NULL, window_key VARCHAR(8) NOT NULL,
 policy_version BIGINT NOT NULL, credit_limit DECIMAL(20,6) NOT NULL,
 held_credit DECIMAL(20,6) NOT NULL DEFAULT 0, used_credit DECIMAL(20,6) NOT NULL DEFAULT 0,
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,key_id,window_key), CHECK(held_credit>=0 AND used_credit>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

USE `big_market_02`;
DROP PROCEDURE IF EXISTS ensure_credit_reserved_column;
DELIMITER $$
CREATE PROCEDURE ensure_credit_reserved_column()
BEGIN
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user_credit_account' AND column_name='reserved_amount') THEN
  ALTER TABLE user_credit_account ADD COLUMN reserved_amount DECIMAL(20,6) NOT NULL DEFAULT 0 COMMENT 'Holding; never included in spendable balance';
 END IF;
END$$
DELIMITER ;
CALL ensure_credit_reserved_column();
DROP PROCEDURE IF EXISTS ensure_credit_reserved_column;

CREATE TABLE IF NOT EXISTS user_game_account (
 user_id VARCHAR(32) NOT NULL, available_amount DECIMAL(20,6) NOT NULL DEFAULT 0,
 reserved_amount DECIMAL(20,6) NOT NULL DEFAULT 0,
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id), CHECK(available_amount>=0 AND reserved_amount>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS game_credit_order (
 id BIGINT NOT NULL AUTO_INCREMENT, user_id VARCHAR(32) NOT NULL, business_no VARCHAR(64) NOT NULL,
 amount DECIMAL(20,6) NOT NULL, trade_type VARCHAR(24) NOT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(id), UNIQUE KEY uq_game_source(user_id,business_no), KEY idx_game_history(user_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS asset_reservation (
 user_id VARCHAR(32) NOT NULL, operation_id VARCHAR(64) NOT NULL, business_no VARCHAR(64) NOT NULL,
 input_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, owner VARCHAR(16) NOT NULL,
 credit DECIMAL(20,6) NOT NULL, game_credit DECIMAL(20,6) NOT NULL,
 charged_credit DECIMAL(20,6) NOT NULL DEFAULT 0, charged_game_credit DECIMAL(20,6) NOT NULL DEFAULT 0,
 credit_order_id VARCHAR(64) DEFAULT NULL, state VARCHAR(16) NOT NULL,
 key_id VARCHAR(64) DEFAULT NULL, key_version BIGINT DEFAULT NULL, window_key VARCHAR(8) DEFAULT NULL,
 accepted_at BIGINT NOT NULL, ready_until BIGINT NOT NULL, reason VARCHAR(128) DEFAULT NULL,
 create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,operation_id), UNIQUE KEY uq_asset_business(user_id,business_no),
 KEY idx_asset_expiry(state,ready_until),
 CHECK(credit>=0 AND game_credit>=0 AND charged_credit>=0 AND charged_game_credit>=0),
 CHECK(charged_credit<=credit AND charged_game_credit<=game_credit),
 CHECK(state IN ('ACCEPTED','READY','ACTIVE','SETTLED','CANCELLED','EXPIRED','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS account_key_window (
 user_id VARCHAR(32) NOT NULL, key_id VARCHAR(64) NOT NULL, window_key VARCHAR(8) NOT NULL,
 policy_version BIGINT NOT NULL, credit_limit DECIMAL(20,6) NOT NULL,
 held_credit DECIMAL(20,6) NOT NULL DEFAULT 0, used_credit DECIMAL(20,6) NOT NULL DEFAULT 0,
 update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,key_id,window_key), CHECK(held_credit>=0 AND used_credit>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
