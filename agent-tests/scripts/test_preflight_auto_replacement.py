#!/usr/bin/env python3
"""Mock protocol-regression test: rejected/empty default models must be replaced
before the real game JVM, never silently substituted within a round.
No external APIs and no real credentials are used.
"""
import json, os, re, subprocess, tempfile, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
RUNTIME=ROOT/'runtime'
RUNTIME.mkdir(parents=True,exist_ok=True)
seen=[]
class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        req=json.loads(self.rfile.read(int(self.headers.get('Content-Length','0'))))
        model=req['model']; seen.append(model)
        if self.path.endswith('/responses'):
            family='responses'; prompt=req.get('input','')
        elif self.path.endswith('/messages'):
            family='messages'; prompt=req.get('messages',[{}])[-1].get('content','')
        else:
            family='chat'; prompt=req.get('messages',[{}])[-1].get('content','')
        if isinstance(prompt,list):
            prompt=''.join(b.get('text','') if isinstance(b,dict) else str(b) for b in prompt)
        if model == 'gpt-6-luna':
            status=400; resp={'error':{'type':'invalid_request','code':'unsupported_model'}}
        elif model=='mimo-v2.6-flash-free':
            status=200; resp={'choices':[]}
        else:
            status=200
            if 'tools' in req and req.get('tool_choice') not in ('none', {'type': 'none'}):
                choice=req.get('tool_choice') or {}
                name=choice.get('name') or choice.get('function',{}).get('name')
                size_match=re.search(r'恰好\s*(\d+)\s*位',prompt)
                size=int(size_match.group(1)) if size_match else 2
                pool_match=re.search(r'必须从这些席位\s*\[([0-9, ]+)\]',prompt)
                pool=[int(x) for x in pool_match.group(1).split(',')] if pool_match else [1,2,3,4,5,6]
                if name in ('propose_team','review_team'):
                    args={'team':pool[:size]}
                    if name=='review_team':args['reason']='依据公开讨论作出最终复核。'
                elif name=='cast_vote':args={'approve':True}
                elif name=='submit_quest':args={'fail':False}
                elif name=='assassinate':
                    m=re.search(r'合法席位\s*\[([0-9, ]+)\]',prompt)
                    args={'target':int(m.group(1).split(',')[0]) if m else 2}
                else:raise AssertionError(name)
                if family=='responses':
                    resp={'status':'completed','output':[{'type':'function_call','status':'completed','name':name,'arguments':json.dumps(args),'call_id':'mock-call'}]}
                elif family=='messages':
                    resp={'stop_reason':'tool_use','content':[{'type':'tool_use','name':name,'input':args,'id':'mock-tool'}]}
                else:
                    call={'type':'function','function':{'name':name,'arguments':json.dumps(args)}}
                    resp={'choices':[{'finish_reason':'tool_calls','message':{'tool_calls':[call]}}]}
            else:
                txt='OK' if '只回复 OK' in str(req) else '我认为应该根据已经发生的公投和任务重新审查提名。'
                if family=='responses':
                    resp={'status':'completed','output':[{'type':'message','content':[{'type':'output_text','text':txt}]}]}
                elif family=='messages':
                    resp={'stop_reason':'end_turn','content':[{'type':'text','text':txt}]}
                else:
                    resp={'choices':[{'finish_reason':'stop','message':{'content':txt}}]}
            resp.setdefault('usage',{'input_tokens':20,'output_tokens':8})
        data=json.dumps(resp).encode()
        self.send_response(status);self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
    def log_message(self,*a):pass
class Server(ThreadingHTTPServer):daemon_threads=True
srv=Server(('127.0.0.1',0),Handler)
threading.Thread(target=srv.serve_forever,daemon=True).start()
try:
    with tempfile.TemporaryDirectory(dir=str(RUNTIME)) as temp:
        url='http://127.0.0.1:'+str(srv.server_port)
        outfile=Path(temp)/'effective_models.env'
        audit=Path(temp)/'events.jsonl'
        env={**os.environ,
             'AVALON_PROVIDER':'opencode_go', 'OPENCODE_GO_API_KEY':'mock-key-only',
             'AVALON_DEEPSEEK_FALLBACK_ENABLED':'0', 'JUFLOW_API_KEY':'',
             'OPENCODE_GO_CHAT_ENDPOINT':url+'/chat/completions',
             'OPENCODE_GO_MESSAGES_ENDPOINT':url+'/messages',
             'OPENCODE_GO_RESPONSES_ENDPOINT':url+'/responses',
             'AVALON_ALLOW_TEST_ENDPOINT':'1','AVALON_AUDIT_FILE':str(audit),
             'AVALON_ALLOW_PAID_MODEL_FALLBACK':'1',
             'AVALON_AUDIT_PRIVATE_PROMPTS':'0','AVALON_AI_TIMEOUT_SECONDS':'5',
             'AVALON_EFFECTIVE_MODELS_FILE':str(outfile)}
        env.pop('AVALON_AUDIT_COST_STOP_USD',None)
        for index in range(1,7):env.pop('AVALON_SEAT_'+str(index)+'_MODEL',None)
        probe=subprocess.run(['java','-cp','bin','avalon.GoPreflight'],cwd=str(ROOT),env=env,capture_output=True,text=True,timeout=30)
        assert probe.returncode==0,(probe.stdout,probe.stderr)
        mapping=dict(line.strip().split('=',1) for line in outfile.read_text().splitlines())
        assert len(mapping)==6 and len(set(mapping.values()))==4,mapping
        assert mapping['AVALON_SEAT_2_MODEL']==mapping['AVALON_SEAT_6_MODEL']=='deepseek-v4.1-flash',mapping
        assert mapping['AVALON_SEAT_1_MODEL']=='gpt-5.4-nano',mapping
        assert mapping['AVALON_SEAT_3_MODEL']==mapping['AVALON_SEAT_4_MODEL']=='glm-5.3-flash',mapping
        assert mapping['AVALON_SEAT_6_MODEL']=='deepseek-v4.1-flash',mapping
        assert 'gpt-6-luna' in seen and 'glm-5.3-flash' in seen and 'gpt-5.4-nano' in seen,seen
        assert 'mimo-v2.6-flash-free' not in seen and 'beam-free' not in seen,seen
        # Crucial: the separate JVM (real runner) receives the chosen models.
        env.update(mapping);env['AVALON_REAL_GAMES']='1'
        env['AVALON_AI_MAX_CALLS_PER_AGENT']='80'
        game=subprocess.run(['java','-cp','bin','avalon.RealTenGames'],cwd=str(ROOT),env=env,capture_output=True,text=True,timeout=90)
        assert game.returncode==0,(game.stdout,game.stderr)
        events=[json.loads(row) for row in audit.read_text().splitlines()]
        rows=[e for e in events if e.get('kind')=='model_call' and e.get('game')==1]
        actual={e['seat']:e['model'] for e in rows}
        assert len(actual)==6 and len(set(actual.values()))==4,actual
        assert actual[1]=='gpt-5.4-nano' and actual[3]==actual[4]=='glm-5.3-flash' and actual[2]==actual[6]=='deepseek-v4.1-flash',actual
        # Without explicit opt-in, a paid backup must never be called.
        seen.clear()
        env_no_paid=dict(env)
        env_no_paid.pop('AVALON_ALLOW_PAID_MODEL_FALLBACK',None)
        # The previous game JVM received verified seat assignments. Remove them
        # before this independent preflight so it tests defaults, not overrides.
        for index in range(1,7):env_no_paid.pop('AVALON_SEAT_'+str(index)+'_MODEL',None)
        env_no_paid['AVALON_EFFECTIVE_MODELS_FILE']=str(Path(temp)/'no_paid_models.env')
        env_no_paid['AVALON_AUDIT_FILE']=str(Path(temp)/'no_paid_events.jsonl')
        probe_no_paid=subprocess.run(['java','-cp','bin','avalon.GoPreflight'],cwd=str(ROOT),
                                     env=env_no_paid,capture_output=True,text=True,timeout=30)
        assert probe_no_paid.returncode==0,(probe_no_paid.stdout,probe_no_paid.stderr)
        no_paid_mapping=dict(line.strip().split('=',1) for line in Path(env_no_paid['AVALON_EFFECTIVE_MODELS_FILE']).read_text().splitlines())
        assert no_paid_mapping['AVALON_SEAT_1_MODEL']=='beam-free',no_paid_mapping
        assert no_paid_mapping['AVALON_SEAT_4_MODEL']=='glm-5.3-flash',no_paid_mapping
        assert 'gpt-5.4-nano' not in seen and 'glm-5.3-flash' in seen,seen
        assert 'mimo-v2.6-flash-free' not in seen,seen
        print('PASS: paid fallback candidates remain opt-in; seat 4 paid primary is always allowed')
        print('PASS: seat 4 never downgrades to free MiMo/Beam; verified assignments reach the separate game JVM')

        # Even an explicit stale .env override must not put seat 4 back on a free model.
        seen.clear()
        env_free_override=dict(env)
        for index in range(1,7):env_free_override.pop('AVALON_SEAT_'+str(index)+'_MODEL',None)
        env_free_override['AVALON_SEAT_4_MODEL']='mimo-v2.6-flash-free'
        env_free_override['AVALON_EFFECTIVE_MODELS_FILE']=str(Path(temp)/'free_override_models.env')
        env_free_override['AVALON_AUDIT_FILE']=str(Path(temp)/'free_override_events.jsonl')
        probe_free=subprocess.run(['java','-cp','bin','avalon.GoPreflight'],cwd=str(ROOT),
                                  env=env_free_override,capture_output=True,text=True,timeout=30)
        assert probe_free.returncode==3,(probe_free.stdout,probe_free.stderr)
        assert 'free model mimo-v2.6-flash-free is disabled' in probe_free.stderr,probe_free.stderr
        assert 'mimo-v2.6-flash-free' not in seen,seen
        assert not Path(env_free_override['AVALON_EFFECTIVE_MODELS_FILE']).exists()
        print('PASS: seat 4 rejects a stale explicit free-MiMo override before making that model request')
finally:srv.shutdown()
