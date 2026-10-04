-- V20261003__chat_invocation_bills：只增表，不更改旧积分业务键和金额单位。
-- 新卷通过目录挂载执行；旧卷由 apply-stack-migrations.sh 执行。
USE `big_market_01`;

CREATE TABLE IF NOT EXISTS `chat_invocation` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `invocation_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `user_id` VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    `request_id` VARCHAR(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '账单请求的幂等比较口径；关联旧会话时显式指定',
    `request_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `provider` VARCHAR(32) NOT NULL,
    `model` VARCHAR(128) NOT NULL,
    `base_url` VARCHAR(512) DEFAULT NULL COMMENT '不包含供应商密钥',
    `price_version` VARCHAR(64) NOT NULL,
    `quoted_credit` DECIMAL(10,2) DEFAULT NULL COMMENT '按次接受快照；历史未知为 NULL',
    `state` VARCHAR(24) NOT NULL DEFAULT 'created',
    `response_json` MEDIUMTEXT DEFAULT NULL,
    `error_code` VARCHAR(32) DEFAULT NULL,
    `error_message` VARCHAR(256) DEFAULT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_invocation_id` (`invocation_id`),
    UNIQUE KEY `uq_user_request` (`user_id`, `request_id`),
    KEY `idx_user_id_id` (`user_id`, `id`),
    KEY `idx_state_update_time` (`state`, `update_time`),
    CONSTRAINT `ck_chat_invocation_credit` CHECK (`quoted_credit` IS NULL OR `quoted_credit` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='chatbot 持久调用、按次价格及结果凭据';

USE `big_market_02`;
CREATE TABLE IF NOT EXISTS `chat_invocation` LIKE `big_market_01`.`chat_invocation`;

USE `big_market`;
CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version` VARCHAR(64) NOT NULL,
    `description` VARCHAR(255) NOT NULL,
    `applied_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__chat_invocation_bills', 'Durable per-user chat requests, fixed-price snapshots and usage bills')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);
