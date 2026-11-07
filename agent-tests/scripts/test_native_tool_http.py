#!/usr/bin/env python3
"""Real HTTP serialization/response regression with localhost only; no paid calls.

Run from agent-tests: python3 scripts/test_native_tool_http.py
"""
import http.server
import json
import os
from pathlib import Path
import subprocess
import threading

ROOT = Path(__file__).resolve().parents[1]
MODELS = [("gpt-6-luna", "responses"), ("glm-5.3-flash", "chat"),
          ("minimax-m3", "messages")]


class Handler(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        size = int(self.headers.get("Content-Length", "0"))
        request = json.loads(self.rfile.read(size).decode("utf-8"))
        family = self.path.strip("/")
        assert family in ("responses", "chat", "messages"), family
        scenario = self.server.scenario
        if scenario in ("unsupported_native", "legacy_extra_field", "legacy_bad_type") and "tools" not in request:
            legacy_payload = ('{"approve":true,"admin":true}' if scenario == "legacy_extra_field"
                else '{"approve":"true"}' if scenario == "legacy_bad_type" else '{"approve":true}')
            legacy = ({"output_text": legacy_payload} if family == "responses"
                else {"content": [{"type": "text", "text": legacy_payload}]} if family == "messages"
                else {"choices": [{"message": {"content": legacy_payload}}]})
            body = json.dumps(legacy).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            self.server.seen += 1
            return
        assert "tools" in request and len(request["tools"]) == 1, request
        assert "tool_choice" in request, request
        tool = request["tools"][0]
        choice = request["tool_choice"]
        if family == "responses":
            assert tool["type"] == "function" and tool["name"] == "cast_vote"
            assert choice == {"type": "function", "name": "cast_vote"}
        elif family == "messages":
            assert tool["name"] == "cast_vote" and "input_schema" in tool
            assert choice == {"type": "tool", "name": "cast_vote"}
        else:
            assert tool["function"]["name"] == "cast_vote"
            assert choice == {"type": "function", "function": {"name": "cast_vote"}}
        schema = (tool["function"].get("parameters") if family == "chat"
                  else tool.get("input_schema", tool.get("parameters")))
        assert schema["additionalProperties"] is False
        assert schema["properties"]["approve"]["type"] == "boolean"
        name = "other_tool" if scenario == "wrong_name" else "cast_vote"
        arguments = '{"approve":"true"}' if scenario == "bad_type" else '{"approve":true}'
        if family == "responses":
            call = {"type": "function_call", "name": name,
                    "arguments": arguments, "call_id": "call_one"}
            response = {"output": [call, call] if scenario == "multiple" else [call]}
        elif family == "messages":
            call = {"type": "tool_use", "name": name,
                    "input": json.loads(arguments), "id": "tool_one"}
            response = {"content": [call, call] if scenario == "multiple" else [call]}
        else:
            call = {"type": "function", "function": {"name": name, "arguments": arguments}}
            response = {"choices": [{"message":
                {"tool_calls": [call, call] if scenario == "multiple" else [call]}}]}
        response["usage"] = {"input_tokens": 10, "output_tokens": 5}
        status = 403 if scenario == "forbidden" else (400 if scenario in ("unsupported_native","legacy_extra_field","legacy_bad_type") else 200)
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
        "AVALON_NATIVE_TOOL_CALLING": "1",
        "OPENCODE_GO_CHAT_ENDPOINT": base + "/chat",
        "OPENCODE_GO_RESPONSES_ENDPOINT": base + "/responses",
        "OPENCODE_GO_MESSAGES_ENDPOINT": base + "/messages",
        "AVALON_AUDIT_PRIVATE_PROMPTS": "0",
        "AVALON_AI_TIMEOUT_SECONDS": "5",
    })
    verified = 0
    try:
        for model, _family in MODELS:
            for scenario in ("success", "wrong_name", "bad_type", "multiple", "forbidden",
                             ("unsupported_native", "legacy_extra_field", "legacy_bad_type")):
                server.scenario = scenario
                result = subprocess.run(["java", "-cp", str(ROOT / "bin"),
                    "avalon.NativeToolHttpProbe", model, "cast_vote",
                    str(scenario in ("success", "unsupported_native")).lower()], env=env, cwd=ROOT,
                    capture_output=True, text=True, timeout=18, check=False)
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
