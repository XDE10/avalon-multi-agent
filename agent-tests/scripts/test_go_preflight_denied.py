#!/usr/bin/env python3
"""Mock HTTP 403 means stop before ten games. Never sends a real credential."""
import json,os,subprocess,tempfile,threading
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
ROOT=Path(__file__).resolve().parents[1]
RUNTIME=ROOT/'runtime'
RUNTIME.mkdir(parents=True,exist_ok=True)
class Denied(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get('Content-Length', '0'))
        if length > 0:
            self.rfile.read(length)
        self.send_response(403)
        self.send_header('Content-Length', '0')
        self.send_header('Connection', 'close')
        self.end_headers()
    def log_message(self,*a):pass
server=ThreadingHTTPServer(('127.0.0.1',0),Denied)
threading.Thread(target=server.serve_forever,daemon=True).start()
try:
    with tempfile.TemporaryDirectory(dir=str(RUNTIME)) as tmp:
        env={**os.environ,'AVALON_PROVIDER':'opencode_go','OPENCODE_GO_API_KEY':'mock-not-secret',
            'AVALON_DEEPSEEK_FALLBACK_ENABLED':'0','JUFLOW_API_KEY':'',
            'OPENCODE_GO_CHAT_ENDPOINT':f'http://127.0.0.1:{server.server_port}/chat',
            'OPENCODE_GO_MESSAGES_ENDPOINT':f'http://127.0.0.1:{server.server_port}/messages',
            'OPENCODE_GO_RESPONSES_ENDPOINT':f'http://127.0.0.1:{server.server_port}/responses',
            'AVALON_ALLOW_TEST_ENDPOINT':'1','AVALON_AUDIT_FILE':tmp+'/events.jsonl',
            'AVALON_AUDIT_COST_STOP_USD':'2.00'}
        p=subprocess.run(['java','-Dfile.encoding=UTF-8','-cp','bin','avalon.GoPreflight'],cwd=ROOT,env=env,capture_output=True,text=True,timeout=30)
        assert p.returncode==3, p.stdout+p.stderr
        events=[json.loads(row) for row in Path(tmp+'/events.jsonl').read_text().splitlines()]
        assert len(events)==6 and all(e['outcome']=='http_403' for e in events),events
        print('PASS: provider 403 is captured for all 6 models; preflight continues all seats after unknown-usage 403s, then exits nonzero')
finally:server.shutdown()
