#!/usr/bin/env bash
set -euo pipefail
umask 077
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/../scripts/offline_env.sh"
mkdir -p "$ROOT"/{reports,logs,runtime,backups}
export TMPDIR="$ROOT/runtime"
export TMP="$ROOT/runtime"
export TEMP="$ROOT/runtime"
LOGDIR="$ROOT/reports/R12_1_offline_review"
mkdir -p "$LOGDIR"
LOG="$LOGDIR/latest_review.log"
: > "$LOG"
if command -v python3 >/dev/null 2>&1; then PY=python3; else PY=python; fi
cd "$ROOT"
progress(){ echo "$*" | tee -a "$LOG"; }
# Run tests without a live stdout pipe between Java and tee. Some Windows and
# container runtimes can stall a long-running JVM when stdout is piped.
step(){
  local name="$1"; shift
  progress "$name"
  if "$@" > "$LOGDIR/step_current.log" 2>&1; then
    cat "$LOGDIR/step_current.log" | tee -a "$LOG"
  else
    local code=$?
    cat "$LOGDIR/step_current.log" | tee -a "$LOG"
    progress "FAILED at $name (exit $code)"
    exit "$code"
  fi
}
step '[1/9] Java 17 build' bash scripts/build.sh
step '[2/9] Deadline, physical HTTP usage, action ID, cost budget contract' "$PY" scripts/test_r121_contracts.py
step '[3/9] 1000 complete offline games' java -Xmx768m -Djava.io.tmpdir="$ROOT/runtime" -cp bin avalon.EngineTests
step '[4/9] 5000 randomized offline games' java -Xmx768m -Djava.io.tmpdir="$ROOT/runtime" -cp bin avalon.StressTests 5000 20261107
step '[5/9a] Rules regression' java -Xmx768m -cp bin avalon.R7RegressionTests
step '[5/9b] Five personas' java -Xmx768m -cp bin avalon.PersonaTests
step '[5/9c] Interaction and privacy' java -Xmx768m -cp bin avalon.InteractionTests
step '[5/9d] Multi-model routing' java -Xmx768m -cp bin avalon.OpenCodeModelTests
step '[6/9] Six model mock: 10 games' "$PY" scripts/test_10_game_runner.py
step '[7/9a] Fault injection and protocol rejection' "$PY" scripts/test_r12_resilience.py
step '[7/9b] API 403 rejection' "$PY" scripts/test_go_preflight_denied.py
step '[7/9c] Auto model replacement' "$PY" scripts/test_preflight_auto_replacement.py
step '[7/9d] 429 diagnostics and usage-safe preflight' "$PY" scripts/test_preflight_429_diagnostics.py
step '[7/9e] physical HTTP audit accounting' "$PY" scripts/test_audit_physical_http_accounting.py
step '[7/9f] DeepSeek Juflow failover and native Tool Calling preflight' "$PY" scripts/test_juflow_failover.py
step '[8/9] Python 3.8 grammar check' "$PY" -c 'import ast,glob;[ast.parse(open(n,encoding="utf-8").read(),filename=n,feature_version=(3,8)) for n in glob.glob("scripts/*.py")];print("PASS Python 3.8 syntax grammar")'
progress '[9/9] OFFLINE REVIEW PASSED: no real provider API called'
progress "Review saved under: $LOGDIR"
printf '\n--- Most recent results ---\n'
tail -n 20 "$LOG"
