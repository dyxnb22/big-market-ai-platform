#!/usr/bin/env bash
# 真实默认阶段抽奖闭环：
# 积分兑换 -> 配额 -> 抽奖 -> 奖品记录 -> 奖品积分 Outbox -> 账户积分。
set -euo pipefail

API="${API:-http://127.0.0.1:8080/api/v1}"
BASE_URL="${API%/api/v1}"
XXL_ADMIN="${XXL_ADMIN:-http://127.0.0.1:9090/xxl-job-admin}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-mysql}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-123456}"
XXL_JOB_ADMIN_USER="${XXL_JOB_ADMIN_USER:-admin}"
XXL_JOB_ADMIN_PASSWORD="${XXL_JOB_ADMIN_PASSWORD:-123456}"
USER_ID="${USER_ID:-${DEMO_USER_ID:-xiaofuge}}"
DEMO_USER_PASSWORD="${DEMO_USER_PASSWORD:-demo}"
DEMO_ADMIN_USER_ID="${DEMO_ADMIN_USER_ID:-admin}"
DEMO_ADMIN_PASSWORD="${DEMO_ADMIN_PASSWORD:-admin}"
CHANNEL="${CHANNEL:-c01}"
SOURCE="${SOURCE:-s01}"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=lib/health-poll.sh
source "$ROOT/scripts/lib/health-poll.sh"

pass() { echo "  PASS  $*"; }
fail() { echo "  FAIL  $*" >&2; exit 1; }

mysql_query() {
  docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "$1" 2>/dev/null
}

json_field() {
  python3 -c "import json,sys; d=json.load(sys.stdin); print($1)" 2>/dev/null
}

echo "=== Raffle Award E2E ==="
echo

wait_for_xxl_executor "big-market-message-job" 120 || fail "XXL executor is not registered"

LOGIN="$(curl -fsS "$API/auth/login" -H 'Content-Type: application/json' \
  -d "{\"userId\":\"$USER_ID\",\"password\":\"$DEMO_USER_PASSWORD\"}")"
TOKEN="$(printf '%s' "$LOGIN" | json_field "d['data']['token']")"
ADMIN_LOGIN="$(curl -fsS "$API/auth/login" -H 'Content-Type: application/json' \
  -d "{\"userId\":\"$DEMO_ADMIN_USER_ID\",\"password\":\"$DEMO_ADMIN_PASSWORD\"}")"
ADMIN_TOKEN="$(printf '%s' "$ADMIN_LOGIN" | json_field "d['data']['token']")"
[ -n "$TOKEN" ] && [ -n "$ADMIN_TOKEN" ] || fail "demo login failed"

ACTIVITY_ID="$(resolve_stage_activity_id "$BASE_URL" "$CHANNEL" "$SOURCE")"
[ "$ACTIVITY_ID" = "100401" ] || fail "expected staged activity 100401, got $ACTIVITY_ID"

# Fixture：演示活动的起止时间是静态种子数据，日期一过就会以 ERR_BIZ_004
# 「非活动日期范围」阻塞闭环。这里按当前时间重新装配窗口，使 E2E 与
# acceptance 对任意执行日期保持可复现；不修改冻结的 V 系列 SQL。
mysql_query "UPDATE big_market.raffle_activity
  SET begin_date_time=DATE_SUB(NOW(), INTERVAL 1 DAY),
      end_date_time=DATE_ADD(NOW(), INTERVAL 10 YEAR),
      state='open'
  WHERE activity_id=${ACTIVITY_ID};" >/dev/null || true
# 活动实体是 Redis cache-aside（ActivityQuerySupport），历史上失败尝试会把旧日期
# 缓存在 account/market 共享的 Redis 中；装配窗口后必须同时失效缓存。
REDIS_CONTAINER="${REDIS_CONTAINER:-redis}"
docker exec "$REDIS_CONTAINER" redis-cli DEL "big_market_activity_key_${ACTIVITY_ID}" >/dev/null || true
window_check="$(mysql_query "SELECT COUNT(*) FROM big_market.raffle_activity
  WHERE activity_id=${ACTIVITY_ID} AND state='open'
    AND begin_date_time<=NOW() AND end_date_time>=NOW();")"
[ "${window_check:-0}" = "1" ] || fail "failed to arm demo activity window (activity=$ACTIVITY_ID)"

ARMORY="$(curl -fsS "$API/raffle/activity/armory?activityId=$ACTIVITY_ID" \
  -H "Authorization: Bearer $ADMIN_TOKEN")"
[ "$(printf '%s' "$ARMORY" | json_field "d['code']")" = "0000" ] || fail "activity armory failed: $ARMORY"

DB_SCHEMA=""
for schema in big_market_01 big_market_02; do
  count="$(mysql_query "SELECT COUNT(*) FROM ${schema}.user_credit_account WHERE user_id='${USER_ID}';" || true)"
  if [ "${count:-0}" -gt 0 ]; then
    DB_SCHEMA="$schema"
    break
  fi
done
[ -n "$DB_SCHEMA" ] || fail "cannot locate credit shard for $USER_ID"

if [ "$DB_SCHEMA" = "big_market_01" ]; then
  DISPATCH_JOB_ID=5
else
  DISPATCH_JOB_ID=6
fi

balance_before="$(curl -fsS "$API/raffle/activity/query_user_credit_account_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"
task_before="$(mysql_query "SELECT COALESCE(MAX(id),0) FROM ${DB_SCHEMA}.task;")"

REQUEST_ID="e2e-$(date +%s)-$$"
EXCHANGE_SOURCE="${USER_ID}_9901_${REQUEST_ID}"
EXCHANGE="$(curl -fsS -X POST "$API/raffle/activity/credit_pay_exchange_sku_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"sku\":9901,\"requestId\":\"$REQUEST_ID\"}")"
[ "$(printf '%s' "$EXCHANGE" | json_field "d['code']")" = "0000" ] \
  || fail "credit exchange failed (balance=$balance_before): $EXCHANGE"
balance_after_exchange="$(curl -fsS "$API/raffle/activity/query_user_credit_account_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"
debit_record="$(mysql_query "SELECT COUNT(*),COALESCE(SUM(trade_amount),0) FROM (
    SELECT user_id,out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_000
    UNION ALL SELECT user_id,out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_001
    UNION ALL SELECT user_id,out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_002
    UNION ALL SELECT user_id,out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_003
  ) c WHERE user_id='${USER_ID}' AND out_business_no='${EXCHANGE_SOURCE}';")"
# Other acceptance draws can credit this shared demo account concurrently. Verify
# this exact business source, rather than subtracting unrelated balance snapshots.
python3 - "$debit_record" <<'PY'
import sys
from decimal import Decimal
count, amount = sys.argv[1].split()
if int(count) != 1 or Decimal(amount) != Decimal("-5"):
    raise SystemExit(f"exchange requires one original debit of exactly 5: count={count}, amount={amount}")
PY
quota_record="$(mysql_query "SELECT COUNT(*),COALESCE(SUM(state='completed'),0),COALESCE(SUM(pay_amount),0) FROM (
    SELECT user_id,out_business_no,state,pay_amount FROM ${DB_SCHEMA}.raffle_activity_order_000
    UNION ALL SELECT user_id,out_business_no,state,pay_amount FROM ${DB_SCHEMA}.raffle_activity_order_001
    UNION ALL SELECT user_id,out_business_no,state,pay_amount FROM ${DB_SCHEMA}.raffle_activity_order_002
    UNION ALL SELECT user_id,out_business_no,state,pay_amount FROM ${DB_SCHEMA}.raffle_activity_order_003
  ) q WHERE user_id='${USER_ID}' AND out_business_no='${EXCHANGE_SOURCE}';")"
python3 - "$quota_record" <<'PY'
import sys
from decimal import Decimal
count, completed, amount = sys.argv[1].split()
if int(count) != 1 or int(completed) != 1 or Decimal(amount) != Decimal("5"):
    raise SystemExit(f"exchange requires one completed original quota order: {sys.argv[1]}")
PY
pass "credit exchange deducted 5 and created draw quota"

DRAW="$(curl -fsS -X POST "$API/raffle/activity/draw_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"activityId\":$ACTIVITY_ID}")"
DRAW_CODE="$(printf '%s' "$DRAW" | json_field "d['code']")"
AWARD_ID="$(printf '%s' "$DRAW" | json_field "d.get('data',{}).get('awardId','')")"
[ "$DRAW_CODE" = "0000" ] && [ "$AWARD_ID" = "101" ] \
  || fail "default-stage draw must deterministically return local award 101: $DRAW"
pass "draw returned deterministic local credit award 101"

ORDER_ID=""
for _ in $(seq 1 20); do
  ORDER_ID="$(mysql_query "SELECT JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.orderId'))
    FROM ${DB_SCHEMA}.task
    WHERE id > ${task_before} AND user_id='${USER_ID}' AND topic='send_award'
    ORDER BY id DESC LIMIT 1;" || true)"
  [ -n "$ORDER_ID" ] && break
  sleep 1
done
[ -n "$ORDER_ID" ] || fail "draw created no send_award task"

COOKIE_JAR="$(mktemp)"
trap 'rm -f "$COOKIE_JAR"' EXIT
curl -fsS -c "$COOKIE_JAR" -X POST "$XXL_ADMIN/login" \
  --data-urlencode "userName=$XXL_JOB_ADMIN_USER" \
  --data-urlencode "password=$XXL_JOB_ADMIN_PASSWORD" >/dev/null
TRIGGER="$(curl -fsS -b "$COOKIE_JAR" -X POST "$XXL_ADMIN/jobinfo/trigger" \
  -d "id=$DISPATCH_JOB_ID&executorParam=&addressList=")"
[ "$(printf '%s' "$TRIGGER" | json_field "d.get('code','')")" = "200" ] \
  || fail "award-credit dispatch trigger failed: $TRIGGER"

award_state=""
outbox_state=""
credit_order_amount=""
is_expected_credit_award_amount() {
  python3 - "$1" <<'PY'
import sys
from decimal import Decimal, InvalidOperation
try:
    valid = Decimal(sys.argv[1]) == Decimal("5")
except InvalidOperation:
    valid = False
raise SystemExit(0 if valid else 1)
PY
}
for _ in $(seq 1 30); do
  award_state="$(mysql_query "SELECT award_state FROM (
      SELECT order_id,award_state FROM ${DB_SCHEMA}.user_award_record_000
      UNION ALL SELECT order_id,award_state FROM ${DB_SCHEMA}.user_award_record_001
      UNION ALL SELECT order_id,award_state FROM ${DB_SCHEMA}.user_award_record_002
      UNION ALL SELECT order_id,award_state FROM ${DB_SCHEMA}.user_award_record_003
    ) r WHERE order_id='${ORDER_ID}' LIMIT 1;" || true)"
  outbox_state="$(mysql_query "SELECT state FROM (
      SELECT award_order_id,state FROM ${DB_SCHEMA}.credit_award_task_000
      UNION ALL SELECT award_order_id,state FROM ${DB_SCHEMA}.credit_award_task_001
      UNION ALL SELECT award_order_id,state FROM ${DB_SCHEMA}.credit_award_task_002
      UNION ALL SELECT award_order_id,state FROM ${DB_SCHEMA}.credit_award_task_003
    ) t WHERE award_order_id='${ORDER_ID}' LIMIT 1;" || true)"
  credit_order_amount="$(mysql_query "SELECT trade_amount FROM (
      SELECT out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_000
      UNION ALL SELECT out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_001
      UNION ALL SELECT out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_002
      UNION ALL SELECT out_business_no,trade_amount FROM ${DB_SCHEMA}.user_credit_order_003
    ) c WHERE out_business_no='${ORDER_ID}' LIMIT 1;" || true)"
  if [ "$award_state" = "completed" ] && [ "$outbox_state" = "dispatched" ] \
      && is_expected_credit_award_amount "$credit_order_amount"; then
    break
  fi
  sleep 1
done

[ "$award_state" = "completed" ] || fail "award record not completed (order=$ORDER_ID state=$award_state)"
[ "$outbox_state" = "dispatched" ] || fail "award-credit outbox not dispatched (order=$ORDER_ID state=$outbox_state)"
is_expected_credit_award_amount "$credit_order_amount" || fail "account credit order missing/wrong (order=$ORDER_ID amount=$credit_order_amount)"

balance_final="$(curl -fsS "$API/raffle/activity/query_user_credit_account_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"
python3 - "$balance_after_exchange" "$balance_final" <<'PY'
import sys
from decimal import Decimal
after_exchange, final = map(Decimal, sys.argv[1:])
if final - after_exchange < Decimal("5.00"):
    raise SystemExit(f"credited less than 5 after draw: {after_exchange} -> {final}")
PY
pass "award record completed, outbox dispatched, account credited 5 (order=$ORDER_ID)"

echo
echo "=== Raffle Award E2E: ALL PASSED ==="
