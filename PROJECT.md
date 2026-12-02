# Project: Avalon Multi-Agent Architecture & Polish

## Architecture
Avalon Multi-Agent is an authentic, state-machine driven tabletop social deduction game engine (Java 17) integrated with OpenCode Go LLM gateway (for 6 multi-model AI players) and a high-fidelity Vanilla Web UI (HTML5/CSS3/ES6).

```
                      +-----------------------------+
                      |       Web Frontend UI       |
                      | (Round Table, Bubbles, SVG) |
                      +--------------+--------------+
                                     | HTTP REST
                                     v
+------------------------------------+------------------------------------+
|                  Java 17 Authoritative Game Engine                     |
|  - Game.java (State Machine: LOBBY -> DRAW -> DISC -> VOTE -> QUEST...) |
|  - AvalonRules.java (Stable L1 Prompt, Game Rule Constants)            |
|  - PublicEvidenceLedger.java (Engine-owned Public Evidence Ledger)     |
|  - BotAgent.java (Per-seat Prompt Layering L1-L5, Anti-Omniscience)    |
|  - ModelGateway.java (Multi-Protocol: OpenAI, Anthropic, Responses)     |
+------------------------------------+------------------------------------+
                                     | OpenCode Go / Juflow API
                                     v
+------------------------------------+------------------------------------+
|               Multi-Model AI Agent Swarm (Seats 1-6)                   |
|  #1: gpt-6-luna (or Human)    #2: deepseek-v4.1-flash                  |
|  #3: glm-5.3-flash            #4: glm-5.3-flash                        |
|  #5: minimax-m3               #6: deepseek-v4.1-flash                  |
+-------------------------------------------------------------------------+
```

## Feature Inventory
| # | Feature | Description | Milestone | Source |
|---|---------|-------------|-----------|--------|
| F1 | Java Core Engine Stability & Rule Enforcement | Game phases, legal actions, and synchronized state changes | M1 | Survey (Explorer 1) |
| F2 | ModelGateway 429 Resilience & Jittered Backoff | Exponential backoff (2.5s-5.0s + jitter) and Seat #1 fallback route for `gpt-6-luna` | M1 | Survey (Explorer 1, 2) |
| F3 | Test Suite & Build Script Windows Compatibility | Fix TCP RST in `test_go_preflight_denied.py`, native tool mock in `test_r12_resilience.py`, and `python` command in scripts | M1 | Survey (Explorer 1) |
| F4 | Edge-Case Rule Bug Fix: Human Assassin Speech | Ensure human assassin is added to `evilTalkQueue` during assassination discussion | M1 | Survey (Explorer 1) |
| F5 | College Dorm Realism & Tabletop Slang Expansion | Expand `roommates.json` and `role_guides.json` with board game terms (深水狼, 金水, 对跳, 倒钩, 抬一手, 保一手, 送分车) | M2 | Survey (Explorer 2) |
| F6 | Dynamic Emotional Gradients & Decisive Stakes | Add round-adaptive tension prompts for high-stakes rounds (R4, R5, 5th nomination) | M2 | Survey (Explorer 2) |
| F7 | Strategic Deception & Role Bluffing Mechanics | Merlin misdirection, Percival active probing, loyal servant fake-jumping to shield Merlin | M2 | Survey (Explorer 2) |
| F8 | Strict Anti-Omniscience Preservation | Code-level verification that no hidden identities, quest card submissions, or private states leak into LLM prompts | M2 | Survey (Explorer 1, 2) |
| F9 | Agent-as-Judge Automated Evaluation Suite | Automated rubric CLI (`agent_judge.py`) testing Oral Naturalness (35%), Deception (35%), Anti-Omniscience (30% Hard Gate) | M2 | Survey (Explorer 2) |
| F10 | Round Table Visual Speech Bubble Container | Classical parchment floating speech bubble container pointing with tail to seat markers and self-bubble for human | M3 | Survey (Explorer 3) |
| F11 | Typewriter Streaming Engine with Natural Cadence | RAF/timeout character-by-character fluid display, token preservation, natural pause at punctuation (140ms-360ms) | M3 | Survey (Explorer 3) |
| F12 | Speech Bubble Lifecycle & Reading Hold Duration | Hold bubble for reading duration ($1200 + 16 \times N$ ms), smooth fade-out, active speaker aura sync | M3 | Survey (Explorer 3) |
| F13 | Auto-Advance Race Condition Elimination | Ensure `startAutoPlay` awaits speech animation completion before triggering `NEXT_SPEAKER` (eliminating 800ms blind wait) | M3 | Survey (Explorer 3) |
| F14 | Fast-Forward Interaction & Accessibility | Click-to-complete speech bubble and `prefers-reduced-motion` bypass | M3 | Survey (Explorer 3) |
| F15 | 6500-Game Offline Simulation Pass | Complete 6500 offline games (`EngineTests 5000` + `EngineTests 1000` + `StressTests 500`) with zero failures | M4 | Survey (Explorer 1) |
| F16 | Full Unit, Regression, Fuzz & Integration Pass | Green pass on all regression tests (`InteractionTests`, `ToolCallingFuzzTests`, `test_web_e2e.py`, `test_10_game_runner.py`) | M4 | Survey (Explorer 1) |
| F17 | Adversarial Coverage Hardening (Tier 5) | White-box adversarial testing and edge-case fuzzing against engine and UI synchronization | M4 | Project Architecture |

## Milestones
| # | Name | Scope | Dependencies | Status |
|---|------|-------|-------------|--------|
| M1 | Java Core Engine & Gateway Resilience | F1, F2, F3, F4 | none | Implemented |
| M2 | AI Realism, Slang, Strategy & Agent-as-Judge | F5, F6, F7, F8, F9 | none | Implemented |
| M3 | Frontend Speech Bubbles & Typewriter Streaming | F10, F11, F12, F13, F14 | none | Implemented |
| M4 | 6500-Sim Pass & Final E2E Integration | F15, F16, F17 | M1, M2, M3, E2E-TEST | Offline suites available |
| E2E-TEST | E2E Testing Suite (Tiers 1-4) | Opaque-box test harness covering R1, R2, R3 | none | Tiers 1–3 available |

## Interface Contracts
### Java Core ↔ Web Frontend
- Both endpoints require the per-process `X-Avalon-Capability` delivered through the one-time private browser bootstrap.
- `GET /api/state`: Returns `Game.publishedState()` as JSON. Does not expose hidden roles, unrevealed votes, or individual quest fail cards.
- `POST /api/action`: Accepts form payload `action=<ACTION_NAME>&...`. Returns updated `publishedState()`.
- When `action=NEXT_SPEAKER`, backend synchronously invokes `BotAgent.speak()` and appends sanitized entry to `state.messages`.

### ModelGateway ↔ LLM Providers
- `OPENAI_RESPONSES` endpoint: Must handle 429 with minimum 2.5s initial backoff + jitter. If retries exhausted or 429 persists, failover to secondary model/route before falling back to local heuristic.
- Native Tool Calling: Payload must follow standard tool calling schema with `status: "completed"` or `choices[0].finish_reason: "tool_calls"`.

### AI Configuration ↔ SpeechGuard
- `roommates.json` & `role_guides.json`: Speech templates and guides must adhere to $15 \le \text{length} \le 70$ characters.
- Must not produce Markdown formatting, meta-reasoning, or debugger variable dumps.

## Code Layout by Milestone
- **Milestone 1 (M1)**:
  `game/src/avalon/Game.java`
  `game/src/avalon/ModelGateway.java`
  `game/src/avalon/EngineTests.java`
  `agent-tests/src/avalon/ModelGateway.java`
  `agent-tests/src/avalon/EngineTests.java`
  `agent-tests/scripts/test_go_preflight_denied.py`
  `agent-tests/scripts/test_r12_resilience.py`
  `scripts/verify_all.sh`
  `scripts/audit_1000.sh`
- **Milestone 2 (M2)**:
  `game/config/roommates.json`
  `game/config/role_guides.json`
  `game/src/avalon/RoommateProfiles.java`
  `agent-tests/scripts/agent_judge.py`
- **Milestone 3 (M3)**:
  `game/web/app.js`
  `game/web/heritage.css`
  `game/web/index.html`
  `game/web/styles.css`
- **E2E Testing Track**:
  `TEST_INFRA.md`
  `tests/e2e/`
- **Milestone 4 (M4)**:
  Runs full 6500 simulation and integration across all modules.
