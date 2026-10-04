CREATE TABLE IF NOT EXISTS ai_request_gate (
 user_id VARCHAR(32) NOT NULL, request_id VARCHAR(64) NOT NULL, input_hash CHAR(64) NOT NULL,
 state VARCHAR(16) NOT NULL, invocation_id VARCHAR(64) DEFAULT NULL, reason VARCHAR(300) DEFAULT NULL,
 PRIMARY KEY(user_id,request_id), CHECK(state IN ('OPEN','ACCEPTED','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
-- Existing accepted operations remain recoverable by their original request id and content hash.
INSERT IGNORE INTO ai_request_gate (user_id,request_id,input_hash,state,invocation_id)
 SELECT user_id,request_id,request_hash,'ACCEPTED',invocation_id FROM ai_invocation;

DROP PROCEDURE IF EXISTS extend_review_user_columns;
DELIMITER $$
CREATE PROCEDURE extend_review_user_columns()
BEGIN
 IF EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ai_tool_task' AND column_name='result' AND data_type<>'mediumtext') THEN
  ALTER TABLE ai_tool_task MODIFY COLUMN result MEDIUMTEXT DEFAULT NULL;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='entitlement_grant_operation' AND column_name='granted_at') THEN
  ALTER TABLE entitlement_grant_operation ADD COLUMN granted_at BIGINT DEFAULT NULL;
 END IF;
END$$
DELIMITER ;
CALL extend_review_user_columns();
DROP PROCEDURE IF EXISTS extend_review_user_columns;
-- Do not fabricate historical grant timestamps from user_entitlement_batch.not_before.

-- Admissions and game recovery must be paused during migration. Repair earlier midnight bindings
-- from their persisted start fact, independent of the MySQL session time zone. Money windows stay intact.
UPDATE user_game SET day_key=DATE_FORMAT(TIMESTAMPADD(SECOND,FLOOR(started_at/1000)+28800,'1970-01-01 00:00:00'),'%Y%m%d')
 WHERE started_at IS NOT NULL;
UPDATE user_game_day SET started_count=0;
INSERT INTO user_game_day (user_id,day_key,started_count)
 SELECT user_id,day_key,LEAST(COUNT(*),2) FROM user_game WHERE started_at IS NOT NULL GROUP BY user_id,day_key
ON DUPLICATE KEY UPDATE started_count=VALUES(started_count);
-- Historical over-limit days remain visible in user_game; their admission counter is saturated at two.
