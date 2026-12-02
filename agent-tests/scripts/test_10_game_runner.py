#!/usr/bin/env python3
"""Local mock E2E check for ten-game runner; NEVER counts as real API games."""
import json,os,re,subprocess,tempfile,threading
from contextlib import nullcontext
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pathlib import Path
from analyze_10_games import analyze
ROOT=Path(__file__).resolve().parents[1]
RUNTIME=ROOT/'runtime'
RUNTIME.mkdir(parents=True,exist_ok=True)
class Mock(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            req=json.loads(self.rfile.read(int(self.headers.get('Content-Length','0'))))
            assert self.headers.get('Authorization')=='Bearer fake-mock-only'
            assert self.headers.get('x-opencode-session','').startswith('ses_')
            assert self.headers.get('User-Agent')=='avalon-singleplayer/1.0'
            prompt=req['input'] if self.path.endswith('/responses') else req['messages'][-1]['content']
            if isinstance(prompt,list):  # Anthropic content blocks with cache breakpoints
                prompt=''.join(block.get('text','') for block in prompt)
            if 'tools' in req and req.get('tool_choice') not in ('none', {'type': 'none'}):
                choice=req.get('tool_choice') or {}
                name=choice.get('name') or choice.get('function',{}).get('name')
                if name in ('propose_team','review_team'):
                    match=re.search(r'恰好\s*(\d+)\s*位',prompt)
                    size=int(match.group(1)) if match else 2
                    arguments={'team':list(range(1,size+1))}
                    if name=='review_team':arguments['reason']='依据公开讨论完成复核。'
                elif name=='cast_vote':arguments={'approve':True}
                elif name=='submit_quest':arguments={'fail':False}
                elif name=='assassinate':
                    match=re.search(r'合法席位\s*\[([\d, ]+)\]',prompt)
                    arguments={'target':int(match.group(1).split(',')[0]) if match else 2}
                else:raise AssertionError('unknown tool '+str(name))
                if '/responses' in self.path:
                    result={'status':'completed','output':[{'type':'function_call','status':'completed','name':name,'arguments':json.dumps(arguments),'call_id':'mock-call'}], 'usage':{'input_tokens':300,'output_tokens':70}}
                elif '/messages' in self.path:
                    result={'stop_reason':'tool_use','content':[{'type':'tool_use','name':name,'input':arguments,'id':'mock-tool'}], 'usage':{'input_tokens':300,'output_tokens':70}}
                else:
                    call={'id':'mock-call','type':'function','function':{'name':name,'arguments':json.dumps(arguments)}}
                    result={'choices':[{'finish_reason':'tool_calls','message':{'content':None,'tool_calls':[call]}}], 'usage':{'prompt_tokens':300,'completion_tokens':70}}
            else:
                if '只回复 OK' in prompt:out='OK'
                else:out='我认为这轮公开讨论需要认真核对队伍名单，不能简单依赖某一次投票就断定一个人的阵营。'
                if '/responses' in self.path:
                    result={'status':'completed','output':[{'type':'message','content':[{'type':'output_text','text':out}]}], 'usage':{'input_tokens':300,'output_tokens':70}}
                elif '/messages' in self.path:
                    result={'stop_reason':'end_turn','content':[{'type':'text','text':out}], 'usage':{'input_tokens':300,'output_tokens':70}}
                else:
                    result={'choices':[{'finish_reason':'stop','message':{'content':out}}], 'usage':{'prompt_tokens':300,'completion_tokens':70}}
            data=json.dumps(result,ensure_ascii=False).encode()
            self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
        except Exception as e:
            print('mock error:',e)
            self.send_response(400);self.end_headers()
    def log_message(self,*args):pass
class ConcurrentMockServer(ThreadingHTTPServer):
    request_queue_size=128
    daemon_threads=True
srv=ConcurrentMockServer(('127.0.0.1',0),Mock)
threading.Thread(target=srv.serve_forever,daemon=True).start()
try:
    evidence=os.getenv('AVALON_MOCK_EVIDENCE_DIR')
    if evidence:Path(evidence).mkdir(parents=True,exist_ok=True)
    ctx=nullcontext(str(Path(evidence).resolve())) if evidence else tempfile.TemporaryDirectory(prefix='avalon_mock_10_',dir=str(RUNTIME))
    with ctx as tmp:
        base=f'http://127.0.0.1:{srv.server_port}'
        env={**os.environ,'AVALON_PROVIDER':'opencode_go','OPENCODE_GO_API_KEY':'fake-mock-only','OPENCODE_GO_CHAT_ENDPOINT':base+'/chat','OPENCODE_GO_MESSAGES_ENDPOINT':base+'/messages','OPENCODE_GO_RESPONSES_ENDPOINT':base+'/responses',
             'AVALON_REAL_GAMES':'10','AVALON_AI_TIMEOUT_SECONDS':'5','AVALON_AI_MAX_CALLS_PER_AGENT':'80',
             'AVALON_AUDIT_FILE':tmp+'/events.jsonl','AVALON_AUDIT_PRIVATE_PROMPTS':'0', 'AVALON_ALLOW_TEST_ENDPOINT':'1'}
        env.update(AVALON_DEEPSEEK_FALLBACK_ENABLED='0', JUFLOW_API_KEY='')
        a=subprocess.run(['java','-cp','bin','avalon.GoPreflight'],cwd=ROOT,env=env,capture_output=True,text=True,timeout=30)
        if a.returncode:raise AssertionError(f'preflight failed: {a.stdout} {a.stderr}')
        timeout=int(os.getenv('AVALON_MOCK_RUN_TIMEOUT_SECONDS','150'))
        b=subprocess.run(['java','-cp','bin','avalon.RealTenGames'],cwd=ROOT,env=env,capture_output=True,text=True,timeout=timeout)
        print(b.stdout)
        if b.returncode:raise AssertionError(f'games failed: {b.stderr}')
        stats,review=analyze(Path(tmp+'/events.jsonl'))
        assert stats['games_completed']==10,stats
        assert stats['games_full_six_model']==0,stats
        assert stats['games_all_mock_success']>=8,stats
        assert len(stats['model_stats'])==4,stats
        # Every seat-1 response must originate from the sixth model, not the old Java script.
        events=[json.loads(line) for line in Path(tmp+'/events.jsonl').read_text(encoding='utf-8').splitlines()]
        for number in range(1,11):
            rows=[e for e in events if e.get('game')==number]
            calls=[e for e in rows if e.get('kind')=='model_call']
            assert {e['seat'] for e in calls}==set(range(1,7)),(number,{e['seat'] for e in calls})
            assert len({e['model'] for e in calls})==4,number
            seats={e['seat']:e['model'] for e in calls}
            assert seats[2]==seats[6]=='deepseek-v4.1-flash',seats
            assert seats[3]==seats[4]=='glm-5.3-flash',seats
            assert any(e['model']=='gpt-6-luna' and e['seat']==1 for e in calls),number
            assert any(e.get('kind')=='game_start' and e.get('seat_1_mode')=='model' for e in rows),number
            # Seat #1 is a regular agent: one turn per nomination plus at most one reply, like every seat.
            per_attempt={}
            for e in rows:
                if e.get('kind')!='game_action': continue
                for m in e.get('new_messages',[]):
                    key=(e.get('round'),e.get('attempt'),m.get('seat'))
                    per_attempt[key]=per_attempt.get(key,0)+1
            assert any(seat==1 for (_,_,seat) in per_attempt),number
            assert all(n<=2 for n in per_attempt.values()),('a seat spoke more than turn+reply in one nomination',number,
                {k:v for k,v in per_attempt.items() if v>2})
        print(f'PASS: 10 six-agent mock-API games completed (two DeepSeek), {stats["games_all_mock_success"]} had no fallbacks; zero falsely classified as real live games')
finally:srv.shutdown()
