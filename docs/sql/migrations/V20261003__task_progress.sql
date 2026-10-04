-- E1B-04b: verified first-draw events and lifetime qualification; no automatic grant.
-- Enable storage after migration, declare task_progress / DLQ, then enable producers.
USE `big_market_01`;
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

USE `big_market_02`;
CREATE TABLE IF NOT EXISTS `user_task_event` LIKE `big_market_01`.`user_task_event`;
CREATE TABLE IF NOT EXISTS `user_reward_task_progress` LIKE `big_market_01`.`user_reward_task_progress`;

USE `big_market`;
INSERT INTO `schema_migration` (`version`,`description`)
VALUES ('V20261003__task_progress','Verified first-draw event receipts and lifetime progress; manual claim retained')
ON DUPLICATE KEY UPDATE `description`=VALUES(`description`);
