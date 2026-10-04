USE `xxl_job`;

INSERT INTO `xxl_job_info` (`job_group`, `job_desc`, `add_time`, `update_time`, `author`, `alarm_email`,
    `schedule_type`, `schedule_conf`, `misfire_strategy`, `executor_route_strategy`, `executor_handler`,
    `executor_param`, `executor_block_strategy`, `executor_timeout`, `executor_fail_retry_count`,
    `glue_type`, `glue_source`, `glue_remark`, `glue_updatetime`, `child_jobid`, `trigger_status`,
    `trigger_last_time`, `trigger_next_time`)
SELECT g.id, CONCAT('平台资产与调用接续(', h.shard_name, ')'), NOW(), NOW(), 'Big Market', '',
    'CRON', '0/30 * * * * ?', 'DO_NOTHING', 'FIRST', h.handler,
    '', 'SERIAL_EXECUTION', 90, 0, 'BEAN', '', '扩展迁移后核对注册，再启用', NOW(), '', 0, 0, 0
FROM `xxl_job_group` g
CROSS JOIN (
    SELECT 'AssetAndInvocationRecoveryJob_DB1' AS handler, 'DB1' AS shard_name
    UNION ALL SELECT 'AssetAndInvocationRecoveryJob_DB2', 'DB2'
    UNION ALL SELECT 'PlatformWorkflowRecoveryJob_DB1', 'DB1'
    UNION ALL SELECT 'PlatformWorkflowRecoveryJob_DB2', 'DB2'
) h
WHERE g.app_name = 'big-market-message-job'
  AND NOT EXISTS (SELECT 1 FROM `xxl_job_info` j WHERE j.job_group = g.id AND j.executor_handler = h.handler);
