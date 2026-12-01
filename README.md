# Avalon Multi-Agent · Java 17

A Java-based multi-agent Avalon social-deduction game with a centralized authoritative rules engine, independent LLM agents, role-specific private information, public game history, and a cinematic web UI.

## Project layout

- `game/` — R13 integrated Java/Web game with R12.2 memory, leader review and R14 Tool Calling; seat #1 remains human-controlled.
- `agent-tests/` — six-model autonomous test harness incorporating R12.1 retry/usage audits, R12.2 evidence and beliefs, and R14 native Tool Calling. Seat #1 is model-controlled **only for autonomous testing**.
- `docs/` — architecture baseline, roadmap and migration instructions.

**Important:** `game/` and `agent-tests/` have separate runtime entry points, while the implemented Agent and evidence modules are synchronized. The six-model tester does not replace the human in the Web UI.

## Environment and commands

Requirements: Java 17 JDK, Bash (Windows 11 Git Bash or WSL), and Python 3.8+ for the audit tools.

### Local API keys and settings (.env)

For the Web game, run `bash game/scripts/run.sh` and open the private one-time launch URL printed by the server. Click the key beside the rulebook and choose OpenCode Go, DeepSeek Flash, or GLM Flash. A key entered here is kept in the local Java process and applies the next time you draw a role. Re-enter it after restarting the server.

For command-line audits or a reusable startup configuration, create the ignored `.env` file from the template:

```bash
bash scripts/setup_env.sh
```

Open the repository-root `.env` file (at `D:\Avalon\avalon-multi-agent\.env` on the Windows setup), put your **rotated OpenCode Go key** after `OPENCODE_GO_API_KEY=`, and save. Do not put the key in GitHub, Java source, a command line, or chat. The `.env.example` starts with `AVALON_REAL_GAMES=1` and conservative request/cost estimates for the first live smoke test.

Both `game/scripts/run.sh` and `agent-tests/scripts/run_10_real_games.sh` load this repository-root `.env` automatically. On Windows 11, the recommended path is WSL Ubuntu: `cd /mnt/d/Avalon/avalon-multi-agent && bash game/scripts/run.sh`, then open `http://127.0.0.1:8765/` in the Windows browser. Stop with Ctrl+C. No PowerShell launcher or manual port forwarding is normally needed. The PowerShell Web launcher loads it too. Existing environment variables exported in the terminal take precedence over `.env`. The loader parses values as data (it does not execute shell commands). Build and offline CI scripts do not load `.env` and never make paid API calls.

To confirm Git will ignore your local key file:

```bash
git check-ignore -v .env
git status --short
```

### DeepSeek fallback through Juflow

Seats **#2 and #6** keep OpenCode Go DeepSeek as primary. When that provider returns HTTP 429/408/5xx, times out, or has a transport/DNS failure, both seats switch to Juflow's OpenAI-compatible Chat Completions endpoint while the shared circuit is open. OpenCode Go is eligible again after the configured cooldown (180 seconds by default). HTTP 401/403 are not hidden by failover. The shared circuit breaker prevents seat #6 from immediately repeating a failing Go request after seat #2 has already opened the circuit.

The Juflow overview documents `https://juflowai.com/v1` as the OpenAI Base URL and lists `DeepSeek-V4.1-flash` as a model ID. Native Tool Calling is not assumed from the overview: preflight sends a real `propose_team` function call and refuses live-game admission if Juflow does not return a valid native tool call.

Juflow credential setup is a **one-time operation**, not part of normal game startup. Because a key was previously exposed in chat, first rotate it in the Juflow console. Then run this once from WSL Ubuntu:

```bash
bash scripts/configure_juflow_fallback.sh
```

The helper asks for the **newly rotated** key with hidden terminal input, updates the repository-root `.env` atomically, creates a local `.env.backup`, and enables `AVALON_DEEPSEEK_FALLBACK_ENABLED=1`. It never prints the key. `.env` and `.env.backup` are Git-ignored. **Do not run this helper before every game.**

The helper sets a deliberately conservative estimate of **USD 0.21 input / USD 0.84 output per 1M tokens**, based on the supplied high-peak post-promotion prices (CNY 1.4 / 5.6) converted at a rounded 0.15 USD/CNY. The hard cost stop is set to `0` as requested, so missing provider usage no longer blocks live-game admission. Known usage is still estimated; reports explicitly flag missing usage and mark totals as lower bounds. Set `AVALON_AUDIT_COST_STOP_USD` to a positive value to re-enable fail-closed budget enforcement.

**Normal startup never asks you to copy an API key.** Both launchers load the repository-root `.env` automatically; non-empty environment variables already exported in the shell take precedence. If a required key is absent, the autonomous-game launcher stops with the expected `.env` path instead of prompting every time.

Seats **#3 and #4 use `glm-5.3-flash`** by default. Preflight never silently downgrades this seat to a free model, and rejects a stale explicit free-model override.

### Run the project

```bash
# Local browser game: human seat #1 + five AI
bash game/scripts/run.sh
# Browser: open the private one-time URL printed by the server

# One real six-model autonomous smoke game (reads the same root .env)
cd agent-tests
bash scripts/run_10_real_games.sh
```

After the one-game report is reviewed, change `AVALON_REAL_GAMES` in `.env` to increase the run count deliberately.

The actual playable game starts from the private one-time URL printed by the server; after bootstrap, the browser returns to `http://127.0.0.1:8765/` by default.

## Native Tool Calling (R14)

The Java game agents now support **provider-native function/tool calls** for `propose_team`, `review_team`, `cast_vote`, `submit_quest` and `assassinate`. The engine, not the model, validates and applies each requested action. Three protocols are implemented: OpenAI Chat Completions, OpenAI Responses and Anthropic Messages. All six autonomous seats are independent; the Web game still leaves seat #1 to a human.

Model actions require native Tool Calling. Offline HTTP tests use local stubs that return the same tool envelopes. For local protocol verification, run:

```bash
bash agent-tests/scripts/build.sh
java -cp agent-tests/bin avalon.ToolCallingTests
(cd agent-tests && python3 scripts/test_native_tool_http.py)
```

See **[Native Tool Calling design and acceptance plan](docs/TOOL_CALLING_DESIGN.md)**. Provider compatibility and costs still require a real-key smoke test; offline tests do not prove this.

## Security

The repository is private. Never commit API keys, the real `.env`, model request/response logs, hidden-role transcripts, or raw test reports. Keep `reports/`, `logs/`, `runtime/`, `backups/` on the **D: project directory**; they are ignored by Git. Create the local key file with `bash scripts/setup_env.sh`; the launchers load it automatically. If a credential has been shared in chat, rotate it.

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
