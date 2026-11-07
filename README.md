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

## Native Tool Calling (R14)

The Java game agents now support **provider-native function/tool calls** for `propose_team`, `review_team`, `cast_vote`, `submit_quest` and `assassinate`. The engine, not the model, validates and applies each requested action. Three protocols are implemented: OpenAI Chat Completions, OpenAI Responses and Anthropic Messages. All six autonomous seats are independent; the Web game still leaves seat #1 to a human.

The feature defaults to `AVALON_NATIVE_TOOL_CALLING=auto`: enabled for official OpenCode Go endpoints and disabled for local test stubs. Set `=1` to force native mode, or `=0` to restore prior JSON output mode. For local protocol verification, run:

```bash
bash agent-tests/scripts/build.sh
java -cp agent-tests/bin avalon.ToolCallingTests
(cd agent-tests && python3 scripts/test_native_tool_http.py)
```

See **[Native Tool Calling design and acceptance plan](docs/TOOL_CALLING_DESIGN.md)**. Provider compatibility and costs still require a real-key smoke test; offline tests do not prove this.

## Security

The repository is private. Never commit an API key, `.env`, model request/response logs, hidden-role transcripts, or raw test reports. Keep `reports/`, `logs/`, `runtime/`, `backups/` on the **D: project directory**; they are ignored by Git. The runner reads `OPENCODE_GO_API_KEY` from a locally supplied environment variable or non-echoed prompt. If a credential has been shared in chat, rotate it.

GitHub Actions runs offline tests only, without API credentials or paid model calls. Art may contain user-supplied/third-party assets; check rights before public release.

See [SECURITY.md](SECURITY.md), [roadmap](docs/ROADMAP.md), and [one-time source import guide](docs/ONE_TIME_IMPORT.md).

## R12.2 → R14 integration branch

R12.2 authoritative public evidence, per-agent beliefs, post-discussion proposal review and conservative claim/ballot contradiction warnings are implemented in both \`agent-tests/\` and \`game/\`. See [architecture](docs/R122_ARCHITECTURE.md), [experiments](docs/R123_EXPERIMENTS.md), [delivery](docs/R14_DELIVERY.md), and [honest checklist](docs/R122_CHECKLIST_STATUS.md).

From Windows 11 Git Bash:

~~~bash
cd /d/Avalon/avalon-multi-agent
bash scripts/verify_all.sh
cat reports/r122_latest_status.txt
# Web UI (manual visual check in browser required):
bash game/scripts/run.sh
# R12.2 real API ONLY after you rotate the exposed key:
cd agent-tests
AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh
~~~

The full offline runner stores and prints its latest log and PASS/FAIL inside the repository. Mock API games are not real OpenCode Go calls, and no new paid API batch is claimed to have run. The Web backend's complete HTTP playthrough is checked; cinematic/browser visual acceptance still needs a desktop browser. All project output remains under the D: repository directories, never in Git.
