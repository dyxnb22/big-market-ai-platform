-- V20261003__reward_claims：首抽奖励定义、中央预算与分片领取意图。
-- 仅新增；30 P / 3000 P 是首批学习种子。扩展入口默认关闭，既有抽奖不自动触发领取。
USE `big_market`;

CREATE TABLE IF NOT EXISTS `reward_budget` (
    `budget_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `total_credit` DECIMAL(14,2) NOT NULL,
    `held_credit` DECIMAL(14,2) NOT NULL DEFAULT 0,
    `used_credit` DECIMAL(14,2) NOT NULL DEFAULT 0,
    `state` VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`budget_id`),
    CONSTRAINT `ck_reward_budget_balance` CHECK (`total_credit` >= 0 AND `held_credit` >= 0
        AND `used_credit` >= 0 AND `held_credit` + `used_credit` <= `total_credit`),
    CONSTRAINT `ck_reward_budget_state` CHECK (`state` IN ('OPEN', 'PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='market 奖励预算；与真实模型资源成本分开';

CREATE TABLE IF NOT EXISTS `reward_rule` (
    `rule_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `version` INT UNSIGNED NOT NULL,
    `title` VARCHAR(128) NOT NULL,
    `budget_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `reward_credit` DECIMAL(10,2) NOT NULL,
    `state` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`rule_id`, `version`),
    CONSTRAINT `ck_reward_rule_amount` CHECK (`reward_credit` > 0),
    CONSTRAINT `ck_reward_rule_state` CHECK (`state` IN ('ACTIVE', 'PAUSED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='发布后追加版本，不覆盖已接受领取的快照';

CREATE TABLE IF NOT EXISTS `reward_budget_reservation` (
    `operation_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `user_id` VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    `claim_id` CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `budget_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `reward_credit` DECIMAL(10,2) NOT NULL,
    `out_business_no` VARCHAR(64) NOT NULL,
    `trade_name` VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `holding_threshold` DECIMAL(10,2) DEFAULT NULL,
    `state` VARCHAR(16) NOT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`operation_id`),
    KEY `idx_reward_reservation_user_claim` (`user_id`, `claim_id`),
    KEY `idx_reward_reservation_budget_state` (`budget_id`, `state`, `update_time`),
    CONSTRAINT `ck_reward_reservation_amount` CHECK (`reward_credit` > 0),
    CONSTRAINT `ck_reward_reservation_state` CHECK (`state` IN ('HELD', 'USED', 'RELEASED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='market 原操作授予快照；确认账户终态前保留预算';

INSERT INTO `reward_budget` (`budget_id`, `total_credit`) VALUES ('first_draw_v1', 3000.00)
ON DUPLICATE KEY UPDATE `budget_id` = VALUES(`budget_id`);
INSERT INTO `reward_rule` (`rule_id`, `version`, `title`, `budget_id`, `reward_credit`, `state`)
VALUES ('first_draw', 1, '首次参与抽奖', 'first_draw_v1', 30.00, 'ACTIVE')
ON DUPLICATE KEY UPDATE `rule_id` = VALUES(`rule_id`);

USE `big_market_01`;
CREATE TABLE IF NOT EXISTS `user_reward_claim` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `claim_id` CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `user_id` VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    `task_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `scope_key` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `window_key` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `rule_version` INT UNSIGNED NOT NULL,
    `budget_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `reward_credit` DECIMAL(10,2) NOT NULL,
    `source_reference` VARCHAR(64) NOT NULL,
    `out_business_no` VARCHAR(64) NOT NULL,
    `trade_name` VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `holding_threshold` DECIMAL(10,2) DEFAULT NULL,
    `sign_quota_sku` BIGINT DEFAULT NULL,
    `attempt` INT UNSIGNED NOT NULL DEFAULT 1,
    `operation_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `state` VARCHAR(24) NOT NULL,
    `credit_order_id` VARCHAR(12) DEFAULT NULL,
    `last_error` VARCHAR(256) DEFAULT NULL,
    `reconcile_count` INT UNSIGNED NOT NULL DEFAULT 0,
    `next_reconcile_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `last_dispatch_time` DATETIME(3) DEFAULT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_reward_claim_id` (`claim_id`),
    UNIQUE KEY `uq_reward_eligibility` (`user_id`, `task_id`, `scope_key`, `window_key`),
    UNIQUE KEY `uq_reward_operation` (`operation_id`),
    KEY `idx_reward_claim_pending` (`state`, `next_reconcile_time`, `id`),
    CONSTRAINT `ck_reward_claim_amount` CHECK (`reward_credit` > 0),
    CONSTRAINT `ck_reward_claim_attempt` CHECK (`attempt` > 0),
    CONSTRAINT `ck_reward_claim_state` CHECK (`state` IN ('prepared', 'dispatching', 'delivered', 'declined'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='market 用户领取意图；资格唯一键不包含规则版本';

USE `big_market_02`;
CREATE TABLE IF NOT EXISTS `user_reward_claim` LIKE `big_market_01`.`user_reward_claim`;

USE `big_market`;
CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version` VARCHAR(64) NOT NULL,
    `description` VARCHAR(255) NOT NULL,
    `applied_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__reward_claims', 'First draw reward claims, held budget and bounded recovery')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);

-- 新 XXL handler 使用 app_name 查找现有 message-job 执行器组；默认暂停。
-- 重复迁移保留管理员已选择的状态；迁移后核对注册，再启用。
USE `xxl_job`;
INSERT INTO `xxl_job_info` (`job_group`, `job_desc`, `add_time`, `update_time`, `author`, `alarm_email`,
    `schedule_type`, `schedule_conf`, `misfire_strategy`, `executor_route_strategy`, `executor_handler`,
    `executor_param`, `executor_block_strategy`, `executor_timeout`, `executor_fail_retry_count`,
    `glue_type`, `glue_source`, `glue_remark`, `glue_updatetime`, `child_jobid`, `trigger_status`,
    `trigger_last_time`, `trigger_next_time`)
SELECT g.id, CONCAT('奖励领取接续(', h.shard_name, ')'), NOW(), NOW(), 'Big Market', '',
    'CRON', '0/30 * * * * ?', 'DO_NOTHING', 'FIRST', h.handler,
    '', 'SERIAL_EXECUTION', 90, 0, 'BEAN', '', '扩展迁移后核对注册，再启用', NOW(), '', 0, 0, 0
FROM `xxl_job_group` g
CROSS JOIN (
    SELECT 'RewardClaimReconcileJob_DB1' AS handler, 'DB1' AS shard_name
    UNION ALL SELECT 'RewardClaimReconcileJob_DB2', 'DB2'
) h
WHERE g.app_name = 'big-market-message-job'
  AND NOT EXISTS (SELECT 1 FROM `xxl_job_info` j WHERE j.job_group = g.id AND j.executor_handler = h.handler);
