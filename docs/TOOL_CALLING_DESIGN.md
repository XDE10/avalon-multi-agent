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
   GameToolCalling.attach (exactly one allowed tool + JSON Schema + forced tool choice)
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

The generic parser enforces shape and member ranges. The original `BotAgent`, `SeatOneModel` and `Game` validators further restrict team size, unique seats, eligible assassin targets, phase, and role knowledge. Unknown fields and wrong tool names are rejected. Multiple calls in one response are never executed. A malformed attempt is rejected and can be retried inside the existing monotonic deadline. The executor never executes a model tool call immediately; it returns a validated value to the scheduled game phase.

## Provider mapping

- OpenAI Chat Completions: `tools:[{type:"function",function:{name,description,parameters}}]`, tool-choice is a named function; parse `choices[0].message.tool_calls`.
- OpenAI Responses: `tools:[{type:"function",name,description,parameters,strict:false}]`, tool-choice is a named function; parse `output[].type=="function_call"`.
- Anthropic Messages: `tools:[{name,description,input_schema}]`, tool-choice is a named tool; parse `content[].type=="tool_use"`.

No raw chain-of-thought or secret role tables are requested as a tool response.

## Rollout and fallback

`AVALON_NATIVE_TOOL_CALLING=auto` (default) enables native protocols only for an official `opencode.ai` Go endpoint. Local mock gateways continue using the original JSON adapter unless forced. Set `AVALON_NATIVE_TOOL_CALLING=1` to force native mode against local test servers, or `=0` to disable it and use the existing structured JSON protocol. Non-Go providers can opt in explicitly.

If the provider explicitly rejects native-tool payloads with HTTP 400, the gateway may make **one bounded protocol fallback** to the prior JSON mode. It still requires the original per-action validators; the audit marks `native_tool_request` on each physical attempt and `native_to_legacy_protocol_fallback` for the logical decision. HTTP 401/403 are never retried or downgraded. Model errors and quota rules retain the R12.1 deadline / retry / cost usage accounting.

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
