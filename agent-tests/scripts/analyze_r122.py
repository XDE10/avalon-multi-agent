#!/usr/bin/env python3
"""Audit aggregates only: no prompts, keys, or raw private conversations."""
import argparse
import collections
import json
import statistics
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
def analyze(path):
    counts=collections.Counter()
    models=collections.defaultdict(collections.Counter)
    latency=collections.defaultdict(list)
    failures=0
    for line in path.read_text(encoding="utf-8").splitlines():
        try: row=json.loads(line)
        except json.JSONDecodeError: failures+=1;continue
        kind=row.get("kind","?")
        counts[kind]+=1
        if kind=="model_call":
            name=str(row.get("model","unknown"))
            m=models[name]
            m["calls"]+=1
            m["success"]+=int(row.get("outcome")=="success")
            m["retries"]+=int(row.get("retries",0) or 0)
            m["physical_requests"]+=int(row.get("physical_http_requests",0) or 0)
            m["usage_incomplete"]+=int(not row.get("usage_complete",False))
            usage=row.get("usage") or {}
            m["input_tokens"]+=int(usage.get("input_tokens",0) or 0)
            m["output_tokens"]+=int(usage.get("output_tokens",0) or 0)
            for attempt in row.get("attempts",[]):
                if attempt.get("finish_reason"):m["finish:"+str(attempt["finish_reason"])]+=1
                if attempt.get("outcome"):m["attempt:"+str(attempt["outcome"])]+=1
            if isinstance(row.get("latency_ms"),(int,float)):latency[name].append(row["latency_ms"])
        if kind=="agent_fallback":
            models[str(row.get("model","unknown"))]["fallbacks"]+=1
        if kind=="team_review" and row.get("changed"):counts["team_changed"]+=1
    summary={"source":str(path),"games_finished":counts["game_end"],"games_failed":counts["game_error"],
      "team_reviews":counts["team_review"],"team_changed":counts["team_changed"],
      "public_fact_conflicts":counts["public_fact_conflict"],
      "action_consistency_warnings":counts["action_consistency_warning"],
      "fallbacks":counts["agent_fallback"],"invalid_lines":failures,"models":{}}
    for name,m in sorted(models.items()):
        d=dict(m);t=sorted(latency[name])
        if t:
            d["median_latency_ms"]=round(statistics.median(t),2)
            d["p95_latency_ms"]=round(t[min(len(t)-1,int((len(t)-1)*.95))],2)
        summary["models"][name]=d
    return summary
def main():
    p=argparse.ArgumentParser()
    p.add_argument("source",nargs="?",type=Path)
    p.add_argument("--out",type=Path,default=ROOT/"reports"/"r122_analysis.json")
    a=p.parse_args()
    src=a.source
    if src is None:
        candidates=list((ROOT/"reports").glob("*/events.jsonl"))
        if not candidates:p.error("No audit; pass events.jsonl path")
        src=max(candidates,key=lambda p:p.stat().st_mtime)
    if not src.is_file():p.error("Source not found: "+str(src))
    a.out.parent.mkdir(parents=True,exist_ok=True)
    result=json.dumps(analyze(src),ensure_ascii=False,indent=2)
    a.out.write_text(result,encoding="utf-8")
    print(result)
if __name__=="__main__":main()
