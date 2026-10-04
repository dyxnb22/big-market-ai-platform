#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ACTION="${1:-info}"
case "$ACTION" in info|validate|baseline-existing|migrate) ;; *) echo 'Use: platform-migrate.sh info|validate|baseline-existing|migrate' >&2; exit 2 ;; esac
# Credentials remain in the environment; no flags, log echo or Compose startup here.
exec java -jar "$ROOT/big-market-migration-runner/target/big-market-migration-runner.jar" "$ACTION"
