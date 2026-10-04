-- V20261003__calendar_sign_rewards；与 z-reward-claims.sql 配合使用。
-- 修改仅属于本尚未部署的扩展批次，领取／预留表字段同时由 z-reward-claims.sql 创建。
USE `big_market`;

CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version` VARCHAR(64) NOT NULL,
    `description` VARCHAR(255) NOT NULL,
    `applied_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `reward_sign_rule` (
    `version` INT UNSIGNED NOT NULL,
    `min_credit` INT UNSIGNED NOT NULL,
    `max_credit` INT UNSIGNED NOT NULL,
    `holding_threshold` DECIMAL(10,2) NOT NULL,
    `daily_budget_credit` DECIMAL(14,2) NOT NULL,
    `state` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`version`),
    CONSTRAINT `ck_sign_rule_range` CHECK (`min_credit` > 0 AND `max_credit` >= `min_credit` AND `max_credit` <= 1000000),
    CONSTRAINT `ck_sign_rule_limits` CHECK (`holding_threshold` > 0 AND `daily_budget_credit` >= `max_credit`),
    CONSTRAINT `ck_sign_rule_state` CHECK (`state` IN ('ACTIVE', 'PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='market 随机签到发布版本；用户首次准备时冻结快照';

INSERT INTO `reward_sign_rule` (`version`, `min_credit`, `max_credit`, `holding_threshold`, `daily_budget_credit`)
VALUES (1, 15, 25, 500.00, 5000.00)
ON DUPLICATE KEY UPDATE `version` = VALUES(`version`);

INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__calendar_sign_rewards', 'Versioned random sign rules with legacy business keys and rebate snapshots')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);
