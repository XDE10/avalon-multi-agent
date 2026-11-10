# Avalon Multi-Agent E2E Test Infrastructure & Methodology

## 1. Scope

The repository contains 154 Python tests across the first three tiers and two standalone Node checks. The Python tests combine local HTTP scenarios, fixture checks and source assertions. The Node checks exercise the typewriter in a mocked DOM and verify frontend contracts. Browser rendering and provider behavior are evaluated separately.

The matrix below maps feature requirements to tests and includes seven planned Tier 4 scenarios. It is a coverage plan.

## 2. Feature Inventory & Test Mapping Matrix

| # | Feature | Scope / Description | Tier 1 (Coverage) | Tier 2 (Boundary) | Tier 3 (Interaction) | Tier 4 (Scenario) | Total Tests |
|---|---------|---------------------|:-----------------:|:-----------------:|:--------------------:|:-----------------:|:-----------:|
| **F1** | Java Core Engine Stability & Rule Enforcement | 7-phase state machine, team sizing, democratic voting threshold (>=4 approvals), sudden death | T1-01 to T1-05 (5) | T2-01 to T2-05 (5) | T3-01, T3-04, T3-06, T3-07, T3-10, T3-12 | T4-01, T4-02, T4-03, T4-04 | 19 |
| **F2** | ModelGateway 429 Resilience & Jittered Backoff | Exponential backoff (2.5s-5.0s + jitter), Seat #1 failover route, deadline budgeting | T1-06 to T1-10 (5) | T2-06 to T2-10 (5) | T3-02, T3-08 | T4-07 | 13 |
| **F3** | Test Suite & Build Windows Compatibility | Git Bash compatibility, python interpreter resolution, UTF-8 javac, TCP RST prevention | T1-11 to T1-15 (5) | T2-11 to T2-15 (5) | T3-08 | T4-07 | 13 |
| **F4** | Human Assassin Speech in Assassination Phase | Human assassin enqueued in evilTalkQueue, Morgana discussion, strike execution | T1-16 to T1-20 (5) | T2-16 to T2-20 (5) | T3-03, T3-14 | T4-01, T4-03, T4-06 | 13 |
| **F5** | College Dorm Realism & Tabletop Slang Expansion | Authentic board game slang, ban of robotic AI phrases, 15-70 character speech limit | T1-21 to T1-25 (5) | T2-21 to T2-25 (5) | T3-02, T3-05, T3-07, T3-13 | T4-05 | 15 |
| **F6** | Dynamic Emotional Gradients & Decisive Stakes | R1 casual opening, R4/R5 match point stakes, Attempt 5 tension prompt injection | T1-26 to T1-30 (5) | T2-26 to T2-30 (5) | T3-06, T3-09, T3-13 | T4-04 | 14 |
| **F7** | Strategic Deception & Role Bluffing Mechanics | Merlin cover check & misdirection, Percival candidate probing, Loyal Servant fake claims | T1-31 to T1-35 (5) | T2-31 to T2-35 (5) | T3-05 | T4-01, T4-03 | 13 |
| **F8** | Strict Anti-Omniscience Preservation | Zero unrevealed role/faction leakage in /api/state, concealed secret votes, card anonymity | T1-36 to T1-40 (5) | T2-36 to T2-40 (5) | T3-05, T3-06, T3-09, T3-12, T3-14 | T4-01, T4-02, T4-03 | 16 |
| **F9** | Agent-as-Judge Automated Evaluation Suite | Oral naturalness (35%), Deception (35%), Anti-omniscience (30% Hard Gate), JSON/MD report | T1-41 to T1-45 (5) | T2-41 to T2-45 (5) | T3-09 | T4-05 | 13 |
| **F10** | Round Table Visual Speech Bubble Container | Classical parchment styled bubble (`.table-speech-bubble`), directional tails, `#self-speech-bubble` | T1-46 to T1-50 (5) | T2-46 to T2-50 (5) | T3-03, T3-10, T3-12 | T4-06, T4-07 | 14 |
| **F11** | Typewriter Streaming Engine with Natural Cadence | Fluid progressive rendering, token preservation (`#1`), punctuation pauses (140-360ms) | T1-51 to T1-55 (5) | T2-51 to T2-55 (5) | T3-01, T3-02, T3-04, T3-11 | T4-06, T4-07 | 15 |
| **F12** | Speech Bubble Lifecycle & Reading Hold Duration | Hold formula $T_{\text{hold}} = 1200 + 16N$ ms, smooth CSS fade-out, DOM cleanup, aura sync | T1-56 to T1-60 (5) | T2-56 to T2-60 (5) | T3-07, T3-10, T3-13 | T4-07 | 14 |
| **F13** | Auto-Advance Race Condition Elimination | Complete await of speech lifecycle, removal of 800ms blind wait, clean pause on human turn | T1-61 to T1-65 (5) | T2-61 to T2-65 (5) | T3-01, T3-04, T3-11 | T4-07 | 14 |
| **F14** | Fast-Forward Interaction & Accessibility | Click-to-complete typing, click-to-skip hold, `prefers-reduced-motion` bypass, ARIA status | T1-66 to T1-70 (5) | T2-66 to T2-70 (5) | T3-01, T3-11 | T4-07 | 14 |
| **Total**| **Planned 4-Tier Test Matrix** | **14 Core Engine, Network, Persona & Web Features** | **70 Tests** | **70 Tests** | **14 Tests** | **7 Tests** | **161 Tests** |

---

## 3. Test Architecture & Execution Framework

### 3.1 Test files

- `tests/e2e/e2e_harness.py` starts a local Java server and provides the HTTP client, mock gateway and scenario driver.
- `tests/e2e/test_tier1_features.py`, `test_tier2_boundaries.py` and `test_tier3_interactions.py` contain the feature, boundary and interaction checks.
- `tests/test_m3_adversarial.js` and `tests/test_m3_forensics.js` check the speech bubble and typewriter.
- `agent-tests/scripts/agent_judge.py` scores recorded dialogue. A hybrid run requires valid model scores to complete.

### 3.2 Run locally

From the repository root with Java 17, Python with pytest, and Node.js:

```bash
bash scripts/verify_all.sh
python -m pytest -q tests/e2e
node tests/test_m3_adversarial.js
node tests/test_m3_forensics.js
```

`verify_all.sh` runs 6,500 rule-bot simulations across the engine and stress suites, plus Java regressions and local HTTP integration tests. `scripts/audit_1000.sh` adds Tool Calling fuzz and protocol checks.

## 4. Planned Tier 4 Scenarios

The planned scenarios cover complete tabletop games from lobby draw to endgame review.

1. **T4-01: Good Victory via 3 Successful Quests with Failed Assassination**
   Good players successfully navigate rounds 1, 2, and 4 to secure 3 grail tokens. The game transitions to the `ASSASSINATE` phase. Morgana and the Assassin deliberate, but the Assassin targets Percival instead of Merlin. Good wins the game.
2. **T4-02: Evil Victory via 3 Failed Quests with Active Sabotage**
   Evil players (Morgana and Assassin) infiltrate quest teams and submit sabotage cards in rounds 1, 2, and 4. Evil accumulates 3 failed quests, instantly triggering Evil victory without an assassination phase.
3. **T4-03: Evil Victory via Successful Assassination of Merlin**
   Good players complete 3 quests, but Merlin's voting pattern reveals their identity. The Assassin identifies Merlin and executes the assassination, snatching victory for Evil.
4. **T4-04: High-Stakes 5th Nomination Round (Sudden Death Escalation)**
   A deadlocked round results in 4 consecutive team vote rejections. Attempt 5 triggers the sudden death tension prompt. The team is approved under pressure, avoiding instant Evil victory.
5. **T4-05: College Dorm Dialogue Consistency & Persona Persistence**
   A full 5-round match audits over 40 dialogue turns across all 6 seats, ensuring each seat maintains its distinct linguistic style and authentic slang without formal AI phrases. Evaluated by Agent-as-Judge with a passing score ($\ge 85$).
6. **T4-06: Human Player as Assassin with Strategic Morgana Deliberation**
   Human player draws the Assassin card. Good completes 3 quests, triggering assassination. Morgana advises the human assassin, who delivers a deliberation speech and strikes the chosen target.
7. **T4-07: Fast-Forward Stress Run with Complete High-Speed Gameplay**
   A complete match runs with high-speed automated fast-forwarding, validating that rapid skipping does not corrupt state or cause race conditions.
