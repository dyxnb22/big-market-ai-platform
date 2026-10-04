-- V20261003__credit_grant_operations：新奖励操作终态与拒绝凭据。
-- 不改变旧交易业务号；凭据与账户、积分订单、交易 Outbox 同库同事务。
USE `big_market_01`;

CREATE TABLE IF NOT EXISTS `credit_grant_operation` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    `operation_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `input_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `out_business_no` VARCHAR(64) NOT NULL,
    `amount` DECIMAL(10,2) NOT NULL,
    `state` VARCHAR(24) NOT NULL,
    `order_id` VARCHAR(12) DEFAULT NULL,
    `error_code` VARCHAR(32) DEFAULT NULL,
    `error_message` VARCHAR(256) DEFAULT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_user_operation` (`user_id`, `operation_id`),
    KEY `idx_user_source` (`user_id`, `out_business_no`),
    CONSTRAINT `ck_credit_grant_amount` CHECK (`amount` > 0),
    CONSTRAINT `ck_credit_grant_state` CHECK (`state` IN ('ACCEPTED', 'SUCCESS', 'REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='account 新奖励授予及阻止迟到操作的终态凭据';

USE `big_market_02`;
CREATE TABLE IF NOT EXISTS `credit_grant_operation` LIKE `big_market_01`.`credit_grant_operation`;

USE `big_market`;
CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version` VARCHAR(64) NOT NULL,
    `description` VARCHAR(255) NOT NULL,
    `applied_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__credit_grant_operations', 'Reward grant operation receipts and cancellation tombstones on user shards')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);
