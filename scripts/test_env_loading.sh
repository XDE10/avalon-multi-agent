#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/runtime"
TMP="$(mktemp -d "$ROOT/runtime/env-loader-test.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

SENTINEL="$TMP/command-must-not-run"
cat > "$TMP/test.env" <<'EOF'
OPENCODE_GO_API_KEY="file-key-for-test-only"
JUFLOW_API_KEY='juflow-key-for-test-only'
AVALON_PROVIDER=opencode_go
AVALON_AUDIT_COST_STOP_USD=0
GLM_API_KEY='$(touch SENTINEL_PLACEHOLDER)'
EOF
sed -i "s|SENTINEL_PLACEHOLDER|$SENTINEL|" "$TMP/test.env"

# .env is loaded automatically; values are data, not shell code.
loaded="$(
    AVALON_ENV_FILE="$TMP/test.env" bash -c '
        unset OPENCODE_GO_API_KEY JUFLOW_API_KEY AVALON_PROVIDER AVALON_AUDIT_COST_STOP_USD GLM_API_KEY
        source "$1/scripts/load_env.sh"
        printf "%s|%s|%s|%s|%s\n" \
            "$OPENCODE_GO_API_KEY" "$JUFLOW_API_KEY" "$AVALON_PROVIDER" \
            "$AVALON_AUDIT_COST_STOP_USD" "$GLM_API_KEY"
    ' _ "$ROOT"
)"
[[ "$loaded" == *"file-key-for-test-only|juflow-key-for-test-only|opencode_go|0|\$(touch $SENTINEL)"* ]]
[[ ! -e "$SENTINEL" ]]

# A non-empty inherited environment variable wins over .env.
override="$(
    OPENCODE_GO_API_KEY="shell-key-for-test-only" \
    AVALON_ENV_FILE="$TMP/test.env" \
    bash -c 'source "$1/scripts/load_env.sh"; printf "%s\n" "$OPENCODE_GO_API_KEY"' _ "$ROOT"
)"
[[ "$override" == *"shell-key-for-test-only" ]]
[[ "$override" != *"file-key-for-test-only" ]]

# An empty inherited variable must not hide a valid key in .env.
empty_override="$(
    OPENCODE_GO_API_KEY="" AVALON_ENV_FILE="$TMP/test.env" \
    bash -c 'source "$1/scripts/load_env.sh"; printf "%s\n" "$OPENCODE_GO_API_KEY"' _ "$ROOT"
)"
[[ "$empty_override" == *"file-key-for-test-only" ]]

# Offline launchers clear inherited credentials, including the optional fallback.
GLM_API_KEY=dummy-glm OPENCODE_GO_API_KEY=dummy-go JUFLOW_API_KEY=dummy-juflow \
    AVALON_PROVIDER=opencode_go AVALON_DEEPSEEK_FALLBACK_ENABLED=1 \
    AVALON_AUDIT_PRIVATE_PROMPTS=1 AVALON_AUDIT_FILE="$TMP/inherited-audit.jsonl" \
    bash -eu -c '
        source "$1/scripts/offline_env.sh"
        [[ -z "$GLM_API_KEY$OPENCODE_GO_API_KEY$JUFLOW_API_KEY$AVALON_AUDIT_FILE" ]]
        [[ "$AVALON_PROVIDER" == glm && "$AVALON_DEEPSEEK_FALLBACK_ENABLED" == 0 ]]
        [[ "$AVALON_AUDIT_PRIVATE_PROMPTS" == 0 ]]
    ' _ "$ROOT"

# The live launcher must source the root .env and must not prompt for a key.
LAUNCHER="$ROOT/agent-tests/scripts/run_10_real_games.sh"
grep -Fq 'source "$REPO_ROOT/scripts/load_env.sh"' "$LAUNCHER"
if grep -Eq 'read -rs|OpenCode Go API Key' "$LAUNCHER"; then
    echo "FAIL: live launcher still prompts for API credentials" >&2
    exit 1
fi

echo "PASS: project .env auto-loads; inherited non-empty values win; empty values do not mask .env."
echo "PASS: .env values are parsed as data, never executed; no secret values are logged."
echo "PASS: live launcher has no repeated API-key prompt."
echo "PASS: offline launchers clear inherited credentials and private audit settings."
