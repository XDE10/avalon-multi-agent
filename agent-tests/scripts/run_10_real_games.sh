#!/usr/bin/env bash
set -euo pipefail
umask 077
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPO_ROOT="$(cd "$ROOT/.." && pwd)"
# Load the repository-root .env before checking provider credentials or run limits.
source "$REPO_ROOT/scripts/load_env.sh"
# All project-generated data, logs, temporary files, and backups stay under the project root by default.
# On Windows, unpack this project on D:; no writes to C:/Users/... for audits or temp files.
mkdir -p "$ROOT/reports" "$ROOT/logs" "$ROOT/runtime" "$ROOT/backups"
export TMPDIR="$ROOT/runtime"
export TEMP="$ROOT/runtime"
export TMP="$ROOT/runtime"

RUN_TS="$(date +%Y%m%d_%H%M%S)"
AUDIT_DIR="${AVALON_AUDIT_DIR:-$ROOT/reports/$RUN_TS}"
mkdir -p "$AUDIT_DIR"
# Audit material can include private role context. Never weaken permissions.
chmod 700 "$AUDIT_DIR" "$ROOT/reports" "$ROOT/logs" "$ROOT/runtime" "$ROOT/backups" 2>/dev/null || true
printf 'Project root:  %s\n' "$ROOT"
printf 'Audit output:  %s\n' "$AUDIT_DIR"
printf 'Logs mirror:   %s/logs/\n' "$ROOT"
if [[ -z "${OPENCODE_GO_API_KEY:-}" ]]; then
    printf 'ERROR: OPENCODE_GO_API_KEY was not found.\n' >&2
    printf 'This launcher already reads it automatically from the repository-root .env: %s/.env\n' "$REPO_ROOT" >&2
    printf 'It also accepts an OPENCODE_GO_API_KEY exported in the current shell.\n' >&2
    printf 'Configure it once locally; the launcher will never ask you to paste it on each run.\n' >&2
    exit 2
fi
# Prevent mock endpoints from being accidentally reported as real provider games.
unset AVALON_ALLOW_TEST_ENDPOINT
export AVALON_PROVIDER=opencode_go
# Old shell variables must not silently restore Qwen/Claude or a rejected model.
# Opt in explicitly if customized seat models are required.
if [[ "${AVALON_USE_CUSTOM_SEAT_MODELS:-0}" != "1" ]]; then
    for seat in 1 2 3 4 5 6; do unset "AVALON_SEAT_${seat}_MODEL"; done
fi
export AVALON_AUDIT_FILE="$AUDIT_DIR/events.jsonl"
export AVALON_EFFECTIVE_MODELS_FILE="$AUDIT_DIR/effective_models.env"
export AVALON_PREFLIGHT_COST_FILE="$AUDIT_DIR/preflight_cost_usd.txt"
# A parent-shell value must never bypass the spend measured by this run's preflight.
unset AVALON_AUDIT_INITIAL_COST_USD
# Prompt capture contains legally permitted hidden game knowledge. Keep in 0700 private audit directory.
export AVALON_AUDIT_PRIVATE_PROMPTS="${AVALON_AUDIT_PRIVATE_PROMPTS:-1}"
export AVALON_REAL_GAMES="${AVALON_REAL_GAMES:-10}"
export AVALON_SEAT1_MODE="${AVALON_SEAT1_MODE:-model}"
# R12.1 single end-to-end deadline. The Future and every gateway retry share it.
export AVALON_AI_TIMEOUT_SECONDS="${AVALON_AI_TIMEOUT_SECONDS:-25}"
export AVALON_AI_DECISION_TIMEOUT_SECONDS="${AVALON_AI_DECISION_TIMEOUT_SECONDS:-110}"
# Optional nominal estimated cost guardrails (US dollars, not official billing):
# export AVALON_AUDIT_COST_WARN_USD=1.00
# export AVALON_AUDIT_COST_STOP_USD=2.00  # unknown usage fails closed when enabled
export AVALON_AI_MAX_CALLS_PER_AGENT="${AVALON_AI_MAX_CALLS_PER_AGENT:-100}"
export AVALON_REAL_AUDIT_MAX_TOTAL_CALLS="${AVALON_REAL_AUDIT_MAX_TOTAL_CALLS:-1500}"

run_analyzer(){
    local file="$1"
    if command -v python3 >/dev/null 2>&1; then
        python3 scripts/analyze_10_games.py "$file"
    elif command -v python >/dev/null 2>&1; then
        python scripts/analyze_10_games.py "$file"
    elif command -v py >/dev/null 2>&1; then
        py -3 scripts/analyze_10_games.py "$file"
    else
        echo "WARNING: Python 3 is not installed; audit JSONL is saved, but Markdown review generation was skipped." >&2
        return 0
    fi
}
cd "$ROOT"
# Chinese filenames in audit paths require a UTF-8 locale on Linux/WSL.
if locale -a 2>/dev/null | grep -qi '^C\.utf8$\|^C\.UTF-8$'; then export LC_ALL=C.UTF-8; fi
bash scripts/build.sh
printf '\n[1/3] Go API preflight (six seats) plus Juflow native-tool fallback probe for DeepSeek seats 2/6; no live game starts unless every required route passes.\n'
set +e
java -Dfile.encoding=UTF-8 -Djava.io.tmpdir="$ROOT/runtime" -cp bin avalon.GoPreflight 2>&1 \
    | tee "$AUDIT_DIR/preflight.log" "$ROOT/logs/latest_preflight.log"
preflight_code=${PIPESTATUS[0]}
set -e
if [[ $preflight_code -ne 0 ]]; then
   printf '\nPreflight FAILED (exit %s). No live games were run. Audit: %s\n' "$preflight_code" "$AVALON_AUDIT_FILE" >&2
   run_analyzer "$AVALON_AUDIT_FILE" || true
   if [[ -f "$AUDIT_DIR/review.md" ]]; then cp -f "$AUDIT_DIR/review.md" "$ROOT/logs/latest_review.md"; fi
   if [[ -f "$AUDIT_DIR/summary.json" ]]; then cp -f "$AUDIT_DIR/summary.json" "$ROOT/logs/latest_summary.json"; fi
   exit 3
fi
# Pass exact preflight assignments into the actual game JVM; no eval/source of arbitrary content.
if [[ ! -s "$AVALON_EFFECTIVE_MODELS_FILE" ]]; then echo "ERROR: missing verified model assignments" >&2; exit 4; fi
while IFS='=' read -r variable value; do
    if [[ "$variable" =~ ^AVALON_SEAT_[1-6]_MODEL$ && "$value" =~ ^[a-z0-9][a-z0-9.-]+$ ]]; then
        export "$variable=$value"
    else
        echo "ERROR: invalid model choice in audit file" >&2; exit 4
    fi
done < "$AVALON_EFFECTIVE_MODELS_FILE"
if [[ ! -s "$AVALON_PREFLIGHT_COST_FILE" ]]; then echo "ERROR: missing preflight cost state" >&2; exit 4; fi
IFS= read -r preflight_cost < "$AVALON_PREFLIGHT_COST_FILE"
if [[ ! "$preflight_cost" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
    echo "ERROR: invalid preflight cost state" >&2; exit 4
fi
export AVALON_AUDIT_INITIAL_COST_USD="$preflight_cost"
printf 'Verified game model assignments: %s\n' "$(tr '\n' ' ' < "$AVALON_EFFECTIVE_MODELS_FILE")"
printf 'Live-game cost budget starts after USD %s of reconciled preflight spend.\n' "$AVALON_AUDIT_INITIAL_COST_USD"
printf '\n[2/3] %s autonomous games (R12 stability & game-theory engine): six independent agents; seats 2 and 6 share DeepSeek.\n' "$AVALON_REAL_GAMES"
printf 'Progress will appear live below and is saved under reports/%s/ and logs/.\n' "$RUN_TS"
# Preserve the Java exit status (not tee's). Show each completed game immediately,
# rather than buffering all ten results until the end.
set +e
java -Dfile.encoding=UTF-8 -Djava.io.tmpdir="$ROOT/runtime" -cp bin avalon.RealTenGames \
    2> >(tee "$AUDIT_DIR/runner_stderr.log" "$ROOT/logs/latest_stderr.log" >&2) \
    | tee "$AUDIT_DIR/runner_stdout.log" "$ROOT/logs/latest_stdout.log"
code=${PIPESTATUS[0]}
set -e
if [[ $code -ne 0 ]]; then printf 'Runner stopped with exit code %s; inspect logs.\n' "$code" >&2; fi
printf '\n[3/3] Review model success, retry recovery, fallback, latency, tokens, and each game.\n'
run_analyzer "$AVALON_AUDIT_FILE"
if [[ -f "$AUDIT_DIR/review.md" ]]; then cp -f "$AUDIT_DIR/review.md" "$ROOT/logs/latest_review.md" 2>/dev/null || true; fi
if [[ -f "$AUDIT_DIR/summary.json" ]]; then cp -f "$AUDIT_DIR/summary.json" "$ROOT/logs/latest_summary.json" 2>/dev/null || true; fi
printf '\nPrivate audit directory: %s\n' "$AUDIT_DIR"
exit "$code"
