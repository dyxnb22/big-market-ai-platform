CREATE TABLE IF NOT EXISTS user_entitlement_batch (
 user_id VARCHAR(32) NOT NULL, batch_id VARCHAR(64) NOT NULL, grant_id VARCHAR(64) NOT NULL, model_id VARCHAR(128) NOT NULL,
 total_units DECIMAL(20,6) NOT NULL, available_units DECIMAL(20,6) NOT NULL, held_units DECIMAL(20,6) NOT NULL DEFAULT 0,
 used_units DECIMAL(20,6) NOT NULL DEFAULT 0, expired_units DECIMAL(20,6) NOT NULL DEFAULT 0,
 not_before BIGINT NOT NULL, expires_at BIGINT NOT NULL, source VARCHAR(64) NOT NULL,
 PRIMARY KEY(user_id,batch_id), UNIQUE KEY uk_entitlement_grant(user_id,grant_id), KEY idx_entitlement_consume(user_id,model_id,expires_at),
 CHECK(available_units>=0 AND held_units>=0 AND used_units>=0 AND expired_units>=0), CHECK(total_units=available_units+held_units+used_units+expired_units)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS entitlement_asset_source (
 user_id VARCHAR(32) NOT NULL, operation_id VARCHAR(64) NOT NULL, batch_id VARCHAR(64) NOT NULL,
 held_units DECIMAL(20,6) NOT NULL, charged_units DECIMAL(20,6) NOT NULL DEFAULT 0, state VARCHAR(16) NOT NULL,
 expires_at BIGINT NOT NULL, PRIMARY KEY(user_id,operation_id,batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS entitlement_grant_operation (
 user_id VARCHAR(32) NOT NULL, operation_id VARCHAR(64) NOT NULL, input_hash CHAR(64) NOT NULL, state VARCHAR(16) NOT NULL,
 batch_id VARCHAR(64) NOT NULL, credit_order_id VARCHAR(64) DEFAULT NULL, PRIMARY KEY(user_id,operation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
DROP PROCEDURE IF EXISTS extend_asset_entitlement_columns;
DELIMITER $$
CREATE PROCEDURE extend_asset_entitlement_columns()
BEGIN
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='asset_reservation' AND column_name='wallet_credit') THEN
  ALTER TABLE asset_reservation ADD COLUMN wallet_credit DECIMAL(20,6) DEFAULT NULL, ADD COLUMN entitlement_credit DECIMAL(20,6) NOT NULL DEFAULT 0, ADD COLUMN charged_entitlement DECIMAL(20,6) NOT NULL DEFAULT 0;
 END IF;
END$$
DELIMITER ;
CALL extend_asset_entitlement_columns();
DROP PROCEDURE IF EXISTS extend_asset_entitlement_columns;
