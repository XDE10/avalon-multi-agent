#!/usr/bin/env python3
"""
R12 End-to-End Resilience & Fault-Injection Test:
Simulates real-world glitches observed in the first 10 real API games:
- DeepSeek (#2/#6) returning empty content on attempt 1, <think> blocks, markdown fences, and string seat IDs
- MiMo (#4) returning HTTP 502 / transient gateway failure on attempt 1 and recovering on attempt 2
- Overlong (>165 chars) speeches and trailing commas repaired by SpeechGuard without fallback
Verifies that the game completes with ZERO model_fail and ZERO agent_fallback.
"""
import collections, json, os, re, subprocess, tempfile, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from analyze_10_games import analyze

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / 'runtime'
RUNTIME.mkdir(parents=True, exist_ok=True)

call_counts = collections.Counter()

class FaultInjectingMock(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            req = json.loads(self.rfile.read(int(self.headers.get('Content-Length', '0'))))
            model = req.get('model', 'unknown')
            prompt = req['input'] if self.path.endswith('/responses') else req['messages'][-1]['content']
            call_counts[model] += 1
            idx = call_counts[model]

            if '只回复 OK' in prompt:
                self._send(200, model, 'OK')
                return

            if model.startswith('mimo-') and idx % 3 == 1:
                self.send_response(502)
                self.send_header('Content-Type', 'application/json')
                self.end_headers()
                self.wfile.write(b'{"error":{"code":"bad_gateway","type":"upstream_timeout"}}')
                return

            if model == 'deepseek-v4.1-flash' and idx % 4 == 1:
                self._send(200, model, '')
                return

            if '"team"' in prompt and '恰好' in prompt:
                size = int(re.search(r'恰好\s*(\d+)\s*位', prompt).group(1))
                if model == 'deepseek-v4.1-flash':
                    seats_str = ', '.join(f'"#{i}"' for i in range(1, size + 1))
                    out = f'<think>我先权衡一下本轮谁比较可信。</think>\n```json\n{{"team": [{seats_str},]}}\n```'
                else:
                    out = json.dumps({'team': list(range(1, size + 1))})
            elif '只输出' in prompt and '"approve"' in prompt:
                if model == 'deepseek-v4.1-flash':
                    out = '<think>队长提名合理，赞成。</think>根据讨论结果，我决定：{approve: "true",}'
                else:
                    out = '{"approve":true}'
            elif '只输出' in prompt and '"fail"' in prompt:
                out = '<think>隐藏身份或出黑杯</think>```json {"fail": true} ```'
            elif '只输出' in prompt and '"target"' in prompt:
                m = re.search(r'合法席位\s*\[([\d, ]+)\]', prompt)
                target = int(m.group(1).split(',')[0]) if m else 2
                out = f'<think>排查梅林候选人</think>{{"target": "#{target}"}}'
            else:
                out = (
                    f'<think>内部思考不该出现在公屏</think>#2 赵康：针对本轮队长提名的阵容（第{idx}次发言），'
                    '我仔细对比了前面几轮的公开票型和任务结果，认为目前 #1 张仁祥和 #3 赵晨兴的发言逻辑基本自洽。'
                    '我们可以先通过这次提名来做一次实战验证，如果任务成功就能大幅缩小好人阵营的信任圈。'
                    '但如果这一轮出现黑色圣杯，下一轮就必须立刻调整队长人选并重新审查所有投赞成票的人，因为'
                )
            self._send(200, model, out)
        except Exception as e:
            print('fault mock error:', e)
            self.send_response(400)
            self.end_headers()

    def _send(self, status, model, out):
        if '/responses' in self.path:
            result = {'output': [{'type': 'message', 'content': [{'type': 'output_text', 'text': out}]}], 'usage': {'input_tokens': 250, 'output_tokens': 80}}
        elif '/messages' in self.path:
            result = {'content': [{'type': 'text', 'text': out}], 'usage': {'input_tokens': 250, 'output_tokens': 80}}
        else:
            result = {'choices': [{'message': {'content': out}}], 'usage': {'prompt_tokens': 250, 'completion_tokens': 80}}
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
        stats, _ = analyze(Path(tmp + '/events.jsonl'))
        assert stats['games_completed'] == 2, stats
        assert stats['games_all_mock_success'] == 2, stats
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
