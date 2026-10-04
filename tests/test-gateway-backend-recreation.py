#!/usr/bin/env python3
"""Verify the actual gateway resolves a replacement backend without restarting."""
import importlib.util
import os
from pathlib import Path
import secrets
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('web_dns', ROOT / 'tests/test-web-gateway-recreation.py')
web = importlib.util.module_from_spec(spec)
spec.loader.exec_module(web)
docker = web.docker


def main():
    network = 'big-market-gateway-dns-test-' + secrets.token_hex(5)
    names = {role: network + '-' + role for role in ('first', 'second', 'blocker', 'gateway')}
    created = False
    with tempfile.TemporaryDirectory(prefix='big-market-gateway-dns-') as directory:
        fixtures = Path(directory)
        for role, port in (('first', 8083), ('second', 8083), ('blocker', 8084)):
            (fixtures / (role + '.conf')).write_text(
                f'server {{ listen {port}; location / {{ return 200 "{role}:$request_uri"; }} }}\n')

        def backend(role, *options):
            docker('run', '-d', '--name', names[role], '--network', network, *options,
                   '--mount', f'type=bind,src={fixtures / (role + ".conf")},dst=/etc/nginx/conf.d/default.conf,readonly',
                   'big-market-web:dev').check_returncode()

        def address(role):
            result = docker('inspect', names[role], '--format', '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}')
            result.check_returncode()
            return result.stdout.strip()

        path = '/api/v1/raffle/activity/query_stage_activity_id?channel=c01&source=s01'

        def wait(expected, timeout=30):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                result = docker('exec', names['gateway'], 'wget', '-qO-', '-T', '2', 'http://127.0.0.1:8080' + path)
                if result.returncode == 0 and result.stdout.strip() == expected:
                    return
                time.sleep(.5)
            raise AssertionError('Gateway did not resolve replacement backend: ' + expected)

        try:
            docker('network', 'create', '--internal', network).check_returncode()
            created = True
            backend('first', '--network-alias', 'big-market-market-service')
            docker('run', '-d', '--name', names['gateway'], '--network', network,
                   '-e', 'SPRING_PROFILES_ACTIVE=docker', '-e', 'MANAGEMENT_HEALTH_REDIS_ENABLED=false',
                   '-e', 'GATEWAY_RATE_LIMITER_ENABLED=false',
                   os.environ.get('GATEWAY_DNS_TEST_IMAGE', 'big-market-gateway:dev')).check_returncode()
            wait('first:' + path, 45)
            old_address = address('first')
            docker('rm', '--force', '--volumes', names['first']).check_returncode()
            backend('blocker', '--ip', old_address)
            backend('second', '--network-alias', 'big-market-market-service')
            assert address('second') != old_address, 'Fixture must change the backend IP'
            wait('second:' + path)
            print('PASS real gateway follows backend IP replacement without gateway restart; URI and query retained')
        finally:
            if created:
                for role in ('gateway', 'second', 'blocker', 'first'):
                    docker('rm', '--force', '--volumes', names[role])
                docker('network', 'rm', network)


if __name__ == '__main__':
    main()
