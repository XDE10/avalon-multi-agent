#!/usr/bin/env python3
"""Offline R13 HTTP end-to-end, including a complete human+five-bot game."""
import json
import os
import socket
import subprocess
import time
import urllib.parse
import urllib.request
import urllib.error
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
RUNTIME=ROOT/"runtime"
REPORTS=ROOT/"reports"/"r13-web-e2e"
RUNTIME.mkdir(parents=True,exist_ok=True)
REPORTS.mkdir(parents=True,exist_ok=True)
def port():
    with socket.socket() as s:
        s.bind(("127.0.0.1",0))
        return s.getsockname()[1]
def http(base,path,data=None,origin=None):
    body=urllib.parse.urlencode(data).encode() if data is not None else None
    headers={"Content-Type":"application/x-www-form-urlencoded","Origin":origin or base} if data is not None else {}
    req=urllib.request.Request(base+path,data=body,headers=headers)
    try:
        with urllib.request.urlopen(req,timeout=25) as r:
            b=r.read()
            return r.status,json.loads(b) if "application/json" in r.headers.get("Content-Type","") else b.decode("utf-8","replace")
    except urllib.error.HTTPError as ex:
        return ex.code,ex.read().decode("utf-8","replace")
def action(base,name,**kwargs):
    code,r=http(base,"/api/action",{"action":name,**kwargs})
    assert code==200 and r.get("ok"),(name,code,r)
    return r["state"]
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
def main():
    env={k:v for k,v in os.environ.items() if not k.endswith("API_KEY")}
    env.update({"AVALON_PROVIDER":"glm","GLM_API_KEY":"","OPENCODE_GO_API_KEY":""})
    p=port()
    base="http://127.0.0.1:"+str(p)
    with (RUNTIME/"web-e2e-server.log").open("w") as log:
        server=subprocess.Popen(["java","-cp","bin","-Davalon.web=web","avalon.Server",str(p)],
            cwd=ROOT,env=env,stdout=log,stderr=subprocess.STDOUT)
        try:
            for _ in range(60):
                if server.poll() is not None:raise AssertionError("Server exited")
                try:
                    if http(base,"/api/state")[0]==200:break
                except (urllib.error.URLError,TimeoutError):
                    time.sleep(.1)
            else:raise AssertionError("Server launch timeout")
            play(base)
        finally:
            server.terminate()
            try:server.wait(timeout=5)
            except subprocess.TimeoutExpired:server.kill()
if __name__=="__main__":main()
