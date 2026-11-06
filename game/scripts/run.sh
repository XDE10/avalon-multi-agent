#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
bash "$ROOT/scripts/build.sh"
PORT="${1:-8765}"
java -Dfile.encoding=UTF-8 "-Davalon.web=$ROOT/web" "-Davalon.personas.file=$ROOT/config/roommates.json" -cp "$ROOT/bin" avalon.Server "$PORT"
