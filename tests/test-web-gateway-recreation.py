#!/usr/bin/env python3
"""Verify the real web proxy follows a replacement gateway without a restart."""
import json
from pathlib import Path
import secrets
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]


def docker(*args):
    return subprocess.run(["docker", *args], capture_output=True, text=True)


def probe(name, path):
    result = docker("exec", name, "wget", "-qO-", "-T", "2", "http://127.0.0.1" + path)
    return result.stdout.strip() if result.returncode == 0 else "unreachable"


def wait_for(name, path, expected):
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        if probe(name, path) == expected:
            return
        time.sleep(0.5)
    raise AssertionError(f"Web proxy did not reach {expected}: {probe(name, path)}")


def main():
    config = docker("compose", "config", "--format", "json")
    config.check_returncode()
    image = json.loads(config.stdout)["services"]["big-market-web"]["image"]
    network = "big-market-web-dns-test-" + secrets.token_hex(4)
    names = {role: network + "-" + role for role in ("first", "second", "blocker", "web")}
    created_network = False
    with tempfile.TemporaryDirectory(prefix="big-market-web-dns-") as directory:
        fixture = Path(directory)
        for role, port in (("first", 8080), ("second", 8080), ("blocker", 8081)):
            (fixture / (role + ".conf")).write_text(
                f'server {{ listen {port}; location / {{ return 200 "{role}:$request_uri"; }} }}\n')

        def run(role, config_path, *options):
            result = docker("run", "-d", "--name", names[role], "--network", network,
                *options, "--mount", f"type=bind,src={config_path},dst=/etc/nginx/conf.d/default.conf,readonly", image)
            result.check_returncode()

        def address(role):
            result = docker("inspect", names[role], "--format", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}")
            result.check_returncode()
            return result.stdout.strip()

        try:
            result = docker("network", "create", "--internal", network)
            result.check_returncode()
            created_network = True
            run("first", fixture / "first.conf", "--network-alias", "big-market-gateway")
            run("web", ROOT / "big-market-web/nginx.conf")
            path = "/api/v1/auth/registration?probe=original"
            wait_for(names["web"], path, "first:" + path)
            old_address = address("first")
            docker("rm", "-f", "-v", names["first"]).check_returncode()
            # Keep the old address unavailable on 8080 so the replacement must get another IP.
            run("blocker", fixture / "blocker.conf", "--ip", old_address)
            run("second", fixture / "second.conf", "--network-alias", "big-market-gateway")
            assert address("second") != old_address, "Fixture did not change the gateway IP"
            wait_for(names["web"], path, "second:" + path)
            health = "/actuator/health?probe=replaced"
            wait_for(names["web"], health, "second:" + health)
            print("PASS: web API and health proxy follow gateway IP changes without restart; URIs and queries retained")
        finally:
            if created_network:
                for role in ("web", "second", "blocker", "first"):
                    docker("rm", "-f", "-v", names[role])
                docker("network", "rm", network)


if __name__ == "__main__":
    main()
