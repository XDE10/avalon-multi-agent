#!/usr/bin/env python3
"""Regression: logical calls blocked locally must not be counted as physical HTTP or token usage."""
import json
import tempfile
from pathlib import Path
from analyze_10_games import analyze

def event(**kwargs):
    return {"game": 1, **kwargs}

rows = [
    event(kind="game_start", seat_1_mode="script"),
    event(kind="model_call", seat=2, model="deepseek-v4.1-flash",
          outcome="success", http_status=200, physical_http_requests=1,
          latency_ms=12.0, usage={"input_tokens": 10, "output_tokens": 2},
          attempts=[{"request_sent": True, "http_status": 200, "outcome": "success",
                     "usage_reported": True, "input_tokens": 10, "output_tokens": 2,
                     "latency_ms": 12.0}]),
    event(kind="model_call", seat=3, model="glm-5.3-flash",
          outcome="http_429", http_status=429, physical_http_requests=1,
          followup_blocked_by_cost_guard=True,
          followup_not_sent_outcome="cost_budget_stop_or_usage_unknown",
          latency_ms=20.0, usage={"input_tokens": 0, "output_tokens": 0},
          attempts=[{"request_sent": True, "http_status": 429, "outcome": "http_429",
                     "usage_reported": False, "latency_ms": 20.0}]),
    event(kind="model_call", seat=4, model="minimax-m3",
          outcome="cost_budget_stop_or_usage_unknown", http_status=0,
          physical_http_requests=0, latency_ms=0.1,
          usage={"input_tokens": 0, "output_tokens": 0,
                 "usage_reported_attempts": 0, "usage_missing_attempts": 0},
          attempts=[]),
    event(kind="game_end", winner="GOOD", human_role="PERCIVAL"),
]

with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / "events.jsonl"
    path.write_text("\n".join(json.dumps(row) for row in rows), encoding="utf-8")
    summary, report = analyze(path)

    game = summary["games"][0]
    assert game["model_calls"] == 3, game
    assert game["physical_http_requests"] == 2, game
    assert game["cost_guard_blocked_calls"] == 2, game
    assert game["cost_guard_blocked_without_http"] == 1, game
    assert game["cost_guard_blocked_after_http"] == 1, game

    models = summary["model_stats"]
    assert sum(row["physical_http_requests"] for row in models.values()) == 2, models
    assert models["deepseek-v4.1-flash"]["usage_reported_attempts"] == 1, models
    assert models["glm-5.3-flash"]["usage_missing_attempts"] == 1, models
    assert models["minimax-m3"]["physical_http_requests"] == 0, models
    assert models["minimax-m3"]["usage_reported_attempts"] == 0, models
    assert models["minimax-m3"]["usage_missing_attempts"] == 0, models
    assert models["minimax-m3"]["cost_guard_blocked_without_http"] == 1, models
    assert models["glm-5.3-flash"]["cost_guard_blocked_calls"] == 1, models
    assert models["glm-5.3-flash"]["cost_guard_blocked_after_http"] == 1, models
    assert models["glm-5.3-flash"]["cost_guard_blocked_without_http"] == 0, models
    assert summary["physical_requests_with_unknown_usage"] == 1, summary
    assert summary["nominal_cost_is_lower_bound"] is True, summary
    assert "正式对局 HTTP 请求：2" in report, report

print("PASS audit counts sent HTTP attempts and cost-guard-blocked retries separately; zero-token placeholders are not usage")
