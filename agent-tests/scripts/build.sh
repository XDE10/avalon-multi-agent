#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/bin" "$ROOT/reports" "$ROOT/logs" "$ROOT/runtime" "$ROOT/backups"
if command -v javac >/dev/null 2>&1; then
    javac --release 17 -encoding UTF-8 -d "$ROOT/bin" "$ROOT"/src/avalon/*.java
else
    java -m jdk.compiler/com.sun.tools.javac.Main --release 17 -encoding UTF-8 -d "$ROOT/bin" "$ROOT"/src/avalon/*.java
fi
printf 'Java 17-compatible bytecode built in %s/bin\n' "$ROOT"
