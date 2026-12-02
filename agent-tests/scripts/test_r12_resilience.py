#!/usr/bin/env python3
"""Exercise retries for empty replies, transient provider errors, and overlong public speech."""
import collections, json, os, re, subprocess, tempfile, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from analyze_10_games import analyze

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / 'runtime'
RUNTIME.mkdir(parents=True, exist_ok=True)

call_counts = collections.Counter()
fixture_events = collections.Counter()

class FaultInjectingMock(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            req = json.loads(self.rfile.read(int(self.headers.get('Content-Length', '0'))))
            model = req.get('model', 'unknown')
            prompt = req['input'] if self.path.endswith('/responses') else req['messages'][-1]['content']
            if isinstance(prompt, list):
                prompt = ''.join(b.get('text', '') if isinstance(b, dict) else str(b) for b in prompt)
            session = self.headers["x-opencode-session"]
            is_tool = 'tools' in req and req.get('tool_choice') not in ('none', {'type': 'none'})
            key = (model, session, is_tool)
            call_counts[key] += 1
            idx = call_counts[key]

            if '只回复 OK' in prompt:
                self._send_text(200, model, 'OK')
                return

            if '刚才的发言不合适' in prompt:
                fixture_events["speech_retry"] += 1
                self._send_text(200, model, '先把问题说清楚。我想再多听一点，等会儿再表态。')
                return

            if is_tool and model == 'minimax-m3' and idx % 3 == 2:
                fixture_events["transient_502"] += 1
                data = b'{"error":{"code":"bad_gateway","type":"upstream_timeout"}}'
                self.send_response(502)
                self.send_header('Content-Type', 'application/json')
                self.send_header('Content-Length', str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return

            if is_tool and model == 'deepseek-v4.1-flash' and idx % 4 == 2:
                fixture_events["empty_reply"] += 1
                self._send_text(200, model, '')
                return

            if is_tool:
                choice = req.get('tool_choice') or {}
                name = choice.get('name') or choice.get('function', {}).get('name')
                if name in ('propose_team', 'review_team'):
                    match = re.search(r'恰好\s*(\d+)\s*位', prompt)
                    size = int(match.group(1)) if match else 2
                    arguments = {'team': list(range(1, size + 1))}
                elif name == 'cast_vote':
                    arguments = {'approve': True}
                elif name == 'submit_quest':
                    arguments = {'fail': False}
                elif name == 'assassinate':
                    match = re.search(r'合法席位\s*\[([\d, ]+)\]', prompt)
                    arguments = {'target': int(match.group(1).split(',')[0]) if match else 2}
                else:
                    raise AssertionError('unknown tool ' + str(name))
                self._send_tool(200, model, name, arguments)
                return

            out = (
                f'<think>内部思考不该出现在公屏</think>这是牌桌上的一段讨论（第{idx}次），'
                '我想先听听大家的看法，再决定是否支持这个提议。我们刚才聊了几个不同的方向，'
                '有些问题还没有说清。可以从最容易回答的问题开始，等每个人都讲完，'
                '再看看大家在哪些地方能达成一致。如果还有分歧，也可以留到下一轮，因为'
            )
            self._send_text(200, model, out)
        except Exception as e:
            print('fault mock error:', e)
            self.send_response(400)
            self.end_headers()

    def _send_tool(self, status, model, name, arguments):
        if '/responses' in self.path:
            result = {
                'status': 'completed',
                'output': [{
                    'type': 'function_call',
                    'status': 'completed',
                    'name': name,
                    'arguments': json.dumps(arguments),
                    'call_id': 'mock-call'
                }],
                'usage': {'input_tokens': 300, 'output_tokens': 70}
            }
        elif '/messages' in self.path:
            result = {
                'stop_reason': 'tool_use',
                'content': [{
                    'type': 'tool_use',
                    'name': name,
                    'input': arguments,
                    'id': 'mock-tool'
                }],
                'usage': {'input_tokens': 300, 'output_tokens': 70}
            }
        else:
            call = {
                'id': 'mock-call',
                'type': 'function',
                'function': {'name': name, 'arguments': json.dumps(arguments)}
            }
            result = {
                'choices': [{
                    'finish_reason': 'tool_calls',
                    'message': {'content': None, 'tool_calls': [call]}
                }],
                'usage': {'prompt_tokens': 300, 'completion_tokens': 70}
            }
        self._write_json(status, result)

    def _send_text(self, status, model, out):
        if '/responses' in self.path:
            result = {
                'status': 'completed',
                'output': [{
                    'type': 'message',
                    'content': [{'type': 'output_text', 'text': out}]
                }],
                'usage': {'input_tokens': 250, 'output_tokens': 80}
            }
        elif '/messages' in self.path:
            result = {
                'stop_reason': 'end_turn',
                'content': [{'type': 'text', 'text': out}],
                'usage': {'input_tokens': 250, 'output_tokens': 80}
            }
        else:
            result = {
                'choices': [{
                    'finish_reason': 'stop',
                    'message': {'content': out}
                }],
                'usage': {'prompt_tokens': 250, 'completion_tokens': 80}
            }
        self._write_json(status, result)

    def _write_json(self, status, result):
        data = json.dumps(result, ensure_ascii=False).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass

class Server(ThreadingHTTPServer):
    request_queue_size = 128
    daemon_threads = True

srv = Server(('127.0.0.1', 0), FaultInjectingMock)
threading.Thread(target=srv.serve_forever, daemon=True).start()
try:
    with tempfile.TemporaryDirectory(prefix='avalon_r12_', dir=str(RUNTIME)) as tmp:
        base = f'http://127.0.0.1:{srv.server_port}'
        env = {
            **os.environ,
            'AVALON_PROVIDER': 'opencode_go',
            'OPENCODE_GO_API_KEY': 'fake-r12-key',
            'AVALON_DEEPSEEK_FALLBACK_ENABLED': '0',
            'JUFLOW_API_KEY': '',
            'OPENCODE_GO_CHAT_ENDPOINT': base + '/chat',
            'OPENCODE_GO_MESSAGES_ENDPOINT': base + '/messages',
            'OPENCODE_GO_RESPONSES_ENDPOINT': base + '/responses',
            'AVALON_REAL_GAMES': '2',
            'AVALON_AI_TIMEOUT_SECONDS': '5',
            'AVALON_AI_MAX_CALLS_PER_AGENT': '80',
            'AVALON_AUDIT_FILE': tmp + '/events.jsonl',
            'AVALON_AUDIT_PRIVATE_PROMPTS': '0',
            'AVALON_ALLOW_TEST_ENDPOINT': '1',
        }
        p1 = subprocess.run(['java', '-cp', 'bin', 'avalon.GoPreflight'], cwd=ROOT, env=env, capture_output=True, text=True, timeout=30)
        assert p1.returncode == 0, p1.stdout + p1.stderr
        p2 = subprocess.run(['java', '-cp', 'bin', 'avalon.RealTenGames'], cwd=ROOT, env=env, capture_output=True, text=True, timeout=90)
        assert p2.returncode == 0, p2.stdout + p2.stderr
        audit = Path(tmp) / 'events.jsonl'
        stats, _ = analyze(audit)
        assert all(fixture_events[event] > 0 for event in ("speech_retry", "transient_502", "empty_reply")), fixture_events
        assert stats['games_completed'] == 2, stats['games']
        if stats['games_all_mock_success'] != 2:
            failures = []
            for line in audit.read_text(encoding='utf-8').splitlines():
                row = json.loads(line)
                if row.get('kind') == 'model_call' and row.get('outcome') != 'success':
                    failures.append((row.get('game'), row.get('seat'), row.get('action'), row.get('outcome')))
            raise AssertionError((stats['games'], failures))
        for g in stats['games']:
            assert g['model_fail'] == 0, g
            assert g['agent_fallback'] == 0, g
            assert g['model_recovered_by_retry'] > 0, g
            assert g['complete_sentence_fraction'] == 1.0, g
            assert g['debug_format_speech_hits'] == 0, g
        print(f"PASS test_r12_resilience: 2 fault-injected games completed with 0 model_fail, 0 agent_fallback, "
              f"and {sum(g['model_recovered_by_retry'] for g in stats['games'])} automatic retry recoveries!")
finally:
    srv.shutdown()
