#!/usr/bin/env python3
"""Verify MySQL readiness and reused-volume migrations in temporary containers."""
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import shutil
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
COMPOSE = ROOT / "docs/dev-ops/docker-compose-environment.yml"


def docker(*args, **kwargs):
    return subprocess.run(["docker", *args], capture_output=True, text=True, **kwargs)


def mysql_query(name, sql):
    result = docker("exec", "-i", name, "sh", "-c",
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N', input=sql)
    if result.returncode:
        errors = [line for line in result.stderr.splitlines() if line.startswith("ERROR ")]
        raise AssertionError("MySQL query failed: " + "; ".join(errors))
    return result.stdout.strip()


def check_chat_bill_join(name):
    source = (ROOT / "big-market-chatbot-service/src/main/java/com/dyx/market/chatbot/billing/ChatInvocationRepository.java").read_text()
    match = re.search(r'private static final String FROM = """(.*?)""";', source, re.S)
    assert match, "Cannot locate the actual bill query's FROM clause"
    join = match.group(1)
    for schema in ("big_market_01", "big_market_02"):
        mysql_query(name, f"USE {schema}; SELECT i.id {join} WHERE i.user_id='bill-regression';")
        mysql_query(name, f"USE {schema}; INSERT INTO chat_invocation "
            "(invocation_id,user_id,request_id,request_hash,provider,model,price_version,quoted_credit) "
            "VALUES ('bill-regression','BillUser','Case-Request',REPEAT('a',64),'local','local','fixture',7); "
            "INSERT INTO chat_credit_session (user_id,request_id,deduct_amount,refund_state) "
            "VALUES ('billuser','case-request',99,'refunded');")
        query = f"USE {schema}; SELECT IFNULL(CONCAT(s.deduct_state,':',s.refund_state,':',s.deduct_amount),'none') {join} WHERE i.user_id='BillUser';"
        assert mysql_query(name, query) == "none", "Bill query mixed distinct user identities"
        mysql_query(name, f"USE {schema}; DELETE FROM chat_credit_session WHERE user_id='billuser'; "
            "INSERT INTO chat_credit_session (user_id,request_id,deduct_amount,refund_state) "
            "VALUES ('BillUser','case-request',7,'pending');")
        assert mysql_query(name, query) == "deducted:pending:7", "Bill query lost the original debit/refund receipt"
        mysql_query(name, f"USE {schema}; ALTER TABLE chat_credit_session MODIFY request_id "
            "VARCHAR(128) COLLATE utf8mb4_unicode_ci NOT NULL;")
        assert mysql_query(name, query) == "deducted:pending:7", "Bill query failed on a legacy Unicode-collation volume"
        duplicate = docker("exec", "-i", name, "sh", "-c",
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot', input=f"USE {schema}; INSERT INTO chat_invocation "
            "(invocation_id,user_id,request_id,request_hash,provider,model,price_version) "
            "VALUES ('bill-duplicate','BillUser','case-request',REPEAT('b',64),'local','local','fixture');")
        assert duplicate.returncode != 0 and "ERROR 1062" in duplicate.stderr, "Bill query fix changed request idempotency"
    print("PASS: actual bill join preserves debit/refund receipts and idempotency on both MySQL collations")


def check_reuse_recovery(name, redis_name, redis_image, env, directory):
    # Simulate an interrupted init in this test's tmpfs database only.
    mysql_query(name, "\n".join(
        f"DROP TABLE {schema}.credit_award_task_{shard:03};"
        for schema in ("big_market_01", "big_market_02") for shard in range(4)))
    started = docker("run", "-d", "--name", redis_name, "--network", "none",
        "--tmpfs", "/data:rw,size=32m", redis_image)
    started.check_returncode()
    migration_env = dict(env, MYSQL_CONTAINER=name, REDIS_CONTAINER=redis_name,
        STACK_MIGRATION_STAMP=str(Path(directory) / "migration-stamp"))
    for key in ("XXL_JOB_ADMIN_USER", "XXL_JOB_ADMIN_PASSWORD"):
        migration_env.pop(key, None)

    def migrate():
        result = subprocess.run([str(ROOT / "scripts/apply-stack-migrations.sh")],
            cwd=ROOT, env=migration_env, capture_output=True, text=True, timeout=120)
        if result.returncode:
            failures = [line for line in (result.stdout + result.stderr).splitlines()
                if line.startswith("FAIL:") or line.startswith("ERROR ")]
            raise AssertionError("Reused-volume migration failed: " + "; ".join(failures))

    migrate()
    count = mysql_query(name, "SELECT COUNT(*) FROM information_schema.tables "
        "WHERE table_schema IN ('big_market_01','big_market_02') AND table_name IN "
        "('credit_award_task_000','credit_award_task_001','credit_award_task_002','credit_award_task_003');")
    assert count == "8", "Migration did not repair missing award-credit outbox shards"
    mysql_query(name, "INSERT INTO big_market_01.credit_award_task_000 "
        "(user_id,award_order_id,credit_amount) VALUES ('init-regression','retained-award',17);")
    migrate()
    retained = mysql_query(name, "SELECT CONCAT(COUNT(*), ':', MIN(credit_amount)) "
        "FROM big_market_01.credit_award_task_000 WHERE user_id='init-regression' "
        "AND award_order_id='retained-award';")
    assert retained == "1:17.00", "Repeated migration changed the existing award receipt"
    indexes = mysql_query(name, "SELECT COUNT(*) FROM information_schema.statistics "
        "WHERE table_schema IN ('big_market_01','big_market_02') "
        "AND table_name IN ('credit_award_task_000','credit_award_task_001','credit_award_task_002','credit_award_task_003') "
        "AND index_name='uq_award_order_id' AND non_unique=0 "
        "AND ((seq_in_index=1 AND column_name='user_id') OR (seq_in_index=2 AND column_name='award_order_id'));")
    assert indexes == "16", "Migration lost the award-credit idempotency keys"
    print("PASS: reused-volume migration repairs all outbox shards and retains award receipts and unique keys")


def main():
    config = docker("compose", "-f", str(COMPOSE), "config", "--format", "json")
    config.check_returncode()
    services = json.loads(config.stdout)["services"]
    mysql = services["mysql"]
    test = mysql["healthcheck"]["test"]
    assert test[0] == "CMD", "This regression expects the real MySQL CMD probe"
    name = "big-market-mysql-init-test-" + secrets.token_hex(4)
    redis_name = name + "-redis"
    env = dict(os.environ, MYSQL_ROOT_PASSWORD=secrets.token_hex(16))
    with tempfile.TemporaryDirectory(prefix="big-market-mysql-init-") as directory:
        scripts = Path(directory)
        for source in (ROOT / "docs/dev-ops/mysql/sql").glob("*.sql"):
            shutil.copy2(source, scripts / source.name)
        (scripts / "00-readiness-delay.sql").write_text("SELECT SLEEP(15);\n")
        (scripts / "zzzz-readiness-marker.sql").write_text(
            "CREATE DATABASE readiness_fixture;\n"
            "CREATE TABLE readiness_fixture.init_completed (id INT PRIMARY KEY);\n"
            "INSERT INTO readiness_fixture.init_completed VALUES (1);\n"
        )
        created = False
        try:
            started = docker("run", "-d", "--name", name, "--network", "none",
                "--tmpfs", "/var/lib/mysql:rw,size=1g", "-e", "MYSQL_ROOT_PASSWORD",
                "--mount", f"type=bind,src={scripts},dst=/docker-entrypoint-initdb.d,readonly",
                "--health-cmd", shlex.join(test[1:]), "--health-interval", "2s",
                "--health-timeout", "2s", "--health-retries", "45",
                mysql["image"], "--innodb-buffer-pool-size=128M", env=env)
            started.check_returncode()
            created = True
            deadline = time.monotonic() + 100
            while time.monotonic() < deadline:
                state = json.loads(docker("inspect", name, "--format", "{{json .State}}").stdout)
                if not state["Running"]:
                    logs = docker("logs", name)
                    errors = [line for line in (logs.stdout + logs.stderr).splitlines() if "ERROR " in line]
                    raise AssertionError("MySQL initialization exited: " + "; ".join(errors))
                if state.get("Health", {}).get("Status") == "healthy":
                    marker = docker("exec", name, "sh", "-c",
                        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e '
                        '"SELECT COUNT(*) FROM readiness_fixture.init_completed"')
                    assert marker.returncode == 0 and marker.stdout.strip() == "1", (
                        "MySQL became healthy before all initialization SQL finished")
                    print("PASS: full Docker init SQL completed before the TCP readiness probe")
                    check_chat_bill_join(name)
                    check_reuse_recovery(name, redis_name, services["redis"]["image"], env, directory)
                    return
                time.sleep(1)
            raise AssertionError("MySQL initialization readiness timed out")
        finally:
            if created:
                # Only this test's generated container; data lives on tmpfs, no user volumes.
                docker("rm", "-f", "-v", redis_name)
                docker("rm", "-f", "-v", name)


if __name__ == "__main__":
    main()
