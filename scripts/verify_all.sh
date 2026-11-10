#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/reports" "$ROOT/logs" "$ROOT/runtime" "$ROOT/backups" "$ROOT/game/reports" "$ROOT/game/runtime" "$ROOT/agent-tests/reports" "$ROOT/agent-tests/runtime"
export TMPDIR="$ROOT/runtime" TEMP="$ROOT/runtime" TMP="$ROOT/runtime"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$ROOT/runtime"
# Absolutely no real API calls during verification.
export AVALON_PROVIDER=glm GLM_API_KEY='' OPENCODE_GO_API_KEY='' AVALON_AUDIT_PRIVATE_PROMPTS=0
OUT="$ROOT/reports/r122_$(date +%Y%m%d_%H%M%S).log"
LATEST="$ROOT/reports/r122_latest_status.txt"
STATUS=FAIL
finish(){
  printf '%s\nlog=%s\n' "$STATUS" "$OUT" > "$LATEST"
  tail -n 50 "$OUT" 2>/dev/null || true
  printf '\nLATEST: %s\n' "$LATEST"
  cat "$LATEST"
}
trap finish EXIT
if command -v python3 >/dev/null 2>&1; then PY=python3; else PY=python; fi
run(){ echo "===== $* =====" | tee -a "$OUT"; "$@" >> "$OUT" 2>&1; echo "PASS $*" | tee -a "$OUT"; }
cd "$ROOT"
run bash game/scripts/build.sh
run bash agent-tests/scripts/build.sh
run bash scripts/test_load_env.sh
run java -cp game/bin avalon.R122EvidenceTests
run java -cp agent-tests/bin avalon.R122EvidenceTests
run java -cp agent-tests/bin avalon.InteractionTests
run java -cp agent-tests/bin avalon.R7RegressionTests
run java -cp agent-tests/bin avalon.EngineTests 1000
run java -cp game/bin avalon.EngineTests 5000
run java -Xmx768m -cp game/bin avalon.StressTests 500 20261107
run "$PY" agent-tests/scripts/test_10_game_runner.py
run "$PY" game/scripts/test_web_e2e.py
if command -v node >/dev/null 2>&1; then run node --check game/web/app.js; fi
STATUS=PASS
