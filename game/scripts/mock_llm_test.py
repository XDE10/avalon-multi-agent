#!/usr/bin/env python3
"""Verify that game agents adopt native actions and reject malformed arguments locally."""
import json
import os
from pathlib import Path
import subprocess
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = Path(__file__).resolve().parents[1]
VALID = {
    "propose_team": {"team": [2, 6]},
    "cast_vote": {"approve": False},
    "submit_quest": {"fail": True},
    "assassinate": {"target": 4},
}
INVALID = {
    "propose_team": {"team": [9, 9]},
    "cast_vote": {"approve": "yes"},
    "submit_quest": {"fail": "yes"},
    "assassinate": {"target": 99},
}


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        tool = request["tool_choice"]["function"]["name"]
        assert self.headers["Authorization"] == "Bearer local-glm-test"
        assert "roleBySeat" not in request["messages"][0]["content"]
        arguments = INVALID if self.path == "/invalid" else VALID
        self.server.received.append(tool)
        message = {
            "tool_calls": [{
                "id": "local-call",
                "type": "function",
                "function": {"name": tool, "arguments": json.dumps(arguments[tool])},
            }]
        }
        result = {"choices": [{"finish_reason": "tool_calls", "message": message}],
                  "usage": {"prompt_tokens": 100, "completion_tokens": 20}}
        body = json.dumps(result).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_args):
        pass


def main():
    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        server.received = []
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        env = {**os.environ, "AVALON_PROVIDER": "glm", "GLM_API_KEY": "local-glm-test",
               "AVALON_AUDIT_COST_STOP_USD": "0", "AVALON_AUDIT_FILE": "",
               "AVALON_DEEPSEEK_FALLBACK_ENABLED": "0", "JUFLOW_API_KEY": "",
               "AVALON_REAL_AUDIT_MAX_TOTAL_CALLS": "64"}
        try:
            for mode in ("valid", "invalid"):
                env["GLM_ENDPOINT"] = f"http://127.0.0.1:{server.server_port}/{mode}"
                server.received.clear()
                subprocess.run(
                    ["java", "-cp", str(ROOT / "bin"), "avalon.LLMDecisionTests", mode],
                    cwd=ROOT, env=env, check=True, timeout=30,
                )
                assert set(server.received) == set(VALID), server.received
                if mode == "valid":
                    assert len(server.received) == len(VALID), server.received
        finally:
            server.shutdown()
            thread.join()


if __name__ == "__main__":
    main()
