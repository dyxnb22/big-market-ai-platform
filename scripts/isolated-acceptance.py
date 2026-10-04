#!/usr/bin/env python3
"""Run fresh/secure acceptance without deleting or changing the normal stack's volumes.

Usage: python3 scripts/isolated-acceptance.py start|resume|acceptance|enable-rewards|enable-platform|restore|cleanup
The private runtime state under data/ is retained on failure for diagnosis/retry.
Always use restore after the run; cleanup only removes this runner's own resources.
ISOLATED_ACCEPTANCE_STATE_DIR can select another strict child of this repository's data/.
"""
import argparse
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
from datetime import datetime

ROOT = Path(__file__).resolve().parents[1]


def runtime_state_path():
    data_root = (ROOT / "data").resolve()
    configured = os.environ.get("ISOLATED_ACCEPTANCE_STATE_DIR")
    directory = Path(configured) if configured else data_root / "isolated-acceptance"
    if not directory.is_absolute():
        directory = ROOT / directory
    directory = directory.resolve()
    if directory == data_root or not directory.is_relative_to(data_root):
        raise RuntimeError("ISOLATED_ACCEPTANCE_STATE_DIR must be a strict child of repository data/")
    if directory.exists() and not directory.is_dir():
        raise RuntimeError("ISOLATED_ACCEPTANCE_STATE_DIR must select a directory")
    return directory / "runtime.json"


STATE = runtime_state_path()
INFRA = ["mysql", "redis", "rabbitmq", "nacos", "xxl-job-admin", "elasticsearch", "prometheus", "grafana"]
APPS = ["big-market-" + name for name in (
    "auth-service", "admin-service", "chatbot-service", "account-service",
    "market-service", "message-job-service", "gateway", "web")]


def run(args, env=None, capture=False, **kwargs):
    return subprocess.run(args, cwd=ROOT, env=env, check=True, text=True,
                          stdout=subprocess.PIPE if capture else None, **kwargs)


def private_json(path, data):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    path.parent.chmod(0o700)
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
        json.dump(data, f, indent=2)


def load():
    return json.loads(STATE.read_text())


def compose(state, kind, *args):
    return ["docker", "compose", "-p", state["prefix"] + "-" + kind,
            "-f", state[kind + "_file"], *args]


def env_for(state):
    return {**os.environ, **state["env"]}


def require_active_isolated(state):
    if (state.get("cleaned") or state.get("restored")
            or not state.get("prefix", "").startswith("bm-verify-")
            or not state.get("fresh_initialized")):
        raise RuntimeError("An initialized active isolated environment is required; resume it first")


def wait_mysql(state):
    deadline = time.monotonic() + 150
    while time.monotonic() < deadline:
        status = run(["docker", "inspect", "--format", "{{.State.Health.Status}}",
                      state["env"]["MYSQL_CONTAINER"]], capture=True).stdout.strip()
        if status == "healthy":
            print("PASS isolated MySQL completed init SQL and TCP readiness", flush=True)
            return
        time.sleep(2)
    raise RuntimeError("Fresh MySQL did not become healthy")


def start():
    if STATE.exists() and not load().get("cleaned"):
        raise RuntimeError("Private runtime state already exists; resume or restore/cleanup it first")
    prefix = "bm-verify-" + datetime.now().strftime("%Y%m%d%H%M%S")
    secret = lambda: secrets.token_hex(24)
    env = {
        "JWT_SECRET": secret(), "APP_INTERNAL_RPC_TOKEN": secret(),
        "ADMIN_TOKEN": secret(), "CHAT_INTERNAL_SERVICE_TOKEN": secret(), "XXL_JOB_TOKEN": secret(),
        "GATEWAY_APP_TOKEN": secret(),
        "MYSQL_USER": "root", "MYSQL_ROOT_PASSWORD": secret(),
        "RABBITMQ_USER": "verify-rabbit", "RABBITMQ_PASS": secret(),
        "XXL_JOB_ADMIN_USER": "verify-xxl", "XXL_JOB_ADMIN_PASSWORD": secret(),
        "GRAFANA_ADMIN_USER": "verify-grafana", "GRAFANA_ADMIN_PASSWORD": secret(),
        "E2E_REWARDS_ENABLED": "false", "E2E_PLATFORM_ENABLED": "false",
        "DEMO_USER_ID": "xiaofuge", "DEMO_USER_PASSWORD": secret(),
        "DEMO_ADMIN_USER_ID": "admin", "DEMO_ADMIN_PASSWORD": secret(),
        "AUTH_SEED_ADMIN_USER_IDS": "admin", "ADMIN_USER_IDS": "admin",
        "NACOS_AUTH_IDENTITY_KEY": secret(), "NACOS_AUTH_IDENTITY_VALUE": secret(),
        "NACOS_AUTH_TOKEN": __import__("base64").b64encode(secrets.token_bytes(48)).decode(),
        "REWARD_EXPANSION_STORAGE_ENABLED": "false", "REWARD_EXPANSION_ENABLED": "false",
        "REWARD_TASK_STORAGE_ENABLED": "false", "REWARD_TASK_EVENTS_ENABLED": "false",
        "ACTIVITY_POOL_STORAGE_ENABLED": "false", "ACTIVITY_POOL_ENABLED": "false",
        "REWARD_SIGN_IN_MODE": "legacy", "AUTH_REGISTRATION_ENABLED": "false",
        "ACCOUNT_ASSETS_STORAGE_ENABLED": "false", "AUTH_KEYS_STORAGE_ENABLED": "false", "AUTH_KEYS_ENABLED": "false",
        "AI_INVOCATIONS_STORAGE_ENABLED": "false", "AI_INVOCATIONS_ENABLED": "false", "AI_TOOLS_ENABLED": "false",
        "AI_CONTROLLED_PROVIDER_ENABLED": "false", "PLATFORM_GROWTH_STORAGE_ENABLED": "false", "PLATFORM_GAME_ENABLED": "false",
        "PLATFORM_ASSETS_RECOVERY_ENABLED": "false", "PLATFORM_WORKFLOWS_RECOVERY_ENABLED": "false",
        "APP_CORS_ALLOWED_ORIGINS": "http://127.0.0.1:5173",
        "MYSQL_CONTAINER": prefix + "-mysql", "REDIS_CONTAINER": prefix + "-redis",
        "MARKET_CONTAINER": prefix + "-big-market-market-service",
        "CHATBOT_CONTAINER": prefix + "-big-market-chatbot-service",
        "HOST": "127.0.0.1", "API": "http://127.0.0.1:8080/api/v1",
        "STACK_MIGRATION_STAMP": str(STATE.parent / "migration-stamp"),
    }
    env["APP_AUTH_SEED_USERS"] = f"xiaofuge:{env['DEMO_USER_PASSWORD']},admin:{env['DEMO_ADMIN_PASSWORD']}"
    env["ADMIN_DEV_TOKEN"] = env["ADMIN_TOKEN"]
    state = {"prefix": prefix, "env": env, "original_running": [], "fresh_volumes": [],
             "infra_file": str(STATE.parent / "infra.json"), "app_file": str(STATE.parent / "app.json")}
    effective_env = {**os.environ, **env}
    infra = json.loads(run(["docker", "compose", "-f", "docs/dev-ops/docker-compose-environment.yml",
                            "config", "--format", "json"], effective_env, capture=True).stdout)
    app = json.loads(run(["docker", "compose", "-f", "docker-compose.yml", "-f",
                          "docker-compose.secure.yml", "config", "--format", "json"],
                         effective_env, capture=True).stdout)
    infra["services"] = {k: v for k, v in infra["services"].items() if k in INFRA}
    infra["volumes"] = {}
    data_paths = {"mysql": "/var/lib/mysql", "redis": "/data", "rabbitmq": "/var/lib/rabbitmq",
                  "elasticsearch": "/usr/share/elasticsearch/data", "grafana": "/var/lib/grafana",
                  "prometheus": "/prometheus"}
    for kind, config in (("infra", infra), ("app", app)):
        config["name"] = prefix + "-" + kind
        network = {"name": prefix + "-network"}
        if kind == "app":
            network["external"] = True
        config["networks"] = {"verify": network}
        for name, service in config["services"].items():
            service["container_name"] = prefix + "-" + name
            service["networks"] = {"verify": {"aliases": [name]}}
            service.pop("build", None)
            service.pop("links", None)
            for port in service.get("ports", []):
                port["host_ip"] = "127.0.0.1"
            if kind == "infra":
                service["volumes"] = [v for v in service.get("volumes", []) if v["type"] == "bind"]
                for volume in service["volumes"]:
                    volume["read_only"] = True
                if name in data_paths:
                    key = name + "-data"
                    volume_name = prefix + "-" + key
                    existing = run(["docker", "volume", "ls", "--filter", "name=^" + volume_name + "$",
                                    "--format", "{{.Name}}"], capture=True).stdout.strip()
                    if existing:
                        raise RuntimeError("Refusing to reuse existing fresh volume")
                    config["volumes"][key] = {"name": volume_name, "labels": {"big-market.isolated-acceptance": prefix}}
                    service["volumes"].append({"type": "volume", "source": key, "target": data_paths[name]})
                    state["fresh_volumes"].append(volume_name)
        private_json(Path(state[kind + "_file"]), config)
    env["INFRA_COMPOSE_FILE"] = state["infra_file"]
    env["APP_COMPOSE_FILE"] = state["app_file"]
    env["COMPOSE_FILE"] = state["app_file"]
    env["COMPOSE_PROJECT_NAME"] = prefix + "-app"
    running = run(["docker", "ps", "--format", "{{.Names}}"], capture=True).stdout.splitlines()
    state["original_running"] = [name for name in running if name in INFRA + APPS]
    # Save restore information before stopping anything; no original config/volume is modified.
    private_json(STATE, state)
    if state["original_running"]:
        run(["docker", "stop", "-t", "15", *state["original_running"]], capture=True)
    print("Original stack stopped; creating isolated network and previously absent volumes", flush=True)
    resume()


def resume():
    state = load()
    if state.get("cleaned") or not state["prefix"].startswith("bm-verify-"):
        raise RuntimeError("Resume requires this runner's retained isolated environment")
    state["entry_mode"] = "reuse" if state.get("flyway_initialized") else "fresh"
    reentering = state.get("restored", False)
    if reentering:
        running = run(["docker", "ps", "--format", "{{.Names}}"], capture=True).stdout.splitlines()
        # Preserve the current running set, including intentional stops since the
        # previous restore. The first run's original_running remains provenance.
        state["restore_running"] = [name for name in running if name in INFRA + APPS]
    state["fresh_initialized"] = False
    state["acceptance_passed"] = False
    state["restored"] = False
    private_json(STATE, state)
    try:
        if reentering and state["restore_running"]:
            run(["docker", "stop", "-t", "15", *state["restore_running"]], capture=True)
        run(compose(state, "infra", "up", "-d", "--pull", "never", *INFRA), env_for(state))
        wait_mysql(state)
        run(["bash", "scripts/apply-stack-migrations.sh"], env_for(state))
        infra = json.loads(Path(state["infra_file"]).read_text())
        mysql_port = next(str(port["published"]) for port in infra["services"]["mysql"]["ports"]
                          if int(port["target"]) == 3306)
        migration_env = {**env_for(state), "MIGRATION_MYSQL_HOST": "127.0.0.1", "MIGRATION_MYSQL_PORT": mysql_port,
                         "MIGRATION_MYSQL_USER": "root", "MIGRATION_MYSQL_PASSWORD": state["env"]["MYSQL_ROOT_PASSWORD"],
                         "MIGRATION_SSL_MODE": "DISABLED", "MIGRATION_ALLOW_PUBLIC_KEY_RETRIEVAL": "true"}
        if not state.get("flyway_initialized"):
            run(["bash", "scripts/platform-migrate.sh", "baseline-existing"], migration_env)
        run(["bash", "scripts/platform-migrate.sh", "migrate"], migration_env)
        run(["bash", "scripts/platform-migrate.sh", "validate"], migration_env)
        run(["bash", "scripts/platform-migrate.sh", "migrate"], migration_env)
        state["flyway_initialized"] = True
        private_json(STATE, state)
        run(compose(state, "app", "up", "-d"), env_for(state))
        run(["bash", "-c", "source scripts/lib/health-poll.sh; wait_for_stack_healthy 127.0.0.1 240"])
        state["fresh_initialized"] = True
        private_json(STATE, state)
    except BaseException:
        if reentering:
            restore()
        raise
    print(f"PASS isolated {state['entry_mode']} secure stack started; run acceptance next", flush=True)


def acceptance():
    state = load()
    require_active_isolated(state)
    state["acceptance_passed"] = False
    private_json(STATE, state)
    run(["bash", "scripts/acceptance.sh", "--reuse", "--secure", "--skip-build"], env_for(state))
    summary = ROOT / "target/acceptance-artifacts/latest-summary.txt"
    evidence = ROOT / "target/fresh-secure-artifacts"
    evidence.mkdir(parents=True, exist_ok=True)
    entry_mode = "fresh" if state.get("entry_mode") == "fresh" else "reuse"
    fresh = str(entry_mode == "fresh").lower()
    (evidence / "fresh-secure-summary.txt").write_text(
        f"fresh={fresh}\nisolated=true\nentry_mode={entry_mode}\nisolated_prefix={state['prefix']}\n" + summary.read_text())
    state["acceptance_passed"] = True
    private_json(STATE, state)


def enable_rewards():
    state = load()
    require_active_isolated(state)
    if not state.get("acceptance_passed"):
        raise RuntimeError("Run complete fresh/secure acceptance before enabling features")
    state["features_enabled"] = False
    state["env"]["E2E_REWARDS_ENABLED"] = "false"
    private_json(STATE, state)
    config = json.loads(Path(state["app_file"]).read_text())
    environment = config["services"]["big-market-market-service"]["environment"]
    for key in ("REWARD_EXPANSION_STORAGE_ENABLED", "REWARD_EXPANSION_ENABLED",
                "REWARD_TASK_STORAGE_ENABLED", "REWARD_TASK_EVENTS_ENABLED",
                "ACTIVITY_POOL_STORAGE_ENABLED", "ACTIVITY_POOL_ENABLED"):
        environment[key] = "true"
        state["env"][key] = "true"
    environment["REWARD_SIGN_IN_MODE"] = "random"
    environment["REWARD_SIGN_IN_CUTOVER_DAY"] = datetime.now().strftime("%Y%m%d")
    state["env"]["REWARD_SIGN_IN_MODE"] = environment["REWARD_SIGN_IN_MODE"]
    state["env"]["REWARD_SIGN_IN_CUTOVER_DAY"] = environment["REWARD_SIGN_IN_CUTOVER_DAY"]
    config["services"]["big-market-auth-service"]["environment"]["AUTH_REGISTRATION_ENABLED"] = "true"
    state["env"]["AUTH_REGISTRATION_ENABLED"] = "true"
    private_json(STATE, state)
    private_json(Path(state["app_file"]), config)
    run(compose(state, "app", "up", "-d", "--no-deps", "big-market-market-service", "big-market-auth-service"), env_for(state))
    run(["bash", "-c", "source scripts/lib/health-poll.sh; wait_for_stack_healthy 127.0.0.1 240"])
    state["features_enabled"] = True
    state["env"]["E2E_REWARDS_ENABLED"] = "true"
    private_json(STATE, state)
    print("Reward/task/pool admissions and storage, random sign, registration enabled in isolated secure stack", flush=True)


def enable_platform():
    state=load()
    require_active_isolated(state)
    if not state.get("acceptance_passed") or not state.get("flyway_initialized"):
        raise RuntimeError("Complete fresh/secure baseline and Flyway migration before platform admission")
    state["platform_enabled"] = False
    state["env"]["E2E_PLATFORM_ENABLED"] = "false"
    private_json(STATE, state)
    if not state.get("features_enabled"):
        enable_rewards();state=load()
    config=json.loads(Path(state["app_file"]).read_text())
    master=state["env"].get("PLATFORM_RESOURCE_MASTER_KEY") or __import__("base64").b64encode(secrets.token_bytes(32)).decode()
    settings={
        "big-market-account-service":{"ACCOUNT_ASSETS_STORAGE_ENABLED":"true"},
        "big-market-auth-service":{"AUTH_KEYS_STORAGE_ENABLED":"true","AUTH_KEYS_ENABLED":"true","PLATFORM_GROWTH_STORAGE_ENABLED":"true"},
        "big-market-chatbot-service":{"AI_INVOCATIONS_STORAGE_ENABLED":"true","AI_INVOCATIONS_ENABLED":"true",
            "AI_TOOLS_ENABLED":"true","AI_CONTROLLED_PROVIDER_ENABLED":"true","PLATFORM_RESOURCE_MASTER_KEY":master},
        "big-market-market-service":{"PLATFORM_GROWTH_STORAGE_ENABLED":"true","PLATFORM_GAME_ENABLED":"true",
            "PLATFORM_RESOURCE_MASTER_KEY":master},
        "big-market-message-job-service":{"PLATFORM_ASSETS_RECOVERY_ENABLED":"true","PLATFORM_WORKFLOWS_RECOVERY_ENABLED":"true"}}
    provider=os.environ.get("DEEPSEEK_API_KEY")
    if provider:settings["big-market-chatbot-service"]["AI_PROVIDER_KEY"]=provider
    for service,values in settings.items():
        config["services"][service]["environment"].update(values);state["env"].update(values)
    private_json(Path(state["app_file"]),config);private_json(STATE,state)
    run(compose(state,"app","up","-d","--no-deps",*settings),env_for(state))
    run(["bash","-c","source scripts/lib/health-poll.sh; wait_for_stack_healthy 127.0.0.1 240"])
    state["platform_enabled"]=True;state["env"]["E2E_PLATFORM_ENABLED"]="true";private_json(STATE,state)
    print("PASS E2–E4 admissions, storage and bounded recovery enabled only in isolated secure stack",flush=True)


def restore():
    state = load()
    state["fresh_initialized"] = False
    state["acceptance_passed"] = False
    state["restored"] = False
    private_json(STATE, state)
    failures = []

    def attempt(label, args, **kwargs):
        try:
            run(args, **kwargs)
        except Exception as error:
            failures.append((label, error))

    attempt("stop isolated apps", compose(state, "app", "stop", "-t", "15"), env=env_for(state))
    attempt("stop isolated infrastructure", compose(state, "infra", "stop", "-t", "15"), env=env_for(state))
    original_running = state.get("restore_running", state["original_running"])
    original_infra = [n for n in original_running if n in INFRA]
    original_apps = [n for n in original_running if n in APPS]
    if original_infra:
        attempt("start original infrastructure", ["docker", "start", *original_infra], capture=True)
    # Original containers and their named/anonymous data volumes are retained verbatim.
    if "nacos" in original_infra:
        attempt("original nacos health", ["bash", "-c", "source scripts/lib/health-poll.sh; wait_for_http_up http://127.0.0.1:8848/nacos 120 nacos"], capture=True)
    if original_apps:
        attempt("start original apps", ["docker", "start", *original_apps], capture=True)
    ports = {"gateway": 8080, "auth-service": 8081, "admin-service": 8082,
             "market-service": 8083, "chatbot-service": 8084,
             "message-job-service": 8085, "account-service": 8086}
    for service, port in ports.items():
        if "big-market-" + service in original_apps:
            attempt("original " + service + " health", ["bash", "-c", f"source scripts/lib/health-poll.sh; wait_for_actuator_up 127.0.0.1 {port} {service} 240"])
    if "big-market-web" in original_apps:
        attempt("original web health", ["bash", "-c", "source scripts/lib/health-poll.sh; wait_for_http_up http://127.0.0.1:5173 120 web"])
    if failures:
        label, error = failures[0]
        raise RuntimeError(f"Original stack restoration failed in {len(failures)} operation(s); first error during {label}: {error}") from error
    state["restored"] = True
    private_json(STATE, state)
    print("PASS original stack restored with its original containers and volumes", flush=True)


def cleanup():
    state = load()
    if not state.get("restored"):
        raise RuntimeError("Restore original stack before cleanup")
    run(compose(state, "app", "down", "-v"), env_for(state))
    run(compose(state, "infra", "down", "-v"), env_for(state))
    state["cleaned"] = True
    private_json(STATE, state)
    print("Removed only isolated acceptance containers, network and fresh volumes", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["start", "resume", "acceptance", "enable-rewards", "enable-platform", "restore", "cleanup"])
    action = parser.parse_args().action
    globals()[action.replace("-", "_")]()
