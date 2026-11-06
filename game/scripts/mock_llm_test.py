#!/usr/bin/env python3
"""Local mock of an OpenAI-compatible chat API to prove five-AI action path without a paid model."""
import json,os,subprocess,threading
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
received=[]
class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        payload=self.rfile.read(int(self.headers.get('Content-Length','0')))
        try:
            msg=json.loads(payload)
            instructions=str(msg['messages'][-1]['content'])
            received.append({'route':self.path,'system':msg['messages'][0]['content'],'text':instructions})
        except Exception:
            self.send_response(400);self.end_headers();return
        if '提名恰好' in instructions:
            answer='{"team":[2,6]}'
            invalid='{"team":[9,9]}'
        elif '投赞成或反对票' in instructions:
            answer='{"approve":false}'
            invalid='{"approve":"yes"}'
        elif '秘密交成功或失败卡' in instructions:
            answer='{"fail":true}'
            invalid='{"fail":"yes"}'
        elif '刺杀梅林' in instructions:
            answer='{"target":4}'
            invalid='{"target":99}'
        else:
            answer='"这轮需要认真讨论。"';invalid='bad json'
        content=invalid if self.path=='/invalid' else ('```json\n'+answer+'\n```' if self.path=='/fenced' else answer)
        response=json.dumps({'choices':[{'message':{'content':content}}]},ensure_ascii=False).encode('utf-8')
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(response)))
        self.end_headers();self.wfile.write(response)
    def log_message(self,*args):pass

server=ThreadingHTTPServer(('127.0.0.1',0),Handler)
thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
base=f'http://127.0.0.1:{server.server_address[1]}'
try:
    for mode in ['valid','invalid','fenced']:
        env=os.environ.copy();env['GLM_API_KEY']='mock-key-only';env['GLM_ENDPOINT']=base+'/'+mode
        before=len(received)
        result=subprocess.run(['java','-cp',str(ROOT/'bin'),'avalon.LLMDecisionTests']+(['invalid'] if mode=='invalid' else []),cwd=ROOT,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=30,text=True)
        print(mode+':',result.stdout.strip())
        assert result.returncode==0, 'Java LLM mock test failed'
        subset=received[before:]
        assert len(subset)==4, 'Expected 4 independent structured action requests, got '+str(len(subset))
        for call in subset:
            assert 'ASSASSIN' not in call['system'] or 'MORGANA' not in call['system'], 'Should not include full role table'
            assert 'roleBySeat' not in call['system']
        print('  backend received',len(subset),'structured requests, all with seat-local system info')
    print('PASS: mock GLM tests adopted valid actions and rejected invalid responses')
finally:server.shutdown()
