#!/usr/bin/env python3
"""Verify live secure profiles, negative credentials, internal RPC, and monitoring."""
import importlib.util
import base64
import json
from pathlib import Path
import runpy
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
h = runpy.run_path(str(ROOT / "tests/test-rewards-runtime.py"))
state, runtime, env = h["STATE"], h["runtime"], h["ENV"]
runtime.require_active_isolated(state)
check, request, api, sql = h["check"], h["request"], h["api"], h["sql"]

for service in runtime.APPS[:-1]:
    info = json.loads(runtime.run(["docker", "inspect", state["prefix"] + "-" + service], capture=True).stdout)[0]
    settings = dict(v.split("=", 1) for v in info["Config"]["Env"] if "=" in v)
    check("secure" in settings["SPRING_PROFILES_ACTIVE"] and settings["APP_INTERNAL_RPC_ENFORCE"] == "true",
          service + ": real running secure profile and enforced internal RPC")
    if service != "big-market-gateway":
        output = runtime.run(["docker", "logs", state["prefix"] + "-" + service], capture=True, stderr=subprocess.PIPE).stdout
        check("all checked credentials are non-default" in output, service + ": actual startup credential guard passed")
for uid, password in (("xiaofuge", "demo"), ("admin", "admin")):
    status, response = api("/auth/login", {"userId": uid, "password": password}, success=False)
    check(status == 401 and response["code"] == "0009", "default " + uid + " password rejected by real auth store")
status, response = request("http://127.0.0.1:8081/api/v1/auth/internal/session?userId=xiaofuge", headers={"X-Auth-Internal-Token": "forged"})
check(status == 403 and response["code"] == "0008", "auth internal session rejects forged credential")

# Compile a tiny external client against the exact JAR deployed in this run.
# The probe imports no Spring context and never disables the real provider filters.
probe = ROOT / "target/fresh-secure-artifacts/rpc-probe"
probe.mkdir(parents=True, exist_ok=True)
jar = next((ROOT / "big-market-message-job-service/target").glob("*.jar"))
with zipfile.ZipFile(jar) as archive:
    for name in archive.namelist():
        if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
            path = probe / Path(name).name
            if not path.exists(): path.write_bytes(archive.read(name))
classpath = str(probe / "*")
runtime.run(["javac", "--release", "17", "-cp", classpath, "-d", str(probe),
             str(ROOT / "tests/runtime/RewardRpcProbe.java")], capture=True, stderr=subprocess.PIPE)
probe_env = runtime.env_for(state)
for kind in ("account", "market"):
    info = json.loads(runtime.run(["docker", "inspect", state["prefix"] + "-big-market-" + kind + "-service"], capture=True).stdout)[0]
    probe_env["PROBE_" + kind.upper() + "_IP"] = next(iter(info["NetworkSettings"]["Networks"].values()))["IPAddress"]
result = subprocess.run(["java", "-DsocksProxyHost=", "-Xmx160m", "-cp", str(probe) + ":" + classpath, "RewardRpcProbe"],
                        env=probe_env, capture_output=True, text=True)
log = probe / "probe.log"
log.write_text(result.stdout + result.stderr)
if result.returncode:
    raise AssertionError("Live RPC security probe failed; inspect private probe log")
for line in result.stdout.splitlines():
    if line.startswith("PASS "): check(True, line[5:])
check(sql("SELECT COUNT(*) FROM xxl_job.xxl_job_info WHERE executor_handler IN ('RewardClaimReconcileJob_DB1','RewardClaimReconcileJob_DB2','ActivityPoolReconcileJob','AssetAndInvocationRecoveryJob_DB1','AssetAndInvocationRecoveryJob_DB2','PlatformWorkflowRecoveryJob_DB1','PlatformWorkflowRecoveryJob_DB2') AND trigger_status=0;") == "7",
      "new recovery seeds remain paused after controlled validation")
# Real monitoring must scrape all seven launchers, not merely pass config parsing.
status, targets = request("http://127.0.0.1:9091/api/v1/targets")
active = targets["data"]["activeTargets"]
check(status == 200 and len(active) == 7 and all(t["health"] == "up" for t in active),
      "Prometheus scrapes all seven live secure launchers successfully")
status, health = request("http://127.0.0.1:4000/api/health")
check(status == 200 and health["database"] == "ok", "Grafana fresh data store is healthy")
credential = base64.b64encode((env["GRAFANA_ADMIN_USER"] + ":" + env["GRAFANA_ADMIN_PASSWORD"]).encode()).decode()
status, profile = request("http://127.0.0.1:4000/api/user", headers={"Authorization": "Basic " + credential})
check(status == 200 and profile["login"] == env["GRAFANA_ADMIN_USER"], "Grafana accepts generated secure administrator")
credential = base64.b64encode(b"admin:admin").decode()
status, response = request("http://127.0.0.1:4000/api/user", headers={"Authorization": "Basic " + credential})
check(status == 401, "Grafana rejects public default password")
out = ROOT / "target/fresh-secure-artifacts/secure-runtime.json"
out.write_text(json.dumps({"outcome": "PASSED", "passed_checks": h["CHECKS"]}, indent=2))
print("ALL PASS live secure runtime", flush=True)
