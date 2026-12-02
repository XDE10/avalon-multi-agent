#!/usr/bin/env python3
"""R12.1 offline contract tests: deadline, per-HTTP usage, 429/502 retries, dedup."""
import json
import os
import stat
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from analyze_10_games import analyze

ROOT=Path(__file__).resolve().parents[1]
RUNTIME=ROOT/'runtime'
RUNTIME.mkdir(parents=True,exist_ok=True)
current={'scenario':'usage','requests':0}

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        current['requests']+=1
        idx=current['requests']
        scenario=current['scenario']
        body=self.rfile.read(int(self.headers.get('Content-Length','0')))
        assert b'dummy_key' not in body
        if scenario=='deadline':time.sleep(0.85)
        if scenario=='slow_recover' and idx<=2:time.sleep(0.80)
        if scenario=='timeout_timeout_recover' and idx==1:time.sleep(5.35)
        if scenario=='timeout_timeout_recover' and idx==2:time.sleep(11.35)
        if scenario=='invalid_vote':
            status=200;content='{"approve":"maybe"}'
        elif scenario in ('usage','slow_recover','timeout_timeout_recover') and idx<=2:
            status=502;content=''
        elif scenario=='empty' and idx==1:
            status=200;content=''
        elif scenario=='deadline':
            status=502;content=''
        elif scenario in ('429','429_unknown') and idx==1:
            status=429;content=''
        elif scenario in ('cost_stop','http_cap'):
            status=502;content=''
        else:
            status=200;content='{"approve":true}'
        usage={'prompt_tokens':idx*10,'completion_tokens':idx*20}
        if status==200:
            obj={'choices':[{'message':{'content':content}}],'usage':usage}
        else:
            obj={'error':{'code':'mock_failure','type':'test_only'}}
            if not (scenario=='429_unknown' and idx==1):
                obj['usage']=usage
        payload=json.dumps(obj).encode()
        try:
            self.send_response(status)
            self.send_header('Content-Type','application/json')
            self.send_header('Content-Length',str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        except (BrokenPipeError,ConnectionResetError):pass
    def log_message(self,*_):pass

class Server(ThreadingHTTPServer):
    daemon_threads=True
    request_queue_size=128

server=Server(('127.0.0.1',0),Handler)
thread=threading.Thread(target=server.serve_forever,daemon=True)
thread.start()
try:
    with tempfile.TemporaryDirectory(prefix='r121_',dir=str(RUNTIME)) as td:
        tmp=Path(td)
        expected={
            'usage':(3,60,120,'success'),
            'http_cap':(1,10,20,'http_502'),
            'slow_recover':(3,60,120,'success'),
            'timeout_timeout_recover':(3,30,60,'success'),
            'empty':(2,30,60,'success'),
            '429':(2,30,60,'success'),
            'invalid_vote':(3,60,120,'tool_invalid_finish_reason'),
        }
        for case in ('usage','http_cap','slow_recover','timeout_timeout_recover','empty','429','429_unknown','deadline','invalid_vote','cost_stop'):
            current.update(scenario=case,requests=0)
            audit=tmp/(case+'.jsonl')
            env=os.environ.copy()
            env.update(AVALON_PROVIDER='opencode_go',OPENCODE_GO_API_KEY='dummy_key_for_localhost',
                       OPENCODE_GO_CHAT_ENDPOINT='http://127.0.0.1:%d/chat/completions'%server.server_address[1],
                       AVALON_SEAT_2_MODEL='deepseek-v4.1-flash',AVALON_AUDIT_FILE=str(audit),
                       AVALON_AI_DECISION_TIMEOUT_SECONDS='10',AVALON_AI_TIMEOUT_SECONDS='5')
            env.update(AVALON_DEEPSEEK_FALLBACK_ENABLED='0', JUFLOW_API_KEY='')
            env.pop('AVALON_REAL_AUDIT_MAX_TOTAL_CALLS',None)
            env.pop('AVALON_AUDIT_COST_STOP_USD',None)
            env.pop('AVALON_AUDIT_INITIAL_COST_USD',None)
            if case=='429_unknown':env['AVALON_AUDIT_COST_STOP_USD']='2.00'
            if case=='cost_stop':
                env['AVALON_AUDIT_COST_STOP_USD']='0.01'
                env['AVALON_AUDIT_INITIAL_COST_USD']='0.0099'
            if case=='http_cap':env['AVALON_REAL_AUDIT_MAX_TOTAL_CALLS']='1'
            budget=2300 if case=='deadline' else (20000 if case=='timeout_timeout_recover' else 10000)
            if case=='timeout_timeout_recover':env['AVALON_AI_TIMEOUT_SECONDS']='5'
            result=subprocess.run(['java','-cp',str(ROOT/'bin'),'avalon.R121GatewayHarness',
                                   'invalid_vote' if case=='invalid_vote' else 'usage',str(budget)],
                                  cwd=str(ROOT),env=env,capture_output=True,text=True,timeout=25)
            assert result.returncode==0,(case,result.stderr)
            rows=[json.loads(x) for x in audit.read_text().splitlines() if x.strip()]
            calls=[x for x in rows if x.get('kind')=='model_call']
            assert len(calls)==1,(case,rows)
            call=calls[0]
            if case in expected:
                n,ins,outs,outcome=expected[case]
                assert call['outcome']==outcome,(case,call['outcome'])
                assert call['physical_http_requests']==n,(case,call['physical_http_requests'])
                assert call['usage']['input_tokens']==ins and call['usage']['output_tokens']==outs,(case,call['usage'])
                assert call['usage']['usage_missing_attempts']==(2 if case=='timeout_timeout_recover' else 0),case
                assert len(call['attempts'])==n,case
                assert all('latency_ms' in a for a in call['attempts']),case
                if case=='timeout_timeout_recover':
                    assert [a['outcome'] for a in call['attempts'][:2]]==['timeout','timeout'],call['attempts']
                    assert not any(a['usage_reported'] for a in call['attempts'][:2]),call['attempts']
                else:assert all(a['usage_reported'] for a in call['attempts']),case
            elif case=='deadline':
                ms=int(result.stdout.split('ELAPSED_MS=')[1].strip().splitlines()[0])
                assert ms<2900,(case,ms)
                assert call['physical_http_requests']<=2,call
                assert call['outcome']!='success',call
            if case=='http_cap':
                assert call['followup_not_sent_outcome']=='global_test_http_budget_exhausted',call
                assert call['physical_http_requests']==1,call
            if case=='429_unknown':
                assert call['physical_http_requests']==1,call
                assert call['outcome']=='http_429',call
                assert call['http_status']==429,call
                assert call['followup_blocked_by_cost_guard'] is True,call
                assert call['followup_not_sent_outcome']=='cost_budget_stop_or_usage_unknown',call
                assert call['usage']['usage_missing_attempts']==1,call
            if case=='cost_stop':
                assert call['physical_http_requests']==0,call
                assert current['requests']==0,current
                assert call['outcome']=='cost_budget_stop_or_usage_unknown',call
                assert call['followup_blocked_by_cost_guard'] is False,call
            if case=='invalid_vote':
                invalid=[r for r in rows if r.get('kind')=='model_validation_failure']
                fallbacks=[r for r in rows if r.get('kind')=='agent_fallback']
                assert len(invalid)==1 and len(fallbacks)==1,(invalid,fallbacks)
                assert invalid[0]['action_id']==fallbacks[0]['action_id']==call['action_id'],rows
            print('PASS R12.1',case,'HTTP=',call['physical_http_requests'],
                  'tokens=',call['usage'].get('input_tokens'),call['usage'].get('output_tokens'),
                  'outcome=',call['outcome'])
        # Writer must enforce the same once-per-action invariant, even if a cancelled
        # CompletableFuture worker logs after the Game coordinator logged fallback.
        writer_audit=tmp/'private-audit'/'writer.jsonl'
        writer_env=os.environ.copy();writer_env['AVALON_AUDIT_FILE']=str(writer_audit)
        subprocess.run(['java','-cp',str(ROOT/'bin'),'avalon.R121AuditHarness'],
                       env=writer_env,check=True,cwd=str(ROOT),timeout=5)
        if os.name=='posix':
            assert stat.S_IMODE(writer_audit.parent.stat().st_mode)==0o700,oct(writer_audit.parent.stat().st_mode)
            assert stat.S_IMODE(writer_audit.stat().st_mode)==0o600,oct(writer_audit.stat().st_mode)
        writer_rows=[json.loads(x) for x in writer_audit.read_text().splitlines()]
        assert sum(x['kind']=='agent_fallback' for x in writer_rows)==1,writer_rows
        assert sum(x['kind']=='model_validation_failure' for x in writer_rows)==1,writer_rows
        # Owned legacy files are made private before appending, preserving their existing rows.
        existing_audit=tmp/'existing.jsonl'
        existing_audit.write_text('{"kind":"existing"}\n',encoding='utf-8')
        if os.name=='posix':existing_audit.chmod(0o666)
        existing_env=os.environ.copy();existing_env['AVALON_AUDIT_FILE']=str(existing_audit)
        subprocess.run(['java','-cp',str(ROOT/'bin'),'avalon.R121AuditHarness'],
                       env=existing_env,check=True,cwd=str(ROOT),timeout=5)
        existing_rows=[json.loads(x) for x in existing_audit.read_text().splitlines()]
        assert existing_rows[0]['kind']=='existing',existing_rows
        assert sum(x['kind']=='agent_fallback' for x in existing_rows)==1,existing_rows
        if os.name=='posix':assert stat.S_IMODE(existing_audit.stat().st_mode)==0o600,oct(existing_audit.stat().st_mode)
        # A configured link must fail closed without disclosing an event to its target.
        if os.name=='posix':
            link_target=tmp/'link-target.jsonl';link_target.write_text('sentinel\n',encoding='utf-8')
            link_path=tmp/'audit-link.jsonl';link_path.symlink_to(link_target)
            link_env=os.environ.copy();link_env['AVALON_AUDIT_FILE']=str(link_path)
            linked=subprocess.run(['java','-cp',str(ROOT/'bin'),'avalon.R121AuditHarness'],
                                  env=link_env,cwd=str(ROOT),timeout=5,capture_output=True,text=True)
            assert linked.returncode!=0,linked.stdout
            assert link_target.read_text(encoding='utf-8')=='sentinel\n'
        print('PASS R12.1 audit writer permissions, link rejection, and fallback dedup')
        # Analyzer backward compatibility + action-id dedup, distinct validation failures.
        doc=tmp/'analysis.jsonl'
        events=[{'kind':'game_start','game':1,'seat_1_mode':'script'},
                {'kind':'model_validation_failure','game':1,'action_id':'v1','seat':2},
                {'kind':'agent_fallback','game':1,'action_id':'v1','seat':2,'reason':'invalid_json'},
                {'kind':'agent_fallback','game':1,'action_id':'v1','seat':2,'reason':'invalid_json'},
                {'kind':'game_end','game':1,'winner':'GOOD'}]
        doc.write_text('\n'.join(json.dumps(e) for e in events),encoding='utf-8')
        summary,_=analyze(doc)
        game=summary['games'][0]
        assert game['agent_fallback']==1 and game['validation_failure_events']==1 and game['duplicate_fallback_events']==1,game
        print('PASS R12.1 analyzer action-id dedup')
finally:
    server.shutdown();server.server_close()
