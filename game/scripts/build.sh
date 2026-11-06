#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/bin"
javac --release 17 -encoding UTF-8 -d "$ROOT/bin" "$ROOT"/src/avalon/*.java
printf 'Java 17-compatible bytecode built in %s/bin\n' "$ROOT"
