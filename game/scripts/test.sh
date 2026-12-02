#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/../scripts/offline_env.sh"
bash "$ROOT/scripts/build.sh"
java -cp "$ROOT/bin" avalon.EngineTests
java -cp "$ROOT/bin" avalon.BotTests
java -cp "$ROOT/bin" avalon.OpenCodeModelTests
java -cp "$ROOT/bin" avalon.InteractionTests
java -cp "$ROOT/bin" avalon.PersonaTests
java -cp "$ROOT/bin" avalon.PersonaCalibrationTests
printf 'Static check: assets and UI files\n'
for asset in hall_final.png avalon-tokens/vote-approve-moon.webp avalon-tokens/quest-success-grail.webp role-cards/card-back-crest.webp; do
  test -s "$ROOT/web/assets/$asset"
done
printf 'PASS: asset checks\n'
