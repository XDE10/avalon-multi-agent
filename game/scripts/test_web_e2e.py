#!/usr/bin/env python3
"""Offline R13 HTTP end-to-end, including a complete human+five-bot game."""
from collections import Counter
import json
import os
import re
import socket
import subprocess
import threading
import time
import urllib.parse
import urllib.request
import urllib.error
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
RUNTIME=ROOT/"runtime"
REPORTS=ROOT/"reports"/"r13-web-e2e"
RUNTIME.mkdir(parents=True,exist_ok=True)
REPORTS.mkdir(parents=True,exist_ok=True)
LOCAL_HTTP=urllib.request.build_opener(urllib.request.ProxyHandler({}))
API_CAPABILITY=""
def port():
    with socket.socket() as s:
        s.bind(("127.0.0.1",0))
        return s.getsockname()[1]
def http(base,path,data=None,origin=None,timeout=25,capability=None):
    body=urllib.parse.urlencode(data).encode() if data is not None else None
    headers={"Content-Type":"application/x-www-form-urlencoded","Origin":origin or base} if data is not None else {}
    selected=API_CAPABILITY if capability is None else capability
    if selected:headers["X-Avalon-Capability"]=selected
    req=urllib.request.Request(base+path,data=body,headers=headers)
    try:
        with LOCAL_HTTP.open(req,timeout=timeout) as r:
            b=r.read()
            return r.status,json.loads(b) if "application/json" in r.headers.get("Content-Type","") else b.decode("utf-8","replace")
    except urllib.error.HTTPError as ex:
        return ex.code,ex.read().decode("utf-8","replace")
def action(base,name,**kwargs):
    code,r=http(base,"/api/action",{"action":name,**kwargs})
    assert code==200 and r.get("ok"),(name,code,r)
    return r["state"]
def bootstrap(base,log_path,deadline):
    pattern=re.compile(r"private launch URL: (http://127\.0\.0\.1:\d+/bootstrap/[A-Za-z0-9_-]+)")
    while time.monotonic()<deadline:
        match=pattern.search(log_path.read_text(encoding="utf-8",errors="replace"))
        if match:
            private_url=match.group(1)
            with LOCAL_HTTP.open(private_url,timeout=5) as response:
                html=response.read().decode("utf-8")
            capability=re.search(r'<meta name="avalon-capability" content="([A-Za-z0-9_-]+)">',html)
            assert capability,"Bootstrap response omitted API capability"
            return private_url,capability.group(1)
        time.sleep(.1)
    raise AssertionError("Private launch URL not emitted")
def play(base):
    c,s=http(base,"/api/state")
    assert c==200 and s["phase"]=="LOBBY" and "selfRole" not in s
    assert http(base,"/")[0]==200
    assert http(base,"/api/action",{"action":"START"},origin="http://malicious.example")[0]==403
    s=action(base,"START")
    s=action(base,"DRAW",slot="0")
    role=s["selfRole"]
    assert "reveal" not in s
    assert all("role" not in player for player in s["players"])
    s=action(base,"CONTINUE")
    steps=0
    while s["phase"]!="FINISHED":
        steps+=1
        assert steps<600,("Deadlocked",s["phase"])
        phase=s["phase"]
        if phase=="DISCUSSION":
            if s["awaitingProposal"]:
                s=action(base,"PROPOSE",team=",".join(map(str,range(1,s["teamSize"]+1))))
            elif s["humanTurn"]:
                s=action(base,"SAY",text="#2 你上轮为啥投反对？")
            elif s["speakingRemaining"]>0:
                s=action(base,"NEXT_SPEAKER")
            else:
                s=action(base,"OPEN_VOTE")
                assert s["proposalFinalized"]
                assert any(x["kind"]=="TEAM_CONFIRMED" for x in s["publicEvidence"])
        elif phase=="VOTE":
            assert s["votes"]=={},("Early vote leak",s["votes"])
            s=action(base,"VOTE",approve="true")
            assert len(s["votes"])==6
        elif phase=="QUEST":
            s=action(base,"MISSION",fail="false")
        elif phase=="ASSASSINATE" and s["humanTurn"]:
            s=action(base,"PASS")
        elif phase=="ASSASSINATE" and s["speakingRemaining"]>0:
            s=action(base,"NEXT_SPEAKER")
        elif phase=="ASSASSINATE" and role=="ASSASSIN":
            excluded=set(s.get("knownAllySeats",[]))
            target=next(x for x in range(2,7) if x not in excluded)
            s=action(base,"ASSASSINATE",target=str(target))
        elif phase in ("VOTE_REVEAL","QUEST_REVEAL","ASSASSINATE"):
            s=action(base,"CONTINUE")
        else:raise AssertionError("Unexpected phase: "+str(phase))
        if s["phase"]!="FINISHED":assert "reveal" not in s,"Premature role reveal"
    assert s["winner"] in ("GOOD","EVIL") and len(s["reveal"])==6
    assert any(x["kind"]=="GAME_OVER" for x in s["publicEvidence"])
    result={"completed":True,"actions":steps,"winner":s["winner"],
        "votes":len(s["voteHistory"]),"quests":len(s["quests"]),
        "proposalRevisions":s["proposalRevisions"]}
    (REPORTS/"e2e_summary.json").write_text(json.dumps(result,indent=2),encoding="utf-8")
    print("PASS R13 complete HTTP game:",json.dumps(result))

def check_web_model_api(base, calls):
    choices={
        "opencode_go":("OPENCODE_GO_CONFIGURED",{
            "mimo-v2.6-flash","mimo-v2.5","qwen3.8-flash","minimax-m3.1-flash"}),
        "deepseek":("DEEPSEEK_CONFIGURED",{"deepseek-flash"}),
        "glm":("GLM_CONFIGURED",{"glm-4.7-flash"}),
    }
    previous=http(base,"/api/state")[1]["aiMode"]
    code,response=http(base,"/api/action",{"action":"SET_MODEL_API","provider":"unknown","key":"not-a-real-key"})
    assert code==200 and not response["ok"]
    code,_=http(base,"/api/action",{"action":"SET_MODEL_API","provider":"glm","key":"not-a-real-key"},
        origin="https://example.invalid")
    assert code==403
    for provider,(mode,models) in choices.items():
        key=f"test-browser-key-{provider}"
        before=len(calls)
        saved=action(base,"SET_MODEL_API",provider=provider,key=key)
        assert saved["aiMode"]==previous and saved["modelApi"]["provider"]==provider
        assert key not in json.dumps(saved)
        assert key not in json.dumps(http(base,"/api/state")[1])
        action(base,"RESTART")
        s=action(base,"DRAW",slot="0")
        assert s["aiMode"]==mode
        s=action(base,"CONTINUE")
        if s["awaitingProposal"]:
            s=action(base,"PROPOSE",team="1,2")
        while s["speakingRemaining"]:
            s=action(base,"PASS" if s["humanTurn"] else "NEXT_SPEAKER")
        s=action(base,"OPEN_VOTE")
        assert s["phase"]=="VOTE"
        s=action(base,"VOTE",approve="true")
        bot_approval=provider!="opencode_go"
        assert s["phase"]=="VOTE_REVEAL" and s["approved"]==bot_approval
        assert s["votes"]=={str(seat): seat==1 or bot_approval for seat in range(1,7)}
        observed=calls[before:]
        speech=[row for row in observed if not row["tool"]]
        assert len(speech)==5 and {row["model"] for row in speech}==models,observed
        assert all(row["authorization"]==f"Bearer {key}" and row["provider"]==provider for row in observed)
        votes=[row for row in observed if row["tool"]=="cast_vote"]
        assert len(votes)==5
        if provider=="opencode_go":
            assert len({row["session"] for row in speech})==5
            assert all((row["session"] or "").startswith("ses_") for row in observed)
            assert Counter((row["session"],row["model"]) for row in speech)==Counter(
                (row["session"],row["model"]) for row in votes)
            assert all(row["user_agent"]=="avalon-singleplayer/1.0" for row in observed)
        else:
            assert all(row["thinking"]=={"type":"disabled"} for row in observed)
        if provider=="glm":
            assert all(row["choice"]=="auto" and row["toolCount"]==1 for row in observed if row["tool"])
        previous=mode
    cleared=action(base,"CLEAR_MODEL_API")
    assert cleared["modelApi"]["provider"]=="" and cleared["aiMode"]==previous
    assert action(base,"RESTART")["aiMode"]=="RULE_BOT"
    print("PASS browser API settings, all five seats and three provider routes")

def mock_model_server(calls):
    class Provider(BaseHTTPRequestHandler):
        def log_message(self,*args):
            pass

        def do_POST(self):
            body=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            provider,format=self.path.strip("/").split("/")
            choice=body.get("tool_choice")
            tools=body.get("tools",[])
            tool=None
            if isinstance(choice,dict):
                tool=choice.get("name") or choice.get("function",{}).get("name")
            elif choice=="auto":
                tool=tools[0]["function"]["name"]
            calls.append(dict(provider=provider,model=body["model"],tool=tool,choice=choice,
                thinking=body.get("thinking"),toolCount=len(tools),
                authorization=self.headers.get("Authorization"),user_agent=self.headers.get("User-Agent"),
                session=self.headers.get("x-opencode-session")))
            text="这队我先投赞成。两个人都有机会说清自己的想法，任务出来以后我们再对照这轮票。"
            args={"approve":provider!="opencode_go"} if tool=="cast_vote" else {"team":[1,2]}
            if format=="messages":
                response={"stop_reason":"tool_use" if tool else "end_turn","content":[
                    {"type":"tool_use","name":tool,"input":args} if tool else {"type":"text","text":text}]}
            else:
                message={"content":text}
                if tool:
                    message={"tool_calls":[{"type":"function","function":{"name":tool,"arguments":json.dumps(args)}}]}
                response={"choices":[{"finish_reason":"tool_calls" if tool else "stop","message":message}]}
            response["usage"]={"prompt_tokens":100,"completion_tokens":30}
            encoded=json.dumps(response).encode()
            self.send_response(200)
            self.send_header("Content-Type","application/json")
            self.send_header("Content-Length",str(len(encoded)))
            self.end_headers()
            self.wfile.write(encoded)
    return ThreadingHTTPServer(("127.0.0.1",0),Provider)

def main():
    global API_CAPABILITY
    env={k:v for k,v in os.environ.items() if not k.endswith("API_KEY")}
    calls=[]
    mock=mock_model_server(calls)
    threading.Thread(target=mock.serve_forever,daemon=True).start()
    local=f"http://127.0.0.1:{mock.server_port}"
    env.update({"AVALON_PROVIDER":"glm","GLM_API_KEY":"","OPENCODE_GO_API_KEY":"",
        "AVALON_ALLOW_TEST_ENDPOINT":"1","AVALON_AUDIT_COST_STOP_USD":"0",
        "OPENCODE_GO_CHAT_ENDPOINT":local+"/opencode_go/chat",
        "OPENCODE_GO_MESSAGES_ENDPOINT":local+"/opencode_go/messages",
        "DEEPSEEK_ENDPOINT":local+"/deepseek/chat","GLM_ENDPOINT":local+"/glm/chat"})
    p=port()
    base="http://127.0.0.1:"+str(p)
    log_path=RUNTIME/"web-e2e-server.log"
    with log_path.open("w") as log:
        server=subprocess.Popen(["java","-cp","bin","-Davalon.web=web","avalon.Server",str(p)],
            cwd=ROOT,env=env,stdout=log,stderr=subprocess.STDOUT)
        try:
            deadline=time.monotonic()+45
            private_url,API_CAPABILITY=bootstrap(base,log_path,deadline)
            assert http(base,"/api/state",capability="")[0]==401
            assert http(base,"/api/state",capability="invalid-capability")[0]==401
            try:
                LOCAL_HTTP.open(private_url,timeout=5)
                raise AssertionError("Private launch URL was reusable")
            except urllib.error.HTTPError as ex:
                assert ex.code==410
            while time.monotonic()<deadline:
                if server.poll() is not None:raise AssertionError("Server exited")
                try:
                    if http(base,"/api/state",timeout=1)[0]==200:break
                except (urllib.error.URLError,TimeoutError):
                    time.sleep(.1)
            else:raise AssertionError("Server launch timeout")
            play(base)
            check_web_model_api(base,calls)
        finally:
            server.terminate()
            try:server.wait(timeout=5)
            except subprocess.TimeoutExpired:server.kill()
            mock.shutdown()
            mock.server_close()
if __name__=="__main__":main()
