# Avalon Multi-Agent · Java 17

A Java-based multi-agent Avalon social-deduction game with a centralized authoritative rules engine, independent LLM agents, role-specific private information, public game history, and a cinematic web UI.

## Project layout

- `game/` — R11 playable Java/Web baseline, incorporating R10 user-provided art. Seat #1 is human-controlled in the actual game.
- `agent-tests/` — R12.1 six-model automated test harness, with R12.1 retry, timeout, token and fallback audits. Seat #1 is model-controlled **only for autonomous testing**.
- `docs/` — architecture baseline, roadmap and migration instructions.

**Important:** `game/` and `agent-tests/` are still separate implementations. Their Java engines have **not yet been merged**. R12.2 will add an authoritative public evidence ledger, independent beliefs and post-discussion team review, followed by R13 integration.

## Environment and commands

Requirements: Java 17 JDK, Bash (Windows 11 Git Bash or WSL), and Python 3.8+ for the audit tools.

```bash
bash game/scripts/run.sh
bash agent-tests/scripts/build.sh
cd agent-tests
bash scripts/run_r121_offline_review.sh
# Optional live API smoke test; incurs real provider usage
AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh
```

The actual playable game starts at `http://127.0.0.1:8765/` by default.

## Security

The repository is private. Never commit an API key, `.env`, model request/response logs, hidden-role transcripts, or raw test reports. Keep `reports/`, `logs/`, `runtime/`, `backups/` on the **D: project directory**; they are ignored by Git. The runner reads `OPENCODE_GO_API_KEY` from a locally supplied environment variable or non-echoed prompt. If a credential has been shared in chat, rotate it.

GitHub Actions runs offline tests only, without API credentials or paid model calls. Art may contain user-supplied/third-party assets; check rights before public release.

See [SECURITY.md](SECURITY.md), [roadmap](docs/ROADMAP.md), and [one-time source import guide](docs/ONE_TIME_IMPORT.md).