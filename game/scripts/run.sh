#!/usr/bin/env bash
set -euo pipefail
umask 077
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPO_ROOT="$(cd "$ROOT/.." && pwd)"
# Load the repository-root .env; explicitly exported shell variables take precedence.
source "$REPO_ROOT/scripts/load_env.sh"
bash "$ROOT/scripts/build.sh"
PORT="${1:-8765}"
java -Dfile.encoding=UTF-8 "-Davalon.web=$ROOT/web" "-Davalon.personas.file=$ROOT/config/roommates.json" -cp "$ROOT/bin" avalon.Server "$PORT"
