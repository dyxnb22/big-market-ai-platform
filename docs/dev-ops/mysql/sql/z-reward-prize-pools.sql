-- V20261003__activity_prize_pools: central bounded pools and durable admission tickets.
-- Apply after reward_claims; feature flags remain off, recovery seed remains paused.
USE `big_market`;
CREATE TABLE IF NOT EXISTS `activity_prize_pool` (
  `pool_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `activity_id` BIGINT NOT NULL,
  `strategy_id` BIGINT NOT NULL,
  `sku` BIGINT NOT NULL,
  `version` INT NOT NULL,
  `title` VARCHAR(64) NOT NULL,
  `description` VARCHAR(128) NOT NULL,
  `budget_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `state` VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
  `display_from` DATETIME(3) NOT NULL,
  `display_until` DATETIME(3) NOT NULL,
  `opens_at` DATETIME(3) NOT NULL,
  `closes_at` DATETIME(3) NOT NULL,
  `per_user_limit` INT NOT NULL,
  `per_day_limit` INT NOT NULL,
  `fallback_award_id` INT NOT NULL,
  `entry_credit` DECIMAL(10,2) NOT NULL,
  `maximum_credit` DECIMAL(14,2) NOT NULL,
  `held_credit` DECIMAL(14,2) NOT NULL DEFAULT 0,
  `used_credit` DECIMAL(14,2) NOT NULL DEFAULT 0,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`pool_id`),
  UNIQUE KEY `uq_pool_activity` (`activity_id`),
  UNIQUE KEY `uq_pool_strategy` (`strategy_id`),
  UNIQUE KEY `uq_pool_sku` (`sku`),
  KEY `idx_pool_display` (`state`,`display_until`),
  CONSTRAINT `ck_pool_balance` CHECK (`maximum_credit` > 0 AND `held_credit` >= 0 AND `used_credit` >= 0
      AND `held_credit` + `used_credit` <= `maximum_credit`),
  CONSTRAINT `ck_pool_state` CHECK (`state` IN ('DRAFT','ARMING','PUBLISHED','PAUSED','CLOSED')),
  CONSTRAINT `ck_pool_window` CHECK (`display_from` <= `opens_at` AND `opens_at` < `closes_at` AND `closes_at` <= `display_until`),
  CONSTRAINT `ck_pool_limits` CHECK (`per_day_limit` > 0 AND `per_user_limit` >= `per_day_limit`),
  CONSTRAINT `ck_pool_entry` CHECK (`entry_credit` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='immutable activity version; reserves stock times credit upper bound';

CREATE TABLE IF NOT EXISTS `activity_pool_prize` (
  `pool_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `award_id` INT NOT NULL,
  `title` VARCHAR(128) NOT NULL,
  `stock` INT NOT NULL,
  `allocated` INT NOT NULL DEFAULT 0,
  `min_credit` INT NOT NULL,
  `max_credit` INT NOT NULL,
  `probability` DECIMAL(5,4) NOT NULL,
  `sort` INT NOT NULL,
  PRIMARY KEY (`pool_id`,`award_id`),
  UNIQUE KEY `uq_pool_prize_id` (`award_id`),
  CONSTRAINT `ck_pool_prize_stock` CHECK (`stock` > 0 AND `allocated` >= 0 AND `allocated` <= `stock`),
  CONSTRAINT `ck_pool_prize_amount` CHECK (`min_credit` > 0 AND `max_credit` >= `min_credit`),
  CONSTRAINT `ck_pool_prize_rate` CHECK (`probability` > 0 AND `probability` <= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `activity_pool_ticket` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `pool_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `user_id` VARCHAR(32) COLLATE utf8mb4_bin NOT NULL,
  `request_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `order_id` VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `claim_id` CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `activity_id` BIGINT NOT NULL,
  `strategy_id` BIGINT NOT NULL,
  `order_time` DATETIME(3) NOT NULL,
  `end_time` DATETIME(3) NOT NULL,
  `site_day` CHAR(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `state` VARCHAR(16) NOT NULL,
  `award_id` INT DEFAULT NULL,
  `award_title` VARCHAR(128) DEFAULT NULL,
  `award_sort` INT DEFAULT NULL,
  `reward_credit` DECIMAL(10,2) DEFAULT NULL,
  `upper_credit` DECIMAL(10,2) DEFAULT NULL,
  `stock_surplus` BIGINT DEFAULT NULL,
  `recovery_count` INT NOT NULL DEFAULT 0,
  `next_recovery_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_pool_request` (`user_id`,`activity_id`,`request_id`),
  UNIQUE KEY `uq_pool_order` (`order_id`),
  UNIQUE KEY `uq_pool_claim` (`claim_id`),
  KEY `idx_pool_user_day` (`pool_id`,`user_id`,`site_day`,`state`),
  KEY `idx_pool_pending` (`state`,`next_recovery_time`,`id`),
  KEY `idx_pool_close` (`pool_id`,`state`),
  CONSTRAINT `ck_pool_ticket_state` CHECK (`state` IN ('PREPARED','CREATING','ADMITTED','SNAPSHOT','STORED','FAILING','FAILED','DELIVERED','DECLINED')),
  CONSTRAINT `ck_pool_ticket_amount` CHECK (`reward_credit` IS NULL OR (`reward_credit` > 0 AND `upper_credit` >= `reward_credit`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='request identity before quota; unknown results prevent pool closure';

CREATE TABLE IF NOT EXISTS `activity_pool_audit` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `pool_id` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `operator_id` VARCHAR(64) NOT NULL,
  `action` VARCHAR(16) NOT NULL,
  `resulting_state` VARCHAR(16) NOT NULL,
  `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_pool_audit` (`pool_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='publication audit; never stores administrator credentials';

INSERT INTO `reward_budget` (`budget_id`,`total_credit`) VALUES ('limited_pool_demo_v1',3000)
ON DUPLICATE KEY UPDATE `budget_id` = VALUES(`budget_id`);
INSERT INTO `schema_migration` (`version`,`description`)
VALUES ('V20261003__activity_prize_pools','Bounded activity pools, immutable prizes and durable admissions')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);

USE `xxl_job`;
INSERT INTO `xxl_job_info` (`job_group`,`job_desc`,`add_time`,`update_time`,`author`,`alarm_email`,
    `schedule_type`,`schedule_conf`,`misfire_strategy`,`executor_route_strategy`,`executor_handler`,
    `executor_param`,`executor_block_strategy`,`executor_timeout`,`executor_fail_retry_count`,
    `glue_type`,`glue_source`,`glue_remark`,`glue_updatetime`,`child_jobid`,`trigger_status`,`trigger_last_time`,`trigger_next_time`)
SELECT g.id,'有限活动奖池接续',NOW(),NOW(),'Big Market','',
    'CRON','0/30 * * * * ?','DO_NOTHING','FIRST','ActivityPoolReconcileJob',
    '','SERIAL_EXECUTION',90,0,'BEAN','','迁移并核对注册后启用',NOW(),'',0,0,0
FROM `xxl_job_group` g WHERE g.app_name = 'big-market-message-job'
AND NOT EXISTS (SELECT 1 FROM `xxl_job_info` j WHERE j.job_group = g.id AND j.executor_handler = 'ActivityPoolReconcileJob');
