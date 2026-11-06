#!/usr/bin/env python3
"""Verify five independent agents, model routing, request format, and fallback.
Uses only a fake local API key; it NEVER makes paid requests.
"""
import collections,json,os,subprocess,threading
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
models={2:'deepseek-v4.1-flash',3:'glm-5.3-flash',4:'qwen3.8-flash',5:'minimax-m3',6:'claude-haiku-5-5'}
received=[]
class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            body=json.loads(self.rfile.read(int(self.headers.get('Content-Length','0'))))
            model=body['model']
            if model not in models.values():raise AssertionError('unexpected model '+model)
            is_anthropic=self.path=='/messages'
            assert is_anthropic==(model in ('qwen3.8-flash','minimax-m3','claude-haiku-5-5'))
            assert self.headers.get('Authorization')=='Bearer mock-key-NOT-a-real-token'
            assert self.headers.get('User-Agent')=='avalon-singleplayer/1.0'
            assert self.headers.get('x-opencode-session')
            if is_anthropic:
                assert isinstance(body.get('system'),str) and body['messages'][0]['role']=='user'
                prompt=body['messages'][0]['content']
            else:
                assert body['messages'][0]['role']=='system' and body['messages'][1]['role']=='user'
                prompt=body['messages'][1]['content']
            response='{"approve":false}' if '投赞成或反对票' in prompt else '我觉得要讨论，这支队伍值得再仔细看看。'
            received.append((model,self.headers.get('x-opencode-session'),self.path,'approve' in prompt or '投赞成' in prompt))
            if is_anthropic: reply={'content':[{'type':'text','text':response}], 'usage':{'input_tokens':100,'output_tokens':40}}
            else: reply={'choices':[{'message':{'content':response}}], 'usage':{'prompt_tokens':100,'completion_tokens':40}}
            binary=json.dumps(reply,ensure_ascii=False).encode('utf-8')
            self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(binary)));self.end_headers();self.wfile.write(binary)
        except Exception as e:
            print('mock server rejection:',e)
            self.send_response(400);self.end_headers()
    def log_message(self,*args):pass

srv=ThreadingHTTPServer(('127.0.0.1',0),Handler)
threading.Thread(target=srv.serve_forever,daemon=True).start()
base=f'http://127.0.0.1:{srv.server_address[1]}'
try:
    env=os.environ.copy()
    for k in ('GLM_API_KEY','OPENCODE_GO_API_KEY','AVALON_SEAT_2_MODEL','AVALON_SEAT_3_MODEL','AVALON_SEAT_4_MODEL','AVALON_SEAT_5_MODEL','AVALON_SEAT_6_MODEL'):
        env.pop(k,None)
    env.update(AVALON_PROVIDER='opencode_go',OPENCODE_GO_API_KEY='mock-key-NOT-a-real-token',
               OPENCODE_GO_CHAT_ENDPOINT=base+'/chat',OPENCODE_GO_MESSAGES_ENDPOINT=base+'/messages',
               AVALON_AI_MAX_CALLS_PER_AGENT='10')
    p=subprocess.run(['java','-cp',str(ROOT/'bin'),'avalon.OpenCodeGoMockHarness'],cwd=ROOT,env=env,
                     capture_output=True,text=True,timeout=60)
    print(p.stdout.strip());assert p.returncode==0,p.stderr
    by_model=collections.defaultdict(list)
    for m,sid,path,is_vote in received:by_model[m].append((sid,path,is_vote))
    assert set(by_model)==set(models.values()),'missing models: '+str(set(models.values())-set(by_model))
    assert all(len(v)==2 and v[0][0]==v[1][0] for v in by_model.values()),'session reuse or request count invalid'
    assert len({v[0][0] for v in by_model.values()})==5,'per-agent sessions not independent'
    print('PASS: all 5 models routed; 10 calls; protocols, auth, session IDs and speech/action responses verified')
finally:srv.shutdown()
