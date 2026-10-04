-- Origin: z-credit-award-task-outbox.sql
CREATE TABLE IF NOT EXISTS `credit_award_task_000` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT                       COMMENT 'Auto-increment row id',
    `user_id`         VARCHAR(32)  NOT NULL                                      COMMENT 'User id (shard key)',
    `award_order_id`  VARCHAR(64)  NOT NULL                                      COMMENT 'Idempotency key — orderId from UserAwardRecordEntity; unique per award dispatch',
    `credit_amount`   DECIMAL(10,2) NOT NULL                                     COMMENT 'Credit amount to issue to user',
    `state`           VARCHAR(16)  NOT NULL DEFAULT 'pending'                    COMMENT 'pending | dispatched | failed',
    `retry_count`     TINYINT      NOT NULL DEFAULT 0                            COMMENT 'Number of failed dispatch attempts',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP            COMMENT 'Row creation time',
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
                                            ON UPDATE CURRENT_TIMESTAMP         COMMENT 'Last update time',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_award_order_id` (`user_id`, `award_order_id`),
    KEY `idx_state_retry` (`state`, `retry_count`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Award credit outbox';

CREATE TABLE IF NOT EXISTS `credit_award_task_001` LIKE `credit_award_task_000`;
CREATE TABLE IF NOT EXISTS `credit_award_task_002` LIKE `credit_award_task_000`;
CREATE TABLE IF NOT EXISTS `credit_award_task_003` LIKE `credit_award_task_000`;


-- Origin: z-reconcile-tables.sql
CREATE TABLE IF NOT EXISTS `mq_dead_letter` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT,
    `message_id`   VARCHAR(128) NOT NULL,
    `business_message_id` VARCHAR(128) NOT NULL DEFAULT '',
    `queue`           VARCHAR(128) NOT NULL,
    `payload`      TEXT         NOT NULL,
    `state`        VARCHAR(16)  NOT NULL DEFAULT 'pending',
    `retry_count`  TINYINT      NOT NULL DEFAULT 0,
    `consume_fail_count` TINYINT NOT NULL DEFAULT 0,
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_message_id` (`message_id`),
    KEY `idx_business_state` (`business_message_id`, `state`),
    KEY `idx_state_retry` (`state`, `retry_count`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

CREATE TABLE IF NOT EXISTS `chat_credit_session` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT,
    `user_id`       VARCHAR(32)  NOT NULL,
    `request_id`    VARCHAR(64)  NOT NULL,
    `deducted`      TINYINT(1)   NOT NULL DEFAULT 0,
    `deduct_amount` INT          NOT NULL DEFAULT 0,
    `deduct_state`  VARCHAR(16)  NOT NULL DEFAULT 'deducted',
    `refund_state`  VARCHAR(16)  NOT NULL DEFAULT 'none' COMMENT 'none | pending | refunding | refunded | manual_pending',
    `retry_count`   TINYINT      NOT NULL DEFAULT 0,
    `last_error`    VARCHAR(512) DEFAULT NULL,
    `next_retry_time` DATETIME   DEFAULT NULL,
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_user_request` (`user_id`, `request_id`),
    KEY `idx_refund_pending` (`refund_state`, `next_retry_time`, `retry_count`, `create_time`),
    KEY `idx_deduct_state` (`deduct_state`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `strategy_award_stock_confirm_task` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `user_id`         VARCHAR(32)  NOT NULL,
    `order_id`        VARCHAR(64)  NOT NULL,
    `strategy_id`     BIGINT       NOT NULL,
    `award_id`        INT          NOT NULL,
    `reservation_id`  VARCHAR(64)  NOT NULL,
    `lock_surplus`    BIGINT       DEFAULT NULL,
    `state`           VARCHAR(16)  NOT NULL DEFAULT 'pending',
    `retry_count`     TINYINT      NOT NULL DEFAULT 0,
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_order_id` (`user_id`, `order_id`),
    KEY `idx_state_retry` (`state`, `retry_count`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 配额扣减幂等账本。account-service 按用户 ID 路由物理表，
-- 因此两个账户分片中都必须存在全部 4 张表。
CREATE TABLE IF NOT EXISTS `raffle_quota_decrement_ledger_000` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT,
    `user_id`         VARCHAR(128) NOT NULL,
    `activity_id`     BIGINT       NOT NULL,
    `out_business_no` VARCHAR(64)  NOT NULL,
    `month`           VARCHAR(7)   NOT NULL,
    `day`             VARCHAR(10)  NOT NULL,
    `status`          VARCHAR(16)  NOT NULL DEFAULT 'applied',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uq_user_activity_biz` (`user_id`, `activity_id`, `out_business_no`),
    KEY `idx_status_create` (`status`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `raffle_quota_decrement_ledger_001` LIKE `raffle_quota_decrement_ledger_000`;
CREATE TABLE IF NOT EXISTS `raffle_quota_decrement_ledger_002` LIKE `raffle_quota_decrement_ledger_000`;
CREATE TABLE IF NOT EXISTS `raffle_quota_decrement_ledger_003` LIKE `raffle_quota_decrement_ledger_000`;


-- Origin: z-bounded-retry-states.sql
-- V20260719__bounded_retry_states：针对复用 MySQL 卷的增量迁移。
-- 新建 Docker 卷已从完整 schema dump 和 z-reconcile-tables.sql 获得这些列；
-- 本文件为旧卷明确同一契约，并在中央小型账本中记录已应用的版本。

CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version`      VARCHAR(64)  NOT NULL,
    `description`  VARCHAR(255) NOT NULL,
    `applied_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Big Market schema migration ledger';

DROP PROCEDURE IF EXISTS `ensure_bounded_retry_column`;
DELIMITER $$
CREATE PROCEDURE `ensure_bounded_retry_column`(
    IN p_schema VARCHAR(64), IN p_table VARCHAR(64), IN p_column VARCHAR(64), IN p_definition TEXT
)
BEGIN
    -- Fresh initialization creates chat_credit_session later in z-reconcile-tables.sql.
    -- Its complete CREATE already includes these columns; only alter existing tables.
    IF EXISTS (
        SELECT 1 FROM information_schema.tables
        WHERE table_schema = p_schema AND table_name = p_table
    ) AND NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = p_schema AND table_name = p_table AND column_name = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_schema, '`.`', p_table, '` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE bounded_retry_stmt FROM @ddl;
        EXECUTE bounded_retry_stmt;
        DEALLOCATE PREPARE bounded_retry_stmt;
    END IF;
END$$
DELIMITER ;

CALL `ensure_bounded_retry_column`(DATABASE(), 'task', 'retry_count', 'TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT ''发送失败次数'' AFTER `state`');
CALL `ensure_bounded_retry_column`(DATABASE(), 'task', 'next_retry_time', 'DATETIME NULL AFTER `retry_count`');
CALL `ensure_bounded_retry_column`(DATABASE(), 'task', 'last_error', 'VARCHAR(512) NULL AFTER `next_retry_time`');
CALL `ensure_bounded_retry_column`(DATABASE(), 'chat_credit_session', 'last_error', 'VARCHAR(512) NULL AFTER `retry_count`');
CALL `ensure_bounded_retry_column`(DATABASE(), 'chat_credit_session', 'next_retry_time', 'DATETIME NULL AFTER `last_error`');

DROP PROCEDURE IF EXISTS `ensure_bounded_retry_column`;
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20260719__bounded_retry_states', 'Add bounded retry metadata and manual-pending states')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`), `applied_time` = CURRENT_TIMESTAMP;

-- Origin: z-history-query-indexes.sql
-- V20260812__history_query_indexes：针对复用 MySQL 卷的增量迁移。
-- 将 user_award_record_00X / user_credit_order_00X 上的单列 idx_user_id
-- 替换为联合索引，使服务端抽奖历史 / 积分账本查询
-- （where user_id = ? order by award_time|create_time desc limit 50）避免 filesort。
-- 新建 Docker 卷已从 schema dump 获得联合索引；本文件可幂等重复执行。

CREATE TABLE IF NOT EXISTS `schema_migration` (
    `version`      VARCHAR(64)  NOT NULL,
    `description`  VARCHAR(255) NOT NULL,
    `applied_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Big Market schema migration ledger';

DROP PROCEDURE IF EXISTS `ensure_history_query_index`;
DELIMITER $$
CREATE PROCEDURE `ensure_history_query_index`(
    IN p_schema VARCHAR(64), IN p_table VARCHAR(64),
    IN p_index VARCHAR(64), IN p_columns VARCHAR(255), IN p_drop_index VARCHAR(64)
)
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.tables
        WHERE table_schema = p_schema AND table_name = p_table
    ) THEN
        IF NOT EXISTS (
            SELECT 1 FROM information_schema.statistics
            WHERE table_schema = p_schema AND table_name = p_table AND index_name = p_index
        ) THEN
            SET @ddl = CONCAT('ALTER TABLE `', p_schema, '`.`', p_table, '` ADD INDEX `', p_index, '` (', p_columns, ')');
            PREPARE history_idx_stmt FROM @ddl;
            EXECUTE history_idx_stmt;
            DEALLOCATE PREPARE history_idx_stmt;
        END IF;
        IF EXISTS (
            SELECT 1 FROM information_schema.statistics
            WHERE table_schema = p_schema AND table_name = p_table AND index_name = p_drop_index
        ) THEN
            SET @ddl = CONCAT('ALTER TABLE `', p_schema, '`.`', p_table, '` DROP INDEX `', p_drop_index, '`');
            PREPARE history_idx_stmt FROM @ddl;
            EXECUTE history_idx_stmt;
            DEALLOCATE PREPARE history_idx_stmt;
        END IF;
    END IF;
END$$
DELIMITER ;

CALL `ensure_history_query_index`(DATABASE(), 'user_award_record_000', 'idx_user_id_award_time', '`user_id`,`award_time`', 'idx_user_id');
CALL `ensure_history_query_index`(DATABASE(), 'user_award_record_001', 'idx_user_id_award_time', '`user_id`,`award_time`', 'idx_user_id');
CALL `ensure_history_query_index`(DATABASE(), 'user_award_record_002', 'idx_user_id_award_time', '`user_id`,`award_time`', 'idx_user_id');
CALL `ensure_history_query_index`(DATABASE(), 'user_award_record_003', 'idx_user_id_award_time', '`user_id`,`award_time`', 'idx_user_id');

CALL `ensure_history_query_index`(DATABASE(), 'user_credit_order_000', 'idx_user_id_create_time', '`user_id`,`create_time`', 'idx_user_id');
CALL `ensure_history_query_index`(DATABASE(), 'user_credit_order_001', 'idx_user_id_create_time', '`user_id`,`create_time`', 'idx_user_id');
CALL `ensure_history_query_index`(DATABASE(), 'user_credit_order_002', 'idx_user_id_create_time', '`user_id`,`create_time`', 'idx_user_id');
CALL `ensure_history_query_index`(DATABASE(), 'user_credit_order_003', 'idx_user_id_create_time', '`user_id`,`create_time`', 'idx_user_id');

DROP PROCEDURE IF EXISTS `ensure_history_query_index`;
INSERT INTO `schema_migration` (`version`, `description`)
VALUES ('V20260812__history_query_indexes', 'Composite (user_id, time) indexes for draw-history and credit-ledger queries')
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`), `applied_time` = CURRENT_TIMESTAMP;

-- Origin: z-chat-invocation-bills.sql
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


-- Origin: z-credit-grant-operations.sql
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


-- Origin: z-reward-claims.sql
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


-- Origin: z-task-progress.sql
CREATE TABLE IF NOT EXISTS `user_task_event` (
    `user_id` VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    `event_id` VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `event_type` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `order_id` VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `activity_id` BIGINT NOT NULL,
    `occurred_at` BIGINT NOT NULL COMMENT 'Original fact epoch milliseconds, whole seconds',
    `result_version` INT NOT NULL,
    `input_hash` CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`,`event_id`),
    UNIQUE KEY `uq_task_event_source` (`user_id`,`event_type`,`order_id`),
    CONSTRAINT `ck_task_event_result` CHECK (`event_type`='RAFFLE_DRAW_COMPLETED'
        AND `result_version`=1 AND `activity_id`>0 AND `occurred_at`>0 AND MOD(`occurred_at`,1000)=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='market verified event receipts; immutable fingerprint';

CREATE TABLE IF NOT EXISTS `user_reward_task_progress` (
    `user_id` VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    `task_id` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `scope_key` VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `window_key` VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `rule_version` INT NOT NULL,
    `progress_count` INT NOT NULL,
    `target_count` INT NOT NULL,
    `state` VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `source_event_id` VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `source_order_id` VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `achieved_at` BIGINT NOT NULL COMMENT 'Original fact time, independent of receipt time',
    `create_time` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`user_id`,`task_id`,`scope_key`,`window_key`),
    CONSTRAINT `ck_first_draw_progress` CHECK (`task_id`='first_draw' AND `scope_key`='global'
        AND `window_key`='lifetime' AND `rule_version`=1 AND `progress_count`=1
        AND `target_count`=1 AND `state`='ACHIEVED' AND `achieved_at`>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='market lifetime qualification; rule version does not reset eligibility';

