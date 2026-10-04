-- Origin: z-auth-user.sql
CREATE TABLE IF NOT EXISTS `auth_user` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '自增ID',
  `user_id` varchar(64) NOT NULL COMMENT '登录用户标识',
  `password_hash` varchar(255) NOT NULL COMMENT 'Argon2id 密码哈希',
  `status` varchar(16) NOT NULL DEFAULT 'active' COMMENT '账号状态（active、disabled）',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_auth_user_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Auth 用户凭证';

CREATE TABLE IF NOT EXISTS `schema_migration` (
  `version` varchar(64) NOT NULL,
  `description` varchar(255) NOT NULL,
  `applied_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__auth_user', 'Auth-owned persistent credentials; initialization never overwrites existing users')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);

-- Origin: z-identity-users.sql
DROP PROCEDURE IF EXISTS `ensure_auth_identity_column`;
DELIMITER $$
CREATE PROCEDURE `ensure_auth_identity_column`(IN p_column VARCHAR(64), IN p_definition TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema='big_market' AND table_name='auth_user' AND column_name=p_column
    ) THEN
        SET @auth_identity_ddl = CONCAT('ALTER TABLE `auth_user` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE auth_identity_stmt FROM @auth_identity_ddl;
        EXECUTE auth_identity_stmt;
        DEALLOCATE PREPARE auth_identity_stmt;
    END IF;
END$$
DELIMITER ;

CALL `ensure_auth_identity_column`('login_name', 'VARCHAR(64) NULL COMMENT ''Login alias; never a business ledger key''');
CALL `ensure_auth_identity_column`('token_version', 'BIGINT NOT NULL DEFAULT 1 COMMENT ''Access changes invalidate older sessions''');
CALL `ensure_auth_identity_column`('roles_initialized', 'BOOLEAN NOT NULL DEFAULT FALSE COMMENT ''One-time bootstrap; revoked roles are never re-seeded''');
DROP PROCEDURE IF EXISTS `ensure_auth_identity_column`;

-- Only missing aliases are filled. Do not rename an account or rewrite its business user_id.
UPDATE `auth_user` SET `login_name`=`user_id` WHERE `login_name` IS NULL;
ALTER TABLE `auth_user` MODIFY COLUMN `login_name` VARCHAR(64) NOT NULL COMMENT 'Login alias; never a business ledger key';

DROP PROCEDURE IF EXISTS `ensure_auth_login_index`;
DELIMITER $$
CREATE PROCEDURE `ensure_auth_login_index`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.statistics
        WHERE table_schema='big_market' AND table_name='auth_user' AND index_name='uq_auth_user_login_name'
    ) THEN
        ALTER TABLE `auth_user` ADD UNIQUE KEY `uq_auth_user_login_name` (`login_name`);
    END IF;
END$$
DELIMITER ;
CALL `ensure_auth_login_index`();
DROP PROCEDURE IF EXISTS `ensure_auth_login_index`;

CREATE TABLE IF NOT EXISTS `auth_user_role` (
    `user_id` VARCHAR(64) NOT NULL,
    `role` VARCHAR(16) NOT NULL,
    PRIMARY KEY (`user_id`, `role`),
    CONSTRAINT `fk_auth_user_role_user` FOREIGN KEY (`user_id`) REFERENCES `auth_user` (`user_id`),
    CONSTRAINT `ck_auth_user_role_name` CHECK (`role` IN ('USER','REVIEWER','OPERATOR','ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Auth-owned persistent access roles';

CREATE TABLE IF NOT EXISTS `auth_identity_lock` (
    `id` INT NOT NULL,
    PRIMARY KEY (`id`)
) ENGINE=InnoDB COMMENT='Serializes access changes and last-active-admin protection';
INSERT INTO `auth_identity_lock` (`id`) VALUES (1) ON DUPLICATE KEY UPDATE `id`=`id`;

-- Roles are initialized once by Auth using configured seed-admin-user-ids.
-- Migration reruns do not enable accounts, reset passwords/versions, or regrant roles.
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__auth_identity', 'Immutable business user IDs, unique login aliases and versioned persistent access')
ON DUPLICATE KEY UPDATE `description`=VALUES(`description`);

-- Origin: z-reconcile-tables.sql
CREATE TABLE IF NOT EXISTS `strategy_award_stock_decrement_ledger` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `reservation_id`  VARCHAR(64)  NOT NULL,
    `strategy_id`     BIGINT       NOT NULL,
    `award_id`        INT          NOT NULL,
    `lock_surplus`    BIGINT       DEFAULT NULL,
    `status`          VARCHAR(16)  NOT NULL DEFAULT 'applied',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_reservation_id` (`reservation_id`),
    KEY `idx_strategy_award` (`strategy_id`, `award_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `activity_sku_stock_decrement_ledger` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `sku`             BIGINT       NOT NULL,
    `activity_id`     BIGINT       DEFAULT NULL,
    `lock_surplus`    BIGINT       NOT NULL,
    `reservation_id`  VARCHAR(128) DEFAULT NULL,
    `status`          VARCHAR(16)  NOT NULL DEFAULT 'applied',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_sku_lock_surplus` (`sku`, `lock_surplus`),
    KEY `idx_activity` (`activity_id`),
    KEY `idx_reservation` (`reservation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `activity_sku_stock_restore_ledger` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `sku`             BIGINT       NOT NULL,
    `reservation_id`  VARCHAR(128) NOT NULL,
    `status`          VARCHAR(16) NOT NULL DEFAULT 'reserved',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_restore_reservation` (`reservation_id`),
    KEY `idx_restore_sku` (`sku`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 中央副本是跨服务补偿的独立交接记录。
-- 它有意放在用户所属的市场分片之外，这样市场分片故障不会抹掉唯一的
-- 待回滚/待继续记录。

-- Origin: z-reconcile-tables.sql
CREATE TABLE IF NOT EXISTS `pending_remote_write_task` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `out_business_no` VARCHAR(128) NOT NULL,
    `operation`       VARCHAR(32)  NOT NULL,
    `payload`         TEXT         NOT NULL,
    `state`           VARCHAR(24)  NOT NULL DEFAULT 'pending',
    `retry_count`     TINYINT      NOT NULL DEFAULT 0,
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_out_business_no_op` (`out_business_no`, `operation`),
    KEY `idx_state_retry` (`state`, `retry_count`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- Origin: z-chat-invocation-bills.sql
CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version` VARCHAR(64) NOT NULL,
    `description` VARCHAR(255) NOT NULL,
    `applied_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__chat_invocation_bills', 'Durable per-user chat requests, fixed-price snapshots and usage bills')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);

-- Origin: z-credit-grant-operations.sql
CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version` VARCHAR(64) NOT NULL,
    `description` VARCHAR(255) NOT NULL,
    `applied_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20261003__credit_grant_operations', 'Reward grant operation receipts and cancellation tombstones on user shards')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);

-- Origin: z-reward-claims.sql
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


-- Origin: z-reward-claims.sql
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

-- Origin: z-calendar-sign-rewards.sql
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

-- Origin: z-reward-prize-pools.sql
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


-- Origin: z-task-progress.sql
INSERT INTO `schema_migration` (`version`,`description`)
VALUES ('V20261003__task_progress','Verified first-draw event receipts and lifetime progress; manual claim retained')
ON DUPLICATE KEY UPDATE `description`=VALUES(`description`);
