#!/usr/bin/env bash
# 聊天积分退款 E2E：AI 失败后立即退款，并通过 XXL Job 对 pending 状态进行对账。
set -euo pipefail

API="${API:-http://127.0.0.1:8080/api/v1}"
XXL_ADMIN="${XXL_ADMIN:-http://127.0.0.1:9090/xxl-job-admin}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-mysql}"
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-123456}"
XXL_JOB_ADMIN_USER="${XXL_JOB_ADMIN_USER:-admin}"
XXL_JOB_ADMIN_PASSWORD="${XXL_JOB_ADMIN_PASSWORD:-123456}"
USER_ID="${USER_ID:-${DEMO_USER_ID:-xiaofuge}}"
DEMO_USER_PASSWORD="${DEMO_USER_PASSWORD:-demo}"
DEMO_ADMIN_USER_ID="${DEMO_ADMIN_USER_ID:-admin}"
DEMO_ADMIN_PASSWORD="${DEMO_ADMIN_PASSWORD:-admin}"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=lib/health-poll.sh
source "$ROOT/scripts/lib/health-poll.sh"

pass() { echo "  PASS  $*"; }
fail() { echo "  FAIL  $*"; exit 1; }

CHAT_REFUND_JOB_ID="$(docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e \
  "SELECT id FROM xxl_job.xxl_job_info WHERE executor_handler='ChatRefundReconcileJob' LIMIT 1;" 2>/dev/null || true)"
if [ -z "$CHAT_REFUND_JOB_ID" ]; then
  fail "ChatRefundReconcileJob not found in xxl_job_info (run ./scripts/apply-xxl-job-seeds.sh)"
fi
wait_for_xxl_executor "big-market-message-job" 120 || fail "XXL executor is not registered"

json_field() {
  python3 -c "import json,sys; d=json.load(sys.stdin); print($1)" 2>/dev/null
}

echo "=== Chat Refund E2E ==="
echo

LOGIN="$(curl -fsS "$API/auth/login" -H 'Content-Type: application/json' \
  -d "{\"userId\":\"$USER_ID\",\"password\":\"$DEMO_USER_PASSWORD\"}")"
TOKEN="$(printf '%s' "$LOGIN" | json_field "d['data']['token']")"
ADMIN_LOGIN="$(curl -fsS "$API/auth/login" -H 'Content-Type: application/json' \
  -d "{\"userId\":\"$DEMO_ADMIN_USER_ID\",\"password\":\"$DEMO_ADMIN_PASSWORD\"}")"
ADMIN_TOKEN="$(printf '%s' "$ADMIN_LOGIN" | json_field "d['data']['token']")"
test -n "$TOKEN" && test -n "$ADMIN_TOKEN"

balance_before="$(curl -fsS "$API/raffle/activity/query_user_credit_account_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"

echo "--- Part 1: AI failure with immediate refund (market up) ---"
ORIG_API_KEY="$(curl -fsS "$API/admin/config/get?namespace=chatbot&configKey=apiKey" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | json_field "d.get('data',{}).get('configValue','')")"
ORIG_PROVIDER="$(curl -fsS "$API/admin/config/get?namespace=chatbot&configKey=provider" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | json_field "d.get('data',{}).get('configValue','deepseek')")"
ORIG_COST="$(curl -fsS "$API/admin/config/get?namespace=chatbot&configKey=costPerAsk" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | json_field "d.get('data',{}).get('configValue','0')")"

restore_config() {
  CHAT_REFUND_API="$API" CHAT_REFUND_ADMIN_TOKEN="$ADMIN_TOKEN" \
    CHAT_REFUND_API_KEY="$ORIG_API_KEY" CHAT_REFUND_PROVIDER="$ORIG_PROVIDER" \
    CHAT_REFUND_COST="$ORIG_COST" python3 - <<'PY'
import json, os, urllib.request
api, token = os.environ['CHAT_REFUND_API'], os.environ['CHAT_REFUND_ADMIN_TOKEN']
headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
for key, value in [('apiKey', os.environ['CHAT_REFUND_API_KEY']),
                   ('provider', os.environ['CHAT_REFUND_PROVIDER']),
                   ('costPerAsk', os.environ['CHAT_REFUND_COST'])]:
    body = json.dumps({"namespace": "chatbot", "configKey": key, "configValue": value, "description": "restore"}).encode()
    req = urllib.request.Request(f"{api}/admin/config/save", data=body, headers=headers, method="POST")
    urllib.request.urlopen(req).read()
PY
}
trap restore_config EXIT

curl -fsS "$API/admin/config/save" -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"namespace":"chatbot","configKey":"provider","configValue":"deepseek","description":"e2e"}' >/dev/null
curl -fsS "$API/admin/config/save" -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"namespace":"chatbot","configKey":"apiKey","configValue":"invalid-e2e-key","description":"e2e"}' >/dev/null
curl -fsS "$API/admin/config/save" -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"namespace":"chatbot","configKey":"costPerAsk","configValue":"1","description":"e2e"}' >/dev/null
# 本地免费默认值不证明退款；先等 chatbot 收到明确的远程 1 P 报价。
PAID_QUOTE=false
for _attempt in $(seq 1 20); do
  PAID_QUOTE="$(curl -fsS "$API/chatbot/pricing" | json_field \
    "d.get('data',{}).get('replyMode') == 'remote' and d.get('data',{}).get('quotedCredit') == 1 and d.get('data',{}).get('available') is True" || true)"
  [ "$PAID_QUOTE" = "True" ] && break
  sleep 1
done
[ "$PAID_QUOTE" = "True" ] || fail "chatbot did not receive the remote 1-credit quote"

REQ_AI="e2e-ai-fail-$(date +%s)"
ASK_CODE="$(curl -sS "$API/chatbot/ask" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"requestId\":\"$REQ_AI\",\"message\":\"e2e refund test\"}" | json_field "d['code']")"
if [ "$ASK_CODE" != "0001" ]; then
  fail "expected chatbot ask code 0001 after AI failure, got $ASK_CODE"
fi

balance_after_ai="$(curl -fsS "$API/raffle/activity/query_user_credit_account_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"
python3 - "$balance_before" "$balance_after_ai" <<'PY'
import sys
from decimal import Decimal
before, after = (Decimal(sys.argv[1]), Decimal(sys.argv[2]))
if before != after:
    raise SystemExit(f"balance not restored after AI fail refund: before={before} after={after}")
PY
BILL="$(curl -fsS "$API/chatbot/usage-bills/by-request?requestId=$REQ_AI" \
  -H "Authorization: Bearer $TOKEN")"
CHAT_REFUND_BILL="$BILL" python3 - <<'PY'
import json, os
bill = json.loads(os.environ['CHAT_REFUND_BILL'])
if bill.get('code') != '0000':
    raise SystemExit('original invocation bill lookup failed')
bill = bill['data']
if bill.get('quotedCredit') != 1 or bill.get('billingState') != 'refunded':
    raise SystemExit('expected an actual 1-credit charge and refunded bill, not merely an unchanged balance')
if bill.get('chargedCredit') != 1 or bill.get('refundedCredit') != 1 or bill.get('netCredit') != 0:
    raise SystemExit('original charge/refund amounts do not close to zero net cost')
PY
pass "original bill confirms charge=1, refund=1, net=0"
pass "AI failure refunded credit (balance $balance_before -> $balance_after_ai)"

echo
echo "--- Part 2: pending session reconcile via ChatRefundReconcileJob ---"
REQ_PENDING="e2e-pending-$(date +%s)"
DEDUCT_BAL="$(curl -fsS -X POST \
  "$API/raffle/activity/chat_credit_deduct_by_token?amount=1&requestId=$REQ_PENDING" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"

docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e \
  "UPDATE big_market_01.chat_credit_session SET refund_state='pending'
   WHERE user_id='$USER_ID' AND request_id='$REQ_PENDING';"

STATE_BEFORE="$(docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e \
  "SELECT refund_state FROM big_market_01.chat_credit_session
   WHERE user_id='$USER_ID' AND request_id='$REQ_PENDING';")"
[ "$STATE_BEFORE" = "pending" ] || fail "pending row not set (got '$STATE_BEFORE')"

COOKIE_JAR="$(mktemp)"
curl -fsS -c "$COOKIE_JAR" -X POST "$XXL_ADMIN/login" \
  --data-urlencode "userName=$XXL_JOB_ADMIN_USER" \
  --data-urlencode "password=$XXL_JOB_ADMIN_PASSWORD" >/dev/null
curl -fsS -b "$COOKIE_JAR" -X POST "$XXL_ADMIN/jobinfo/trigger" \
  -d "id=$CHAT_REFUND_JOB_ID&executorParam=&addressList=" >/dev/null
rm -f "$COOKIE_JAR"
sleep 5

STATE_AFTER="$(docker exec "$MYSQL_CONTAINER" mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e \
  "SELECT refund_state FROM big_market_01.chat_credit_session
   WHERE user_id='$USER_ID' AND request_id='$REQ_PENDING';")"
[ "$STATE_AFTER" = "refunded" ] || fail "expected refund_state=refunded, got '$STATE_AFTER'"

balance_final="$(curl -fsS "$API/raffle/activity/query_user_credit_account_by_token" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | json_field "d['data']")"
python3 - "$balance_before" "$balance_final" <<'PY'
import sys
from decimal import Decimal
before, final = (Decimal(sys.argv[1]), Decimal(sys.argv[2]))
if before != final:
    raise SystemExit(f"balance not restored after reconcile: before={before} final={final}")
PY
pass "pending reconcile refunded credit (balance restored to $balance_before)"

echo
echo "=== Chat Refund E2E: ALL PASSED ==="
