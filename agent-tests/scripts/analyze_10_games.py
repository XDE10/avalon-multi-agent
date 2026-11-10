#!/usr/bin/env python3
"""Local-only audit report for real model games. Never requires or prints API keys."""
from __future__ import annotations
import collections, json, re, statistics, sys
from pathlib import Path

# USD / 1M tokens; nominal values, not a receipt. Caching/Go allowance can differ.
RATES={
 'gpt-6-luna':(.10,.50),
 'gpt-5.4-nano':(.20,1.25),
 'deepseek-v4.1-flash':(.30,1.20),
 'glm-5.3-flash':(.15,.50),
 'glm-5.3':(1.40,4.40),
 'qwen3.8-flash':(.15,.47),
 'minimax-m3':(.30,1.20),
 'claude-haiku-5-5':(.10,.50),
 'mimo-v2.6-flash-free':(.0,.0),
 'mimo-v2.6-flash':(.14,.28),
 'beam-free':(.0,.0),
 'mimo-v2.5':(.14,.28),
 'mimo-v2.6-pro':(.435,.87),
 'minimax-m3.1-flash':(.30,1.20),
}
def sent_attempts(event):
    """Return sent HTTP attempts, or None for legacy rows without attempt detail."""
    rows=event.get('attempts')
    if not isinstance(rows,list):
        return None
    return [a for a in rows if isinstance(a,dict) and a.get('request_sent',True) is not False]

def physical_request_count(event):
    rows=sent_attempts(event)
    if rows is not None:
        return len(rows)
    raw=event.get('physical_http_requests')
    if isinstance(raw,(int,float)):
        return max(0,int(raw))
    # Older events without request-level detail: a logical call may have been
    # blocked locally before HTTP. Never invent one HTTP request for that case.
    if event.get('outcome') in ('cost_budget_stop_or_usage_unknown','not_configured',
                                'quota_calls_exhausted','deadline_exhausted'):
        return 0
    return 1 if event.get('http_status',0) not in (0,None) else 0

def analyze(path:Path):
    events=[]
    for line in path.read_text(encoding='utf-8').splitlines():
        try:events.append(json.loads(line))
        except json.JSONDecodeError:continue
    by_game=collections.defaultdict(list)
    for e in events:by_game[int(e.get('game',0))].append(e)
    preflight=[e for e in by_game[0] if e.get('kind')=='model_call']
    per_game=[]
    aggregated=collections.defaultdict(lambda: {
        'attempts':0,'successes':0,'recovered_via_retry':0,'physical_requests':0,
        'failures':collections.Counter(),'in_tokens':0,'out_tokens':0,'latencies':[],'reported_allowance':[],
        'usage_missing_attempts':0,'usage_reported_attempts':0,'physical_failures':collections.Counter(),
        'native_tool_requests':0,'native_tool_protocol_errors':0,'native_to_legacy_decisions':0,
        'cost_guard_blocked_calls':0,'cost_guard_blocked_without_http':0,'cost_guard_blocked_after_http':0,
        'providers':set()
    })
    provider_aggregated=collections.defaultdict(lambda:{
        'requests':0,'successes':0,'failures':collections.Counter(),'input_tokens':0,
        'output_tokens':0,'usage_reported_attempts':0,'usage_missing_attempts':0,
        'native_tool_requests':0,'latencies':[],'nominal_estimated_usd':0.0,
        'unknown_priced_requests':0,'models':set()
    })
    physical_count_mismatches=[]
    for g in sorted(i for i in by_game if i>0):
        ev=by_game[g]
        calls=[e for e in ev if e.get('kind')=='model_call']
        raw_fallbacks=[e for e in ev if e.get('kind')=='agent_fallback']
        seen_fallback_ids=set()
        fallbacks=[]
        for i,event in enumerate(raw_fallbacks):
            # Legacy rows lack action_id; do not accidentally collapse separate actions.
            action_id=event.get('action_id') or f'legacy_fallback_{i}'
            if action_id in seen_fallback_ids:continue
            seen_fallback_ids.add(action_id)
            fallbacks.append(event)
        validation_failures=[e for e in ev if e.get('kind')=='model_validation_failure']
        actions=[e for e in ev if e.get('kind')=='game_action']
        ends=[e for e in ev if e.get('kind')=='game_end']
        failures=[e for e in calls if e.get('outcome')!='success']
        call_http_counts={id(e):physical_request_count(e) for e in calls}
        for event in calls:
            rows=sent_attempts(event)
            recorded=event.get('physical_http_requests')
            if rows is not None and isinstance(recorded,(int,float)) and int(recorded)!=len(rows):
                physical_count_mismatches.append({
                    'game':g,'seat':event.get('seat'),'model':event.get('model'),
                    'recorded':int(recorded),'derived_from_sent_attempts':len(rows)
                })
        recovered=[e for e in calls if e.get('outcome')=='success' and call_http_counts[id(e)]>1]
        participants={e['model'] for e in calls if e.get('outcome')=='success'}
        mode=next((e.get('seat_1_mode') for e in ev if e.get('kind')=='game_start'),'script')
        by_seat={e.get('seat'):e.get('model') for e in calls if e.get('seat') in (1,2,3,4,5,6)}
        required=set(by_seat.values())
        expected_seats=set(range(1,7)) if mode=='model' else set(range(2,7))
        # Two deliberate duplications are permitted: seats 2/6 share DS, seats 3/4 share GLM-5.3-Flash.
        model_seats=collections.defaultdict(list)
        for seat_id,model_id in by_seat.items():model_seats[model_id].append(seat_id)
        permitted_duplicates=all(
            len(seats)==1
            or (model_id=='deepseek-v4.1-flash' and sorted(seats)==[2,6])
            or (model_id=='glm-5.3-flash' and sorted(seats)==[3,4])
            for model_id,seats in model_seats.items())
        seat_coverage=set(by_seat)==expected_seats and permitted_duplicates
        stable_assignments=all(e.get('model')==by_seat.get(e.get('seat')) for e in calls)
        official_calls=bool(calls) and all(e.get('endpoint_official') is True for e in calls)
        complete=bool(ends)
        strict_live=complete and official_calls and not failures and not fallbacks and seat_coverage and stable_assignments and participants==required
        all_mock_success=complete and not official_calls and not failures and not fallbacks and seat_coverage and stable_assignments and participants==required
        texts=[m.get('text','') for e in actions for m in e.get('new_messages',[]) if isinstance(m,dict) and (mode=='model' or m.get('seat')!=1)]
        generic=len({x.strip() for x in texts})/len(texts) if texts else 0
        known_debugs=[t for t in texts if re.search(r'\{\s*\d+\s*=|\[[1-6],\s*[1-6]\]|\btrue\b|\bfalse\b',t)]
        interactive_hits=sum(1 for t in texts if re.search(r'#[1-6]|张仁祥|赵康|赵晨兴|秦鉴|乔孟龙|朱泰宇|队长|上一轮|上轮|提名|票型',t))
        complete_punct=sum(1 for t in texts if t.strip() and t.strip()[-1] in '。！？!?…~”’」』）)')
        guard_blocked=[e for e in calls if e.get('outcome')=='cost_budget_stop_or_usage_unknown' or e.get('followup_blocked_by_cost_guard') is True]
        guard_blocked_without_http=[e for e in guard_blocked if call_http_counts[id(e)]==0]
        guard_blocked_after_http=[e for e in guard_blocked if call_http_counts[id(e)]>0]
        per_game.append({
           'game':g,'completed':complete,'seat_1_mode':mode,'model_count_required':len(required),
           'strict_full_model_game':strict_live,'all_mock_success':all_mock_success,
           'winner':ends[0].get('winner') if ends else None,
           'human_role':ends[0].get('human_role') if ends else None,
           'actions':len(actions),'model_calls':len(calls),'model_success':len(calls)-len(failures),
           'physical_http_requests':sum(call_http_counts.values()),
           'model_recovered_by_retry':len(recovered),
           'cost_guard_blocked_calls':len(guard_blocked),
           'cost_guard_blocked_without_http':len(guard_blocked_without_http),
           'cost_guard_blocked_after_http':len(guard_blocked_after_http),
           'native_tool_decisions':sum(bool(e.get('requested_tool')) for e in calls),
           'native_tool_http_requests':sum(sum(bool(a.get('native_tool_request'))
               for a in (sent_attempts(e) or []) if isinstance(a,dict)) for e in calls),
           'native_protocol_fallbacks':sum(bool((e.get('usage') or {}).get('native_to_legacy_protocol_fallback'))
               for e in calls),
           'model_fail':len(failures),'agent_fallback':len(fallbacks),
           'validation_failure_events':len(validation_failures),
           'raw_fallback_events':len(raw_fallbacks),
           'duplicate_fallback_events':len(raw_fallbacks)-len(fallbacks),
           'models_successful':sorted(participants),'ai_lines':len(texts),
           'distinct_speech_fraction':round(generic,3),
           'interactive_speech_fraction':round(interactive_hits/len(texts),3) if texts else 0.0,
           'complete_sentence_fraction':round(complete_punct/len(texts),3) if texts else 0.0,
           'debug_format_speech_hits':len(known_debugs),
           'reason_counts':dict(collections.Counter(e.get('reason','unknown') for e in fallbacks)),
        })
        for e in calls:
            a=aggregated[e.get('model','unknown')]
            a['attempts']+=1
            if (e.get('usage') or {}).get('native_to_legacy_protocol_fallback'):
                a['native_to_legacy_decisions']+=1
            sent_rows=sent_attempts(e)
            if sent_rows is not None:
                phys=len(sent_rows)
            else:
                phys=physical_request_count(e)
            a['physical_requests']+=phys
            if e.get('outcome')=='success':
                a['successes']+=1
                if phys>1:a['recovered_via_retry']+=1
            else:a['failures'][str(e.get('outcome'))]+=1
            if e.get('outcome')=='cost_budget_stop_or_usage_unknown' or e.get('followup_blocked_by_cost_guard') is True:
                a['cost_guard_blocked_calls']+=1
                if phys==0:a['cost_guard_blocked_without_http']+=1
                else:a['cost_guard_blocked_after_http']+=1
            if sent_rows is not None:
                # A present attempts array is authoritative, including [] for a
                # locally blocked logical call. Zero-token summary fields are not usage.
                for attempt in sent_rows:
                    provider_id=attempt.get('provider','unknown')
                    provider_model=attempt.get('provider_model') or e.get('effective_model') or e.get('model','unknown')
                    a['providers'].add(provider_id)
                    pa=provider_aggregated[provider_id]
                    pa['requests']+=1
                    pa['models'].add(provider_model)
                    if attempt.get('outcome')=='success':pa['successes']+=1
                    else:pa['failures'][str(attempt.get('outcome'))]+=1
                    if attempt.get('native_tool_request'):pa['native_tool_requests']+=1
                    if isinstance(attempt.get('latency_ms'),(int,float)):
                        pa['latencies'].append(float(attempt['latency_ms']))
                    if attempt.get('usage_reported') is True:
                        pa['usage_reported_attempts']+=1
                        ai=int(attempt.get('input_tokens',0) or 0)
                        ao=int(attempt.get('output_tokens',0) or 0)
                        pa['input_tokens']+=ai;pa['output_tokens']+=ao
                        if provider_id=='juflow':
                            ri=attempt.get('input_usd_per_million')
                            ro=attempt.get('output_usd_per_million')
                            rate=(float(ri),float(ro)) if isinstance(ri,(int,float)) and isinstance(ro,(int,float)) and ri>0 and ro>0 else None
                        else:
                            rate=RATES.get(provider_model)
                        if rate is None:pa['unknown_priced_requests']+=1
                        else:pa['nominal_estimated_usd']+=(ai*rate[0]+ao*rate[1])/1_000_000.0
                    else:pa['usage_missing_attempts']+=1
                    if attempt.get('native_tool_request'):
                        a['native_tool_requests']+=1
                        if str(attempt.get('outcome','')).startswith('tool_'):
                            a['native_tool_protocol_errors']+=1
                    if attempt.get('outcome')!='success':
                        a['physical_failures'][str(attempt.get('outcome'))]+=1
                    if attempt.get('usage_reported') is True:
                        a['usage_reported_attempts']+=1
                        a['in_tokens']+=int(attempt.get('input_tokens',0) or 0)
                        a['out_tokens']+=int(attempt.get('output_tokens',0) or 0)
                        raw=attempt.get('usage') or {}
                        if isinstance(raw,dict) and raw.get('opencode_allowance') is not None:
                            a['reported_allowance'].append(raw.get('opencode_allowance'))
                    else:
                        a['usage_missing_attempts']+=1
                    if isinstance(attempt.get('latency_ms'),(int,float)):
                        a['latencies'].append(float(attempt['latency_ms']))
            else:
                # Legacy rows have no per-attempt detail. Only infer usage when at
                # least one HTTP request is known to have been sent.
                usage=e.get('usage',{})
                has_usage=phys>0 and isinstance(usage,dict) and any(
                    k in usage for k in ('prompt_tokens','input_tokens'))
                if has_usage:
                    a['usage_reported_attempts']+=1
                    a['in_tokens']+=int(usage.get('prompt_tokens',usage.get('input_tokens',0)) or 0)
                    a['out_tokens']+=int(usage.get('completion_tokens',usage.get('output_tokens',0)) or 0)
                    if usage.get('opencode_allowance') is not None:
                        a['reported_allowance'].append(usage.get('opencode_allowance'))
                    a['usage_missing_attempts']+=max(0,phys-1)
                else:
                    a['usage_missing_attempts']+=phys
                if phys>0:
                    a['latencies'].append(float(e.get('latency_ms',0)))
    provider_stats={}
    provider_cost=0.0
    for provider_id,row in provider_aggregated.items():
        provider_cost+=row['nominal_estimated_usd']
        provider_stats[provider_id]={
            'physical_http_requests':row['requests'],'successes':row['successes'],
            'failures':dict(row['failures']),'models':sorted(row['models']),
            'input_tokens':row['input_tokens'],'output_tokens':row['output_tokens'],
            'usage_reported_attempts':row['usage_reported_attempts'],
            'usage_missing_attempts':row['usage_missing_attempts'],
            'native_tool_requests':row['native_tool_requests'],
            'unknown_priced_requests':row['unknown_priced_requests'],
            'latency_median_ms':round(statistics.median(row['latencies']),1) if row['latencies'] else 0,
            'nominal_estimated_usd':round(row['nominal_estimated_usd'],6),
            'cost_estimate_complete':row['usage_missing_attempts']==0 and row['unknown_priced_requests']==0
        }
    model_stats={}
    cost=0
    total_unknown_usage=0
    unknown_priced_models=[]
    for model,r in aggregated.items():
        rate=RATES.get(model,(0,0))
        estimate=0.0 if 'juflow' in r['providers'] else (r['in_tokens']*rate[0]+r['out_tokens']*rate[1])/1_000_000
        if 'juflow' not in r['providers']:cost+=estimate
        total_unknown_usage+=r['usage_missing_attempts']
        if model not in RATES:unknown_priced_models.append(model)
        model_stats[model]={
          'calls':r['attempts'],'success':r['successes'],
          'providers':sorted(r['providers']),
          'provider_cost_breakdown_required':'juflow' in r['providers'],
          'recovered_via_retry':r['recovered_via_retry'],
          'physical_http_requests':r['physical_requests'],
          'cost_guard_blocked_calls':r['cost_guard_blocked_calls'],
          'cost_guard_blocked_without_http':r['cost_guard_blocked_without_http'],
          'cost_guard_blocked_after_http':r['cost_guard_blocked_after_http'],
          'failures':dict(r['failures']),
          'input_tokens':r['in_tokens'],'output_tokens':r['out_tokens'],
          'usage_reported_attempts':r['usage_reported_attempts'],
          'usage_missing_attempts':r['usage_missing_attempts'],
          'physical_failure_outcomes':dict(r['physical_failures']),
          'native_tool_http_requests':r['native_tool_requests'],
          'native_tool_protocol_errors':r['native_tool_protocol_errors'],
          'native_to_legacy_protocol_fallbacks':r['native_to_legacy_decisions'],
          'cost_estimate_complete':r['usage_missing_attempts']==0 and model in RATES and 'juflow' not in r['providers'],
          'latency_median_ms':round(statistics.median(r['latencies']),1) if r['latencies'] else 0,
          'nominal_estimated_usd':round(estimate,5),
          'opencode_allowance_raw_samples':r['reported_allowance'][-3:],
        }
    # Preflight calls are real billable HTTP requests too. Include reported usage
    # in the total; unknown error-response usage remains explicitly a lower bound.
    preflight_input_tokens=0
    preflight_output_tokens=0
    preflight_unknown_usage=0
    preflight_cost=0.0
    preflight_unknown_priced_models=[]
    preflight_diagnostics=[]
    for event in preflight:
        model=event.get('model','unknown')
        attempts=event.get('attempts') or []
        event_in=0
        event_out=0
        for attempt in attempts:
            if not isinstance(attempt,dict) or attempt.get('request_sent',True) is False:
                continue
            provider_id=attempt.get('provider','unknown')
            provider_model=attempt.get('provider_model') or model
            if attempt.get('usage_reported') is True:
                in_tokens=int(attempt.get('input_tokens',0) or 0)
                out_tokens=int(attempt.get('output_tokens',0) or 0)
                preflight_input_tokens+=in_tokens
                preflight_output_tokens+=out_tokens
                event_in+=in_tokens
                event_out+=out_tokens
                if provider_id=='juflow':
                    ri=attempt.get('input_usd_per_million')
                    ro=attempt.get('output_usd_per_million')
                    rate=(float(ri),float(ro)) if isinstance(ri,(int,float)) and isinstance(ro,(int,float)) and ri>0 and ro>0 else None
                else:
                    rate=RATES.get(provider_model)
                if rate is None:
                    priced_key=f'{provider_id}:{provider_model}'
                    if priced_key not in preflight_unknown_priced_models:
                        preflight_unknown_priced_models.append(priced_key)
                else:
                    preflight_cost+=(in_tokens*rate[0]+out_tokens*rate[1])/1_000_000.0
            else:
                preflight_unknown_usage+=1
        last=attempts[-1] if attempts and isinstance(attempts[-1],dict) else {}
        diag=last.get('response_diagnostics') or {}
        event_usage=event.get('usage') or {}
        if not isinstance(event_usage,dict):
            event_usage={}
        preflight_diagnostics.append({
            'seat':event.get('seat'),'model':model,'effective_model':event.get('effective_model'),
            'provider':event.get('provider'),'outcome':event.get('outcome'),
            'http_status':event.get('http_status'),
            'error_code':last.get('error_code'),'error_type':last.get('error_type'),
            'provider_error_classification':last.get('provider_error_classification'),
            'retry_after':diag.get('retry-after'),
            'remaining_requests':diag.get('x-ratelimit-remaining-requests') or diag.get('ratelimit-remaining'),
            'remaining_tokens':diag.get('x-ratelimit-remaining-tokens'),
            'usage_complete':event.get('usage_complete'),
            'input_tokens':event_usage.get('input_tokens',event_in),
            'output_tokens':event_usage.get('output_tokens',event_out),
        })
    cost=provider_cost+preflight_cost
    total_unknown_usage+=preflight_unknown_usage
    for model in preflight_unknown_priced_models:
        if model not in unknown_priced_models:
            unknown_priced_models.append(model)
    required_preflight=6 if any(g['seat_1_mode']=='model' for g in per_game) or any(e.get('seat')==1 for e in preflight) else 5
    preflight_by_seat={}
    for event in preflight:
        preflight_by_seat[event.get('seat')]=event
    successful_last=list(preflight_by_seat.values())
    preflight_models=collections.defaultdict(list)
    for seat_id,event in preflight_by_seat.items():preflight_models[event.get('model')].append(seat_id)
    preflight_distinct=all(
        len(seats)==1
        or (m=='deepseek-v4.1-flash' and sorted(seats)==[2,6])
        or (m=='glm-5.3-flash' and sorted(seats)==[3,4])
        for m,seats in preflight_models.items())
    preflight_coverage=set(preflight_by_seat)==(set(range(1,7)) if required_preflight==6 else set(range(2,7)))
    preflight_cost_safe=(preflight_unknown_usage==0 and not preflight_unknown_priced_models
                         and bool(preflight_by_seat)
                         and all(e.get('usage_complete') is True for e in successful_last))
    result={
      'disclaimer':'Six independent agents may use five model IDs because seats 2/6 share DeepSeek. Seat #1 is simulated, not a human. All-live requires zero model errors and zero agent fallbacks.',
      'preflight_calls':len(preflight),'preflight_pass':preflight_coverage and preflight_distinct and all(e.get('outcome')=='success' and e.get('endpoint_official') is True for e in successful_last),
      'preflight_mock_pass':preflight_coverage and preflight_distinct and all(e.get('outcome')=='success' and e.get('endpoint_official') is False for e in successful_last),
      'preflight_cost_safe':preflight_cost_safe,
      'preflight_input_tokens':preflight_input_tokens,
      'preflight_output_tokens':preflight_output_tokens,
      'preflight_usage_unknown_attempts':preflight_unknown_usage,
      'preflight_nominal_estimated_usd':round(preflight_cost,5),
      'preflight_diagnostics':preflight_diagnostics,
      'games_started':len(per_game),'games_completed':sum(x['completed'] for x in per_game),
      'games_full_six_model':sum(x['strict_full_model_game'] and x['seat_1_mode']=='model' for x in per_game),
      'games_full_five_model_script_baseline':sum(x['strict_full_model_game'] and x['seat_1_mode']=='script' for x in per_game),
      'games_mixed_or_failed':sum(not x['strict_full_model_game'] for x in per_game),
      'games_all_mock_success':sum(x['all_mock_success'] for x in per_game),
      'model_stats':model_stats,'provider_stats':provider_stats,'nominal_total_estimated_usd':round(cost,5),
      'nominal_cost_is_lower_bound':total_unknown_usage>0 or bool(unknown_priced_models) or any(v['unknown_priced_requests']>0 for v in provider_stats.values()),
      'models_without_reference_rate':unknown_priced_models,
      'physical_requests_with_unknown_usage':total_unknown_usage,
      'audit_physical_count_mismatches':physical_count_mismatches,
      'games':per_game,
    }
    lines=['# 阿瓦隆：10 局六模型 API 对局独立审查 (R12 引擎)','',
           '> 默认 #1 也由独立模型扮演；这是六个模型模拟玩家自动对局，不是真人亲自参与。仅在六个独立席位均成功响应（#2/#6 可共享 DeepSeek）、全程无任何回退、且访问官方 HTTPS 端点时，才计为六模型全在线。','',
           f'- 官方 HTTPS API 预检：{len(preflight)} 次，{"通过" if result["preflight_pass"] else "未通过"}',
           f'- 本地模拟 API 预检：{"通过" if result["preflight_mock_pass"] else "不适用或未通过"}',
            f'- 预检已知 Token 估算：${preflight_cost:.5f}；用量未知 HTTP：{preflight_unknown_usage} 次',
            f'- 预检 Token：输入 {preflight_input_tokens} / 输出 {preflight_output_tokens}',
             f'- 预检费用记录完整：{"是" if preflight_cost_safe else "否（启用费用保护时应阻止正式游戏）"}',
           f'- 已完赛：{result["games_completed"]} / {result["games_started"]}',
           f'- 六模型严格全在线（仅官方 HTTPS 端点）：{result["games_full_six_model"]} 局',
           f'- 五模型+脚本对照组严格在线：{result["games_full_five_model_script_baseline"]} 局',
           f'- 非官方模拟端点全部响应成功：{result["games_all_mock_success"]} 局（不是真实在线局）',
           f'- 未认证为真实在线：{result["games_mixed_or_failed"]} 局（包括本地 mock、模型失败或规则回退）',
            f'- 标准费率估算：${cost:.5f}（含预检及正式对局已知 Token；缓存、Go allowance 另计）','',
            f'- 正式对局 HTTP 请求：{sum(x["physical_http_requests"] for x in per_game)}；费用保护拦截逻辑调用：{sum(x["cost_guard_blocked_calls"] for x in per_game)}（其中无 HTTP：{sum(x["cost_guard_blocked_without_http"] for x in per_game)}）',
            f'- 审计 HTTP 计数不一致事件：{len(physical_count_mismatches)}',
            '## 正式对局供应商统计','',
            '| 供应商 | HTTP 请求 | 成功 | 失败 | 输入 Token | 输出 Token | 原生工具请求 | 用量未知 | 中位延迟 ms | 估算 USD | 费用完整 |',
            '|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|',
            *[f'| {provider} | {row["physical_http_requests"]} | {row["successes"]} | {sum(row["failures"].values())} | {row["input_tokens"]} | {row["output_tokens"]} | {row["native_tool_requests"]} | {row["usage_missing_attempts"]} | {row["latency_median_ms"]} | ${row["nominal_estimated_usd"]:.6f} | {"是" if row["cost_estimate_complete"] else "否"} |' for provider,row in sorted(provider_stats.items())],
            '',
            '## 预检逐席位诊断','',
            '| 座位 | 模型 | 结果 | HTTP | 错误码 | 错误类型 | 分类提示 | Retry-After | 剩余请求 | 剩余 Token | 用量完整 |',
            '|---:|---|---|---:|---|---|---|---|---|---|---|',
            *[f'| {x["seat"]} | {x["model"]} | {x["outcome"]} | {x["http_status"]} | {x["error_code"] or "—"} | {x["error_type"] or "—"} | {x["provider_error_classification"] or "—"} | {x["retry_after"] or "—"} | {x["remaining_requests"] or "—"} | {x["remaining_tokens"] or "—"} | {"是" if x["usage_complete"] else "否"} |' for x in preflight_diagnostics],
            '',
           '## 逐局数据','',
           '| 局 | #1 控制 | 完赛 | 全在线 | 模型成功/总调用 | 重试自愈 | 回退 | 台词条数 | 唯一率 | 句子完整率 | 胜方 |','|---|---|---|---|---|---:|---:|---:|---:|---:|---|']
    for g in per_game:
        lines.append(f'| {g["game"]} | {g["seat_1_mode"]} | {"是" if g["completed"] else "否"} | {"是" if g["strict_full_model_game"] else "否"} | {g["model_success"]}/{g["model_calls"]} | {g["model_recovered_by_retry"]} | {g["agent_fallback"]} | {g["ai_lines"]} | {g["distinct_speech_fraction"]:.1%} | {g["complete_sentence_fraction"]:.1%} | {g["winner"] or "—"} |')
    lines+=['','## 按模型调用与费用','',
       '| 模型 | 成功/逻辑调用 | 实际 HTTP | 费用保护拦截 | 无 HTTP 拦截 | 重试自愈 | 已知输入 Token | 已知输出 Token | 用量未知 HTTP | 中位时延 (ms) | 已知用量估算 USD | 逻辑错误 |',
       '|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|']
    for model,row in model_stats.items():
        lines.append(f'| {model} | {row["success"]}/{row["calls"]} | {row["physical_http_requests"]} | {row["cost_guard_blocked_calls"]} | {row["cost_guard_blocked_without_http"]} | {row["recovered_via_retry"]} | {row["input_tokens"]} | {row["output_tokens"]} | {row["usage_missing_attempts"]} | {row["latency_median_ms"]} | ${row["nominal_estimated_usd"]:.5f} | {row["failures"]} |')
    lines+=['','## 需人工进一步评价的项目','',
      '- 每名室友是否在跨轮次持续维持自身立场与独立人格。',
      '- 是否真正回应上一位发言、辨认对话中实际存在的证据。',
      '- 非法 JSON、模型超时、角色泄露、投票自相矛盾是否发生。',
      '- 刺客命中是否依赖公开证据，而不是获取非法的身份信息。',
      '- 输入的完整提示与私人知识属于敏感对局审查资料，不应复制到游戏聊天或公共仓库。',
      '',f'完整机器数据：{path.name}、summary.json。','']
    return result,'\n'.join(lines)

def main():
    if len(sys.argv)!=2:raise SystemExit('usage: analyze_10_games.py /path/to/events.jsonl')
    src=Path(sys.argv[1]).resolve()
    if not src.is_file():raise SystemExit('missing audit JSONL')
    result,markdown=analyze(src)
    (src.parent/'summary.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    (src.parent/'review.md').write_text(markdown,encoding='utf-8')
    print(json.dumps({k:result[k] for k in ('games_started','games_completed','games_full_six_model','games_full_five_model_script_baseline','games_mixed_or_failed','nominal_total_estimated_usd')},ensure_ascii=False))
    print('Review:',src.parent/'review.md')
if __name__=='__main__':main()
