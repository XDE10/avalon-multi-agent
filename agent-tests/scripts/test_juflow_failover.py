#!/usr/bin/env python3
"""Local-mock tests for DeepSeek OpenCode Go -> Juflow fallback and preflight Tool Calling."""
import json
import os
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / "runtime"
RUNTIME.mkdir(parents=True, exist_ok=True)
state = {"scenario": "", "primary": 0, "juflow": 0}

def forced_tool_name(body):
    """Name of the single tool the request forces; all five tools are always listed."""
    choice = body.get("tool_choice") or {}
    return choice.get("name") or choice.get("function", {}).get("name")


def tool_payload(path, body, team):
    name = forced_tool_name(body)
    arguments = {"team": team}
    if name == "review_team":
        arguments["reason"] = "依据公开讨论复核。"
    if path.endswith("/responses"):
        return {"status": "completed", "output": [{
            "type": "function_call", "status": "completed", "name": name,
            "arguments": json.dumps(arguments), "call_id": "call_mock"
        }], "usage": {"input_tokens": 15, "output_tokens": 4}}
    if path.endswith("/messages"):
        return {"stop_reason": "tool_use", "content": [{
            "type": "tool_use", "name": name, "input": arguments, "id": "tool_mock"
        }], "usage": {"input_tokens": 15, "output_tokens": 4}}
    return {"choices": [{
        "message": {"content": None, "tool_calls": [{
            "id": "call_mock", "type": "function",
            "function": {"name": name, "arguments": json.dumps(arguments)}
        }]}, "finish_reason": "tool_calls"
    }], "usage": {"prompt_tokens": 15, "completion_tokens": 4}}

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))))
        if self.path.startswith("/primary/"):
            state["primary"] += 1
        elif self.path.startswith("/juflow/"):
            state["juflow"] += 1

        if self.path.startswith("/primary/") and (
            state["scenario"] == "failover" or
            (state["scenario"] == "preflight_ds_429" and body.get("model") == "deepseek-v4.1-flash")
        ):
            status = 429
            payload = {"error": {"code": "rate_limit_exceeded", "type": "server_error",
                                 "message": "provider capacity rate limit"}}
        elif self.path.startswith("/juflow/") and "tools" in body and body.get("tool_choice") not in ("none", {"type": "none"}):
            status = 200
            payload = tool_payload(self.path, body, [1, 2] if state["scenario"].startswith("preflight") else [2, 3])
        elif self.path.startswith("/juflow/"):
            status = 200
            payload = {"choices": [{"message": {"content": "OK"}}],
                       "usage": {"prompt_tokens": 10, "completion_tokens": 2}}
        elif "tools" in body and body.get("tool_choice") not in ("none", {"type": "none"}):
            status = 200
            payload = tool_payload(self.path, body, [1, 2])
        elif self.path.endswith("/responses"):
            status = 200
            payload = {"status": "completed", "output_text": "OK", "usage": {"input_tokens": 10, "output_tokens": 2}}
        elif self.path.endswith("/messages"):
            status = 200
            payload = {"content": [{"type": "text", "text": "OK"}],
                       "usage": {"input_tokens": 10, "output_tokens": 2}}
        else:
            status = 200
            payload = {"choices": [{"message": {"content": "OK"}}],
                       "usage": {"prompt_tokens": 10, "completion_tokens": 2}}

        raw = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def log_message(self, *_):
        pass

class Server(ThreadingHTTPServer):
    daemon_threads = True

server = Server(("127.0.0.1", 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()

try:
    base = f"http://127.0.0.1:{server.server_port}"
    with tempfile.TemporaryDirectory(dir=str(RUNTIME), prefix="juflow_") as td:
        temp = Path(td)
        audit = temp / "failover.jsonl"
        env = os.environ.copy()
        for seat in range(1, 7):
            env.pop(f"AVALON_SEAT_{seat}_MODEL", None)
        env.update({
            "AVALON_PROVIDER": "opencode_go",
            "OPENCODE_GO_API_KEY": "mock-opencode-key",
            "OPENCODE_GO_CHAT_ENDPOINT": base + "/primary/chat/completions",
            "OPENCODE_GO_MESSAGES_ENDPOINT": base + "/primary/messages",
            "OPENCODE_GO_RESPONSES_ENDPOINT": base + "/primary/responses",
            "AVALON_DEEPSEEK_FALLBACK_ENABLED": "1",
            "JUFLOW_API_KEY": "mock-juflow-key",
            "JUFLOW_BASE_URL": base + "/juflow/v1",
            "JUFLOW_DEEPSEEK_MODEL": "DeepSeek-V4.1-flash",
            "JUFLOW_INPUT_USD_PER_MILLION": "0.10",
            "JUFLOW_OUTPUT_USD_PER_MILLION": "0.20",
            "AVALON_NATIVE_TOOL_CALLING": "1",
            "AVALON_ALLOW_TEST_ENDPOINT": "1",
            "AVALON_AUDIT_COST_STOP_USD": "2.00",
            "AVALON_AUDIT_PRIVATE_PROMPTS": "0",
            "AVALON_AUDIT_FILE": str(audit),
            "AVALON_AI_DECISION_TIMEOUT_SECONDS": "15",
            "AVALON_AI_TIMEOUT_SECONDS": "5",
            "AVALON_REAL_AUDIT_MAX_TOTAL_CALLS": "20",
        })
        state.update(scenario="failover", primary=0, juflow=0)
        result = subprocess.run(
            ["java", "-cp", str(ROOT / "bin"), "avalon.JuflowFallbackHarness"],
            cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=30
        )
        assert result.returncode == 0, (result.stdout, result.stderr)
        assert "SEAT2_FALLBACK_OK" in result.stdout and "SEAT6_FALLBACK_OK" in result.stdout, result.stdout
        assert state["primary"] == 1, state
        assert state["juflow"] == 2, state

        events = [json.loads(line) for line in audit.read_text(encoding="utf-8").splitlines() if line.strip()]
        calls = [e for e in events if e.get("kind") == "model_call"]
        seat2 = next(e for e in calls if e.get("seat") == 2)
        seat6 = next(e for e in calls if e.get("seat") == 6)
        assert seat2["outcome"] == "success" and seat2["fallback_used"] is True, seat2
        assert seat2["primary_failure_outcome"] == "http_429", seat2
        assert [a["provider"] for a in seat2["attempts"]] == ["opencode_go", "juflow"], seat2
        assert seat2["usage"]["usage_missing_attempts"] == 1, seat2
        assert seat6["outcome"] == "success" and seat6["fallback_used"] is True, seat6
        assert seat6["primary_circuit_open"] is True, seat6
        assert [a["provider"] for a in seat6["attempts"]] == ["juflow"], seat6
        assert all(a["native_tool_request"] is True for e in (seat2, seat6) for a in e["attempts"] if a["provider"] == "juflow")
        print("PASS DeepSeek primary 429 -> Juflow native Tool Calling; shared circuit moves seat 6 directly to Juflow")

        # Separate process: all six primary seats pass, and the preflight must
        # independently prove Juflow's native function-call response before games.
        preflight_audit = temp / "preflight.jsonl"
        assignments = temp / "effective_models.env"
        preflight_env = dict(env)
        preflight_env.update({
            "AVALON_AUDIT_FILE": str(preflight_audit),
            "AVALON_EFFECTIVE_MODELS_FILE": str(assignments),
        })
        state.update(scenario="preflight", primary=0, juflow=0)
        preflight = subprocess.run(
            ["java", "-cp", str(ROOT / "bin"), "avalon.GoPreflight"],
            cwd=str(ROOT), env=preflight_env, capture_output=True, text=True, timeout=40
        )
        assert preflight.returncode == 0, (preflight.stdout, preflight.stderr)
        assert "Juflow DeepSeek fallback" in preflight.stdout, preflight.stdout
        assert state["primary"] == 12, state
        assert state["juflow"] == 1, state
        mapping = dict(line.split("=", 1) for line in assignments.read_text(encoding="utf-8").splitlines())
        assert len(mapping) == 6, mapping
        assert mapping["AVALON_SEAT_2_MODEL"] == mapping["AVALON_SEAT_6_MODEL"] == "deepseek-v4.1-flash", mapping
        preflight_events = [json.loads(line) for line in preflight_audit.read_text(encoding="utf-8").splitlines() if line.strip()]
        tool_probes = [e for e in preflight_events if e.get("kind") == "model_call" and e.get("provider") == "juflow"]
        assert len(tool_probes) == 1 and tool_probes[0].get("requested_tool") == "propose_team", tool_probes
        assert tool_probes[0]["outcome"] == "success" and tool_probes[0]["usage_complete"] is True, tool_probes
        assert tool_probes[0]["attempts"][0]["native_tool_request"] is True, tool_probes
        print("PASS GoPreflight verifies Juflow native propose_team Tool Calling and usage before live-game admission")

        # Regression: if OpenCode Go DeepSeek is already returning 429 DURING
        # preflight, seats 2 and 6 must still be admitted through Juflow after
        # its native-tool probe. The configured default is warning-only cost
        # accounting; do not silently disable a user-enabled hard cost stop.
        recovery_audit = temp / "preflight_ds_429.jsonl"
        recovery_assignments = temp / "preflight_ds_429_models.env"
        recovery_env = dict(preflight_env)
        recovery_env["AVALON_AUDIT_COST_STOP_USD"] = "0"
        recovery_env["AVALON_AUDIT_FILE"] = str(recovery_audit)
        recovery_env["AVALON_EFFECTIVE_MODELS_FILE"] = str(recovery_assignments)
        state.update(scenario="preflight_ds_429", primary=0, juflow=0)
        recovery = subprocess.run(
            ["java", "-cp", str(ROOT / "bin"), "avalon.GoPreflight"],
            cwd=str(ROOT), env=recovery_env, capture_output=True, text=True, timeout=40
        )
        assert recovery.returncode == 0, (recovery.stdout, recovery.stderr)
        assert "PREFLIGHT_PASS" in recovery.stdout, recovery.stdout
        assert state["primary"] == 9 and state["juflow"] == 4, state
        assignments2 = dict(line.split("=", 1) for line in recovery_assignments.read_text(encoding="utf-8").splitlines())
        assert assignments2["AVALON_SEAT_2_MODEL"] == assignments2["AVALON_SEAT_6_MODEL"] == "deepseek-v4.1-flash", assignments2
        recovery_events = [json.loads(line) for line in recovery_audit.read_text(encoding="utf-8").splitlines() if line.strip()]
        calls2 = [e for e in recovery_events if e.get("kind") == "model_call"]
        seat2 = next(e for e in calls2 if e.get("seat") == 2 and e.get("requested_tool") is None)
        seat6 = next(e for e in calls2 if e.get("seat") == 6)
        assert seat2["primary_failure_outcome"] == "http_429" and seat2["outcome"] == "success", seat2
        assert [a["provider"] for a in seat2["attempts"]] == ["opencode_go", "juflow"], seat2
        assert seat6["outcome"] == "success" and seat6["primary_circuit_open"] is True, seat6
        assert [a["provider"] for a in seat6["attempts"]] == ["juflow"], seat6
        assert sum(e.get("requested_tool") == "propose_team" and e.get("provider") == "juflow" for e in calls2) == 2, calls2
        print("PASS preflight recovers from DeepSeek 429 using Juflow, preserves audit and runs native tool probe")
finally:
    server.shutdown()
    server.server_close()
