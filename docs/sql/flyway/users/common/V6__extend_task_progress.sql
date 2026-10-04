-- Preserve first_draw keys and facts, while adding the independently verified paid AI/game matchers.
DROP PROCEDURE IF EXISTS extend_platform_task_progress;
DELIMITER $$
CREATE PROCEDURE extend_platform_task_progress()
BEGIN
 IF EXISTS(SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND table_name='user_reward_task_progress' AND constraint_name='ck_first_draw_progress') THEN
  ALTER TABLE user_reward_task_progress DROP CHECK ck_first_draw_progress;
 END IF;
 ALTER TABLE user_reward_task_progress MODIFY COLUMN source_order_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL;
 IF NOT EXISTS(SELECT 1 FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND table_name='user_reward_task_progress' AND constraint_name='ck_platform_task_progress') THEN
  ALTER TABLE user_reward_task_progress ADD CONSTRAINT ck_platform_task_progress CHECK (
   task_id IN ('first_draw','first_model_use','first_game') AND scope_key='global' AND window_key='lifetime'
   AND rule_version=1 AND progress_count=1 AND target_count=1 AND state='ACHIEVED' AND achieved_at>0);
 END IF;
END$$
DELIMITER ;
CALL extend_platform_task_progress();
DROP PROCEDURE IF EXISTS extend_platform_task_progress;
