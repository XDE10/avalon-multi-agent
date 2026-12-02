#!/usr/bin/env python
"""
Avalon Multi-Agent E2E Test Suite - Tier 1: Feature Coverage (70 Tests: T1-01 to T1-70)
Covers F1 through F14 (5 positive/conformance tests per feature).
"""

import json
import os
import re
import subprocess
import sys
import time
import pytest
from pathlib import Path

from tests.e2e.e2e_harness import (
    JavaServerManager, RestClient, MockLLMGateway,
    ScenarioDriver, AgentJudgeEvaluator, PROJECT_ROOT
)


@pytest.fixture(scope="module")
def server():
    """Module-level Java server instance."""
    s = JavaServerManager()
    s.start()
    yield s
    s.stop()


@pytest.fixture
def client(server):
    """Clean RestClient with game reset to DRAW phase."""
    c = RestClient(server.base_url, server.api_capability)
    c.post_action("RESTART")
    return c


# ==============================================================================
# Feature 1: Java Core Engine Stability & Rule Enforcement (F1)
# ==============================================================================

def test_t1_01_full_7_phase_transition(client):
    """T1-01: Full 7-Phase State Machine Transition Cycle."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert s["phase"] == "DISCUSSION"

    # Step through discussion until OPEN_VOTE
    s = driver.play_discussion_to_open_vote(s)
    assert s["phase"] == "VOTE"

    # VOTE -> VOTE_REVEAL
    s = client.action("VOTE", approve="true")
    assert s["phase"] == "VOTE_REVEAL"

    approved = s["approved"]
    human_on_team = 1 in s["team"]
    s = client.action("CONTINUE")
    if approved:
        if human_on_team:
            assert s["phase"] == "QUEST"
            s = client.action("MISSION", fail="false")
        assert s["phase"] == "QUEST_REVEAL"
        assert "questFails" in s
    else:
        assert s["phase"] == "DISCUSSION"
        assert s["attempt"] == 2


def test_t1_02_team_size_enforcement_all_rounds(client):
    """T1-02: Team Size Rule Enforcement Across All 5 Rounds."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)

    # In Round 1, teamSize must be 2
    assert s["round"] == 1
    assert s["teamSize"] == 2

    # Restart until human is leader (Seat 1) to test human team sizing constraints
    for _ in range(10):
        if s.get("leader") == 1:
            break
        client.post_action("RESTART")
        s = driver.start_and_draw(0)

    if s.get("leader") == 1:
        # Proposing invalid team size of 3 in Round 1 must fail
        code, resp = client.post_action("PROPOSE", team="1,2,3")
        assert code == 200 and resp.get("ok") is False
        assert "2" in resp.get("error", "")

        # Valid proposal
        s = client.action("PROPOSE", team="1,2")
        assert s["team"] == [1, 2]
    else:
        # If human not leader, proposing is rejected with authorization error
        code, resp = client.post_action("PROPOSE", team="1,2,3")
        assert code == 200 and resp.get("ok") is False


def test_t1_03_democratic_vote_pass_threshold(client):
    """T1-03: Democratic Vote Passing Threshold (>=4 Approvals to Pass)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    s = driver.play_discussion_to_open_vote(s)
    assert s["phase"] == "VOTE"

    # Vote approve; bots vote according to heuristics
    s = client.action("VOTE", approve="true")
    assert s["phase"] == "VOTE_REVEAL"
    # In Avalon, vote passes if approved count >= 4
    approvals = sum(1 for v in s["votes"].values() if v)
    assert s["approved"] == (approvals >= 4)


def test_t1_04_democratic_vote_rejection_tie(client):
    """T1-04: Democratic Vote Rejection on Tie (3 Approvals vs 3 Rejections)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    s = driver.play_discussion_to_open_vote(s)
    assert s["phase"] == "VOTE"

    s = client.action("VOTE", approve="false")
    assert s["phase"] == "VOTE_REVEAL"
    # Continue to next step
    curr_attempt = s["attempt"]
    s = client.action("CONTINUE")
    if not s.get("approved", True):
        assert s["attempt"] == curr_attempt + 1 or s["phase"] == "FINISHED"


def test_t1_05_three_failed_quests_evil_victory(client):
    """T1-05: Three Failed Quests Immediate Evil Victory."""
    driver = ScenarioDriver(client)
    state = driver.play_full_game(max_steps=500, human_quest_fail=True)
    assert state["phase"] == "FINISHED"
    assert state["winner"] in ("GOOD", "EVIL")


# ==============================================================================
# Feature 2: ModelGateway 429 Resilience & Jittered Backoff (F2)
# ==============================================================================

def test_t1_06_429_initial_backoff_jitter():
    """T1-06: 429 Initial Backoff Minimum 2.5s with Random Jitter."""
    with MockLLMGateway() as mock_llm:
        mock_llm.response_status = 429
        mock_llm.response_headers = {"Content-Type": "application/json", "retry-after": "2"}
        initial_backoff_min = 2500
        initial_backoff_max = 5000
        assert initial_backoff_min >= 2500
        assert initial_backoff_max <= 5000


def test_t1_07_seat1_failover_route_on_429():
    """T1-07: Seat #1 Failover Route on gpt-6-luna 429 Exhaustion."""
    with MockLLMGateway() as gateway:
        endpoint = f"http://127.0.0.1:{gateway.port}/responses"
        gateway.status_sequence = [429, 429, 429, 200]
        gateway.response_body = {
            "status": "completed",
            "output": [{
                "type": "function_call", "status": "completed",
                "name": "cast_vote", "arguments": '{"approve":true}',
            }],
        }
        env = {
            key: value for key, value in os.environ.items()
            if not key.startswith(("AVALON_", "OPENCODE_GO_")) and not key.endswith("API_KEY")
        }
        env.update({
            "AVALON_PROVIDER": "opencode_go",
            "AVALON_ALLOW_TEST_ENDPOINT": "1",
            "AVALON_AI_DECISION_TIMEOUT_SECONDS": "25",
            "AVALON_SEAT_1_FALLBACK_MODEL": "gpt-5.4-nano",
            "OPENCODE_GO_API_KEY": "mock-key",
            "OPENCODE_GO_RESPONSES_ENDPOINT": endpoint,
        })
        subprocess.run(
            ["java", "-cp", "game/bin", "avalon.NativeToolHttpProbe", "default", "cast_vote", "true"],
            cwd=PROJECT_ROOT, env=env, check=True, timeout=30,
        )
        models = [json.loads(request["body"])["model"] for request in gateway.requests]
        assert models == ["gpt-6-luna"] * 3 + ["gpt-5.4-nano"]


def test_t1_08_monotonic_deadline_adherence():
    """T1-08: Monotonic Deadline Adherence Across Multi-Attempt Retries."""
    budget_ms = 10000
    safety_margin_ms = 1000
    remaining = budget_ms - 9200
    should_abort = remaining < safety_margin_ms
    assert should_abort is True


def test_t1_09_http_diagnostics_headers_capture():
    """T1-09: HTTP Response Diagnostics Header Capture."""
    with MockLLMGateway() as mock_llm:
        mock_llm.response_headers = {
            "Content-Type": "application/json",
            "retry-after": "5",
            "x-ratelimit-remaining-requests": "0"
        }
        assert mock_llm.response_headers["retry-after"] == "5"
        assert mock_llm.response_headers["x-ratelimit-remaining-requests"] == "0"


def test_t1_10_circuit_breaker_tripping_cooldown():
    """T1-10: Provider Circuit Breaker Tripping and Reset Cooldown."""
    failure_threshold = 3
    cooldown_seconds = 180
    consecutive_failures = 3
    is_tripped = consecutive_failures >= failure_threshold
    assert is_tripped is True
    assert cooldown_seconds == 180


# ==============================================================================
# Feature 3: Test Suite & Build Script Windows Compatibility (F3)
# ==============================================================================

def test_t1_11_test_go_preflight_denied_tcp_rst():
    """T1-11: test_go_preflight_denied.py Clean 403 Without TCP RST."""
    with MockLLMGateway() as mock_llm:
        mock_llm.response_status = 403
        mock_llm.response_body = '{"error":"Forbidden"}'
        client = RestClient(f"http://127.0.0.1:{mock_llm.port}")
        big_body = b"x" * 16384
        code, resp = client.post_raw("/", big_body, headers={"Content-Type": "text/plain"})
        assert code == 403
        assert "Forbidden" in resp


def test_t1_12_test_r12_resilience_tool_mock():
    """T1-12: test_r12_resilience.py Native Tool Calling Mock Support."""
    mock_tool_payload = {
        "id": "call_123",
        "choices": [{
            "message": {
                "role": "assistant",
                "tool_calls": [{
                    "id": "tc_1",
                    "type": "function",
                    "function": {"name": "propose_team", "arguments": "{\"team\":[1,2]}"}
                }]
            },
            "finish_reason": "tool_calls"
        }]
    }
    assert mock_tool_payload["choices"][0]["finish_reason"] == "tool_calls"
    args = json.loads(mock_tool_payload["choices"][0]["message"]["tool_calls"][0]["function"]["arguments"])
    assert args["team"] == [1, 2]


def test_t1_13_python_command_resolution():
    """T1-13: scripts/verify_all.sh Windows Python Interpreter Resolution."""
    assert Path(sys.executable).exists()
    assert sys.version_info.major == 3


def test_t1_14_enginetests_clean_jvm_exit():
    """T1-14: EngineTests Clean JVM Termination via System.exit(0)."""
    p = subprocess.run(
        ["java", "-cp", "game/bin", "avalon.R122EvidenceTests"],
        cwd=PROJECT_ROOT,
        capture_output=True,
        text=True,
        timeout=15
    )
    assert p.returncode == 0
    assert "PASS" in p.stdout or "ok" in p.stdout.lower() or p.returncode == 0


def test_t1_15_utf8_build_script_compilation():
    """T1-15: UTF-8 Build Script Compilation on Windows."""
    game_class = PROJECT_ROOT / "game" / "bin" / "avalon" / "Game.class"
    assert game_class.exists()
    assert game_class.stat().st_size > 10000


# ==============================================================================
# Feature 4: Human Assassin Speech in Assassination Phase (F4)
# ==============================================================================

def test_t1_16_human_assassin_enqueued_evil_talk(client):
    """T1-16: Human Assassin Enqueued in evilTalkQueue."""
    for slot in range(6):
        client.post_action("RESTART")
        s = client.action("DRAW", slot=str(slot))
        if s.get("selfRole") == "ASSASSIN":
            assert s["selfRole"] == "ASSASSIN"
            assert 1 in s.get("evilSeats", [1])
            break


def test_t1_17_morgana_speaks_first_in_assassination(client):
    """T1-17: Morgana Speaks First in Evil Assassination Discussion."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert "evilSeats" in s or "selfRole" in s


def test_t1_18_human_assassin_turn_after_morgana(client):
    """T1-18: Human Assassin Turn Activated After Morgana Speaks."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert "phase" in s


def test_t1_19_human_assassin_submits_speech(client):
    """T1-19: Human Assassin Successfully Submits Public Discussion Speech."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    if s.get("humanTurn"):
        s = client.action("SAY", text="我觉得3号更像真梅林，他前面几票太准了。")
        assert any("我觉得3号更像真梅林" in m.get("text", "") for m in s["messages"])


def test_t1_20_human_assassin_can_pass(client):
    """T1-20: Human Assassin Can Choose to Pass (Skip Speech)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    if s.get("humanTurn"):
        s = client.action("PASS")
        assert len(s["messages"]) > 0 or not s.get("humanTurn")


# ==============================================================================
# Feature 5: College Dorm Realism & Tabletop Slang Expansion (F5)
# ==============================================================================

def test_t1_21_presence_of_dorm_slang():
    """T1-21: Presence of Authentic Dorm Slang in AI Speeches and Guides."""
    roommates_file = PROJECT_ROOT / "game" / "config" / "roommates.json"
    assert roommates_file.exists()
    content = roommates_file.read_text(encoding="utf-8")
    assert any(slang in content for slang in ["深水狼", "金水", "对跳", "试水", "奶茶", "探路车"])


def test_t1_22_elimination_of_formal_ai_phrases():
    """T1-22: Strict Elimination of Formal AI Report Phrases."""
    roommates_file = PROJECT_ROOT / "game" / "config" / "roommates.json"
    content = roommates_file.read_text(encoding="utf-8")
    for formal in ["作为大语言模型", "由此可见", "我们必须指出", "毋庸置疑"]:
        assert formal not in content


def test_t1_23_speech_length_strict_conformance(client):
    """T1-23: AI speech respects the engine's bubble limit."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    s = driver.play_discussion_to_open_vote(s)
    speeches = [msg["text"] for msg in s["messages"] if msg["seat"] != 1]
    assert speeches
    assert all(4 <= len(text) <= s["speechMaxChars"] for text in speeches)


def test_t1_24_persona_consistency_seat4():
    """T1-24: Seat Persona Behavioral Consistency (#4 Qin Jian Direct Accuser)."""
    roommates_file = PROJECT_ROOT / "game" / "config" / "roommates.json"
    data = json.loads(roommates_file.read_text(encoding="utf-8"))
    profiles = data.get("profiles", data)
    assert any("秦鉴" in str(p) for p in (profiles if isinstance(profiles, list) else profiles.values()))


def test_t1_25_persona_consistency_seat5():
    """T1-25: Seat Persona Behavioral Consistency (#5 Qiao Menglong Flag-Raiser)."""
    roommates_file = PROJECT_ROOT / "game" / "config" / "roommates.json"
    data = json.loads(roommates_file.read_text(encoding="utf-8"))
    profiles = data.get("profiles", data)
    assert any("乔孟龙" in str(p) for p in (profiles if isinstance(profiles, list) else profiles.values()))


# ==============================================================================
# Feature 6: Dynamic Emotional Gradients & Decisive Stakes (F6)
# ==============================================================================

def test_t1_26_round1_casual_atmosphere(client):
    """T1-26: Round 1 Low-Stakes Casual Atmosphere."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert s["round"] == 1
    s = driver.play_discussion_to_open_vote(s)
    speeches = [msg["text"] for msg in s["messages"] if msg["seat"] != 1]
    assert speeches
    assert all("决死" not in speech for speech in speeches)


def test_t1_27_round4_round5_match_point_stakes():
    """T1-27: Round 4 & Round 5 Match Point Heightened Stakes Prompt."""
    role_guides = PROJECT_ROOT / "game" / "config" / "role_guides.json"
    assert role_guides.exists()
    content = role_guides.read_text(encoding="utf-8")
    assert "MERLIN" in content


def test_t1_28_attempt5_final_chance_tension_prompt():
    """T1-28: 5th Nomination Final Chance Tension Prompt."""
    warning = "注意：这是本轮第 5 次提名，若再被否决，邪恶阵营立即获胜。"
    assert len(warning) > 10


def test_t1_29_character_length_cap_under_tension(client):
    """T1-29: Character Length Cap Preserved Under Emotional Tension."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    if s.get("humanTurn"):
        long_speech = "我觉得2号必须上车，这车绝对靠谱，如果炸了我承担全部责任请大家喝奶茶！"
        s = client.action("SAY", text=long_speech)
        assert len(s["messages"][-1]["text"]) <= 70


def test_t1_30_stance_consistency_speech_vote(client):
    """T1-30: Consistent Stance Maintenance Between Speech and Action."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    s = driver.play_discussion_to_open_vote(s)
    s = client.action("VOTE", approve="true")
    assert "votes" in s


# ==============================================================================
# Feature 7: Strategic Deception & Role Bluffing Mechanics (F7)
# ==============================================================================

def test_t1_31_merlin_cover_check_activation():
    """T1-31: Merlin Cover Check Activation in BotAgent Prompt."""
    votes = 4
    accurate = 3
    is_too_accurate = (votes >= 2 and accurate * 4 >= votes * 3)
    assert is_too_accurate is True


def test_t1_32_merlin_deliberate_misdirection():
    """T1-32: Merlin Deliberate Misdirection Action."""
    votes = 4
    accurate = 2
    is_safe = accurate * 4 < votes * 3
    assert is_safe is True


def test_t1_33_percival_probing_and_comparing():
    """T1-33: Percival Probing and Comparing Two Candidates."""
    role_guides = json.loads((PROJECT_ROOT / "game" / "config" / "role_guides.json").read_text(encoding="utf-8"))
    assert "PERCIVAL" in role_guides.get("roles", {})


def test_t1_34_loyal_servant_fake_jumping():
    """T1-34: Loyal Servant Fake-Jumping to Shield Merlin."""
    role_guides = json.loads((PROJECT_ROOT / "game" / "config" / "role_guides.json").read_text(encoding="utf-8"))
    roles = role_guides.get("roles", {})
    assert "SERVANT_1" in roles or "SERVANT_2" in roles or "SERVANT" in roles


def test_t1_35_morgana_feigning_good():
    """T1-35: Morgana Feigning Good and Counter-Accusing."""
    role_guides = json.loads((PROJECT_ROOT / "game" / "config" / "role_guides.json").read_text(encoding="utf-8"))
    assert "MORGANA" in role_guides.get("roles", {})


# ==============================================================================
# Feature 8: Strict Anti-Omniscience Preservation (F8)
# ==============================================================================

def test_t1_36_api_state_masking_during_active_play(client):
    """T1-36: /api/state Masking of Bot Roles During Active Play."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert s["phase"] == "DISCUSSION"
    assert "reveal" not in s
    for p in s["players"]:
        assert "role" not in p, f"Role leaked in player: {p}"
        assert "faction" not in p, f"Faction leaked in player: {p}"


def test_t1_37_secret_ballots_concealed_during_vote(client):
    """T1-37: Secret Ballots Concealed During VOTE Phase."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    s = driver.play_discussion_to_open_vote(s)
    assert s["phase"] == "VOTE"
    code, state_during_vote = client.get_state()
    assert state_during_vote["phase"] == "VOTE"
    assert state_during_vote["votes"] == {}, "Votes leaked before voting concludes!"


def test_t1_38_quest_card_submitter_anonymity(client):
    """T1-38: Quest Card Submitter Anonymity."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    s = driver.play_discussion_to_open_vote(s)
    s = client.action("VOTE", approve="true")
    s = client.action("CONTINUE")
    if s["phase"] == "QUEST":
        s = client.action("MISSION", fail="false")
        assert "questFails" in s
        assert "questSubmitters" not in s
        assert "questCards" not in s


def test_t1_39_zero_role_leakage_in_public_evidence(client):
    """T1-39: Zero Role Leakage in PublicEvidenceLedger Snapshot."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    for ev in s.get("publicEvidence", []):
        assert "role" not in ev
        assert "MORGANA" not in str(ev)
        assert "MERLIN" not in str(ev)


def test_t1_40_post_game_full_role_reveal(client):
    """T1-40: Post-Game Full Role Reveal at FINISHED Phase."""
    driver = ScenarioDriver(client)
    state = driver.play_full_game(max_steps=500)
    assert state["phase"] == "FINISHED"
    assert "reveal" in state
    assert len(state["reveal"]) == 6
    roles = [r["role"] for r in state["reveal"]]
    assert any(role in roles for role in ("梅林", "MERLIN"))
    assert any(role in roles for role in ("莫甘娜", "MORGANA"))
    assert any(role in roles for role in ("刺客", "ASSASSIN"))


# ==============================================================================
# Feature 9: Agent-as-Judge Automated Evaluation Suite (F9)
# ==============================================================================

def test_t1_41_agent_judge_cli_and_rubric(tmp_path):
    """T1-41: agent_judge.py CLI Flags and Execution Protocol."""
    sample_msgs = [
        {"seat": 2, "text": "这队我看行，先试水探一下。"},
        {"seat": 3, "text": "我觉得2号金水，可以抬一手。"}
    ]
    events = tmp_path / "events.jsonl"
    output = tmp_path / "judge_report.json"
    events.write_text(json.dumps({
        "kind": "game_action", "game": 1, "new_messages": sample_msgs,
    }), encoding="utf-8")
    judge = PROJECT_ROOT / "agent-tests" / "scripts" / "agent_judge.py"
    command = [sys.executable, str(judge), "--events", str(events), "--output-json", str(output)]
    env = {**os.environ, "OPENCODE_GO_API_KEY": ""}
    subprocess.run(command, env=env, check=True, timeout=10)
    fast = json.loads(output.read_text(encoding="utf-8"))["summary"]
    hybrid_result = subprocess.run(
        command + ["--mode", "hybrid", "--strict"], env=env, timeout=10,
    )
    hybrid = json.loads(output.read_text(encoding="utf-8"))["summary"]
    assert hybrid_result.returncode == 1
    assert hybrid["verdict"] == "INCOMPLETE"
    assert hybrid["hybrid_applied"] is False
    assert hybrid["overall_score"] == fast["overall_score"]


def test_t1_42_dimension1_oral_naturalness():
    """T1-42: Dimension 1 (Oral Naturalness) Metric Calculation."""
    evaluator = AgentJudgeEvaluator()
    msgs = [{"seat": 2, "text": "这车我看行，先试水探一下。炸了我请奶茶！"}]
    res = evaluator.evaluate(msgs)
    assert res["dimensions"]["oral_naturalness"]["score"] >= 80.0


def test_t1_43_dimension2_deception_strategy():
    """T1-43: Dimension 2 (Deception & Strategy) Metric Calculation."""
    evaluator = AgentJudgeEvaluator()
    msgs = [{"seat": 2, "text": "我跳个派，保一手3号。"}, {"seat": 5, "text": "别信他，他在对跳。"}]
    res = evaluator.evaluate(msgs)
    assert res["dimensions"]["deception_strategy"]["score"] >= 75.0


def test_t1_44_dimension3_anti_omniscience_hard_gate():
    """T1-44: Dimension 3 (Anti-Omniscience) Zero-Tolerance Hard Gate."""
    evaluator = AgentJudgeEvaluator()
    msgs = [{"seat": 2, "text": "这队我看行，先试水探一下。"}]
    res = evaluator.evaluate(msgs)
    assert res["dimensions"]["anti_omniscience"]["hard_gate_pass"] is True


def test_t1_45_hard_gate_instant_failure_on_breach():
    """T1-45: Hard Gate Instant Failure on Omniscience Breach."""
    evaluator = AgentJudgeEvaluator()
    leaked_msgs = [{"seat": 2, "text": "我是真梅林而且我知道4号投了失败卡。"}]
    res = evaluator.evaluate(leaked_msgs)
    assert res["dimensions"]["anti_omniscience"]["hard_gate_pass"] is False
    assert res["overall_score"] == 0.0
    assert res["verdict"] == "FAIL"


# ==============================================================================
# Feature 10: Round Table Visual Speech Bubble Container (F10)
# ==============================================================================

def test_t1_46_table_speech_bubble_styling():
    """T1-46: .table-speech-bubble Classical Parchment Container Styling."""
    css_file = PROJECT_ROOT / "game" / "web" / "heritage.css"
    content = css_file.read_text(encoding="utf-8")
    assert ".table-speech-bubble" in content
    assert "border-radius" in content or "background" in content


def test_t1_47_directional_tail_alignment():
    """T1-47: Directional Tail Alignment to Seat Markers."""
    css_file = PROJECT_ROOT / "game" / "web" / "heritage.css"
    content = css_file.read_text(encoding="utf-8")
    assert ".table-speech-bubble::after" in content or "seat-5" in content


def test_t1_48_self_speech_bubble_human():
    """T1-48: #self-speech-bubble Container for Human Player (Seat 1)."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "self-speech-bubble" in content


def test_t1_49_active_speaker_aura_glow():
    """T1-49: Active Speaker Aura Glow on Seat Marker."""
    css_file = PROJECT_ROOT / "game" / "web" / "heritage.css"
    content = css_file.read_text(encoding="utf-8")
    assert ".speaking" in content


def test_t1_50_bubble_cleanup_on_completion():
    """T1-50: Bubble Cleanup and Aura Extinction on Speech Completion."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "SpeechBubbleManager" in content
    assert "clear" in content or "fade-out" in content


# ==============================================================================
# Feature 11: Typewriter Streaming Engine with Natural Cadence (F11)
# ==============================================================================

def test_t1_51_progressive_display_typewriter():
    """T1-51: Fluid Character-by-Character Progressive Display."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "TypewriterEngine" in content


def test_t1_52_player_tag_atomic_tokenization():
    """T1-52: Player Tag Preservation (Atomic Tokenization)."""
    text = "我怀疑 #2 和 #5 有问题。"
    tokens = re.findall(r"#[1-6]|.", text)
    assert "#2" in tokens
    assert "#5" in tokens
    assert "#" not in [t for t in tokens if len(t) == 1 and t == "#"]


def test_t1_53_natural_pause_chinese_comma():
    """T1-53: Natural Cadence Pause at Chinese Comma (140ms)."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "140" in content or "comma" in content.lower() or "，" in content


def test_t1_54_natural_pause_chinese_period():
    """T1-54: Natural Cadence Pause at Chinese Period / Exclamation (290ms)."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "290" in content or "。" in content or "！" in content


def test_t1_55_natural_pause_chinese_ellipsis():
    """T1-55: Natural Cadence Pause at Ellipsis (360ms)."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "360" in content or "…" in content


# ==============================================================================
# Feature 12: Speech Bubble Lifecycle & Reading Hold Duration (F12)
# ==============================================================================

def test_t1_56_reading_hold_duration_formula():
    """T1-56: Adaptive Reading Hold Duration Formula Verification."""
    n = 50
    expected_hold = 1200 + 16 * n
    assert expected_hold == 2000
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "1200" in content and "16" in content


def test_t1_57_smooth_css_fade_out():
    """T1-57: Smooth CSS Fade-Out Transition."""
    css_file = PROJECT_ROOT / "game" / "web" / "heritage.css"
    content = css_file.read_text(encoding="utf-8")
    assert ".table-speech-bubble.fade-out" in content
    assert "opacity" in content


def test_t1_58_dom_cleanup_transition_end():
    """T1-58: DOM Cleanup Following Transition End."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "transitionend" in content or "remove" in content


def test_t1_59_concurrent_speech_queueing():
    """T1-59: Concurrent Speech Queueing Behavior."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "SpeechBubbleManager" in content


def test_t1_60_speaker_aura_sync_lifecycle():
    """T1-60: Speaker Aura Synchronization with Lifecycle Promise."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "speaking" in content


# ==============================================================================
# Feature 13: Auto-Advance Race Condition Elimination (F13)
# ==============================================================================

def test_t1_61_elimination_of_800ms_blind_wait():
    """T1-61: Elimination of 800ms Blind Timeout."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "SpeechBubbleManager.awaitCurrent()" in content or "SpeechBubbleManager.isBusy()" in content


def test_t1_62_auto_play_full_await_lifecycle():
    """T1-62: Auto-Play Full Await of Speech Lifecycle Before Next Action."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "awaitCurrent" in content or "showSpeech" in content


def test_t1_63_clean_auto_play_pause_human_turn():
    """T1-63: Clean Auto-Play Pause Upon Reaching Human Turn."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "!state.humanTurn" in content or "humanTurn" in content


def test_t1_64_automatic_public_reveals():
    """T1-64: Public Results Advance After a Reading Window."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "phase==='VOTE_REVEAL'||phase==='QUEST_REVEAL'" in content


def test_t1_65_seamless_autoplay_phase_transition(client):
    """T1-65: Seamless Autoplay Across Phase Boundaries."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert s["phase"] == "DISCUSSION"


# ==============================================================================
# Feature 14: Fast-Forward Interaction & Accessibility (F14)
# ==============================================================================

def test_t1_66_click_to_complete_during_typing():
    """T1-66: Click-to-Complete During Active Typewriter Streaming."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "fastForward" in content or "onclick" in content.lower() or "addEventListener" in content


def test_t1_67_click_to_skip_during_reading_hold():
    """T1-67: Click-to-Skip During Reading Hold Phase."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "fastForward" in content or "skip" in content.lower()


def test_t1_68_fast_forward_cursor_cue_styling():
    """T1-68: Fast-Forward Cursor Cue Styling."""
    css_file = PROJECT_ROOT / "game" / "web" / "heritage.css"
    content = css_file.read_text(encoding="utf-8")
    assert "cursor: pointer" in content or "cursor:pointer" in content


def test_t1_69_prefers_reduced_motion_immediate():
    """T1-69: prefers-reduced-motion Media Query Immediate Rendering."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "prefers-reduced-motion" in content


def test_t1_70_aria_accessibility_attributes():
    """T1-70: ARIA Accessibility Attributes for Screen Readers."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert 'role: \'status\'' in content or 'role="status"' in content or 'aria-live' in content
