#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/runtime"
TMP="$ROOT/runtime/env-loader-test-$$"
mkdir -p "$TMP"
trap 'rm -rf "$TMP"' EXIT
LOADER="$ROOT/scripts/load_env.sh"

cat > "$TMP/good.env" <<'EOF'
# comments are ignored
OPENCODE_GO_API_KEY="test key with spaces # preserved"
AVALON_REAL_GAMES=1 # inline comment
AVALON_NATIVE_TOOL_CALLING=1
OPENCODE_GO_CHAT_ENDPOINT=https://example.invalid/openai
GLM_API_KEY='glm-test'
JUFLOW_API_KEY='juflow-test'
JUFLOW_BASE_URL=https://juflowai.com/v1
JUFLOW_INPUT_USD_PER_MILLION=0.25
AVALON_TEST_LITERAL=$(touch SHOULD_NOT_EXIST)
EOF

AVALON_ENV_FILE="$TMP/good.env" AVALON_REAL_GAMES=2 bash -c '
  set -euo pipefail
  source "$1"
  [[ "$OPENCODE_GO_API_KEY" == "test key with spaces # preserved" ]]
  [[ "$AVALON_REAL_GAMES" == "2" ]] # explicit shell env wins over .env
  [[ "$AVALON_NATIVE_TOOL_CALLING" == "1" ]]
  [[ "$OPENCODE_GO_CHAT_ENDPOINT" == "https://example.invalid/openai" ]]
  [[ "$GLM_API_KEY" == "glm-test" ]]
  [[ "$JUFLOW_API_KEY" == "juflow-test" ]]
  [[ "$JUFLOW_BASE_URL" == "https://juflowai.com/v1" ]]
  [[ "$JUFLOW_INPUT_USD_PER_MILLION" == "0.25" ]]
  expected="\$(touch SHOULD_NOT_EXIST)"
  [[ "$AVALON_TEST_LITERAL" == "$expected" ]]
' _ "$LOADER"
[[ ! -e "$ROOT/SHOULD_NOT_EXIST" ]]

printf 'INVALID LINE\n' > "$TMP/bad.env"
if AVALON_ENV_FILE="$TMP/bad.env" bash -c 'source "$1"' _ "$LOADER" >/dev/null 2>&1; then
    echo "FAIL: malformed .env was accepted" >&2
    exit 1
fi

git check-ignore -q .env || { echo "FAIL: .env is not ignored by Git" >&2; exit 1; }
if git check-ignore -q .env.example; then
    echo "FAIL: .env.example must remain committed" >&2
    exit 1
fi
if git ls-files --error-unmatch .env >/dev/null 2>&1; then
    echo "FAIL: a real .env is tracked by Git" >&2
    exit 1
fi

echo "PASS: .env parser, env precedence, inert values, malformed-line rejection, and Git secret-ignore rules."
