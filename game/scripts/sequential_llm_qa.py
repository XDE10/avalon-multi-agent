#!/usr/bin/env python3
"""Reviewer-stage verification of inter-agent history via a LOCAL fake Chat Completions server.
Does not require or contact any real cloud model. Exercises actual Java HTTP server.
"""
import json,os,subprocess,threading,time,urllib.parse,urllib.request
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
requests=[]
class LLM(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def do_POST(self):
        size=int(self.headers.get('content-length','0'))
        doc=json.loads(self.rfile.read(size))
        text=doc['messages'][-1]['content']
        sysmsg=doc['messages'][0]['content']
        requests.append({'system':sysmsg,'input':text})
        speaker=len(requests)
        # Reply with a grounded, unique statement as if the requested AI had spoken.
        response={'choices':[{'message':{'content':f'我听到了刚才的讨论，作为第{speaker}个发言者，我想继续追问上一位的证据与组队理由。'}}]}
        payload=json.dumps(response,ensure_ascii=False).encode()
        self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(payload)));self.end_headers();self.wfile.write(payload)

def request(path,form=None):
    url='http://127.0.0.1:8769'+path
    data=urllib.parse.urlencode(form).encode() if form else None
    r=urllib.request.Request(url,method='POST' if form else 'GET',data=data)
    with urllib.request.urlopen(r,timeout=15) as f:return json.loads(f.read().decode())

mock=ThreadingHTTPServer(('127.0.0.1',8770),LLM)
threading.Thread(target=mock.serve_forever,daemon=True).start()
env={**os.environ,'GLM_API_KEY':'test-only','GLM_ENDPOINT':'http://127.0.0.1:8770/'}
proc=subprocess.Popen(['java','-Davalon.web='+str(ROOT/'web'),'-cp',str(ROOT/'bin'),'avalon.Server','8769'],cwd=ROOT,env=env,stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
try:
    for retry in range(50):
        try:
            request('/api/state');break
        except Exception:time.sleep(.1)
    else:raise RuntimeError('Java server failed to start')
    for action,extra in [('START',{}),('DRAW',{'slot':'0'}),('CONTINUE',{})]:
        assert request('/api/action',{'action':action,**extra})['ok']
    initial=request('/api/state')
    assert initial['speakingRemaining']==5
    assert request('/api/action',{'action':'NEXT_SPEAKER'})['ok']
    after_first=request('/api/state')
    assert len(after_first['messages'])==1
    assert len(requests)==1
    human='我不相信空泛断言：请公开说明你为何反对上一轮的队伍。'
    assert request('/api/action',{'action':'SAY','text':human})['ok']
    assert request('/api/action',{'action':'NEXT_SPEAKER'})['ok']
    assert len(requests)==2
    assert human in requests[1]['input'], 'Second AI must hear the human interjection'
    assert '我听到了刚才的讨论' in requests[1]['input'], 'Second AI must hear first AI'
    assert human not in requests[0]['input'], 'First AI must not hear future speech'
    assert '公开对局记录（完整' in requests[1]['input'], 'Full history should be preferred'
    assert '你自己此前的公开表态' not in requests[1]['input'] or '完整' in requests[1]['input']
    assert 'roleBySeat' not in requests[1]['input']
    # Verify role info stays agent-scoped, and the API never exposes other private roles.
    assert '你在六人阿瓦隆游戏中扮演#' in requests[0]['system']
    assert '你在六人阿瓦隆游戏中扮演#' in requests[1]['system']
    assert requests[0]['system']!=requests[1]['system']
    assert 'roleBySeat' not in json.dumps(request('/api/state'),ensure_ascii=False)
    print('PASS sequential GLM mock: 2 model calls, first AI precedes human speech, second sees both, no role-map leak')
finally:
    proc.terminate()
    try:proc.wait(timeout=3)
    except subprocess.TimeoutExpired:proc.kill()
    mock.shutdown()
