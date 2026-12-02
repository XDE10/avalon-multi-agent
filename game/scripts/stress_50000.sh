#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/../scripts/offline_env.sh"
bash "$ROOT/scripts/build.sh"
echo 'R7 - 12,500 baseline games (batch 1)'
java -Xmx768m -cp "$ROOT/bin" avalon.EngineTests 12500
echo 'R7 - 12,500 baseline games (batch 2)'
java -Xmx768m -cp "$ROOT/bin" avalon.EngineTests 12500
echo 'R7 - 12,500 random human behavior games (seed 20261106)'
java -Xmx768m -cp "$ROOT/bin" avalon.StressTests 12500 20261106
echo 'R7 - 12,500 random human behavior games (seed 7262026)'
java -Xmx768m -cp "$ROOT/bin" avalon.StressTests 12500 7262026
echo 'PASS TOTAL 50,000 complete games across four independent Java processes.'
