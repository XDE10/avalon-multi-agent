#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/../scripts/offline_env.sh"
bash "$ROOT/scripts/build.sh"
printf '\n=== 5,000 baseline full games ===\n'
java -Xmx768m -cp "$ROOT/bin" avalon.EngineTests 5000
printf '\n=== 5,000 randomized human-behavior full games ===\n'
java -Xmx768m -cp "$ROOT/bin" avalon.StressTests 5000
