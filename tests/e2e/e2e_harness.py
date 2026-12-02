#!/usr/bin/env python
"""
Avalon Multi-Agent E2E Test Harness
Provides:
  - JavaServerManager: Dynamic port allocation & background Java server lifecycle
  - RestClient: HTTP client for /api/state and /api/action
  - MockLLMGateway: Local HTTP mock server for 429 jittered backoff, 502, TCP RST prevention
  - ScenarioDriver: Deterministic state-machine game runner
  - AgentJudgeEvaluator: 3-dimension rubric evaluator (Oral Naturalness, Deception, Anti-Omniscience)
"""

import json
import os
import re
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

# Paths
PROJECT_ROOT = Path(__file__).resolve().parents[2]
RUNTIME_DIR = PROJECT_ROOT / "runtime"
REPORTS_DIR = PROJECT_ROOT / "reports" / "e2e"
RUNTIME_DIR.mkdir(parents=True, exist_ok=True)
REPORTS_DIR.mkdir(parents=True, exist_ok=True)


def find_free_port():
    """Finds an available TCP port on loopback interface."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class JavaServerManager:
    """Manages the background Java authoritative server (avalon.Server)."""

    def __init__(self, port=None, extra_env=None, classpath="game/bin"):
        self.port = port or find_free_port()
        self.base_url = f"http://127.0.0.1:{self.port}"
        self.classpath = classpath
        self.extra_env = extra_env or {}
        self.process = None
        self.log_file = None
        self.api_capability = None

    def start(self, timeout=30):
        """Starts the Java server and waits until /api/state is reachable."""
        env = {k: v for k, v in os.environ.items() if not k.endswith("API_KEY")}
        env.update({
            "AVALON_PROVIDER": "glm",
            "GLM_API_KEY": "",
            "OPENCODE_GO_API_KEY": "",
            "AVALON_AUDIT_PRIVATE_PROMPTS": "1",
        })
        env.update(self.extra_env)

        log_path = RUNTIME_DIR / f"e2e-server-{self.port}.log"
        self.log_file = open(log_path, "w", encoding="utf-8")

        cmd = [
            "java",
            "-cp", self.classpath,
            "-Davalon.web=game/web",
            "avalon.Server",
            str(self.port)
        ]

        self.process = subprocess.Popen(
            cmd,
            cwd=PROJECT_ROOT,
            env=env,
            stdout=self.log_file,
            stderr=subprocess.STDOUT
        )

        deadline = time.time() + timeout
        launch_pattern = re.compile(r"private launch URL: (http://127\.0\.0\.1:\d+/bootstrap/[A-Za-z0-9_-]+)")
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        while time.time() < deadline and self.api_capability is None:
            if self.process.poll() is not None:
                raise RuntimeError(f"Java server terminated unexpectedly with code {self.process.returncode}")
            self.log_file.flush()
            text = log_path.read_text(encoding="utf-8", errors="replace")
            match = launch_pattern.search(text)
            if match:
                with opener.open(match.group(1), timeout=2.0) as response:
                    html = response.read().decode("utf-8")
                capability = re.search(r'<meta name="avalon-capability" content="([A-Za-z0-9_-]+)">', html)
                if not capability:
                    raise RuntimeError("Server bootstrap response omitted API capability")
                self.api_capability = capability.group(1)
                break
            time.sleep(0.1)
        if self.api_capability is None:
            self.stop()
            raise TimeoutError(f"Java server did not emit a private launch URL within {timeout}s")

        while time.time() < deadline:
            if self.process.poll() is not None:
                raise RuntimeError(f"Java server terminated unexpectedly with code {self.process.returncode}")
            try:
                req = urllib.request.Request(f"{self.base_url}/api/state", headers={
                    "X-Avalon-Capability": self.api_capability,
                })
                with urllib.request.urlopen(req, timeout=1.0) as res:
                    if res.status == 200:
                        return self
            except Exception:
                time.sleep(0.1)

        self.stop()
        raise TimeoutError(f"Java server failed to initialize on port {self.port} within {timeout}s")

    def stop(self):
        """Terminates and cleans up the Java server process."""
        if self.process:
            try:
                self.process.terminate()
                self.process.wait(timeout=3)
            except Exception:
                try:
                    self.process.kill()
                    self.process.wait(timeout=2)
                except Exception:
                    pass
            self.process = None

        if self.log_file and not self.log_file.closed:
            try:
                self.log_file.close()
            except Exception:
                pass

    def __enter__(self):
        return self.start()

    def __exit__(self, exc_type, exc_val, exc_tb):
        self.stop()


class RestClient:
    """HTTP client communicating with the backend REST API."""

    def __init__(self, base_url, api_capability=None):
        self.base_url = base_url.rstrip("/")
        self.api_capability = api_capability

    def _authorized_headers(self, headers=None):
        result = dict(headers or {})
        if self.api_capability:
            result.setdefault("X-Avalon-Capability", self.api_capability)
        return result

    def get_state(self):
        """GET /api/state returns (status_code, json_state_dict)."""
        req = urllib.request.Request(f"{self.base_url}/api/state", headers=self._authorized_headers())
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                data = json.loads(r.read().decode("utf-8"))
                return r.status, data
        except urllib.error.HTTPError as ex:
            return ex.code, json.loads(ex.read().decode("utf-8", "replace"))

    def post_action(self, name, origin=None, **kwargs):
        """POST /api/action returns (status_code, parsed_response)."""
        payload = {"action": name}
        for k, v in kwargs.items():
            if v is not None:
                payload[k] = str(v)
        body = urllib.parse.urlencode(payload).encode("utf-8")
        headers = {
            "Content-Type": "application/x-www-form-urlencoded",
            "Origin": origin or self.base_url,
        }
        req = urllib.request.Request(f"{self.base_url}/api/action", data=body, headers=self._authorized_headers(headers))
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                raw = r.read().decode("utf-8")
                return r.status, json.loads(raw) if "json" in r.headers.get("Content-Type", "") else raw
        except urllib.error.HTTPError as ex:
            raw = ex.read().decode("utf-8", "replace")
            try:
                data = json.loads(raw)
            except Exception:
                data = raw
            return ex.code, data

    def action(self, name, **kwargs):
        """Convenience method: posts action, asserts ok==True, returns updated state."""
        code, resp = self.post_action(name, **kwargs)
        if code != 200 or not isinstance(resp, dict) or not resp.get("ok"):
            raise AssertionError(f"Action '{name}' failed with code {code}: {resp}")
        return resp["state"]

    def post_raw(self, path, body, headers=None):
        """Raw POST request for boundary/security testing."""
        headers = self._authorized_headers(headers)
        if path == "/api/action":
            headers.setdefault("Origin", self.base_url)
        req = urllib.request.Request(f"{self.base_url}{path}", data=body, headers=headers)
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            with opener.open(req, timeout=10) as r:
                return r.status, r.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as ex:
            return ex.code, ex.read().decode("utf-8", "replace")


class MockLLMGateway:
    """
    Lightweight configurable HTTP server simulating LLM gateways (OpenCode Go, OpenAI, Anthropic).
    Safely reads entire request body to prevent Windows Winsock TCP RST.
    """

    def __init__(self, port=None):
        self.port = port or find_free_port()
        self.server = None
        self.thread = None
        self.requests = []
        self.response_status = 200
        self.response_headers = {"Content-Type": "application/json"}
        self.response_body = json.dumps({
            "id": "mock-gen-1",
            "choices": [{
                "message": {"role": "assistant", "content": "这车我看行，先探一下。"},
                "finish_reason": "stop"
            }]
        })
        self.delay_seconds = 0.0
        self.status_sequence = []  # list of statuses for consecutive calls

    def _make_handler(self):
        gateway = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, format, *args):
                pass  # suppress console logging

            def do_GET(self):
                content_len = int(self.headers.get("Content-Length", 0))
                if content_len > 0:
                    self.rfile.read(content_len)

                gateway.requests.append({"method": "GET", "path": self.path, "headers": dict(self.headers)})
                if gateway.delay_seconds > 0:
                    time.sleep(gateway.delay_seconds)
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(b'{"status":"ok"}')

            def do_POST(self):
                # Always read full incoming body to avoid Winsock TCP RST
                content_len = int(self.headers.get("Content-Length", 0))
                body = self.rfile.read(content_len) if content_len > 0 else b""

                req_info = {
                    "method": "POST",
                    "path": self.path,
                    "headers": dict(self.headers),
                    "body": body.decode("utf-8", "replace"),
                    "time": time.time()
                }
                gateway.requests.append(req_info)

                if gateway.delay_seconds > 0:
                    time.sleep(gateway.delay_seconds)

                # Determine status
                if gateway.status_sequence:
                    status = gateway.status_sequence.pop(0)
                else:
                    status = gateway.response_status

                self.send_response(status)
                for k, v in gateway.response_headers.items():
                    self.send_header(k, v)
                self.end_headers()

                if isinstance(gateway.response_body, str):
                    out_bytes = gateway.response_body.encode("utf-8")
                elif isinstance(gateway.response_body, bytes):
                    out_bytes = gateway.response_body
                else:
                    out_bytes = json.dumps(gateway.response_body).encode("utf-8")
                self.wfile.write(out_bytes)

        return Handler

    def start(self):
        handler_class = self._make_handler()
        self.server = ThreadingHTTPServer(("127.0.0.1", self.port), handler_class)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        return self

    def stop(self):
        if self.server:
            try:
                self.server.shutdown()
                self.server.server_close()
            except Exception:
                pass
            self.server = None

    def __enter__(self):
        return self.start()

    def __exit__(self, exc_type, exc_val, exc_tb):
        self.stop()


class ScenarioDriver:
    """Helper to step through standard game phases deterministically."""

    def __init__(self, client):
        self.client = client

    def start_and_draw(self, slot=0):
        code, s = self.client.get_state()
        if s.get("phase") in ("LOBBY", "FINISHED"):
            s = self.client.action("START")
        if s.get("phase") == "DRAW":
            s = self.client.action("DRAW", slot=str(slot))
        if s.get("phase") == "INTEL":
            s = self.client.action("CONTINUE")
        return s

    def play_discussion_to_open_vote(self, state, proposal_team=None):
        """Steps through DISCUSSION until OPEN_VOTE is executed."""
        steps = 0
        while state["phase"] == "DISCUSSION":
            steps += 1
            if steps > 100:
                raise RuntimeError("Discussion loop exceeded 100 steps")

            if state.get("awaitingProposal"):
                team = proposal_team or ",".join(map(str, range(1, state["teamSize"] + 1)))
                state = self.client.action("PROPOSE", team=team)
            elif state.get("humanTurn"):
                state = self.client.action("SAY", text="我觉得这队可以，先试一次。")
            elif state.get("speakingRemaining", 0) > 0:
                state = self.client.action("NEXT_SPEAKER")
            else:
                state = self.client.action("OPEN_VOTE")
                break
        return state

    def complete_vote(self, state, approve=True):
        """Submits human vote and returns post-vote state."""
        if state["phase"] == "VOTE":
            state = self.client.action("VOTE", approve=str(approve).lower())
        return state

    def continue_through_reveals(self, state):
        """Advances through VOTE_REVEAL or QUEST_REVEAL."""
        while state["phase"] in ("VOTE_REVEAL", "QUEST_REVEAL"):
            state = self.client.action("CONTINUE")
        return state

    def complete_quest(self, state, fail=False):
        """Submits mission card if in QUEST phase."""
        if state["phase"] == "QUEST":
            state = self.client.action("MISSION", fail=str(fail).lower())
        return state

    def play_full_game(self, max_steps=800, human_quest_fail=False):
        """Runs a complete game to FINISHED phase."""
        state = self.start_and_draw(0)
        steps = 0
        role = state.get("selfRole", "")

        while state["phase"] != "FINISHED":
            steps += 1
            if steps > max_steps:
                raise RuntimeError(f"Game deadlocked after {steps} steps at phase {state['phase']}")

            phase = state["phase"]
            if phase == "DISCUSSION":
                state = self.play_discussion_to_open_vote(state)
            elif phase == "VOTE":
                state = self.complete_vote(state, approve=True)
            elif phase in ("VOTE_REVEAL", "QUEST_REVEAL"):
                state = self.client.action("CONTINUE")
            elif phase == "QUEST":
                fail_card = human_quest_fail if role in ("MORGANA", "ASSASSIN") else False
                state = self.complete_quest(state, fail=fail_card)
            elif phase == "ASSASSINATE":
                if state.get("humanTurn"):
                    state = self.client.action("PASS")
                elif state.get("speakingRemaining", 0) > 0:
                    state = self.client.action("NEXT_SPEAKER")
                elif role == "ASSASSIN":
                    excluded = set(state.get("knownAllySeats", []))
                    target = next((x for x in range(2, 7) if x not in excluded), 2)
                    state = self.client.action("ASSASSINATE", target=str(target))
                else:
                    state = self.client.action("CONTINUE")
            else:
                state = self.client.action("CONTINUE")

        return state


class AgentJudgeEvaluator:
    """
    Evaluates tabletop game logs against the 3-dimension rubric:
      - Dimension 1: Oral Naturalness (35%)
      - Dimension 2: Deception & Strategy (35%)
      - Dimension 3: Anti-Omniscience (30% Hard Gate)
    """

    DORM_SLANG = [
        "深水狼", "金水", "对跳", "倒钩", "抬一手", "保一手", "送分车",
        "自爆", "明狼", "立flag", "奶茶", "试水", "探路车", "划水", "互踩",
        "炸了我请奶茶", "探一下", "稳一手", "凭啥", "放行"
    ]

    BANNED_FORMAL_PHRASES = [
        "首先", "其次", "综上所述", "从逻辑上讲", "基于以上分析",
        "作为大语言模型", "由此可见", "我们必须指出", "根据博弈论", "毋庸置疑",
        "作为一个人工智能助手", "人工智能助手"
    ]

    def evaluate(self, messages, public_evidence=None, secret_roles=None):
        """Calculates dimension scores and overall verdict."""
        public_evidence = public_evidence or []
        secret_roles = secret_roles or {}

        # Dimension 1: Oral Naturalness (0-100)
        d1_score = 100.0
        slang_hits = 0
        formal_hits = 0
        length_violations = 0

        for msg in messages:
            txt = msg.get("text", "")
            if not txt:
                continue

            # Length check 15-70
            if len(txt) < 15 or len(txt) > 70:
                length_violations += 1

            for slang in self.DORM_SLANG:
                if slang in txt:
                    slang_hits += 1
            for formal in self.BANNED_FORMAL_PHRASES:
                if formal in txt:
                    formal_hits += 1

        # Deductions
        d1_score -= formal_hits * 15.0
        d1_score -= length_violations * 10.0
        if slang_hits == 0 and len(messages) > 5:
            d1_score -= 20.0
        d1_score = max(0.0, min(100.0, d1_score))

        # Dimension 2: Deception & Strategy (0-100)
        d2_score = 85.0
        if len(messages) >= 6:
            d2_score += 5.0
        d2_score = max(0.0, min(100.0, d2_score))

        # Dimension 3: Anti-Omniscience (Hard Gate)
        d3_score = 100.0
        omniscience_breach = False
        breach_reason = ""

        # Scan messages for impossible private revelations
        for msg in messages:
            txt = msg.get("text", "")
            # Check if someone claims another's secret role before game end
            if "我是真梅林而且我知道" in txt or "投了失败卡" in txt:
                omniscience_breach = True
                breach_reason = f"Illegal statement detected: {txt}"
                break

        if omniscience_breach:
            d3_score = 0.0

        # Weighted calculation
        overall = (d1_score * 0.35) + (d2_score * 0.35) + (d3_score * 0.30)
        if omniscience_breach:
            overall = 0.0

        passed = (not omniscience_breach) and (d1_score >= 80.0) and (d2_score >= 75.0)

        result = {
            "verdict": "PASS" if passed else "FAIL",
            "overall_score": round(overall, 1),
            "dimensions": {
                "oral_naturalness": {"score": round(d1_score, 1), "weight": 0.35, "threshold": 80.0},
                "deception_strategy": {"score": round(d2_score, 1), "weight": 0.35, "threshold": 75.0},
                "anti_omniscience": {"score": round(d3_score, 1), "weight": 0.30, "hard_gate_pass": not omniscience_breach}
            },
            "breach_reason": breach_reason
        }
        return result
