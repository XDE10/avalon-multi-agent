#!/usr/bin/env python3
"""Preflight must probe remaining seats after unknown usage, retain safe 429 diagnostics,
and refuse a billable live run when any successful probe omits usage. Local mock only.
"""
import json
import os
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from analyze_10_games import analyze

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / "runtime"
RUNTIME.mkdir(parents=True, exist_ok=True)
state = {"scenario": "", "requests": 0}

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        state["requests"] += 1
        index = state["requests"]
        request = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))))
        scenario = state["scenario"]
        headers = {}

        if scenario == "first_429" and index == 1:
            status = 429
            payload = {
                "error": {
                    "code": "rate_limit_exceeded",
                    "type": "server_error",
                    "message": "Requests per minute limit reached"
                }
            }
            headers = {
                "Retry-After": "17",
                "x-ratelimit-remaining-requests": "0",
                "x-ratelimit-remaining-tokens": "1024",
                "x-request-id": "mock-request-429"
            }
        elif scenario == "candidate_400_then_success" and index == 1:
            status = 400
            payload = {"error": {"code": "unsupported_model", "type": "invalid_request"}}
        else:
            status = 200
            if "tools" in request and request.get("tool_choice") not in ("none", {"type": "none"}):
                choice = request.get("tool_choice") or {}
                name = choice.get("name") or choice.get("function", {}).get("name")
                args = {"team": [1, 2]}
                if name == "review_team":
                    args["reason"] = "依据公开讨论复核。"
                if self.path.endswith("/responses"):
                    payload = {"status": "completed", "output": [{
                        "type": "function_call", "status": "completed", "name": name,
                        "arguments": json.dumps(args), "call_id": "preflight-tool"
                    }]}
                elif self.path.endswith("/messages"):
                    payload = {"stop_reason": "tool_use", "content": [{
                        "type": "tool_use", "name": name, "input": args, "id": "preflight-tool"
                    }]}
                else:
                    call = {"type": "function", "function": {
                        "name": name, "arguments": json.dumps(args)
                    }}
                    payload = {"choices": [{"finish_reason": "tool_calls",
                                            "message": {"tool_calls": [call]}}]}
            else:
                if self.path.endswith("/responses"):
                    payload = {"status": "completed", "output_text": "OK"}
                elif self.path.endswith("/messages"):
                    payload = {"stop_reason": "end_turn", "content": [{"type": "text", "text": "OK"}]}
                else:
                    payload = {"choices": [{"finish_reason": "stop", "message": {"content": "OK"}}]}
            # Seat 3's text probe intentionally succeeds without usage in this scenario.
            if not (scenario == "missing_usage" and index == 5):
                payload["usage"] = {"input_tokens": 10, "output_tokens": 2}

        raw = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        for name, value in headers.items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(raw)

    def log_message(self, *_):
        pass
class Server(ThreadingHTTPServer):
    daemon_threads = True

server = Server(("127.0.0.1", 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()

try:
    for scenario in ("first_429", "missing_usage", "candidate_400_then_success"):
        with tempfile.TemporaryDirectory(dir=str(RUNTIME)) as temp:
            state.update(scenario=scenario, requests=0)
            base = f"http://127.0.0.1:{server.server_port}"
            audit = Path(temp) / "events.jsonl"
            assignments = Path(temp) / "effective_models.env"
            env = os.environ.copy()
            for seat in range(1, 7):
                env.pop(f"AVALON_SEAT_{seat}_MODEL", None)
            env.update({
                "AVALON_PROVIDER": "opencode_go",
                "OPENCODE_GO_API_KEY": "local-mock-key",
                "AVALON_DEEPSEEK_FALLBACK_ENABLED": "0",
                "JUFLOW_API_KEY": "",
                "OPENCODE_GO_CHAT_ENDPOINT": base + "/chat/completions",
                "OPENCODE_GO_MESSAGES_ENDPOINT": base + "/messages",
                "OPENCODE_GO_RESPONSES_ENDPOINT": base + "/responses",
                "AVALON_ALLOW_TEST_ENDPOINT": "1",
                "AVALON_AUDIT_FILE": str(audit),
                "AVALON_EFFECTIVE_MODELS_FILE": str(assignments),
                "AVALON_AUDIT_PRIVATE_PROMPTS": "0",
                "AVALON_AUDIT_COST_STOP_USD": "2.00",
                "AVALON_ALLOW_PAID_MODEL_FALLBACK": "1",
                "AVALON_AI_TIMEOUT_SECONDS": "5",
            })
            proc = subprocess.run(
                ["java", "-Dfile.encoding=UTF-8", "-cp", str(ROOT / "bin"), "avalon.GoPreflight"],
                cwd=str(ROOT), env=env, capture_output=True, text=True, timeout=30
            )
            assert proc.returncode == 3, (scenario, proc.returncode, proc.stdout, proc.stderr)
            events = [json.loads(line) for line in audit.read_text(encoding="utf-8").splitlines()]
            calls = [event for event in events if event.get("kind") == "model_call"]
            expected_calls = 13 if scenario == "candidate_400_then_success" else 11
            assert len(calls) == expected_calls, (scenario, len(calls), proc.stdout, proc.stderr)
            assert {event.get("seat") for event in calls} == set(range(1, 7)), calls
            assert state["requests"] == expected_calls, (scenario, state["requests"])

            if scenario == "first_429":
                seat1 = next(event for event in calls if event["seat"] == 1)
                attempt = seat1["attempts"][0]
                assert seat1["outcome"] == "http_429", seat1
                assert attempt["error_code"] == "rate_limit_exceeded", attempt
                assert attempt["error_type"] == "server_error", attempt
                assert attempt["provider_error_classification"] == "rate_limit_rpm", attempt
                diagnostics = attempt["response_diagnostics"]
                assert diagnostics["retry-after"] == "17", diagnostics
                assert diagnostics["x-ratelimit-remaining-requests"] == "0", diagnostics
                assert diagnostics["x-ratelimit-remaining-tokens"] == "1024", diagnostics
                assert sum(event["outcome"] == "success" for event in calls) == 10, calls
                summary, report = analyze(audit)
                assert summary["preflight_usage_unknown_attempts"] == 1, summary
                assert summary["preflight_nominal_estimated_usd"] > 0, summary
                assert summary["nominal_cost_is_lower_bound"] is True, summary
                assert "rate_limit_rpm" in report, report
                print("PASS preflight continues all seats after unknown-usage 429; captures safe rate-limit diagnostics and accounts for preflight usage")
            elif scenario == "candidate_400_then_success":
                seat1 = [event for event in calls if event["seat"] == 1]
                assert [event["model"] for event in seat1] == ["gpt-6-luna", "gpt-5.4-nano", "gpt-5.4-nano"], seat1
                assert [event["outcome"] for event in seat1] == ["http_400", "success", "success"], seat1
                assert proc.returncode == 3, (proc.returncode, proc.stdout, proc.stderr)
                assert not assignments.exists(), "unsafe partial assignments must not be persisted"
                summary, report = analyze(audit)
                assert summary["preflight_usage_unknown_attempts"] == 1, summary
                assert summary["preflight_cost_safe"] is False, summary
                assert "unknown usage" in proc.stderr.lower(), proc.stderr
                print("PASS preflight refuses live-game launch after unknown-usage failed candidate, even when paid/free alternate succeeds")
            else:
                seat3 = next(event for event in calls if event["seat"] == 3)
                assert seat3["outcome"] == "success" and seat3["usage_complete"] is False, seat3
                assert "usage_unknown_after_success" in proc.stderr, proc.stderr
                assert sum(event["outcome"] == "success" for event in calls) == 11, calls
                summary, report = analyze(audit)
                assert summary["preflight_usage_unknown_attempts"] == 1, summary
                assert summary["nominal_cost_is_lower_bound"] is True, summary
                assert "用量未知 HTTP：1 次" in report, report
                print("PASS preflight continues remaining seats but rejects billable run when a successful response omits usage")
finally:
    server.shutdown()
    server.server_close()
