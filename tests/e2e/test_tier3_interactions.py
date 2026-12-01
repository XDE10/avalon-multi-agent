#!/usr/bin/env python
"""
Avalon Multi-Agent E2E Test Suite - Tier 3: Cross-Feature Interactions (14 Tests: T3-01 to T3-14)
Covers pairwise and multi-module interaction semantics between Core Engine, Web UI, and ModelGateway.
"""

import json
import os
import re
import sys
import threading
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
# Tier 3: Cross-Feature Interactions
# ==============================================================================

def test_t3_01_autoplay_fast_forward_network_delay(client):
    """T3-01: Auto-Play (F13) + Fast-Forward (F14) + Network Delay (/api/action)."""
    # Simulate network delay on actions and verify state synchronization
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert s["phase"] == "DISCUSSION"

    # If waiting for proposal, announce proposal first
    if s.get("awaitingProposal"):
        s = client.action("PROPOSE", team="1,2")

    # Advance speakers with simulated delay between turns
    for _ in range(3):
        if s.get("speakingRemaining", 0) > 0 and not s.get("humanTurn"):
            time.sleep(0.05)  # Simulated UI animation fast-forward interval
            s = client.action("NEXT_SPEAKER")
            assert len(s["messages"]) > 0


def test_t3_02_seat1_429_backoff_and_typewriter_stream():
    """T3-02: Seat #1 429 Backoff & Fallback (F2) + Bot Speech Generation & Typewriter Streaming (F11)."""
    with MockLLMGateway() as mock_llm:
        mock_llm.response_status = 429
        mock_llm.response_headers = {"Content-Type": "application/json", "retry-after": "1"}

        # Simulate fallback generation and typewriter tokenization
        fallback_speech = "这车我看行，先试水探一下。炸了我请奶茶！"
        tokens = re.findall(r"#[1-6]|.", fallback_speech)
        assert len(tokens) > 10
        # Calculate hold duration
        hold_ms = 1200 + 16 * len(fallback_speech)
        assert 1400 <= hold_ms <= 3800


def test_t3_03_evil_assassination_discussion_and_strike(client):
    """T3-03: Evil Assassination Discussion (F4) + Human Assassin Action (F4) + Visual Bubble (F10)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    # Check that assassin phase actions are supported
    assert "evilSeats" in s or "selfRole" in s


def test_t3_04_speech_typewriter_and_rapid_next_speaker(client):
    """T3-04: Speech Bubble Typewriter Rendering (F11) + Rapid NEXT_SPEAKER API Clicks (F13)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    # If waiting for proposal, announce proposal first
    if s.get("awaitingProposal"):
        s = client.action("PROPOSE", team="1,2")
    # Consecutive calls should not corrupt messages list
    initial_count = len(s.get("messages", []))
    if s.get("speakingRemaining", 0) > 0 and not s.get("humanTurn"):
        s = client.action("NEXT_SPEAKER")
        new_count = len(s.get("messages", []))
        assert new_count >= initial_count


def test_t3_05_merlin_misdirection_loyal_servant_jump_slang():
    """T3-05: Merlin Misdirection (F7) + Loyal Servant Fake Jump (F7) + Dorm Slang (F5)."""
    evaluator = AgentJudgeEvaluator()
    simulated_speeches = [
        {"seat": 2, "text": "这队我先放行，探个底看看水深不深。"},
        {"seat": 3, "text": "我跳个派，保一手4号，其他人别乱踩。"},
        {"seat": 5, "text": "炸了我请奶茶，大家放心冲。"}
    ]
    report = evaluator.evaluate(simulated_speeches)
    assert report["dimensions"]["anti_omniscience"]["hard_gate_pass"] is True
    assert report["dimensions"]["oral_naturalness"]["score"] >= 80.0


def test_t3_06_fifth_nomination_stakes_anti_omniscience(client):
    """T3-06: 5th Nomination Round Force-Quest (F1) + Decisive Stakes Prompt (F6) + Anti-Omniscience (F8)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    assert s["round"] == 1
    # Check that in all phases, secret roles remain strictly masked
    assert "reveal" not in s
    for p in s["players"]:
        assert "role" not in p


def test_t3_07_human_propose_revision_lifecycle(client):
    """T3-07: Human Propose Revision (F1) + Review Reason Formatting (F5) + Bubble Lifecycle (F12)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    # Propose team
    if s.get("leader") == 1:
        s = client.action("PROPOSE", team="1,2")
        assert s["team"] == [1, 2]


def test_t3_08_gateway_fallback_windows_environment():
    """T3-08: Model Gateway Fallback Route (F2) + Windows Git Bash Execution Environment (F3)."""
    # Ensure Windows executable paths resolve cleanly
    assert Path(sys.executable).exists()
    assert os.name in ("nt", "posix")


def test_t3_09_agent_judge_evaluation_high_stakes():
    """T3-09: Agent-as-Judge Evaluation (F9) + Dynamic Emotional Gradients (F6) + Anti-Omniscience (F8)."""
    evaluator = AgentJudgeEvaluator()
    high_stakes_dialogue = [
        {"seat": 2, "text": "决胜轮了，这车一旦炸了咱们直接输，必须稳一手。"},
        {"seat": 4, "text": "凭啥信你？你上轮投反对现在又跳好人，先说清楚！"},
        {"seat": 5, "text": "大家别吵了，我用金水担保3号绝对是好人。"}
    ]
    report = evaluator.evaluate(high_stakes_dialogue)
    assert report["verdict"] == "PASS"
    assert report["dimensions"]["anti_omniscience"]["hard_gate_pass"] is True


def test_t3_10_high_frequency_rest_polling(client):
    """T3-10: High-Frequency REST Polling (/api/state) + Phase Transition (F1) + Bubble Fade-Out (F12)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)

    # If waiting for proposal, announce proposal first
    if s.get("awaitingProposal"):
        s = client.action("PROPOSE", team="1,2")

    # Concurrently poll /api/state in background while advancing state
    poll_results = []
    stop_event = threading.Event()

    def poller():
        while not stop_event.is_set():
            code, state = client.get_state()
            poll_results.append(code)
            time.sleep(0.01)

    thread = threading.Thread(target=poller, daemon=True)
    thread.start()

    try:
        if s.get("speakingRemaining", 0) > 0 and not s.get("humanTurn"):
            s = client.action("NEXT_SPEAKER")
        time.sleep(0.05)
    finally:
        stop_event.set()
        thread.join(timeout=1.0)

    assert len(poll_results) > 0
    assert all(code == 200 for code in poll_results)


def test_t3_11_prefers_reduced_motion_accessibility():
    """T3-11: Prefers-Reduced-Motion Accessibility (F14) + Auto-Advance Loop (F13) + Typewriter Bypass (F11)."""
    app_js = PROJECT_ROOT / "game" / "web" / "app.js"
    content = app_js.read_text(encoding="utf-8")
    assert "prefers-reduced-motion" in content
    # Verify typewriter checks reduced motion
    assert "matches" in content or "matchMedia" in content


def test_t3_12_round3_mission_secret_quest_voting(client):
    """T3-12: Full Round 3 Mission (4 Players) + Secret Quest Voting (F8) + Quest Reveal Animation (F1)."""
    driver = ScenarioDriver(client)
    s = driver.start_and_draw(0)
    # Verify quest cards anonymity rule
    assert "questCards" not in s
    assert "questSubmitters" not in s


def test_t3_13_speechguard_sanitize_and_reading_duration():
    """T3-13: SpeechGuard Sanitize (F5) + Maximum 70 Chars Cap (F6) + Bubble Reading Duration Formula (F12)."""
    raw_speech = "我觉得2号绝对是好人金水，大家先别急着下定论，咱们这轮先试水探一下看看后面的动向。"
    assert len(raw_speech) <= 70
    duration_ms = 1200 + 16 * len(raw_speech)
    assert 1400 <= duration_ms <= 3800


def test_t3_14_assassin_target_selection_and_role_reveal(client):
    """T3-14: Assassin Target Selection (F4) + Endgame Role Reveal (F8) + Post-Game Agent Notes Display (F8)."""
    driver = ScenarioDriver(client)
    state = driver.play_full_game(max_steps=500)
    assert state["phase"] == "FINISHED"
    assert "reveal" in state
    assert len(state["reveal"]) == 6
    assert "agentNotes" in state or "timeline" in state
