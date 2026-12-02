#!/usr/bin/env python3
"""Native-only provider HTTP contract tests; localhost only, no paid calls."""
import http.server
import json
import os
from pathlib import Path
import subprocess
import threading

ROOT = Path(__file__).resolve().parents[1]
MODELS = [("gpt-6-luna", "responses"), ("glm-5.3-flash", "chat"),
          ("glm-5.3", "chat"), ("minimax-m3", "messages")]


class Handler(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        size = int(self.headers.get("Content-Length", "0"))
        request = json.loads(self.rfile.read(size).decode("utf-8"))
        family = self.path.strip("/")
        assert family in ("responses", "chat", "messages"), family
        scenario = self.server.scenario

        # Every action request must be a forced native tool call. A plain-text
        # response is never accepted as a compatibility fallback.
        # The fixed five-tool registry is always sent in the same order (prompt-cache
        # friendly); tool_choice alone forces the single permitted tool.
        assert "tools" in request and len(request["tools"]) == 5, request
        assert "tool_choice" in request, request
        names = [t.get("name") or t.get("function", {}).get("name") for t in request["tools"]]
        assert names == ["propose_team", "review_team", "cast_vote", "submit_quest", "assassinate"], names
        tool = request["tools"][names.index("cast_vote")]
        choice = request["tool_choice"]
        if family == "responses":
            assert tool["type"] == "function" and tool["name"] == "cast_vote"
            assert choice == {"type": "function", "name": "cast_vote"}
            assert request.get("parallel_tool_calls") is False
        elif family == "messages":
            assert tool["name"] == "cast_vote" and "input_schema" in tool
            assert choice == {"type": "tool", "name": "cast_vote", "disable_parallel_tool_use": True}
        else:
            assert tool["function"]["name"] == "cast_vote"
            assert choice == {"type": "function", "function": {"name": "cast_vote"}}
            assert request.get("parallel_tool_calls") is False

        schema = (tool["function"].get("parameters") if family == "chat"
                  else tool.get("input_schema", tool.get("parameters")))
        assert schema["additionalProperties"] is False
        assert schema["properties"]["approve"]["type"] == "boolean"

        if scenario == "unsupported_native":
            status = 400
            response = {"error": {"code": "unsupported_tool_call", "type": "invalid_request"}}
        elif scenario == "forbidden":
            status = 403
            response = {"error": {"code": "permission_denied", "type": "authentication_error"}}
        else:
            status = 200
            name = "other_tool" if scenario == "wrong_name" else "cast_vote"
            arguments = {"approve": "true"} if scenario == "bad_type" else {"approve": True}
            if family == "responses":
                call = {"type": "function_call", "status": "completed",
                        "name": name, "arguments": json.dumps(arguments), "call_id": "call_one"}
                response = {"status": "completed",
                            "output": [call, dict(call)] if scenario == "multiple" else [call]}
                if scenario == "incomplete_response":
                    response["status"] = "incomplete"
                if scenario == "incomplete_call":
                    response["output"][0]["status"] = "incomplete"
            elif family == "messages":
                call = {"type": "tool_use", "name": name, "input": arguments, "id": "tool_one"}
                response = {"stop_reason": "tool_use",
                            "content": [call, dict(call)] if scenario == "multiple" else [call]}
                if scenario == "anthropic_tool_protocol_fallback":
                    response["stop_reason"] = "end_turn"
            else:
                call = {"type": "function", "function": {"name": name, "arguments": json.dumps(arguments)}}
                response = {"choices": [{"message": {
                    "tool_calls": [call, dict(call)] if scenario == "multiple" else [call]
                }, "finish_reason": "tool_calls"}]}
                if scenario == "bad_finish_reason":
                    response["choices"][0]["finish_reason"] = "stop"
                if scenario == "missing_finish_reason":
                    response["choices"][0].pop("finish_reason")
            response["usage"] = {"input_tokens": 10, "output_tokens": 5}

        body = json.dumps(response).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        self.server.seen += 1

    def log_message(self, *_args):
        pass


def run_test():
    (ROOT / "runtime").mkdir(exist_ok=True)
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    server.daemon_threads = True
    server.seen = 0
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    base = "http://127.0.0.1:%d" % server.server_port
    env = os.environ.copy()
    env.update({
        "AVALON_PROVIDER": "opencode_go",
        "OPENCODE_GO_API_KEY": "LOCAL_TEST_ONLY_NOT_A_REAL_KEY",
        "AVALON_DEEPSEEK_FALLBACK_ENABLED": "0",
        "JUFLOW_API_KEY": "",
        # Even an obsolete explicit opt-out must not disable native action calls.
        "AVALON_NATIVE_TOOL_CALLING": "0",
        "OPENCODE_GO_CHAT_ENDPOINT": base + "/chat",
        "OPENCODE_GO_RESPONSES_ENDPOINT": base + "/responses",
        "OPENCODE_GO_MESSAGES_ENDPOINT": base + "/messages",
        "AVALON_AUDIT_PRIVATE_PROMPTS": "0",
        "AVALON_AI_TIMEOUT_SECONDS": "5",
    })
    verified = 0
    scenarios = [
        "success", "wrong_name", "bad_type", "multiple", "forbidden",
        "unsupported_native", "bad_finish_reason", "missing_finish_reason",
        "anthropic_tool_protocol_fallback", "incomplete_response", "incomplete_call"
    ]
    try:
        for model, family in MODELS:
            for scenario in scenarios:
                # Provider-specific terminal-state scenarios are meaningful only
                # on their corresponding protocol; other models still get the
                # generic invalid-tool coverage above.
                if scenario == "bad_finish_reason" and family != "chat":
                    continue
                if scenario == "missing_finish_reason" and family != "chat":
                    continue
                if scenario == "anthropic_tool_protocol_fallback" and family != "messages":
                    continue
                if scenario in ("incomplete_response", "incomplete_call") and family != "responses":
                    continue
                server.scenario = scenario
                expected = scenario in ("success", "anthropic_tool_protocol_fallback")
                result = subprocess.run(
                    ["java", "-cp", str(ROOT / "bin"), "avalon.NativeToolHttpProbe",
                     model, "cast_vote", str(expected).lower()],
                    env=env, cwd=ROOT, capture_output=True, text=True, timeout=18, check=False
                )
                if result.returncode:
                    raise AssertionError("%s %s exit=%s\nstdout=%s\nstderr=%s"
                        % (model, scenario, result.returncode, result.stdout, result.stderr))
                assert "HTTP_TOOL_PROBE_PASS" in result.stdout, result.stdout
                verified += 1
        print("NATIVE_TOOL_HTTP_PASS scenarios=%d total_local_http_requests=%d"
              % (verified, server.seen))
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=2)


if __name__ == "__main__":
    run_test()
