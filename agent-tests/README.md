# R12.1 说明：请先阅读 [README_R12_1_稳定性修复.md](README_R12_1_稳定性修复.md)。

# Avalon OpenCode Go: 10-Game Six-Agent Audit (R12 Stability & Game-Theory Edition)

Six independent model-controlled seats, **five model IDs** (DeepSeek is shared by #2 and #6 with isolated sessions, personas, and private role knowledge). All outputs (`reports/`, `logs/`, `runtime/`, `backups/`) remain strictly inside the project root directory on your D: drive.

| Seat | Role / Persona | Default model |
|---|---|---|
| #1 张仁祥 | Simulated Player (`SeatOneModel`) | `gpt-6-luna` |
| #2 赵康 | 慢热的证据派 (`the_observer`) | `deepseek-v4.1-flash` |
| #3 赵晨兴 | 条理清晰的推演者 (`the_analyst`) | `glm-5.3-flash` |
| #4 秦鉴 | 直截了当的追问者 (`the_cross_examiner`) | `mimo-v2.6-flash` |
| #5 乔孟龙 | 爽快的试错派 (`the_experimenter`) | `minimax-m3` |
| #6 朱泰宇 | 能听懂人情的协调派 (`the_mediator`) | `deepseek-v4.1-flash` |

## Directory Structure

```text
avalon-go-6models/
├── src/
├── scripts/
├── config/
├── docs/
├── reports/         # Timestamped audit runs (events.jsonl, summary.json, review.md)
├── logs/            # Latest stdout/stderr and review mirrors
├── runtime/         # Project-local temp directory (no writes to C:\Users\...)
└── backups/         # Folder for archiving prior 10-game logs
```

## Windows 11 Git Bash / WSL Quick Start

```bash
bash scripts/build.sh
# Local offline & R12 fault-injection tests (NO real API / no key):
python scripts/test_10_game_runner.py
python scripts/test_r12_resilience.py
python scripts/test_preflight_auto_replacement.py

# Live API run (1 game smoke test first, then 10 games):
# The launcher automatically reads ../.env; no key copy/paste is needed.
AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh
bash scripts/run_10_real_games.sh
```

See `README_D盘项目内日志_使用说明.md` and `docs/Avalon_十局真实API_审查与整改建议.md` for full R12 technical details.
