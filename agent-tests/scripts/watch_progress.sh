#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
if command -v python3 >/dev/null 2>&1; then PY=python3
elif command -v python >/dev/null 2>&1; then PY=python
else echo 'ERROR: Need Python 3.8+ available as python or python3' >&2; exit 2
fi
exec "$PY" scripts/monitor_progress.py "$@"
