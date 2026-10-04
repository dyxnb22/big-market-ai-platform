#!/usr/bin/env python3
"""Real isolated Owner receipt and reviewed valid DLQ fixture checks.

The DLQ transport fixture is injected into its durable DLQ, not represented as a
naturally failed production transport. It preserves the Owner/Outbox fact and IDs.
No bad fact is approved. No ledger, claim, award, quota or balance is rewritten.
"""
import argparse
from contextlib import contextmanager
from decimal import Decimal
import hashlib
import importlib.util
import json
from pathlib import Path
import secrets
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("remaining_rewards_runtime", ROOT / "tests/test-rewards-runtime.py")
r = importlib.util.module_from_spec(spec)
spec.loader.exec_module(r)
STATE = r.STATE
RECOVERY_ERRORS = []
_platform_probe = None


def unique(label):
    return label + "_" + secrets.token_hex(8)


def receipt(value):
    if value.get("code") != "0000" or not isinstance(value.get("data"), dict):
        raise AssertionError("Account Owner did not return a definite original receipt")
    return value["data"]


def command(action, body):
    return {"action": action, "body": body}


def rpc_receipts(commands):
    r.runtime.require_active_isolated(STATE)
    source = ROOT / "tests/runtime/RewardReceiptProbe.java"
    jar = ROOT / "big-market-message-job-service/target/big-market-message-job-service.jar"
    probe = ROOT / "target/fresh-secure-artifacts/reward-receipt-probe"
    probe.mkdir(parents=True, exist_ok=True)
    stamp = hashlib.sha256(jar.read_bytes() + source.read_bytes()).hexdigest()
    marker = probe / "compiled.sha256"
    if not marker.exists() or marker.read_text() != stamp:
        for old in probe.glob("*.jar"):
            old.unlink()
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
                    (probe / Path(name).name).write_bytes(archive.read(name))
        r.runtime.run(["javac", "--release", "17", "-cp", str(probe / "*"), "-d", str(probe), str(source)],
                      capture=True, stderr=subprocess.PIPE)
        marker.write_text(stamp)
    info = json.loads(r.runtime.run(["docker", "inspect", STATE["prefix"] + "-big-market-account-service"], capture=True).stdout)[0]
    env = {**r.runtime.env_for(STATE),
           "PROBE_ACCOUNT_IP": next(iter(info["NetworkSettings"]["Networks"].values()))["IPAddress"],
           "PROBE_COMMANDS": json.dumps(commands)}
    result = r.runtime.run(["java", "-DsocksProxyHost=", "-Xmx192m", "-cp", str(probe) + ":" + str(probe / "*"), "RewardReceiptProbe"],
                           env, capture=True, stderr=subprocess.PIPE)
    return json.loads(next(line[7:] for line in result.stdout.splitlines() if line.startswith("RESULT ")))


def owner_receipts():
    u = r.user("remaining_owner"); uid = u["id"]; before = r.balance(u)
    cancelled = {"userId": uid, "operationId": unique("cancel"), "outBusinessNo": unique("cancel_source"),
                 "tradeName": "TASK_REWARD", "amount": "7"}
    commands = [command("query", cancelled), command("cancel", cancelled), command("cancel", cancelled),
                command("grant", cancelled), command("query", cancelled),
                command("grant", {**cancelled, "amount": "8"}), command("query", cancelled)]
    values = rpc_receipts(commands)
    r.check(receipt(values[0])["state"] == "NOT_FOUND", "Owner query: absent receipt is NOT_FOUND before a real cancellation")
    tombstones = [receipt(values[i]) for i in (1, 2, 3, 4, 6)]
    r.check(all(v["state"] == "REJECTED" and not v.get("orderId") for v in tombstones),
            "Owner cancellation: repeated cancel and delayed original grant retain one definite no-credit receipt")
    r.check(len({v["inputHash"] for v in tombstones}) == 1
            and all(v["operationId"] == cancelled["operationId"] and v["outBusinessNo"] == cancelled["outBusinessNo"]
                    and Decimal(str(v["amount"])) == 7 for v in tombstones),
            "Owner cancellation: original operation, source, input fingerprint and amount remain unchanged")
    r.check(values[5].get("code") not in (None, "0000"), "Owner cancellation: changed same-ID input is rejected")
    r.check(r.credit_rows(u, cancelled["outBusinessNo"]) == 0 and r.balance(u) == before,
            "Owner cancellation: NOT_FOUND-to-tombstone-to-delayed-grant never produces a ledger credit")
    r.check(r.count("credit_grant_operation", f"user_id='{uid}' AND operation_id='{cancelled['operationId']}'") == 1,
            "Owner cancellation: one durable SQL terminal operation backs all replies")

    original = {"userId": uid, "operationId": unique("success"), "outBusinessNo": unique("success_source"),
                "tradeName": "TASK_REWARD", "amount": "3"}
    matching_alias = {**original, "operationId": unique("same_source")}
    conflicting_alias = {**original, "operationId": unique("conflict_source"), "amount": "4"}
    values = rpc_receipts([command("grant", original), command("grant", original), command("query", original),
                           command("cancel", original), command("grant", {**original, "amount": "4"}),
                           command("query", original), command("grant", matching_alias), command("grant", conflicting_alias)])
    accepted = [receipt(values[i]) for i in (0, 1, 2, 3, 5, 6)]
    r.check(all(v["state"] == "SUCCESS" for v in accepted) and len({v["orderId"] for v in accepted}) == 1,
            "Owner success: duplicates, query, late cancel and matching source alias preserve the one original credit order")
    r.check(values[4].get("code") not in (None, "0000") and receipt(values[7])["state"] == "REJECTED",
            "Owner success: changed operation input and conflicting existing source cannot replace confirmed money")
    r.check(r.credit_rows(u, original["outBusinessNo"]) == 1 and r.balance(u) == before + 3,
            "Owner success: actual account balance and unique original-source ledger agree after all late commands")


def quota_rpc(commands):
    """Reuse the existing stamped AssetScenarioProbe after its quota action patch is applied."""
    global _platform_probe
    r.runtime.require_active_isolated(STATE)
    if _platform_probe is None:
        spec = importlib.util.spec_from_file_location("remaining_platform_probe", ROOT / "tests/test-platform-runtime.py")
        _platform_probe = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(_platform_probe)
    return _platform_probe.rpc(commands)


def quota_result(value):
    return value.get("code") == "0000" and value.get("data") is True


def quota_balance(u, activity):
    value = quota_rpc([{"action": "quotaBalance", "userId": u["id"], "activityId": activity}])[0]
    if value.get("code") != "0000" or not isinstance(value.get("data"), dict):
        raise AssertionError("Quota Owner did not return actual total/month/day balances")
    fields = ("totalCount", "totalCountSurplus", "monthCount", "monthCountSurplus", "dayCount", "dayCountSurplus")
    return {field: int(value["data"][field]) for field in fields}


def quota_ledger(body):
    pieces = []
    for db in (1, 2):
        for tb in range(4):
            pieces.append(f"SELECT JSON_OBJECT('database',{db},'table',{tb},'userId',user_id,'activityId',activity_id,"
                          "'source',out_business_no,'month',month,'day',day,'status',status) "
                          f"FROM big_market_0{db}.raffle_quota_decrement_ledger_00{tb} "
                          f"WHERE user_id='{body['userId']}' AND activity_id={body['activityId']} AND out_business_no='{body['outBusinessNo']}'")
    return [json.loads(line) for line in r.sql(" UNION ALL ".join(pieces) + ";").splitlines()]


def quota_buckets(u, activity):
    pieces = []
    for db in (1, 2):
        where = f"WHERE user_id='{u['id']}' AND activity_id={activity}"
        pieces += [
            f"SELECT JSON_OBJECT('kind','total','database',{db},'totalCount',total_count,'totalSurplus',total_count_surplus,"
            "'monthCount',month_count,'monthSurplus',month_count_surplus,'dayCount',day_count,'daySurplus',day_count_surplus) "
            f"FROM big_market_0{db}.raffle_activity_account {where}",
            f"SELECT JSON_OBJECT('kind','month','database',{db},'key',month,'count',month_count,'surplus',month_count_surplus) "
            f"FROM big_market_0{db}.raffle_activity_account_month {where}",
            f"SELECT JSON_OBJECT('kind','day','database',{db},'key',day,'count',day_count,'surplus',day_count_surplus) "
            f"FROM big_market_0{db}.raffle_activity_account_day {where}"]
    records = [json.loads(line) for line in r.sql(" UNION ALL ".join(pieces) + ";").splitlines()]
    return sorted(records, key=lambda row: (row["kind"], row["database"], row.get("key", "")))


def original_quota_fixture(u, activity):
    signed = r.sign(u)
    quota_sku = r.rows("user_reward_claim", f"user_id='{u['id']}' AND task_id='daily_sign'", "sign_quota_sku")
    if quota_sku and quota_sku != "NULL":
        source = u["id"] + "_sku_" + signed["signDate"]
        def sign_sku_settled():
            values = r.sql(" UNION ALL ".join(
                f"SELECT state FROM big_market_0{db}.raffle_activity_order_00{tb} WHERE user_id='{u['id']}' AND out_business_no='{source}'"
                for db in (1, 2) for tb in range(4)) + ";").splitlines()
            return len(values) == 1 and values[0] == "completed"
        r.poll(sign_sku_settled, "random-sign original SKU source is delivered before quota baseline")
        r.check(True, "quota fixture: real sign SKU Owner/MQ delivery finishes without a later balance race")
    products = r.api("/raffle/activity/query_sku_product_list_by_activity_id?activityId=" + str(activity), {})
    sku = next(item["sku"] for item in products if Decimal(str(item["productAmount"])) == 5)
    before = r.balance(u)
    r.api("/raffle/activity/credit_pay_exchange_sku_by_token", {"sku": sku, "requestId": unique("quota_buy")}, u["token"])
    r.check(r.balance(u) == before - 5, "quota fixture: actual 5 P purchase pays for legitimate total/month/day entries")
    # Period rows are created by actual participation, not by the SKU purchase.
    # Let that original award finish before reading the immutable quota baseline.
    r.api("/raffle/activity/draw_by_token", {"activityId": activity, "requestId": unique("quota_warmup_draw")}, u["token"])
    # The legacy draw response retains its existing prize-only contract. Read the
    # one persisted award source for this newly registered fixture user instead.
    orders = r.sql(" UNION ALL ".join(
        f"SELECT order_id FROM big_market_0{db}.user_award_record_00{tb} WHERE user_id='{u['id']}' AND activity_id={activity}"
        for db in (1, 2) for tb in range(4)) + ";").splitlines()
    if len(orders) != 1: raise AssertionError("One original warmup award source is required")
    r.poll(lambda: r.credit_rows(u, orders[0]) == 1, "quota fixture original warmup award/account closure")
    r.check(True, "quota fixture: real participation creates original month/day buckets before cancellation checks")
    baseline = quota_balance(u, activity)
    r.check(all(baseline[field] > 0 for field in ("totalCountSurplus", "monthCountSurplus", "dayCountSurplus")),
            "quota fixture: actual Owner RPC confirms legitimate positive total/month/day balances")
    buckets = quota_buckets(u, activity)
    r.check(len(buckets) == 3 and {row["kind"] for row in buckets} == {"total", "month", "day"},
            "quota fixture: three actual original SQL buckets exist for one user shard and current period")
    return baseline, buckets


def quota_cancellation():
    u = r.user("remaining_quota"); activity = 100401
    baseline, buckets = original_quota_fixture(u, activity)
    sources = []; evidence = {"prefix": STATE["prefix"], "userId": u["id"], "activityId": activity,
                              "baselineOwner": baseline, "baselineBuckets": buckets, "executions": [], "status": "FAILED"}
    def intent(label):
        body = {"userId": u["id"], "activityId": activity, "outBusinessNo": unique(label)}
        sources.append(body)
        return body
    def execute(label, commands):
        values = quota_rpc(commands)
        evidence["executions"].append({"label": label, "commands": commands, "results": values})
        return values
    def original_row(body, status):
        rows = quota_ledger(body)
        r.check(len(rows) == 1 and rows[0]["userId"] == body["userId"] and rows[0]["activityId"] == activity
                and rows[0]["source"] == body["outBusinessNo"] and rows[0]["status"] == status,
                "quota original source: one actual sharded ledger preserves user/activity/source and " + status)
        return rows[0]
    def restored(label):
        r.check(quota_balance(u, activity) == baseline and quota_buckets(u, activity) == buckets,
                label + ": actual Owner and all original total/month/day SQL buckets match the funded baseline")
    failed = False
    try:
        cancelled = intent("quota_cancel_first")
        values = execute("cancel-before-decrement", [command("quotaRollback", cancelled), command("quotaRollback", cancelled),
                         command("quotaDecrement", cancelled), command("quotaDecrement", cancelled)])
        r.check(all(quota_result(v) for v in values[:2]), "quota cancel first: repeated actual Owner cancellation returns definite success")
        r.check(all(v.get("code") == "ERR_BIZ_006" for v in values[2:]),
                "quota cancel first: both late same-source debit attempts are definitely rejected")
        original_row(cancelled, "rolled_back"); restored("quota cancellation tombstone")

        applied = intent("quota_applied")
        values = execute("applied-and-eight-retries", [command("quotaDecrement", applied),
                         {"action": "parallel", "commands": [command("quotaDecrement", applied) for _ in range(8)]}])
        r.check(quota_result(values[0]) and all(quota_result(v) for v in values[1]),
                "quota applied: real accepted source and eight concurrent duplicates all confirm its original effect")
        original = original_row(applied, "applied")
        expected = {key: value - (1 if key.endswith("Surplus") else 0) for key, value in baseline.items()}
        expected_buckets = json.loads(json.dumps(buckets))
        for row in expected_buckets:
            if row["kind"] == "total":
                for field in ("totalSurplus", "monthSurplus", "daySurplus"): row[field] -= 1
            elif row["kind"] == "month" and row["key"] == original["month"]: row["surplus"] -= 1
            elif row["kind"] == "day" and row["key"] == original["day"]: row["surplus"] -= 1
            else: raise AssertionError("Original quota ledger period does not match the physical fixture bucket")
        r.check(quota_balance(u, activity) == expected and quota_buckets(u, activity) == expected_buckets,
                "quota applied: all original SQL period buckets decrement exactly once despite concurrent duplicates")
        values = execute("rollback-and-late-debit", [command("quotaRollback", applied), command("quotaRollback", applied),
                         command("quotaDecrement", applied)])
        r.check(all(quota_result(v) for v in values[:2]) and values[2].get("code") == "ERR_BIZ_006",
                "quota rollback: repeated refund restores once and late same-source debit cannot claim applied success")
        terminal = original_row(applied, "rolled_back")
        r.check({key: value for key, value in terminal.items() if key != "status"}
                == {key: value for key, value in original.items() if key != "status"},
                "quota rollback: original ledger source and accepted month/day cannot be replaced")
        restored("quota applied-then-rollback")

        race = intent("quota_cancel_race")
        actions = ["quotaDecrement", "quotaRollback"] * 4
        values = execute("parallel-original-debit-cancel", [{"action": "parallel", "commands": [command(action, race) for action in actions]}])[0]
        r.check(len(values) == len(actions) and all(quota_result(v) if action == "quotaRollback"
                else quota_result(v) or v.get("code") == "ERR_BIZ_006" for action, v in zip(actions, values)),
                "quota concurrent original source: every cancellation commits; debits only accept original applied or reject tombstone")
        original_row(race, "rolled_back"); restored("quota concurrent cancel/decrement")
        values = execute("race-late-repeat", [command("quotaDecrement", race), command("quotaRollback", race)])
        r.check(values[0].get("code") == "ERR_BIZ_006" and quota_result(values[1]),
                "quota concurrent terminal: delayed original debit is rejected and repeated cancel adds no quota")
        original_row(race, "rolled_back"); restored("quota concurrent terminal retries")
        evidence["status"] = "PASSED"
    except BaseException:
        failed = True
        raise
    finally:
        errors = []
        # Owner cleanup independently attempts every source. It never edits a SQL ledger or bucket.
        for body in sources:
            try:
                value = quota_rpc([command("quotaRollback", body)])[0]
                if not quota_result(value): raise AssertionError("Original quota Owner cleanup remained unknown")
            except Exception as error:
                errors.append(error); RECOVERY_ERRORS.append({"stage": "quota-original-source", "source": body["outBusinessNo"], "type": type(error).__name__})
        try:
            evidence["finalBuckets"] = quota_buckets(u, activity)
            evidence["finalOwner"] = quota_balance(u, activity)
            evidence["finalLedgers"] = [quota_ledger(body) for body in sources]
            if evidence["finalBuckets"] != buckets or evidence["finalOwner"] != baseline:
                raise AssertionError("Original quota fixture buckets were not restored by Owner cleanup")
        except Exception as error:
            errors.append(error); RECOVERY_ERRORS.append({"stage": "quota-final-proof", "type": type(error).__name__})
        evidence["recoveryErrors"] = [type(error).__name__ for error in errors]
        if errors:
            evidence["businessChecksPassed"] = evidence["status"] == "PASSED"
            evidence["status"] = "FAILED"
        try:
            r.runtime.private_json(ROOT / "target/fresh-secure-artifacts/remaining-quota-runtime.json", evidence)
        except Exception as error:
            errors.append(error); RECOVERY_ERRORS.append({"stage": "quota-evidence", "type": type(error).__name__})
        if errors:
            if not failed: raise errors[0]
            print("RESTORE FAILED isolated original quota fixture: " + ", ".join(type(error).__name__ for error in errors), flush=True)


def worker_config(config):
    r.runtime.require_active_isolated(STATE)
    r.runtime.private_json(Path(STATE["app_file"]), config)
    r.runtime.run(r.runtime.compose(STATE, "app", "up", "-d", "--no-deps", "big-market-message-job-service"),
                  r.runtime.env_for(STATE), capture=True, stderr=subprocess.PIPE)
    r.poll(lambda: r.request("http://127.0.0.1:8085/actuator/health")[1].get("status") == "UP", "DLQ worker config readiness", 120)


@contextmanager
def dlq_worker_enabled():
    original = json.loads(Path(STATE["app_file"]).read_text())
    changed = json.loads(json.dumps(original))
    changed["services"]["big-market-message-job-service"]["environment"]["JOB_DLQ_REPLAY_ENABLED"] = "true"
    failed = False
    try:
        worker_config(changed)
        yield
    except BaseException:
        failed = True
        raise
    finally:
        try:
            worker_config(original)
        except Exception as error:
            RECOVERY_ERRORS.append({"stage": "dlq-worker", "type": type(error).__name__})
            if not failed:
                raise
            print("RESTORE FAILED isolated DLQ worker: " + type(error).__name__, flush=True)


def owner_fact(event):
    data = event["data"]; uid = data["userId"]; order = data["orderId"]
    pieces = []
    for db in (1, 2):
        for tb in range(4):
            pieces.append(f"SELECT JSON_ARRAY(a.user_id,a.order_id,a.activity_id,CAST(UNIX_TIMESTAMP(a.award_time)*1000 AS UNSIGNED)) "
                          f"FROM big_market_0{db}.user_award_record_00{tb} a JOIN big_market_0{db}.user_raffle_order_00{tb} o "
                          "ON o.user_id=a.user_id AND o.order_id=a.order_id AND o.activity_id=a.activity_id AND o.strategy_id=a.strategy_id "
                          f"WHERE a.user_id='{uid}' AND a.order_id='{order}' AND o.order_state='used'")
    facts = r.sql(" UNION ALL ".join(pieces) + ";").splitlines()
    if len(facts) != 1:
        raise AssertionError("Exactly one actual used-order and award Owner fact is required for review")
    expected = [uid, order, data["activityId"], data["occurredAt"]]
    r.check(json.loads(facts[0]) == expected and event["id"] == data["eventId"]
            and data["eventType"] == "RAFFLE_DRAW_COMPLETED" and data["resultVersion"] == 1,
            "DLQ review: original Outbox event exactly matches one real used draw and persisted award fact")


def reviewed_valid_dlq():
    r.check(r.count("mq_dead_letter", "state='reviewed'") == 0,
            "DLQ fixture: global reviewed set is empty before enabling the real handler")
    r.check(r.sql("SELECT COUNT(*) FROM xxl_job.xxl_job_info WHERE executor_handler='DlqReplayJob' AND trigger_status=0;") == "1",
            "DLQ fixture: existing recovery seed remains paused; only explicit manual trigger will run")
    u = r.user("remaining_dlq"); r.sign(u); r.draw(u)
    r.poll(lambda: r.count("user_task_event", f"user_id='{u['id']}'") == 1, "original task Owner receipt")
    saved = r.rows("task", f"user_id='{u['id']}' AND topic='task_progress'", "message").splitlines()
    if len(saved) != 1:
        raise AssertionError("Exactly one original fixture task Outbox event is required")
    event = json.loads(saved[0]); owner_fact(event)
    r.poll(lambda: r.credit_rows(u, event["data"]["orderId"]) == 1,
           "original raffle award/account money closure before DLQ replay balance comparison")
    original_balance = r.balance(u)
    invalid = json.loads(json.dumps(event)); invalid["id"] = unique("invalid_event")
    invalid["data"]["eventId"] = invalid["id"]; invalid["data"]["occurredAt"] += 1000
    r.publish("task_progress", invalid)
    owner_key = f"{len(u['id'])}:{u['id']}:{event['data']['eventType']}:{event['data']['orderId']}"
    business_id = "task_progress:" + hashlib.sha256(owner_key.encode()).hexdigest()
    # Valid and invalid envelopes intentionally share an original business source;
    # review an exact physical DLQ row and payload, never the business source alone.
    bad_where = f"queue='task_progress' AND business_message_id='{business_id}' AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.id'))='{invalid['id']}'"
    r.poll(lambda: r.count("mq_dead_letter", bad_where) == 1, "bad fact durably audited without approval")
    bad_before = r.rows("mq_dead_letter", bad_where, "JSON_ARRAY(state,SHA2(payload,256),retry_count)")
    r.check(json.loads(bad_before)[0] == "pending", "DLQ review: bad fact stays pending and is never automatically approved")

    # Deliberate durable transport fixture using the exact saved valid event; no Owner facts are invented.
    r.publish("task_progress.dlq", event)
    valid_where = f"queue='task_progress' AND business_message_id='{business_id}' AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.id'))='{event['id']}'"
    r.poll(lambda: r.count("mq_dead_letter", valid_where) == 1, "original valid fixture persists at the DLQ transport boundary")
    location = r.sql(" UNION ALL ".join(f"SELECT JSON_ARRAY({db},id,state,SHA2(payload,256)) FROM big_market_0{db}.mq_dead_letter WHERE {valid_where}" for db in (1, 2)) + ";").splitlines()
    if len(location) != 1:
        raise AssertionError("One bounded original valid DLQ fixture is required")
    db, record_id, state, payload_hash = json.loads(location[0])
    r.check(state == "pending", "DLQ review: valid fixture begins pending and has not been approved by an earlier run")
    actual = json.loads(r.rows("mq_dead_letter", valid_where, "payload"))
    r.check(actual == event, "DLQ review: durable payload retains exact original event and business IDs")
    audit = ROOT / "target/fresh-secure-artifacts/remaining-dlq-review.json"
    r.runtime.private_json(audit, {"actor": "isolated acceptance operator", "prefix": STATE["prefix"],
                                 "database": db, "recordId": record_id, "businessMessageId": business_id,
                                 "payloadSha256": payload_hash, "review": "Original valid Owner/Outbox fact verified before reviewed transition",
                                 "badFactApproved": False, "transportFixture": "explicit durable-DLQ injection"})
    # Scope to the verified fixture and exact immutable payload; no bulk review operation.
    review_where = f"id={int(record_id)} AND {valid_where} AND SHA2(payload,256)='{payload_hash}'"
    failed = False
    try:
        with dlq_worker_enabled():
            r.sql(f"UPDATE big_market_0{db}.mq_dead_letter SET state='reviewed',update_time=NOW() WHERE {review_where} AND state='pending';")
            r.check(r.count("mq_dead_letter", "state='reviewed'") == 1, "DLQ review: only the verified valid fixture becomes reviewed")
            r.trigger("DlqReplayJob")
            r.poll(lambda: r.rows("mq_dead_letter", valid_where, "state") == "replayed", "reviewed original fact through actual executor")
            r.poll(lambda: r.queue("task_progress")["messages"] == 0, "real reviewed replay consumer drain")
            r.trigger("DlqReplayJob")
            r.check(r.count("user_task_event", f"user_id='{u['id']}' AND order_id='{event['data']['orderId']}'") == 1,
                    "DLQ replay: actual repeated handler and consumer keep one original business-source receipt")
            r.check(r.rows("mq_dead_letter", bad_where, "JSON_ARRAY(state,SHA2(payload,256),retry_count)") == bad_before,
                    "DLQ replay: unreviewed bad fact retains original durable audit and payload")
            r.check(r.rows("mq_dead_letter", valid_where, "SHA2(payload,256)") == payload_hash and r.balance(u) == original_balance,
                    "DLQ replay: original payload and account credit are unchanged")
    except BaseException:
        failed = True
        raise
    finally:
        # An unexecuted approval is withdrawn only for this exact valid fixture, even on failure.
        try:
            r.sql(f"UPDATE big_market_0{db}.mq_dead_letter SET state='pending',update_time=NOW() WHERE {review_where} AND state='reviewed';")
        except Exception as error:
            RECOVERY_ERRORS.append({"stage": "dlq-approval", "type": type(error).__name__})
            if not failed:
                raise
            print("RESTORE FAILED isolated DLQ approval: " + type(error).__name__, flush=True)


def main():
    parser = argparse.ArgumentParser(); parser.add_argument("--case", choices=("owner", "quota", "dlq", "all"), default="all")
    args = parser.parse_args(); r.runtime.require_active_isolated(STATE)
    if not STATE.get("features_enabled"):
        raise RuntimeError("Enable rewards and registration only in the initialized isolated stack before this probe")
    report = {"prefix": STATE["prefix"], "case": args.case, "status": "FAILED", "checks": r.CHECKS,
              "realSupplierSuccessClaimed": False, "naturalWallClockMidnightClaimed": False, "recoveryErrors": RECOVERY_ERRORS}
    target = ROOT / ("target/fresh-secure-artifacts/rewards-remaining-" + args.case + ".json")
    failed = False
    try:
        if args.case in ("owner", "all"): owner_receipts()
        if args.case in ("quota", "all"): quota_cancellation()
        if args.case in ("dlq", "all"): reviewed_valid_dlq()
        report["status"] = "PASSED"
    except BaseException as error:
        failed = True
        report["errorType"] = type(error).__name__
        raise
    finally:
        report["checksCount"] = len(r.CHECKS)
        try:
            r.runtime.private_json(target, report)
        except Exception as error:
            if not failed: raise
            print("EVIDENCE SAVE FAILED remaining rewards runtime: " + type(error).__name__, flush=True)


if __name__ == "__main__":
    main()
