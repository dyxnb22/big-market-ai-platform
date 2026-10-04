#!/usr/bin/env python3
"""Real HTTP/MySQL/RabbitMQ/XXL checks, only against isolated-acceptance's private stack.

Run complete fresh/secure acceptance, then enable-rewards, then this script.
No mock RPCs, no direct ledger grants, no changes to the normal stack's data.
"""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime, timedelta
from decimal import Decimal
import http.cookiejar
import http.client
import importlib.util
import json
from pathlib import Path
import secrets
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("isolated", ROOT / "scripts/isolated-acceptance.py")
runtime = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runtime)
STATE = runtime.load()
ENV = STATE["env"]
API = ENV["API"]
CHECKS = []
FIXTURES = {}


def check(condition, label):
    if not condition:
        raise AssertionError(label)
    CHECKS.append(label)
    print("PASS " + label, flush=True)


def request(url, body=None, token=None, method=None, headers=None, timeout=25):
    h = {"Content-Type": "application/json", **(headers or {})}
    if token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=None if body is None else json.dumps(body).encode(),
                                 headers=h, method=method or ("GET" if body is None else "POST"))
    try:
        response = urllib.request.urlopen(req, timeout=timeout)
    except urllib.error.HTTPError as e:
        response = e
    with response:
        return response.status, json.load(response)


def api(path, body=None, token=None, method=None, success=True):
    status, result = request(API + path, body, token, method)
    if success and (status != 200 or result.get("code") != "0000"):
        raise AssertionError(f"{path}: http={status}, code={result.get('code')}, info={result.get('info')}")
    return result.get("data") if success else (status, result)


def login(name, password):
    return api("/auth/login", {"userId": name, "password": password})["token"]


def user(label):
    if label not in FIXTURES:
        name = "verify_" + label[:16] + "_" + secrets.token_hex(4)
        password = secrets.token_hex(16)
        profile = api("/auth/register", {"loginName": name, "password": password})
        uid = profile["userId"]
        check(len(uid) == 32 and profile["roles"] == ["USER"], label + ": registration creates canonical ID and USER only")
        FIXTURES[label] = {"id": uid, "login": name, "password": password, "token": login(name, password)}
    return FIXTURES[label]


def sql(query):
    result = runtime.run(["docker", "exec", "-i", ENV["MYSQL_CONTAINER"], "sh", "-c",
                          'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -r'],
                         capture=True, input=query, stderr=subprocess.PIPE)
    return result.stdout.strip()


def rows(table, where="1=1", fields="*"):
    return sql(" UNION ALL ".join(f"SELECT {fields} FROM big_market_0{db}.{table} WHERE {where}" for db in (1, 2)) + ";")


def count(table, where="1=1"):
    return sum(int(v) for v in rows(table, where, "COUNT(*)").splitlines())


def poll(fn, label, timeout=60):
    deadline = time.monotonic() + timeout
    last_error = None
    while time.monotonic() < deadline:
        try:
            value = fn()
            if value:
                return value
        except (urllib.error.URLError, TimeoutError, http.client.RemoteDisconnected) as e:
            last_error = e
        time.sleep(.35)
    raise AssertionError(label + (": " + str(last_error) if last_error else ""))


def parallel(fn, n=8):
    with ThreadPoolExecutor(max_workers=n) as pool:
        return list(pool.map(fn, range(n)))


def container(name, action="restart"):
    runtime.run(["docker", action, STATE["prefix"] + "-big-market-" + name], capture=True)
    if action != "stop":
        port = {"market-service": 8083, "message-job-service": 8085, "auth-service": 8081, "chatbot-service": 8084}[name]
        poll(lambda: request(f"http://127.0.0.1:{port}/actuator/health")[1].get("status") == "UP",
             name + " readiness", 100)
        if name == "market-service":
            poll(lambda: request(API + "/raffle/activity/query_stage_activity_id?channel=c01&source=s01")[1].get("code") == "0000",
                 "actual market gateway route after restart", 100)


@contextmanager
def locked_row(schema, table, condition):
    """Hold a real DB row from a separate connection to stop at a durable boundary."""
    name = "verify-lock-" + secrets.token_hex(6)
    proc = subprocess.Popen(["docker", "exec", "-i", ENV["MYSQL_CONTAINER"], "sh", "-c",
                             'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -r'],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    proc.stdin.write(f"START TRANSACTION; SELECT * FROM {schema}.{table} WHERE {condition} FOR UPDATE; "
                     f"DO GET_LOCK('{name}',0); DO SLEEP(180); ROLLBACK;\n")
    proc.stdin.flush()
    connection = poll(lambda: (v if (v := sql(f"SELECT COALESCE(IS_USED_LOCK('{name}'),0);")) != "0" else None), "fixture row lock")
    try:
        yield
    finally:
        sql("KILL " + connection + ";")
        proc.stdin.close(); proc.stdin = None
        proc.communicate(timeout=10)


def market_setting(**settings):
    config = json.loads(Path(STATE["app_file"]).read_text())
    config["services"]["big-market-market-service"]["environment"].update(settings)
    runtime.private_json(Path(STATE["app_file"]), config)
    runtime.run(runtime.compose(STATE, "app", "up", "-d", "--no-deps", "big-market-market-service"),
                runtime.env_for(STATE), capture=True, stderr=subprocess.PIPE)
    poll(lambda: request("http://127.0.0.1:8083/actuator/health")[1].get("status") == "UP", "market settings readiness", 100)
    poll(lambda: request(API + "/raffle/activity/query_stage_activity_id?channel=c01&source=s01")[1].get("code") == "0000",
         "actual market gateway route after settings restart", 100)


def mq(path, body=None):
    auth = base64.b64encode((ENV["RABBITMQ_USER"] + ":" + ENV["RABBITMQ_PASS"]).encode()).decode()
    status, result = request("http://127.0.0.1:15672/api/" + path, body, headers={"Authorization": "Basic " + auth})
    if status not in (200, 201):
        raise AssertionError("RabbitMQ management request failed: " + path)
    return result


def publish(topic, envelope):
    result = mq("exchanges/%2F/amq.default/publish", {
        "properties": {"delivery_mode": 2, "content_type": "application/json"},
        "routing_key": topic, "payload": json.dumps(envelope), "payload_encoding": "string"})
    check(result.get("routed") is True, topic + ": controlled original-source message routed")


def queue(topic):
    # RabbitMQ 4.3 can omit management statistics; CLI reads the actual queue process.
    output = runtime.run(["docker", "exec", STATE["prefix"] + "-rabbitmq", "rabbitmqctl", "-q",
                          "list_queues", "name", "durable", "consumers", "messages", "--formatter", "json"], capture=True).stdout
    return next(q for q in json.loads(output) if q["name"] == topic)


def trigger(handler):
    job_id = sql("SELECT id FROM xxl_job.xxl_job_info WHERE executor_handler='" + handler + "' LIMIT 1;")
    if not job_id:
        raise AssertionError("Missing job seed: " + handler)
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    def form(path, body):
        with opener.open("http://127.0.0.1:9090/xxl-job-admin/" + path,
                         urllib.parse.urlencode(body).encode(), timeout=15) as response:
            return json.load(response)
    if form("login", {"userName": ENV["XXL_JOB_ADMIN_USER"], "password": ENV["XXL_JOB_ADMIN_PASSWORD"]})["code"] != 200:
        raise AssertionError("XXL secure login failed")
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline:
        # HTTP readiness precedes XXL's registry/group refresh after executor restart.
        poll(lambda: sql("SELECT COUNT(*) FROM xxl_job.xxl_job_group g "
                         "JOIN xxl_job.xxl_job_info j ON j.job_group=g.id "
                         "WHERE j.id=" + job_id + " AND COALESCE(TRIM(g.address_list),'')<>'' "
                         "AND EXISTS (SELECT 1 FROM xxl_job.xxl_job_registry r "
                         "WHERE r.registry_group='EXECUTOR' AND r.registry_key=g.app_name "
                         "AND FIND_IN_SET(r.registry_value,g.address_list)>0 "
                         "AND r.update_time>DATE_SUB(NOW(),INTERVAL 90 SECOND));") == "1",
             handler + " registered executor address", max(1, deadline-time.monotonic()))
        before = sql("SELECT COALESCE(MAX(id),0) FROM xxl_job.xxl_job_log WHERE job_id=" + job_id + ";")
        result = form("jobinfo/trigger", {"id": job_id, "executorParam": "", "addressList": ""})
        if result["code"] != 200:
            raise AssertionError("XXL trigger was rejected: " + handler)
        def completed():
            value = sql(f"SELECT JSON_OBJECT('trigger',trigger_code,'handle',handle_code,'error',handle_msg,"
                        "'emptyAddress',COALESCE(trigger_msg LIKE '%执行器地址为空%',FALSE)) "
                        f"FROM xxl_job.xxl_job_log WHERE job_id={job_id} AND id>{before} "
                        "AND trigger_msg LIKE '%手动触发%' "
                        "AND (handle_code<>0 OR (trigger_code<>0 AND trigger_code<>200)) ORDER BY id LIMIT 1;")
            return json.loads(value) if value else None
        callback = poll(completed, handler + " real manual executor callback", min(95, max(1, deadline-time.monotonic())))
        if callback["trigger"] == callback["handle"] == 200:
            check(True, handler + ": actual manual trigger and handle callback 200")
            return
        # Actuator can become UP before registry subscriptions see the restarted provider.
        # This specific failure occurs before business invocation; never retry partial/unknown batches.
        empty_address = callback["trigger"] != 200 and callback.get("emptyAddress") and callback["handle"] == 0
        error = callback.get("error") or ""
        no_provider = ("No provider available from registry" in error and "DynamicDirectory.doList" in error) or (
            "No provider available for the service" in error and "AbstractClusterInvoker.checkInvokers" in error)
        if not empty_address and not no_provider:
            raise AssertionError(handler + " actual callback failed; inspect xxl_job_log")
        print("WAIT " + handler + ": registry has not received restarted provider; retry before business invocation", flush=True)
        time.sleep(2)
    raise AssertionError(handler + " registry did not converge after process restart")


def claim_view(u, kind="first-draw"):
    return api("/rewards/" + kind, token=u["token"])


def wait_delivered(u, kind="first-draw"):
    key = "state" if kind == "first-draw" else "rewardState"
    return poll(lambda: (v if (v := claim_view(u, kind)).get(key) == "delivered" else None), kind + " delivery")


def balance(u):
    return Decimal(str(api("/raffle/activity/query_user_credit_account_by_token", {}, u["token"])))


def credit_rows(u, source):
    return sum(int(x) for x in sql(" UNION ALL ".join(
        f"SELECT COUNT(*) FROM big_market_0{db}.user_credit_order_00{tb} WHERE user_id='{u['id']}' AND out_business_no='{source}'"
        for db in (1, 2) for tb in range(4)) + ";").splitlines())


def rpc_grant(u, amount, source, operation, trade_name="TASK_REWARD", threshold=None, action="grant"):
    probe = ROOT / "target/fresh-secure-artifacts/rpc-probe"
    probe.mkdir(parents=True, exist_ok=True)
    if not (probe / "RewardScenarioProbe.class").exists():
        with zipfile.ZipFile(ROOT / "big-market-message-job-service/target/big-market-message-job-service.jar") as archive:
            for name in archive.namelist():
                if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
                    (probe / Path(name).name).write_bytes(archive.read(name))
        runtime.run(["javac", "--release", "17", "-cp", str(probe / "*"), "-d", str(probe),
                     str(ROOT / "tests/runtime/RewardScenarioProbe.java")], capture=True, stderr=subprocess.PIPE)
    info = json.loads(runtime.run(["docker", "inspect", STATE["prefix"] + "-big-market-account-service"], capture=True).stdout)[0]
    settings = {**runtime.env_for(STATE), "PROBE_ACCOUNT_IP": next(iter(info["NetworkSettings"]["Networks"].values()))["IPAddress"],
                "PROBE_USER_ID": u["id"], "PROBE_AMOUNT": str(amount), "PROBE_SOURCE": source,
                "PROBE_OPERATION_ID": operation, "PROBE_TRADE_NAME": trade_name, "PROBE_ACTION": action}
    if threshold is not None: settings["PROBE_THRESHOLD"] = str(threshold)
    # macOS SOCKS exclusions use CIDR syntax that Java does not match. These
    # native probes connect only to this isolated Docker network, directly.
    result = runtime.run(["java", "-DsocksProxyHost=", "-Xmx160m", "-cp", str(probe) + ":" + str(probe / "*"), "RewardScenarioProbe"],
                         settings, capture=True, stderr=subprocess.PIPE)
    return next(line[7:] for line in result.stdout.splitlines() if line.startswith("RESULT "))


def sign(u, concurrency=1):
    responses = parallel(lambda _: api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"]), concurrency)
    ids = {v.get("claimId") for v in responses}
    check(len(ids) == 1 and None not in ids, "random sign: concurrent requests share one durable claim")
    amounts = {Decimal(str(v["rewardCredit"])) for v in responses}
    check(len(amounts) == 1 and 15 <= next(iter(amounts)) <= 25, "random sign: one frozen server amount in 15–25")
    result = wait_delivered(u, "sign-in")
    source = u["id"] + "_integral_" + result["signDate"]
    check(credit_rows(u, source) == 1, "random sign: one original daily source credit order")
    return result


def draw(u, activity=100401, sku=None, request_id=None):
    if sku is None:
        products = api("/raffle/activity/query_sku_product_list_by_activity_id?activityId=" + str(activity), {})
        sku = next(p["sku"] for p in products if Decimal(str(p["productAmount"])) == 5)
    api("/raffle/activity/credit_pay_exchange_sku_by_token", {"sku": sku, "requestId": "verify-buy-" + secrets.token_hex(6)}, u["token"])
    return api("/raffle/activity/draw_by_token", {"activityId": activity, "requestId": request_id or "verify-draw-" + secrets.token_hex(6)}, u["token"])


def legacy_sign_cutover():
    """Create the same-day legacy fact through its Owner, even on a retained stack's next day."""
    u = user("legacy_cutover")
    config = json.loads(Path(STATE["app_file"]).read_text())
    original_mode = config["services"]["big-market-market-service"]["environment"].get("REWARD_SIGN_IN_MODE", "legacy")
    if original_mode != "random":
        raise RuntimeError("Cutover contracts require the isolated random sign mode")

    def original_orders():
        return sql(" UNION ALL ".join(
            f"SELECT JSON_ARRAY(out_business_no,rebate_type,rebate_config,biz_id,order_id) "
            f"FROM big_market_0{db}.user_behavior_rebate_order_00{tb} "
            f"WHERE user_id='{u['id']}' AND behavior_type='sign'"
            for db in (1, 2) for tb in range(4)) + " ORDER BY 1;")

    # Only the isolated sign route changes briefly. Storage and recovery stay enabled;
    # accepted operations and existing financial facts are never rewritten or removed.
    try:
        market_setting(REWARD_SIGN_IN_MODE="legacy")
        accepted = api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"])
        repeated = api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"])
        check(accepted["rewardState"] == "legacy_pending" and repeated["rewardState"] == "legacy_recorded",
              "cutover fixture: real legacy Owner accepts one daily rebate and retains its duplicate")
        saved = original_orders()
        facts = [json.loads(line) for line in saved.splitlines()]
        days = {fact[0] for fact in facts}
        sources = [fact[3] for fact in facts if fact[1] == "integral"]
        amount = sum((Decimal(str(fact[2])) for fact in facts if fact[1] == "integral"), Decimal(0))
        check(len(days) == 1 and sources and amount == Decimal(str(accepted["rewardCredit"])) > 0,
              "cutover fixture: actual legacy rebate orders freeze one day, source and credit amount")
        trigger("SendMessageTaskJob_DB1"); trigger("SendMessageTaskJob_DB2")
        poll(lambda: all(credit_rows(u, source) == 1 for source in sources) and balance(u) == amount,
             "real legacy rebate MQ and account receipt before cutover")
    finally:
        market_setting(REWARD_SIGN_IN_MODE=original_mode)

    old = api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"])
    responses = parallel(lambda _: api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"]))
    check(all(v["rewardState"] == "legacy_delivered" and v["signDate"] in days
              and Decimal(str(v["rewardCredit"])) == amount for v in [old, *responses]),
          "cutover: same-day legacy sign survives random mode and concurrent retries with its original amount")
    check(original_orders() == saved and count("user_reward_claim", f"user_id='{u['id']}' AND task_id='daily_sign'") == 0,
          "cutover: original legacy orders remain immutable without random reward claims")
    check(all(credit_rows(u, source) == 1 for source in sources) and balance(u) == amount,
          "cutover: concurrent random-mode retries retain one original legacy credit per source")


def ensure_first_draw_rule(force=False):
    """Append a fixture rule; accepted snapshots and prior budgets stay immutable."""
    runtime.require_active_isolated(STATE)
    current = sql("SELECT JSON_ARRAY(budget_id,reward_credit) FROM big_market.reward_rule "
                  "WHERE rule_id='first_draw' AND state='ACTIVE' ORDER BY version DESC LIMIT 1;")
    if current and not force:
        budget, amount = json.loads(current)
        if budget == "first_draw_v1" and Decimal(str(amount)) == 30:
            return
    version = int(sql("SELECT COALESCE(MAX(version),0)+1 FROM big_market.reward_rule WHERE rule_id='first_draw';"))
    sql(f"INSERT INTO big_market.reward_rule(rule_id,version,title,budget_id,reward_credit,state) "
        f"VALUES ('first_draw',{version},'Runtime restored rule','first_draw_v1',30,'ACTIVE');")
    print("RESTORE isolated first_draw fixture by appended version " + str(version), flush=True)


def core():
    ensure_first_draw_rule()
    for topic in ("reward_grant", "task_progress", "reward_grant.dlq", "task_progress.dlq"):
        q = queue(topic)
        check(q["durable"] and q["consumers"] == 1, topic + ": real durable queue and active consumer")
    for handler in ("RewardClaimReconcileJob_DB1", "RewardClaimReconcileJob_DB2", "ActivityPoolReconcileJob",
                    "SendMessageTaskJob_DB1", "SendMessageTaskJob_DB2"):
        trigger(handler)
    legacy_sign_cutover()
    u = user("core")
    signed = sign(u, 8)
    before = balance(u)
    outcome = draw(u)
    check(outcome["awardId"] == 101, "task event: genuine original activity draw completed")
    order = outcome.get("orderId") or poll(lambda: rows("task", f"user_id='{u['id']}' AND topic='task_progress'", "JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.orderId'))"), "task outbox identity")
    poll(lambda: count("user_task_event", f"user_id='{u['id']}' AND order_id='{order}'") == 1, "MQ → market owner receipt")
    check(count("user_reward_task_progress", f"user_id='{u['id']}' AND progress_count=1 AND target_count=1 AND state='ACHIEVED'") == 1,
          "task event: actual Outbox → RabbitMQ → RPC → one lifetime progress")
    check(count("user_reward_claim", f"user_id='{u['id']}' AND task_id='first_draw'") == 0,
          "task progress does not automatically claim or reserve reward")
    event = json.loads(rows("task", f"user_id='{u['id']}' AND topic='task_progress'", "message").splitlines()[0])
    duplicate = json.loads(json.dumps(event)); duplicate["id"] = "verify-duplicate-" + secrets.token_hex(4)
    duplicate["data"]["eventId"] = duplicate["id"]
    publish("task_progress", event); publish("task_progress", duplicate)
    poll(lambda: queue("task_progress")["messages"] == 0, "duplicate task queue drain")
    check(count("user_task_event", f"user_id='{u['id']}' AND order_id='{order}'") == 1,
          "task event: repeated and changed envelope IDs retain one business-source receipt")
    responses = parallel(lambda _: api("/rewards/first-draw/claim", {}, u["token"]))
    check(len({v["claimId"] for v in responses}) == 1 and len({v["operationId"] for v in responses}) == 1,
          "first draw: eight concurrent claims retain one claim and operation")
    delivered = wait_delivered(u)
    check(credit_rows(u, "reward_" + delivered["claimId"]) == 1 and delivered["creditOrderId"] is not None,
          "first draw: account receipt and one 30 P ledger credit confirmed")
    grant_event = json.loads(rows("task", f"user_id='{u['id']}' AND topic='reward_grant' AND JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.claimId'))='{delivered['claimId']}'", "message").splitlines()[0])
    publish("reward_grant", grant_event)
    poll(lambda: queue("reward_grant")["messages"] == 0, "repeat grant drain")
    check(credit_rows(u, "reward_" + delivered["claimId"]) == 1, "first draw: duplicate grant message causes no additional credit")
    invalid = json.loads(json.dumps(event)); invalid["id"] = "verify-dlq-" + secrets.token_hex(5)
    invalid["data"]["eventId"] = invalid["id"]; invalid["data"]["occurredAt"] += 1000
    publish("task_progress", invalid)
    poll(lambda: count("mq_dead_letter", f"queue='task_progress' AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.data.userId'))='{u['id']}'") == 1,
         "invalid owner fact reaches durable DLQ audit")
    check(count("user_task_event", f"user_id='{u['id']}' AND order_id='{order}'") == 1,
          "task DLQ: corrupted owner timestamp cannot alter confirmed receipt")
    # Review against the saved owner/outbox fact, then explicitly replay that original fact.
    publish("task_progress", event)
    poll(lambda: queue("task_progress")["messages"] == 0, "controlled verified event replay drain")
    check(count("user_task_event", f"user_id='{u['id']}' AND order_id='{order}'") == 1,
          "task DLQ: controlled replay of verified original fact retains one source receipt")
    history = api("/rewards/sign-in/history", token=u["token"])
    replay = api("/rewards/sign-in/" + signed["signDate"] + "/continue", {}, u["token"])
    check(history["items"][0]["operationId"] == replay["operationId"] == signed["operationId"],
          "sign history and continue retain accepted original operation")
    check(sql("SELECT COUNT(*) FROM big_market.reward_budget WHERE held_credit<0 OR used_credit<0 OR held_credit+used_credit>total_credit;") == "0",
          "all central budgets retain nonnegative holds and upper bounds")


def recovery():
    ensure_first_draw_rule()
    def eligible(label):
        u = user(label); sign(u); draw(u)
        poll(lambda: count("user_reward_task_progress", f"user_id='{u['id']}'") == 1, "fixture draw eligibility")
        return u
    def recover_both():
        users = ",".join("'" + u["id"] + "'" for u in FIXTURES.values())
        for db in (1,2):
            sql(f"UPDATE big_market_0{db}.user_reward_claim SET next_reconcile_time=CURRENT_TIMESTAMP(3) "
                f"WHERE user_id IN ({users}) AND state IN ('prepared','dispatching') AND reconcile_count<8;")
        trigger("RewardClaimReconcileJob_DB1"); trigger("RewardClaimReconcileJob_DB2")
    def verify_source(u, accepted, label):
        delivered = wait_delivered(u)
        check(delivered["claimId"] == accepted["claimId"] and delivered["operationId"] == accepted["operationId"]
              and credit_rows(u, "reward_" + accepted["claimId"]) == 1, label)
    u = eligible("prepared")
    sql("UPDATE big_market.reward_budget SET state='PAUSED' WHERE budget_id='first_draw_v1';")
    try:
        accepted = api("/rewards/first-draw/claim", {}, u["token"])
        check(accepted["state"] == "prepared", "recovery: durable intent waits safely while budget paused")
        container("market-service")
        check(claim_view(u)["operationId"] == accepted["operationId"], "recovery: process restart after intent retains original operation")
    finally:
        sql("UPDATE big_market.reward_budget SET state='OPEN' WHERE budget_id='first_draw_v1';")
    recover_both(); verify_source(u, accepted, "recovery: prepared intent resumes with one account grant")
    u = eligible("held")
    claim_lock = None
    with ThreadPoolExecutor(max_workers=1) as executor:
        with locked_row("big_market", "reward_budget", "budget_id='first_draw_v1'"):
            pending = executor.submit(lambda: api("/rewards/first-draw/claim", {}, u["token"], success=False))
            identifiers = poll(lambda: rows("user_reward_claim", f"user_id='{u['id']}' AND task_id='first_draw'", "claim_id,operation_id"),
                               "accepted intent before budget lock")
            cid, op = identifiers.split("\t")
            schema = "big_market_0" + sql(f"SELECT 1 FROM big_market_01.user_reward_claim WHERE claim_id='{cid}' UNION ALL SELECT 2 FROM big_market_02.user_reward_claim WHERE claim_id='{cid}';")
            claim_lock = locked_row(schema, "user_reward_claim", f"claim_id='{cid}'")
            claim_lock.__enter__()
        try:
            poll(lambda: sql(f"SELECT state FROM big_market.reward_budget_reservation WHERE operation_id='{op}';") == "HELD", "budget committed before dispatch outbox")
            check(rows("user_reward_claim", f"claim_id='{cid}'", "state") == "prepared"
                  and count("task", f"user_id='{u['id']}' AND topic='reward_grant' AND JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.claimId'))='{cid}'") == 0,
                  "recovery: durable budget hold exists before dispatch outbox transaction")
            runtime.run(["docker", "kill", STATE["prefix"] + "-big-market-market-service"], capture=True)
        finally:
            claim_lock.__exit__(None, None, None)
        try: pending.result(timeout=10)
        except (urllib.error.URLError, http.client.RemoteDisconnected, TimeoutError): pass
    container("market-service", "start")
    recover_both(); verify_source(u, {"claimId": cid, "operationId": op},
                                 "recovery: exit after budget hold resumes one original dispatch and grant")
    for label, boundary in (("outbox", "outbox"), ("account", "account"), ("settled", "settled")):
        u = eligible(label)
        container("message-job-service", "stop")
        accepted = api("/rewards/first-draw/claim", {}, u["token"])
        op = accepted["operationId"]
        check(accepted["state"] == "dispatching" and count("task", f"user_id='{u['id']}' AND topic='reward_grant' AND JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.claimId'))='{accepted['claimId']}'") == 1,
              label + ": accepted operation and transactional dispatch outbox saved before failure")
        if boundary == "outbox":
            container("market-service")
            check(claim_view(u)["operationId"] == op, "recovery: restart after outbox commit retains identity")
            container("message-job-service", "start")
        else:
            schema = "big_market_0" + sql("SELECT 1 FROM big_market_01.user_reward_claim WHERE operation_id='" + op + "' UNION ALL SELECT 2 FROM big_market_02.user_reward_claim WHERE operation_id='" + op + "';")
            lock = ("big_market", "reward_budget", "budget_id='first_draw_v1'") if boundary == "account" else (
                schema, "user_reward_claim", "operation_id='" + op + "'")
            with locked_row(*lock):
                container("message-job-service", "start")
                poll(lambda: count("credit_grant_operation", f"operation_id='{op}' AND state='SUCCESS'") == 1, "durable account SUCCESS before failed confirmation")
                if boundary == "account":
                    check(sql(f"SELECT state FROM big_market.reward_budget_reservation WHERE operation_id='{op}';") == "HELD",
                          "recovery: account committed but unavailable confirmation retains original hold")
                else:
                    poll(lambda: sql(f"SELECT state FROM big_market.reward_budget_reservation WHERE operation_id='{op}';") == "USED", "budget settled before claim terminal")
                    check(rows("user_reward_claim", f"operation_id='{op}'", "state") == "dispatching",
                          "recovery: budget settlement committed while claim terminal write is blocked")
                runtime.run(["docker", "kill", STATE["prefix"] + "-big-market-market-service"], capture=True)
            container("market-service", "start")
        recover_both()
        verify_source(u, accepted, "recovery: " + boundary + " failure resumes original receipt without double credit")
    a, b = eligible("racea"), eligible("raceb")
    budget = "verify_last_" + secrets.token_hex(4)
    failed = False
    try:
        version = int(sql("SELECT MAX(version)+1 FROM big_market.reward_rule WHERE rule_id='first_draw';"))
        sql(f"INSERT INTO big_market.reward_budget(budget_id,total_credit) VALUES ('{budget}',30); "
            f"INSERT INTO big_market.reward_rule(rule_id,version,title,budget_id,reward_credit,state) VALUES ('first_draw',{version},'Runtime last budget','{budget}',30,'ACTIVE');")
        container("message-job-service", "stop")
        with ThreadPoolExecutor(max_workers=2) as workers:
            results = list(workers.map(lambda u: api("/rewards/first-draw/claim", {}, u["token"]), (a,b)))
        check(sorted(v["state"] for v in results) == ["dispatching", "prepared"]
              and sql(f"SELECT held_credit=30 AND used_credit=0 FROM big_market.reward_budget WHERE budget_id='{budget}';") == "1",
              "budget: concurrent users contesting last 30 P cannot over-reserve")
        waiting = a if results[0]["state"] == "prepared" else b
        winning = b if waiting is a else a
        container("message-job-service", "start"); wait_delivered(winning)
        for _ in range(8):
            for db in (1,2):
                sql(f"UPDATE big_market_0{db}.user_reward_claim SET next_reconcile_time=CURRENT_TIMESTAMP(3) WHERE user_id='{waiting['id']}' AND task_id='first_draw';")
            recover_both()
        attempts = rows("user_reward_claim", f"user_id='{waiting['id']}' AND task_id='first_draw'", "reconcile_count")
        recover_both()
        check(attempts == "8" and rows("user_reward_claim", f"user_id='{waiting['id']}' AND task_id='first_draw'", "reconcile_count") == "8"
              and count("credit_grant_operation", f"user_id='{waiting['id']}' AND out_business_no LIKE 'reward_%'") == 0,
              "budget: eight exhausted automatic attempts remain queryable without new account operation")
        # Additional funds resume the already accepted fixture; never replace its source or amount.
        sql(f"UPDATE big_market.reward_budget SET total_credit=60 WHERE budget_id='{budget}';")
        continued = api("/rewards/first-draw/claim", {}, waiting["token"])
        check(continued["operationId"] in {v["operationId"] for v in results}, "budget: manual continuation preserves exhausted original operation")
        wait_delivered(waiting)
        check(sql(f"SELECT held_credit=0 AND used_credit=60 FROM big_market.reward_budget WHERE budget_id='{budget}';") == "1",
              "budget: recovered last-budget users settle exact 60 P without leftover holds")
    except BaseException:
        failed = True
        raise
    finally:
        errors = []
        try:
            ensure_first_draw_rule(force=True)
        except Exception as error:
            errors.append(error)
        try:
            container("message-job-service", "start")
        except Exception as error:
            errors.append(error)
        if errors:
            if not failed:
                raise errors[0]
            print("CLEANUP FAILED isolated first_draw fixture: " +
                  ", ".join(type(error).__name__ for error in errors), flush=True)


def pool():
    u = user("pool"); sign(u)
    admin = login(ENV["DEMO_ADMIN_USER_ID"], ENV["DEMO_ADMIN_PASSWORD"])
    base = 900000000 + secrets.randbelow(80000000)
    now = datetime.now().astimezone(); opens = now + timedelta(seconds=12)
    draft = {"activityId": base, "strategyId": base + 1, "sku": base + 2, "version": 1,
             "title": "Runtime bounded pool", "description": "Isolated acceptance fixture",
             "budgetId": "limited_pool_demo_v1", "displayFrom": (now - timedelta(seconds=1)).isoformat(),
             "displayUntil": (now + timedelta(minutes=20)).isoformat(), "opensAt": opens.isoformat(),
             "closesAt": (now + timedelta(minutes=15)).isoformat(), "perUserLimit": 2, "perDayLimit": 2,
             "fallbackAwardId": base + 3, "entryCredit": 1,
             "prizes": [{"awardId": base + 3, "title": "Bounded 5–9 P", "stock": 3,
                         "minimumCredit": 5, "maximumCredit": 9, "probability": 1}]}
    denied = api("/raffle/erp/activity-pools", draft, u["token"], success=False)
    check(denied[0] in (401, 403), "pool: USER cannot create an operational draft")
    created = api("/raffle/erp/activity-pools", draft, admin)
    published = api(f"/raffle/erp/activity-pools/{base}/publish", {}, admin)
    again = api(f"/raffle/erp/activity-pools/{base}/publish", {}, admin)
    check(created["state"] == "DRAFT" and published["state"] == again["state"] == "PUBLISHED"
          and Decimal(str(again["heldCredit"])) == 27, "pool: immutable draft and repeated publish reserve exactly stock × upper (27 P)")
    check(sql(f"SELECT a.begin_date_time<=p.opens_at AND a.end_date_time>=p.closes_at "
              f"FROM big_market.raffle_activity a JOIN big_market.activity_prize_pool p USING(activity_id) WHERE activity_id={base};") == "1",
          "pool window: real MySQL second-precision activity dates enclose the exact millisecond admission window")
    early = api("/raffle/activity/draw_by_token", {"activityId": base, "requestId": "verify-early"}, u["token"], success=False)
    check(early[1]["code"] != "0000", "pool: participation before opensAt is rejected")
    poll(lambda: datetime.now().astimezone() >= opens, "pool participation window opens", 20)
    bought = []
    before_buy = balance(u)
    for i in range(3):
        request_id = "verify-pool-buy-" + secrets.token_hex(6)
        bought.append(request_id)
        api("/raffle/activity/credit_pay_exchange_sku_by_token", {"sku": base + 2, "requestId": request_id}, u["token"])
    parallel(lambda _: api("/raffle/activity/credit_pay_exchange_sku_by_token", {"sku": base + 2, "requestId": bought[0]}, u["token"]))
    check(balance(u) == before_buy - 3, "pool SKU: 32-character user and long repeated request debit exactly three original purchases")
    poll(lambda: rows("raffle_activity_account", f"user_id='{u['id']}' AND activity_id={base}", "total_count_surplus") == "3",
         "real account delivery of all three bought pool entries")
    failed = False
    try:
        container("message-job-service", "stop")
        rid = "verify-pool-same-" + secrets.token_hex(6)
        same = parallel(lambda _: api("/raffle/activity/draw_by_token", {"activityId": base, "requestId": rid}, u["token"], success=False))
        successes = [r[1]["data"] for r in same if r[1]["code"] == "0000"]
        check(len(successes) >= 1 and len({r["orderId"] for r in successes}) == 1,
              "pool: concurrent same request retains one original draw order")
        order = successes[0]["orderId"]
        pause = api(f"/raffle/erp/activity-pools/{base}/pause", {}, admin)
        blocked = api("/raffle/activity/draw_by_token", {"activityId": base, "requestId": "verify-paused"}, u["token"], success=False)
        check(pause["state"] == "PAUSED" and blocked[1]["code"] != "0000", "pool: pause rejects new participation")
        closing = api(f"/raffle/erp/activity-pools/{base}/close", {}, admin, success=False)
        check(closing[1]["code"] != "0000" and Decimal(sql(f"SELECT held_credit FROM big_market.activity_prize_pool WHERE activity_id={base};")) == 27,
              "pool: in-flight original prize fences closure and retains whole-pool upper hold")
        container("market-service")
        continued = api(f"/rewards/activities/orders/{order}/continue", {}, u["token"])
        check(continued["orderId"] == order and continued["state"] == "STORED", "pool: restart while paused resumes stored original prize without a second quota debit")
        container("message-job-service", "start")
        poll(lambda: api(f"/rewards/activities/orders/{order}/continue", {}, u["token"])["state"] == "DELIVERED", "paused original prize settlement")
        check(credit_rows(u, order) == 1, "pool: paused accepted order still settles through reward RPC and account receipt")
        pool_claim = sql(f"SELECT claim_id FROM big_market.activity_pool_ticket WHERE order_id='{order}';")
        event = json.loads(rows("task", f"user_id='{u['id']}' AND topic='reward_grant' AND JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.claimId'))='{pool_claim}'", "message").splitlines()[0])
        publish("reward_grant", event)
        poll(lambda: queue("reward_grant")["messages"] == 0, "duplicate pool grant drains")
        check(credit_rows(u, order) == 1, "pool: repeated real grant message keeps one original award credit")
        old_awards = sql(" UNION ALL ".join(f"SELECT COUNT(*) FROM big_market_0{db}.credit_award_task_00{tb} WHERE user_id='{u['id']}' AND award_order_id='{order}'" for db in (1, 2) for tb in range(4)) + ";")
        check(sum(map(int, old_awards.splitlines())) == 0, "pool: budget prize does not also enter legacy credit-award outbox")
        api(f"/raffle/erp/activity-pools/{base}/resume", {}, admin)
        many = parallel(lambda i: api("/raffle/activity/draw_by_token", {"activityId": base, "requestId": "verify-pool-limit-" + str(i)}, u["token"], success=False))
        successful = [r[1]["data"] for r in many if r[1]["code"] == "0000"]
        check(len(successful) == 1, "pool: concurrent distinct requests admit only the remaining personal/day slot")
        second = successful[0]["orderId"]
        poll(lambda: api(f"/rewards/activities/orders/{second}/continue", {}, u["token"])["state"] == "DELIVERED", "second pool settlement")
        trigger("ActivityPoolReconcileJob")
        trigger("UpdateActivitySkuStockJob"); trigger("updateAwardStockJob")
        def stock_projection():
            return sql(f"SELECT CONCAT((SELECT stock_count_surplus FROM big_market.raffle_activity_sku WHERE sku={base+2}),':',"
                       f"(SELECT award_count_surplus FROM big_market.strategy_award WHERE strategy_id={base+1} AND award_id={base+3}));")
        poll(lambda: stock_projection() == "0:1", "real SKU and award-stock projection from durable reservation queues")
        container("message-job-service")
        trigger("UpdateActivitySkuStockJob"); trigger("updateAwardStockJob")
        check(stock_projection() == "0:1", "pool stock: executor restart and repeated projection retain three purchased entries and two awarded prizes")
        closed = api(f"/raffle/erp/activity-pools/{base}/close", {}, admin)
        check(closed["state"] == "CLOSED" and Decimal(str(closed["heldCredit"])) == 0
              and 10 <= Decimal(str(closed["usedCredit"])) <= 18, "pool: closing terminal pool releases only unused upper holds")
        stock = sql(f"SELECT allocated FROM big_market.activity_pool_prize WHERE award_id={base+3};")
        check(stock == "2" and credit_rows(u, second) == 1, "pool: finite stock and two original ledger sources agree")
        records = api("/rewards/activities/history", token=u["token"])
        check(sum(r["activityId"] == base and r["state"] == "DELIVERED" for r in records) == 2,
              "pool: user history exposes both confirmed original orders after close")
    except BaseException:
        failed = True
        raise
    finally:
        try:
            container("message-job-service", "start")
        except Exception as error:
            if not failed:
                raise
            print("CLEANUP FAILED isolated pool message-job fixture: " + type(error).__name__, flush=True)


def identity():
    u = user("identity")
    admin = login(ENV["DEMO_ADMIN_USER_ID"], ENV["DEMO_ADMIN_PASSWORD"])
    uid = u["id"]
    def access(status, roles, version):
        return api(f"/auth/users/{uid}/access", {"status": status, "roles": roles, "expectedVersion": version}, admin, "PUT")
    profile = api("/auth/me", token=u["token"])
    disabled = access("disabled", ["USER"], profile["sessionVersion"])
    for path, body in (("/rewards/first-draw", None), ("/chatbot/ask", {"requestId": "verify-disabled", "message": "fixture"}), ("/admin/config/list", None)):
        result = api(path, body, u["token"], success=False)
        check(result[0] in (401, 403) and result[1]["code"] == "0009", "identity: disabled old token rejected at " + path)
    enabled = access("active", ["USER", "OPERATOR"], disabled["sessionVersion"])
    check(api("/auth/me", token=u["token"], success=False)[0] == 401, "identity: re-enabling does not restore old token")
    u["token"] = login(u["login"], u["password"])
    check(api("/raffle/erp/activity-pools", token=u["token"]) is not None, "identity: current OPERATOR can read ERP")
    revoked = access("active", ["USER"], enabled["sessionVersion"])
    check(api("/raffle/erp/activity-pools", token=u["token"], success=False)[0] in (401, 403), "identity: revoked role invalidates old operator token")
    container("auth-service")
    u["token"] = login(u["login"], u["password"])
    current = api("/auth/me", token=u["token"])
    check(current["roles"] == ["USER"] and current["sessionVersion"] == revoked["sessionVersion"], "identity: auth restart retains password, status, role removal and session version")
    admin_profile = api("/auth/me", token=admin)
    attempts = parallel(lambda _: api(f"/auth/users/{ENV['DEMO_ADMIN_USER_ID']}/access", {
        "status": "active", "roles": ["USER"], "expectedVersion": admin_profile["sessionVersion"]}, admin, "PUT", False), 2)
    check(all(r[1]["code"] != "0000" for r in attempts), "identity: real MySQL concurrent changes cannot revoke last active ADMIN")
    sign(u)
    billing = {"provider": "deepseek", "apiKey": "runtime-invalid-fixture-key", "costPerAsk": "1"}
    originals = {k: api("/admin/config/get?namespace=chatbot&configKey=" + k, token=admin)["configValue"] for k in billing}
    try:
        for key, value in billing.items():
            api("/admin/config/save", {"namespace": "chatbot", "configKey": key, "configValue": value, "description": "32-char identity billing fixture"}, admin)
        poll(lambda: api("/chatbot/pricing")["quotedCredit"] == 1, "paid remote quote propagation", 25)
        rid = "vid-" + secrets.token_hex(4)
        before = balance(u)
        response = api("/chatbot/ask", {"requestId": rid, "message": "hello"}, u["token"], success=False)
        bill = api("/chatbot/usage-bills/by-request?requestId=" + rid, token=u["token"])
        check(Decimal(str(bill["chargedCredit"])) == Decimal(str(bill["refundedCredit"])) == 1
              and bill["billingState"] == "refunded" and balance(u) == before,
              "identity: canonical 32-character user records actual paid debit and failure refund")
        check(response[1]["code"] == "0001", "identity: deliberately invalid provider result is recorded as failure")
    finally:
        for key, value in originals.items():
            api("/admin/config/save", {"namespace": "chatbot", "configKey": key, "configValue": value, "description": "restore runtime fixture"}, admin)

    disabled = access("disabled", ["USER"], current["sessionVersion"])
    rotation = user("rotation")
    seed = ENV["DEMO_ADMIN_USER_ID"]
    original_hash = sql(f"SELECT password_hash FROM big_market.auth_user WHERE user_id='{seed}';")
    try:
        # Isolated credential fixture: use a hash created by the real registration encoder.
        # This tests startup seed preservation, not an unimplemented password-rotation HTTP API.
        sql(f"UPDATE big_market.auth_user SET password_hash=(SELECT saved.password_hash FROM "
            f"(SELECT password_hash FROM big_market.auth_user WHERE user_id='{rotation['id']}') saved) WHERE user_id='{seed}';")
        container("auth-service")
        rotated = login(seed, rotation["password"])
        check(set(api("/auth/me", token=rotated)["roles"]) == {"ADMIN", "USER"},
              "identity persistence: startup seed preserves a deliberately rotated stored administrator password and roles")
        old_password = api("/auth/login", {"userId": seed, "password": ENV["DEMO_ADMIN_PASSWORD"]}, success=False)
        check(old_password[0] == 401, "identity persistence: old seed password is not restored by process restart")
        login_denied = api("/auth/login", {"userId": u["login"], "password": u["password"]}, success=False)
        check(login_denied[0] == 401 and sql(f"SELECT status FROM big_market.auth_user WHERE user_id='{uid}';") == "disabled",
              "identity persistence: disabled status remains enforced after auth restart")
    finally:
        sql(f"UPDATE big_market.auth_user SET password_hash='{original_hash}' WHERE user_id='{seed}';")
    check(login(seed, ENV["DEMO_ADMIN_PASSWORD"]) is not None, "identity persistence: isolated seed credential fixture restored")


def sign_retry():
    u = user("threshold")
    container("message-job-service", "stop")
    try:
        accepted = api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"])
        check(accepted["rewardState"] == "dispatching", "sign threshold: accepted snapshot is saved before consumer runs")
        funding = "verify-threshold-" + secrets.token_hex(6)
        check(rpc_grant(u, 500, funding, funding) == "SUCCESS" and balance(u) == 500 and credit_rows(u, funding) == 1,
              "sign threshold: real authenticated account transaction raises holding to exactly 500 P")
    finally:
        container("message-job-service", "start")
    declined = poll(lambda: (v if (v := claim_view(u, "sign-in"))["rewardState"] == "declined" else None), "consumer checks current holding threshold")
    source = u["id"] + "_integral_" + accepted["signDate"]
    check(balance(u) == 500 and credit_rows(u, source) == 0
          and rows("credit_grant_operation", f"user_id='{u['id']}' AND operation_id='{accepted['operationId']}'", "state") == "REJECTED",
          "sign threshold: account rejection creates durable old-operation receipt without sign credit")
    check(sql(f"SELECT state FROM big_market.reward_budget_reservation WHERE operation_id='{accepted['operationId']}';") == "RELEASED",
          "sign threshold: definite rejection releases only that attempt's hold")
    rid = "vtd-" + secrets.token_hex(4)
    after = api("/raffle/activity/chat_credit_deduct_by_token?amount=1&requestId=" + rid, {}, u["token"])
    check(Decimal(str(after)) == 499, "sign threshold: genuine original debit restores eligibility below 500 P")
    container("message-job-service", "stop")
    try:
        retry = api("/raffle/activity/calendar_sign_rebate_by_token", {}, u["token"])
        check(retry["claimId"] == accepted["claimId"] and retry["rewardCredit"] == accepted["rewardCredit"]
              and retry["operationId"] != accepted["operationId"], "sign retry: same day and amount survive a distinct accepted attempt")
        check(rpc_grant(u, accepted["rewardCredit"], source, accepted["operationId"], "REBATE", 500) == "REJECTED",
              "sign retry: real delayed old grant remains rejected after balance drops")
        old = json.loads(rows("task", f"user_id='{u['id']}' AND topic='reward_grant' AND JSON_UNQUOTE(JSON_EXTRACT(message,'$.data.operationId'))='{accepted['operationId']}'", "message"))
        publish("reward_grant", old)
    finally:
        container("message-job-service", "start")
    delivered = wait_delivered(u, "sign-in")
    check(delivered["operationId"] == retry["operationId"] and credit_rows(u, source) == 1
          and balance(u) == 499 + Decimal(str(accepted["rewardCredit"])),
          "sign retry: delayed old message cannot overwrite new attempt or duplicate daily source credit")

    # Pause admissions while preserving storage and the already accepted original operation.
    pending, fresh = user("paused_sign"), user("new_paused")
    container("message-job-service", "stop")
    accepted = api("/raffle/activity/calendar_sign_rebate_by_token", {}, pending["token"])
    try:
        market_setting(REWARD_EXPANSION_ENABLED="false")
        rejected = api("/raffle/activity/calendar_sign_rebate_by_token", {}, fresh["token"], success=False)
        original = api("/rewards/sign-in/" + accepted["signDate"] + "/continue", {}, pending["token"])
        check(rejected[1]["code"] != "0000" and original["operationId"] == accepted["operationId"],
              "sign pause: new admissions stop while stored original attempt remains queryable")
        container("message-job-service", "start")
        check(wait_delivered(pending, "sign-in")["operationId"] == accepted["operationId"],
              "sign pause: storage and real MQ/RPC recovery complete accepted attempt with admissions disabled")
    finally:
        market_setting(REWARD_EXPANSION_ENABLED="true")
        container("message-job-service", "start")

    a, b = user("daily_racea"), user("daily_raceb")
    day = datetime.now().strftime("%Y%m%d")
    budget = "daily_sign_" + day
    original_total = sql(f"SELECT total_credit FROM big_market.reward_budget WHERE budget_id='{budget}';")
    container("message-job-service", "stop")
    try:
        # An isolated budget fixture changes only available capacity, never an accepted snapshot.
        sql(f"UPDATE big_market.reward_budget SET total_credit=held_credit+used_credit+25 WHERE budget_id='{budget}';")
        with ThreadPoolExecutor(max_workers=2) as workers:
            results = list(workers.map(lambda x: api("/raffle/activity/calendar_sign_rebate_by_token", {}, x["token"]), (a, b)))
        check(sorted(v["rewardState"] for v in results) == ["dispatching", "prepared"],
              "daily budget: concurrent 15–25 P snapshots contesting last 25 P admit exactly one hold")
        check(sql(f"SELECT total_credit>=held_credit+used_credit FROM big_market.reward_budget WHERE budget_id='{budget}';") == "1",
              "daily budget: real MySQL concurrent reservation preserves published upper bound")
    finally:
        sql(f"UPDATE big_market.reward_budget SET total_credit={original_total} WHERE budget_id='{budget}';")
        container("message-job-service", "start")
    for u, accepted in zip((a, b), results):
        api("/rewards/sign-in/" + day + "/continue", {}, u["token"])
        done = wait_delivered(u, "sign-in")
        check(done["operationId"] == accepted["operationId"] and done["rewardCredit"] == accepted["rewardCredit"],
              "daily budget: resumed original amount and operation settle after fixture capacity is restored")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--case", choices=["all", "core", "recovery", "pool", "identity", "sign_retry"], default="all")
    case = parser.parse_args().case
    runtime.require_active_isolated(STATE)
    started = time.monotonic()
    outcome = "FAILED"
    try:
        gateway_running = runtime.run(["docker", "inspect", "--format", "{{.State.Running}}",
                                       STATE["prefix"] + "-big-market-gateway"], capture=True).stdout.strip()
        if gateway_running != "true":
            raise RuntimeError("This runner's gateway is stopped; do not test another task's shared host ports")
        container("market-service", "start")
        container("message-job-service", "start")
        poll(lambda: request("http://127.0.0.1:8080/actuator/health")[1].get("status") == "UP", "gateway readiness", 100)
        if case in ("all", "core", "recovery"):
            status, armed = request(API + "/raffle/activity/armory?activityId=100401",
                                    headers={"X-Admin-Token": ENV["ADMIN_TOKEN"]})
            check(status == 200 and armed["code"] == "0000" and armed["data"] is True,
                  "original demo strategy assembled after migration cache invalidation")
        for name in ("core", "recovery", "pool", "identity", "sign_retry") if case == "all" else (case,):
            globals()[name]()
        outcome = "PASSED"
        print(f"ALL PASS: {len(CHECKS)} real runtime assertions in {time.monotonic()-started:.1f}s", flush=True)
    finally:
        # Evidence contains assertions only; fixture login/passwords and JWTs are never exported.
        out = ROOT / "target/fresh-secure-artifacts" / ("rewards-" + case + ".json")
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps({"case": case, "outcome": outcome, "isolated_prefix": STATE["prefix"],
                                  "passed_checks": CHECKS, "elapsed_s": round(time.monotonic()-started, 1)}, indent=2))
