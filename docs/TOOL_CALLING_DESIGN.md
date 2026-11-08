# R14 Native Tool Calling · Implementation and verification

## Goal
Use **real provider function/tool-call protocols** rather than asking the LLM to type an arbitrary JSON object. All six independent model seats, including the autonomous stand-in for seat #1, can submit actions to the centralized authoritative Java Avalon engine. The visible Web game keeps seat #1 human-controlled.

## Architecture

```text
Game phase / seat authority
       |
   BotAgent / SeatOneModel (only scheduled actor)
       |
   ModelGateway.completeToolValid(toolName, original validator)
       |
   GameToolCalling.attach (fixed five-tool registry + JSON Schema + forced tool_choice of one)
       |
   OpenCode Go (OpenAI Responses / Chat Completions / Anthropic Messages)
       |
   GameToolCalling.extract (exactly one matching native call)
       |
   Strict typed argument validation + pre-existing phase-specific Java validator
       |
   Game.java alone mutates state and records public events
       |
   Next event / state feedback to the Agent
```

This is **one action tool call per decision**. Read-only public evidence is already supplied by the existing ledger; the model receives its legal context before deciding. There is no unrestricted shell, file, URL, browser, arbitrary SQL, or role database tool. Tool calls are **proposals**: even a well-formed function call cannot bypass phase checks.

## Registered tools

| Native function | JSON arguments | Authorized caller |
| --- | --- | --- |
| `propose_team` | `{"team":[1,2]}` | Current leader at initial proposal |
| `review_team` | `{"team":[1,2],"reason":"..."}` | Current leader after debate |
| `cast_vote` | `{"approve":true}` | Current voting seat |
| `submit_quest` | `{"fail":false}` | Authorized quest participant; good always succeeds |
| `assassinate` | `{"target":3}` | Current assassin in assassination stage |

Every action request lists all five tools in this fixed order, so the serialized tool block is byte-identical across phases. `tool_choice` forces the single tool permitted for the current action, and the extractor rejects any other name.

`propose_team`, `review_team`, `cast_vote` and `submit_quest` also accept an optional `private_note` string (≤240 chars). It is the agent's own scratchpad: never shown publicly, and fed back only into that agent's later prompts so it keeps a consistent position. `review_team.reason` is shown publicly in the timeline as the leader's explanation.

The generic parser enforces shape and member ranges. The original `BotAgent`, `SeatOneModel` and `Game` validators further restrict team size, unique seats, eligible assassin targets, phase, and role knowledge. Unknown fields and wrong tool names are rejected. Multiple calls in one response are never executed. A malformed attempt is rejected and can be retried inside the existing monotonic deadline. The executor never executes a model tool call immediately; it returns a validated value to the scheduled game phase.

## Provider mapping

- OpenAI Chat Completions: `tools:[{type:"function",function:{name,description,parameters}}]`, tool-choice is a named function; parse `choices[0].message.tool_calls`.
- OpenAI Responses: `tools:[{type:"function",name,description,parameters,strict:false}]`, tool-choice is a named function; parse `output[].type=="function_call"`.
- Anthropic Messages: `tools:[{name,description,input_schema}]`, tool-choice is a named tool; parse `content[].type=="tool_use"`.

No raw chain-of-thought or secret role tables are requested as a tool response.

## Prompt layout and prompt caching

Requests are ordered from most to least stable so provider prefix caches keep matching:

| Layer | Content | Changes |
| --- | --- | --- |
| L1 | `AvalonRules.STABLE_PREFIX`: rules, roles, flow, information boundaries, speech and action format (~1,900 chars) | never |
| L2 | seat and persona (`RoommateProfiles.corePrompt`) | never for a seat |
| L3 | secret role, lawful private intel, role play style | once per game |
| L4 | public transcript, append-only, ended by `【公开对局记录·结束】` | grows at the end only |
| L5 | Java fact ledger, current situation, own recent speech, own private notes, task | every request |

- L1–L3 form the system prompt. It is identical for a seat's speech and every action in one game; nothing turn-specific goes there.
- Chat Completions sends one system message. Responses uses `instructions`. Anthropic Messages sends L1 and L2+L3 as two system blocks and L4 as a separate user block, each with an `ephemeral` cache breakpoint (`AVALON_ANTHROPIC_CACHE_CONTROL=0` disables them).
- `x-opencode-session` is stable per seat for the whole process, so one seat's requests route consistently across games.
- Request JSON fields are inserted in a fixed order (model, tools, system, messages, limits).
- After a timeout, a retry drops only the oldest transcript lines; L5 is kept verbatim.

## Agent reasoning

Java does not hand the models suspicion scores, trust lists or "Merlin-likeness" numbers. Each agent gets the full public record plus its own lawful knowledge and reasons for itself. `AgentBeliefState` still exists, but only drives the offline rule-bot fallback.

## Output budgets

Reasoning models (DeepSeek, GLM-5.3 non-flash) spend completion tokens on hidden reasoning first. In the ten-game run, a 640-token cap ended many calls with `finish_reason=length` and no tool call. Now:

- Tool calls on these models get at least `AVALON_REASONING_MIN_OUTPUT_TOKENS` (default 2048); speech gets 3/4 of that. Other OpenCode Go models get at least 768 tokens for tool calls.
- `length` / `max_tokens` / Responses `incomplete` produce outcome `output_truncated`. The gateway retries on the **same** provider with double the budget (cap 8192). This outcome does not open the DeepSeek→Juflow circuit, because it is a request-size problem, not a provider outage.
- The shared DeepSeek circuit closes again after `AVALON_PROVIDER_CIRCUIT_COOLDOWN_SECONDS` (default 180).

## Rollout and fallback

Actions are native-tool only. There is no plain-text JSON fallback, and `AVALON_NATIVE_TOOL_CALLING=0` no longer disables native calls. A failed tool call is retried inside the action deadline; seats #2/#6 may move to the Juflow DeepSeek route; on the Anthropic route a protocol failure may switch to Chat Completions. If all of that fails, the agent's rule-bot fallback acts and the audit records `agent_fallback`. HTTP 401/403 are never retried.

## Offline tests

```bash
cd /d/Avalon/avalon-multi-agent
bash agent-tests/scripts/build.sh
bash game/scripts/build.sh
java -cp agent-tests/bin avalon.ToolCallingTests
java -cp game/bin avalon.ToolCallingTests
(cd agent-tests && python3 scripts/test_native_tool_http.py)
bash scripts/verify_all.sh
```

The dedicated protocol tests assert forced tool choice, correct JSON Schemas, extraction across all three provider APIs, unknown/extra fields, wrong names, duplicate or malformed tool calls, and HTTP 403. Full offline Mock Avalon games still run in CI.

## Live smoke test (uses paid API)

Rotate any exposed API key before starting. Never paste it into GitHub, a prompt, code or logs.

```bash
cd /d/Avalon/avalon-multi-agent
bash scripts/setup_env.sh
# Edit the repository-root .env and set OPENCODE_GO_API_KEY to your NEW rotated key.
# Keep AVALON_NATIVE_TOOL_CALLING=1 and AVALON_REAL_GAMES=1 for the first smoke test.
cd agent-tests
bash scripts/run_10_real_games.sh
```

Both the Web launcher and this live runner automatically load the repository-root `.env`. The real `.env` is ignored by Git; only `.env.example` is committed.

The runner asks for the API key through non-echoing input if no environment variable exists. Start with **one** real game and inspect the local `reports/` outcome and physical request audit; only then authorize ten games. Never classify an offline Mock test as a real paid API validation.

## Known boundaries

- Java 17 unit / local HTTP / game simulator tests do not establish that every external model currently supports function calling at the OpenCode Go proxy; that requires real provider tests.
- A zero-bug guarantee cannot be established by finite testing. The deployment should not be called fully verified until the user runs a paid smoke test and a manual browser roundtrip.
- For simple game decisions the native call is the terminal structured action; there is no second model inference after tool execution. The following game turn supplies the state feedback.
