#!/usr/bin/env bash
# Offline: 1000 games in each of two Java engines, plus native tool fuzzing.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/reports" "$ROOT/logs" "$ROOT/runtime" "$ROOT/backups" "$ROOT/game/reports" "$ROOT/agent-tests/reports"
export TMPDIR="$ROOT/runtime" TEMP="$ROOT/runtime" TMP="$ROOT/runtime"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$ROOT/runtime"
export AVALON_PROVIDER=glm GLM_API_KEY='' OPENCODE_GO_API_KEY=''
export AVALON_AUDIT_PRIVATE_PROMPTS=0
SEED="${AVALON_AUDIT_SEED:-20261107}"
OUT="$ROOT/reports/tool_calling_1000_$(date +%Y%m%d_%H%M%S).log"
LATEST="$ROOT/reports/tool_calling_1000_latest.txt"
STATUS=FAIL
finish(){
  printf 'status=%s\nlog=%s\nseed=%s\n' "$STATUS" "$OUT" "$SEED" > "$LATEST"
  echo "========== Final audit result =========="
  cat "$LATEST"
  tail -n 55 "$OUT" 2>/dev/null || true
}
trap finish EXIT
if command -v python3 >/dev/null 2>&1; then PY=python3; else PY=python; fi
run(){
  echo "===== $* =====" | tee -a "$OUT"
  "$@" >> "$OUT" 2>&1
  echo "PASS $*" | tee -a "$OUT"
}
cd "$ROOT"
run bash game/scripts/build.sh
run bash agent-tests/scripts/build.sh
run java -Xmx768m -cp game/bin avalon.StressTests 1000 "$SEED"
run java -Xmx768m -cp agent-tests/bin avalon.StressTests 1000 "$((SEED+1))"
run java -Xmx768m -cp game/bin avalon.EngineTests 1000
run java -Xmx768m -cp agent-tests/bin avalon.EngineTests 1000
run java -cp game/bin avalon.ToolCallingTests
run java -cp agent-tests/bin avalon.ToolCallingTests
run java -cp game/bin avalon.ToolCallingFuzzTests 1000 "$SEED"
run java -cp agent-tests/bin avalon.ToolCallingFuzzTests 1000 "$((SEED+1))"
run "$PY" agent-tests/scripts/test_native_tool_http.py
run "$PY" agent-tests/scripts/test_go_preflight_denied.py
run "$PY" agent-tests/scripts/test_preflight_429_diagnostics.py
run "$PY" agent-tests/scripts/test_audit_physical_http_accounting.py
run "$PY" agent-tests/scripts/test_juflow_failover.py
STATUS=PASS
echo "PASS: 4,000 complete offline games, 2,000 native Tool Calling fuzz cases, local HTTP tests." | tee -a "$OUT"
