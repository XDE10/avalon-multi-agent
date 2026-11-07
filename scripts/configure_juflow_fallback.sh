#!/usr/bin/env bash
set -euo pipefail
umask 077

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ENV_FILE="$ROOT/.env"
EXAMPLE="$ROOT/.env.example"

if [[ ! -f "$ENV_FILE" ]]; then
    [[ -f "$EXAMPLE" ]] || { echo "ERROR: missing .env.example" >&2; exit 2; }
    cp "$EXAMPLE" "$ENV_FILE"
    chmod 600 "$ENV_FILE" 2>/dev/null || true
fi

python3 - "$ENV_FILE" <<'PY'
from __future__ import annotations
import getpass
import os
import shutil
import sys
import tempfile
from pathlib import Path

env_path = Path(sys.argv[1]).resolve()
key = getpass.getpass("Enter your NEWLY ROTATED Juflow API key (input hidden): ")
if not key or key.strip() != key or any(ch.isspace() for ch in key):
    raise SystemExit("ERROR: key is blank or contains whitespace; .env was not changed.")

# Conservative upper estimate based on the high-peak post-promotion rates
# previously selected for this project. This is an estimate, not provider billing.
updates = {
    "AVALON_DEEPSEEK_FALLBACK_ENABLED": "1",
    "JUFLOW_API_KEY": key,
    "JUFLOW_BASE_URL": "https://juflowai.com/v1",
    "JUFLOW_DEEPSEEK_MODEL": "DeepSeek-V4.1-flash",
    "JUFLOW_INPUT_USD_PER_MILLION": "0.21",
    "JUFLOW_OUTPUT_USD_PER_MILLION": "0.84",
    # As previously requested: warn and report estimates, but do not hard-stop
    # a game when provider usage is missing.
    "AVALON_AUDIT_COST_STOP_USD": "0",
}
lines = env_path.read_text(encoding="utf-8").splitlines() if env_path.exists() else []
seen = set()
result = []
for line in lines:
    stripped = line.strip()
    if not stripped or stripped.startswith("#") or "=" not in line:
        result.append(line)
        continue
    name = line.split("=", 1)[0].strip()
    if name in updates:
        if name not in seen:
            result.append(f"{name}={updates[name]}")
            seen.add(name)
        continue
    result.append(line)
for name, value in updates.items():
    if name not in seen:
        result.append(f"{name}={value}")

backup = env_path.with_name(env_path.name + ".backup")
shutil.copy2(env_path, backup)
fd, temporary = tempfile.mkstemp(prefix=".env.", suffix=".tmp", dir=str(env_path.parent))
try:
    with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as stream:
        stream.write("\n".join(result) + "\n")
        stream.flush()
        os.fsync(stream.fileno())
    os.chmod(temporary, 0o600)
    os.replace(temporary, env_path)
finally:
    if os.path.exists(temporary):
        os.unlink(temporary)
os.chmod(env_path, 0o600)
key = None
print("Juflow fallback enabled for DeepSeek seats #2 and #6.")
print("Configured conservative estimates: USD 0.21 input / USD 0.84 output per 1M tokens.")
print(f"Local backup: {backup}")
print("The API key was not displayed. The root .env must remain Git-ignored.")
PY

if ! git -C "$ROOT" check-ignore -q .env; then
    echo "ERROR: .env is not Git-ignored; refusing to treat setup as safe." >&2
    exit 3
fi
