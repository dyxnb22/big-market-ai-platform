#!/usr/bin/env bash
# 统一执行栈迁移：对账 DDL + XXL 种子 + 迁移后检查。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

MYSQL_CONTAINER="${MYSQL_CONTAINER:-mysql}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-123456}"
STAMP_FILE="${STACK_MIGRATION_STAMP:-data/stack-migration-stamp}"

echo "=== Stack migrations ==="

AUTH_USER_SQL="$ROOT/docs/dev-ops/mysql/sql/z-auth-user.sql"
if [ ! -f "$AUTH_USER_SQL" ]; then
  echo "FAIL: auth-user migration SQL missing: $AUTH_USER_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$AUTH_USER_SQL"
echo "Auth credential table ensured. Existing passwords and account states are retained."

AUTH_IDENTITY_SQL="$ROOT/docs/dev-ops/mysql/sql/z-identity-users.sql"
if [ ! -f "$AUTH_IDENTITY_SQL" ]; then
  echo "FAIL: auth identity migration SQL missing: $AUTH_IDENTITY_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$AUTH_IDENTITY_SQL"
echo "Auth login aliases and versioned roles ensured; business user IDs and existing access decisions are retained."

CREDIT_AWARD_OUTBOX_SQL="$ROOT/docs/dev-ops/mysql/sql/z-credit-award-task-outbox.sql"
if [ ! -f "$CREDIT_AWARD_OUTBOX_SQL" ]; then
  echo "FAIL: award-credit outbox migration SQL missing: $CREDIT_AWARD_OUTBOX_SQL" >&2
  exit 1
fi
# 初始化中断或旧卷尚未执行此文件时，必须在 message-job 启动校验前补齐分片。
# 原 DDL 使用 CREATE TABLE IF NOT EXISTS，保留已有发奖记录与业务来源唯一键。
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$CREDIT_AWARD_OUTBOX_SQL"
echo "Award-credit outbox shards ensured without changing existing receipts."

./scripts/apply-reconcile-ddl.sh
./scripts/apply-xxl-job-seeds.sh

BOUNDED_RETRY_SQL="$ROOT/docs/dev-ops/mysql/sql/z-bounded-retry-states.sql"
if [ ! -f "$BOUNDED_RETRY_SQL" ]; then
  echo "FAIL: bounded-retry migration SQL missing: $BOUNDED_RETRY_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$BOUNDED_RETRY_SQL"
echo "Bounded retry-state migration applied (V20260719__bounded_retry_states)."

HISTORY_INDEX_SQL="$ROOT/docs/dev-ops/mysql/sql/z-history-query-indexes.sql"
if [ ! -f "$HISTORY_INDEX_SQL" ]; then
  echo "FAIL: history-query index migration SQL missing: $HISTORY_INDEX_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$HISTORY_INDEX_SQL"
echo "History-query composite index migration applied (V20260812__history_query_indexes)."

CHAT_INVOCATION_SQL="$ROOT/docs/dev-ops/mysql/sql/z-chat-invocation-bills.sql"
if [ ! -f "$CHAT_INVOCATION_SQL" ]; then
  echo "FAIL: chat invocation migration SQL missing: $CHAT_INVOCATION_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$CHAT_INVOCATION_SQL"
echo "Durable chat invocation and bill tables applied (V20261003__chat_invocation_bills)."

CREDIT_GRANT_SQL="$ROOT/docs/dev-ops/mysql/sql/z-credit-grant-operations.sql"
if [ ! -f "$CREDIT_GRANT_SQL" ]; then
  echo "FAIL: credit grant operation migration SQL missing: $CREDIT_GRANT_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$CREDIT_GRANT_SQL"
echo "Reward grant operation receipts applied (V20261003__credit_grant_operations)."

REWARD_CLAIMS_SQL="$ROOT/docs/dev-ops/mysql/sql/z-reward-claims.sql"
if [ ! -f "$REWARD_CLAIMS_SQL" ]; then
  echo "FAIL: reward claim migration SQL missing: $REWARD_CLAIMS_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$REWARD_CLAIMS_SQL"
echo "Reward claims and paused recovery handlers seeded (V20261003__reward_claims)."

SIGN_REWARD_SQL="$ROOT/docs/dev-ops/mysql/sql/z-calendar-sign-rewards.sql"
if [ ! -f "$SIGN_REWARD_SQL" ]; then
  echo "FAIL: calendar sign reward migration SQL missing: $SIGN_REWARD_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$SIGN_REWARD_SQL"
echo "Random sign rule seed applied (V20261003__calendar_sign_rewards); sign mode remains legacy by default."

POOL_SQL="$ROOT/docs/dev-ops/mysql/sql/z-reward-prize-pools.sql"
if [ ! -f "$POOL_SQL" ]; then
  echo "FAIL: activity pool migration SQL missing: $POOL_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$POOL_SQL"
echo "Bounded activity pool tables and paused recovery seeded (V20261003__activity_prize_pools)."

TASK_PROGRESS_SQL="$ROOT/docs/dev-ops/mysql/sql/z-task-progress.sql"
if [ ! -f "$TASK_PROGRESS_SQL" ]; then
  echo "FAIL: task progress migration SQL missing: $TASK_PROGRESS_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$TASK_PROGRESS_SQL"
echo "Task event receipts and lifetime qualification ensured; new event producers remain disabled by default."

NACOS_PLATFORM_SQL="$ROOT/docs/dev-ops/mysql/sql/z-nacos-platform-config.sql"
if [ ! -f "$NACOS_PLATFORM_SQL" ]; then
  echo "FAIL: Nacos platform seed SQL missing: $NACOS_PLATFORM_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$NACOS_PLATFORM_SQL"
echo "Nacos platform DataIds ensured without overwriting existing configuration."

# Nacos 3.x 默认命名空间会同时写入空租户和公共租户。优先以空租户作为规范种子，
# 内容相同时保留公共租户；内容冲突时关闭流程；仅当公共租户缺失时才将空租户复制到公共租户，
# 以便 getConfig 始终有镜像可读。
conflict_count="$(docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "
USE nacos_config;
SELECT COUNT(*) FROM config_info p
JOIN config_info e
  ON p.data_id = e.data_id
 AND IFNULL(p.group_id,'') = IFNULL(e.group_id,'')
WHERE p.tenant_id = 'public'
  AND IFNULL(e.tenant_id,'') = ''
  AND p.data_id IN ('big-market-platform-config', 'big-market-runtime-switches')
  AND (p.content <> e.content OR IFNULL(p.md5,'') <> IFNULL(e.md5,''));
" 2>/dev/null | tr -d '[:space:]')"
if [ "${conflict_count:-0}" != "0" ]; then
  echo "FAIL: Nacos empty/public tenant content conflict for platform DataIds (count=${conflict_count}). Resolve manually before re-running migrations." >&2
  exit 1
fi

docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "
USE nacos_config;
INSERT INTO config_info
  (data_id, group_id, content, md5, gmt_create, gmt_modified, src_user, src_ip, app_name,
   tenant_id, c_desc, c_use, effect, type, c_schema, encrypted_data_key)
SELECT e.data_id, e.group_id, e.content, e.md5, NOW(), NOW(), e.src_user, e.src_ip, e.app_name,
       'public', e.c_desc, e.c_use, e.effect, e.type, e.c_schema, e.encrypted_data_key
FROM config_info e
LEFT JOIN config_info p
  ON p.data_id = e.data_id
 AND IFNULL(p.group_id,'') = IFNULL(e.group_id,'')
 AND p.tenant_id = 'public'
WHERE IFNULL(e.tenant_id,'') = ''
  AND e.data_id IN ('big-market-platform-config', 'big-market-runtime-switches')
  AND p.id IS NULL;
DELETE FROM config_info
 WHERE tenant_id = 'big-market'
   AND data_id IN ('big-market-platform-config', 'big-market-runtime-switches');
" >/dev/null
echo "Nacos platform configs normalized (empty SoT + matching public twin; conflicts fail closed)."


# 上游 XXL 初始化 SQL 中包含仅供学习环境使用的 admin/123456 记录。
# 当操作员同时提供两个环境变量时，在验收冒烟登录前幂等地轮换该记录。
# 值会按 MySQL 字符串字面量进行转义，且绝不会打印出来。
if [ -n "${XXL_JOB_ADMIN_USER:-}" ] || [ -n "${XXL_JOB_ADMIN_PASSWORD:-}" ]; then
  : "${XXL_JOB_ADMIN_USER:?XXL_JOB_ADMIN_USER is required when rotating XXL credentials}"
  : "${XXL_JOB_ADMIN_PASSWORD:?XXL_JOB_ADMIN_PASSWORD is required when rotating XXL credentials}"
  xxl_user_sql=$(printf '%s' "$XXL_JOB_ADMIN_USER" | sed "s/'/''/g")
  xxl_password_sql=$(printf '%s' "$XXL_JOB_ADMIN_PASSWORD" | sed "s/'/''/g")
  docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e \
    "UPDATE xxl_job.xxl_job_user SET username='${xxl_user_sql}', password=MD5('${xxl_password_sql}') WHERE id=1;"
  echo "XXL administrator credentials rotated from environment."
fi

FREEZE_SQL="$ROOT/docs/dev-ops/mysql/sql/z-learning-freeze-demo.sql"
if [ ! -f "$FREEZE_SQL" ]; then
  echo "FAIL: learning-freeze demo SQL missing: $FREEZE_SQL" >&2
  exit 1
fi
docker exec -i "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < "$FREEZE_SQL"
echo "Learning-freeze demo seed alignment applied."

# 复用卷中可能仍保留旧的 10007 奖品列表/概率映射。
# 这里只删除派生的策略缓存；冒烟测试/Playwright 前，armory 会根据已对齐的数据库种子重建缓存。
# 库存计数器有意保留。
REDIS_CONTAINER="${REDIS_CONTAINER:-redis}"
if ! docker exec "$REDIS_CONTAINER" redis-cli DEL \
  big_market_strategy_award_list_key_10007 \
  big_market_strategy_rate_table_key_10007 \
  big_market_strategy_rate_range_key_10007 \
  strategy_armory_algorithm_key_10007 >/dev/null; then
  echo "FAIL: could not invalidate staged strategy 10007 Redis caches" >&2
  exit 1
fi
echo "Staged strategy 10007 derived Redis caches invalidated."

echo "Verifying migration artifacts..."

mysql_query() {
  docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "$1" 2>/dev/null
}

identity_columns=$(mysql_query "SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema='big_market' AND table_name='auth_user'
  AND column_name IN ('login_name','token_version','roles_initialized');")
identity_tables=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables
  WHERE table_schema='big_market' AND table_name IN ('auth_user_role','auth_identity_lock');")
identity_index=$(mysql_query "SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics
  WHERE table_schema='big_market' AND table_name='auth_user' AND index_name='uq_auth_user_login_name';")
if [ "${identity_columns:-0}" != "3" ] || [ "${identity_tables:-0}" != "2" ] || [ "${identity_index:-0}" != "1" ]; then
  echo "FAIL: auth identity migration incomplete" >&2
  exit 1
fi
echo "  OK  auth identity columns, role tables and unique login aliases"

for schema in big_market_01 big_market_02; do
  award_outbox_tables=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema='${schema}' AND table_name IN
      ('credit_award_task_000','credit_award_task_001','credit_award_task_002','credit_award_task_003');")
  award_outbox_keys=$(mysql_query "SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema='${schema}' AND table_name IN
      ('credit_award_task_000','credit_award_task_001','credit_award_task_002','credit_award_task_003')
      AND index_name='uq_award_order_id' AND non_unique=0
      AND ((seq_in_index=1 AND column_name='user_id') OR (seq_in_index=2 AND column_name='award_order_id'));")
  if [ "${award_outbox_tables:-0}" != "4" ] || [ "${award_outbox_keys:-0}" != "8" ]; then
    echo "FAIL: ${schema} award-credit outbox shards or idempotency keys missing" >&2
    exit 1
  fi
  echo "  OK  ${schema} award-credit outbox shards and unique business keys"
  expansion_tables=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema='${schema}' AND table_name IN ('chat_invocation','credit_grant_operation','user_reward_claim');")
  if [ "${expansion_tables:-0}" != "3" ]; then
    echo "FAIL: ${schema} expansion tables incomplete" >&2
    exit 1
  fi
  echo "  OK  ${schema} expansion tables"
  progress_tables=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema='${schema}' AND table_name IN ('user_task_event','user_reward_task_progress');")
  progress_source_index=$(mysql_query "SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics
    WHERE table_schema='${schema}' AND table_name='user_task_event' AND index_name='uq_task_event_source';")
  if [ "${progress_tables:-0}" != "2" ] || [ "${progress_source_index:-0}" != "1" ]; then
    echo "FAIL: ${schema} task progress tables or source uniqueness missing" >&2
    exit 1
  fi
  echo "  OK  ${schema} task event receipts and progress"
  task_retry_columns=$(mysql_query "SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema='${schema}' AND table_name='task'
      AND column_name IN ('retry_count','next_retry_time','last_error');")
  if [ "${task_retry_columns:-0}" != "3" ]; then
    echo "FAIL: ${schema}.task bounded retry columns incomplete" >&2
    exit 1
  fi
  echo "  OK  ${schema}.task bounded retry columns"

  col=$(mysql_query "SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema='${schema}' AND table_name='chat_credit_session' AND column_name='deduct_state';")
  if [ "${col:-0}" != "1" ]; then
    echo "FAIL: ${schema}.chat_credit_session.deduct_state missing" >&2
    exit 1
  fi
  echo "  OK  ${schema}.chat_credit_session.deduct_state"

  chat_retry_columns=$(mysql_query "SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema='${schema}' AND table_name='chat_credit_session'
      AND column_name IN ('last_error','next_retry_time');")
  if [ "${chat_retry_columns:-0}" != "2" ]; then
    echo "FAIL: ${schema}.chat_credit_session bounded retry columns incomplete" >&2
    exit 1
  fi
  echo "  OK  ${schema}.chat_credit_session bounded retry columns"

  quota_ledger_count=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema='${schema}'
      AND table_name IN ('raffle_quota_decrement_ledger_000', 'raffle_quota_decrement_ledger_001',
                         'raffle_quota_decrement_ledger_002', 'raffle_quota_decrement_ledger_003');")
  if [ "${quota_ledger_count:-0}" != "4" ]; then
    echo "FAIL: ${schema} quota decrement ledger shards are incomplete" >&2
    exit 1
  fi
  echo "  OK  ${schema}.raffle_quota_decrement_ledger_000..003"
done

reward_handlers=$(mysql_query "SELECT COUNT(DISTINCT j.executor_handler) FROM xxl_job.xxl_job_info j
  JOIN xxl_job.xxl_job_group g ON g.id=j.job_group WHERE g.app_name='big-market-message-job'
  AND j.executor_handler IN ('RewardClaimReconcileJob_DB1','RewardClaimReconcileJob_DB2');")
if [ "${reward_handlers:-0}" != "2" ]; then
  echo "FAIL: reward recovery handler seeds missing for big-market-message-job" >&2
  exit 1
fi
echo "  OK  reward recovery seeds (runtime registration still needs separate confirmation)"

pool_tables=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='big_market'
  AND table_name IN ('activity_prize_pool','activity_pool_prize','activity_pool_ticket','activity_pool_audit');")
pool_handler=$(mysql_query "SELECT COUNT(*) FROM xxl_job.xxl_job_info j JOIN xxl_job.xxl_job_group g ON g.id=j.job_group
  WHERE g.app_name='big-market-message-job' AND j.executor_handler='ActivityPoolReconcileJob';")
if [ "${pool_tables:-0}" != "4" ] || [ "${pool_handler:-0}" -lt 1 ]; then
  echo "FAIL: activity pool tables or recovery seed missing" >&2
  exit 1
fi
echo "  OK  activity pool tables and recovery seed (runtime registration still needs confirmation)"

migration_count=$(mysql_query "SELECT COUNT(*) FROM big_market.schema_migration
  WHERE version='V20260719__bounded_retry_states';")
if [ "${migration_count:-0}" != "1" ]; then
  echo "FAIL: bounded retry-state migration ledger entry missing" >&2
  exit 1
fi
echo "  OK  schema_migration V20260719__bounded_retry_states"

for table in strategy_award_stock_decrement_ledger activity_sku_stock_decrement_ledger activity_sku_stock_restore_ledger; do
  cnt=$(mysql_query "SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema='big_market' AND table_name='${table}';")
  if [ "${cnt:-0}" != "1" ]; then
    echo "FAIL: big_market.${table} missing" >&2
    exit 1
  fi
  echo "  OK  big_market.${table}"
done

xxl_cnt=$(mysql_query "SELECT COUNT(*) FROM xxl_job.xxl_job_info
  WHERE executor_handler='ChatRefundReconcileJob';")
if [ "${xxl_cnt:-0}" -lt 1 ]; then
  echo "FAIL: xxl_job ChatRefundReconcileJob seed missing" >&2
  exit 1
fi
echo "  OK  xxl_job ChatRefundReconcileJob"

if [ -n "${XXL_JOB_ADMIN_USER:-}" ]; then
  xxl_user_count=$(mysql_query "SELECT COUNT(*) FROM xxl_job.xxl_job_user
    WHERE username='${xxl_user_sql}' AND password=MD5('${xxl_password_sql}');")
  if [ "${xxl_user_count:-0}" != "1" ]; then
    echo "FAIL: XXL administrator credential rotation did not persist" >&2
    exit 1
  fi
  echo "  OK  XXL administrator credentials from environment"
fi

nacos_config_count=$(mysql_query "SELECT COUNT(DISTINCT data_id) FROM nacos_config.config_info
  WHERE IFNULL(tenant_id,'') = ''
    AND ((data_id='big-market-platform-config' AND group_id='DEFAULT_GROUP')
      OR (data_id='big-market-runtime-switches' AND group_id='DEFAULT_GROUP'));")
if [ "${nacos_config_count:-0}" != "2" ]; then
  echo "FAIL: required Nacos platform DataIds missing under empty tenant" >&2
  exit 1
fi
echo "  OK  Nacos platform and runtime DataIds (empty tenant)"

nacos_conflict=$(mysql_query "SELECT COUNT(*) FROM nacos_config.config_info p
  JOIN nacos_config.config_info e
    ON p.data_id=e.data_id AND IFNULL(p.group_id,'')=IFNULL(e.group_id,'')
  WHERE p.tenant_id='public' AND IFNULL(e.tenant_id,'')=''
    AND p.data_id IN ('big-market-platform-config','big-market-runtime-switches')
    AND (p.content <> e.content OR IFNULL(p.md5,'') <> IFNULL(e.md5,''));")
if [ "${nacos_conflict:-0}" != "0" ]; then
  echo "FAIL: empty/public tenant content still conflicts for platform DataIds" >&2
  exit 1
fi
echo "  OK  empty/public twins identical when both present"

demo_rate=$(mysql_query "SELECT CONCAT(
    SUM(CASE WHEN award_id=101 AND award_rate=1.0000 THEN 1 ELSE 0 END), ':',
    SUM(CASE WHEN award_id<>101 AND award_rate<>0.0000 THEN 1 ELSE 0 END))
  FROM big_market.strategy_award WHERE strategy_id=10007;")
if [ "$demo_rate" != "1:0" ]; then
  echo "FAIL: staged strategy 10007 is not deterministic local-credit (got $demo_rate)" >&2
  exit 1
fi
echo "  OK  staged strategy 10007 deterministic award 101"

dispatch_jobs=$(mysql_query "SELECT COUNT(*) FROM xxl_job.xxl_job_info
  WHERE executor_handler IN ('DispatchCreditAwardTaskJob_DB1','DispatchCreditAwardTaskJob_DB2')
    AND trigger_status=1;")
if [ "${dispatch_jobs:-0}" != "2" ]; then
  echo "FAIL: award-credit dispatch jobs are not both enabled" >&2
  exit 1
fi
echo "  OK  award-credit outbox dispatch jobs enabled"

mkdir -p "$(dirname "$STAMP_FILE")"
GIT_HEAD=$(git rev-parse --short HEAD 2>/dev/null || echo "unknown")
DATE_ISO=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
printf '%s %s\n' "$DATE_ISO" "$GIT_HEAD" > "$STAMP_FILE"
echo "  Wrote $STAMP_FILE ($DATE_ISO $GIT_HEAD)"
echo "=== Stack migrations OK ==="
