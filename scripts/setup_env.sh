#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EXAMPLE="$ROOT/.env.example"
TARGET="$ROOT/.env"
if [[ -e "$TARGET" ]]; then
    echo ".env already exists; leaving it unchanged."
else
    cp "$EXAMPLE" "$TARGET"
    chmod 600 "$TARGET" 2>/dev/null || true
    echo "Created local .env from .env.example."
fi
if command -v notepad.exe >/dev/null 2>&1; then
    if command -v cygpath >/dev/null 2>&1; then
        EDITOR_PATH="$(cygpath -w "$TARGET")"
    elif command -v wslpath >/dev/null 2>&1; then
        EDITOR_PATH="$(wslpath -w "$TARGET")"
    else
        EDITOR_PATH="$TARGET"
    fi
    notepad.exe "$EDITOR_PATH" >/dev/null 2>&1 &
    echo "Opened .env in Notepad. Fill OPENCODE_GO_API_KEY and save."
else
    printf 'Edit this file with your editor: %s\n' "$TARGET"
fi
echo "The .env file is ignored by Git. Never commit it."
