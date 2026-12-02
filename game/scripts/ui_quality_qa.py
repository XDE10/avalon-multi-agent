#!/usr/bin/env python3
"""Capture the real Java-served UI and check bubble geometry and browser interaction."""
import json
import os
import shutil
from pathlib import Path

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = Path(os.environ.get("AVALON_UI_EVIDENCE", ROOT / "evidence" / "ui_quality"))
URL = os.environ.get("AVALON_PRIVATE_URL")
VIEWPORTS = [(1440, 900), (1280, 800)]
SHORT = "这队我先看票，谁想换人直接说。"
LONG = "我先说清楚，这队我投反对。上一轮你说信不过三号，这次却主动带他上车。你要是真改主意了，得告诉我们哪张票让你改的。说清楚了我再考虑支持，不然这票我还是会投反对。"

MEASURE = """() => {
    const box = el => {
        const {left,top,right,bottom} = el.getBoundingClientRect();
        return {left,top,right,bottom};
    };
    return {
        stage: box(document.querySelector('#stage')),
        track: box(document.querySelector('#quest-track')),
        bubble: box(document.querySelector('.table-speech-bubble.visible')),
        seats: [...document.querySelectorAll('.seat-marker')].map(box),
        hud: box(document.querySelector('#action-panel')),
        width: document.documentElement.scrollWidth
    };
}"""


def overlaps(first, second):
    return (min(first["right"], second["right"]) - max(first["left"], second["left"]) > 1
            and min(first["bottom"], second["bottom"]) - max(first["top"], second["top"]) > 1)


def resize(page, width, height):
    page.set_viewport_size({"width": width, "height": height})
    page.wait_for_function(
        """([width,height]) => {
            const {left,top,right,bottom} = document.querySelector('#stage').getBoundingClientRect();
            return innerWidth === width && innerHeight === height
                && left <= 1 && top <= 1 && right >= width - 1 && bottom >= height - 1;
        }""",
        arg=[width, height],
    )


def snapshot(page, filename):
    page.screenshot(path=EVIDENCE / filename, full_page=True, animations="disabled")


def send(page, action, **data):
    assert page.evaluate("([name,data]) => action(name,data)", [action, data]), action


def propose_if_needed(page):
    if page.evaluate("state.awaitingProposal"):
        send(page, "PROPOSE", team=",".join(map(str, range(1, page.evaluate("state.teamSize") + 1))))


def check_geometry(page):
    reports = []
    for motion in ("reduce", "no-preference"):
        page.emulate_media(reduced_motion=motion)
        for width, height in VIEWPORTS:
            resize(page, width, height)
            assert page.locator(".seat-marker .seat-name:visible").count() == 5
            for seat in range(1, 7):
                for length, speech in (("short", SHORT), ("long", LONG)):
                    page.evaluate("""([seat,text]) => {
                        SpeechBubbleManager.showSpeech(seat,text,{instant:true});
                        clearTimeout(SpeechBubbleManager.holdTimer);
                    }""", [seat, speech])
                    bubble = page.locator(".table-speech-bubble.visible")
                    bubble.wait_for()
                    assert bubble.get_attribute("data-seat") == str(seat)
                    assert bubble.locator("button,.speech-bubble-heading").count() == 0
                    assert bubble.locator(".typewriter-content").inner_text() == speech
                    assert bubble.evaluate("(e) => !e.closest('button.seat-marker') && !!e.closest('#stage')")
                    data = page.evaluate(MEASURE)
                    body = data["bubble"]
                    label = (width, height, motion, seat, length)
                    stage, track = data["stage"], data["track"]
                    track_center = (track["top"] + track["bottom"]) / 2
                    assert 0.68 <= (track_center - stage["top"]) / (stage["bottom"] - stage["top"]) <= 0.72, (label, data)
                    assert data["width"] <= width + 1, label
                    assert body["left"] >= 8 and body["right"] <= width - 8, (label, data)
                    assert body["top"] >= 0 and body["bottom"] <= height + 1, (label, data)
                    assert not any(overlaps(body, box) for box in [data["track"], data["hud"], *data["seats"]]), (label, data)
                    assert not any(overlaps(data["track"], box) for box in data["seats"]), (label, data)
                    if length == "long" and motion == "reduce":
                        snapshot(page, f"{width}x{height}-seat-{seat}.png")
                    reports.append({"viewport":[width,height],"seat":seat,"length":length,"motion":motion,**data})
                    page.evaluate("SpeechBubbleManager.clear()")
    return reports


def pause_table(page):
    page.evaluate("scheduledTurn=null; startAutoPlay=()=>{}")


def resume_table(page):
    page.evaluate("() => { startAutoPlay=window.runTable; startAutoPlay(); }")


def check_speech_playback(page):
    resize(page, 1440, 900)
    page.emulate_media(reduced_motion="no-preference")
    if page.evaluate("state.humanTurn"):
        page.locator(".link-action").click()
        page.wait_for_function("() => !busy && !state.humanTurn")
    waiting = page.evaluate("state.speakingRemaining")
    assert waiting
    # Gate one request so the browser can capture the pending indicator.
    page.evaluate("""() => {
        const request = window.fetch;
        window.fetch = async (url, options) => {
            if (options?.body?.get?.('action') === 'NEXT_SPEAKER') {
                window.fetch = request;
                await new Promise(resolve => { window.releaseQaTurn = resolve; });
            }
            return request(url, options);
        };
    }""")
    assert page.locator("#action-panel button").count() == 0
    resume_table(page)
    page.locator(".seat-marker.thinking .seat-bubble").wait_for()
    snapshot(page, "thinking.png")
    page.wait_for_function("() => typeof window.releaseQaTurn === 'function'")
    page.evaluate("window.releaseQaTurn()")
    bubble = page.locator(".table-speech-bubble.visible.typing")
    bubble.wait_for()
    assert page.locator("#dialogue-list .current-speech").count() == 1
    current_id = page.evaluate("state.messages.at(-1).id")
    text = page.evaluate("state.messages.at(-1).text")
    assert bubble.locator(".typewriter-content").inner_text() != text
    assert page.evaluate("""['，','。','……'].map(token =>
        SpeechBubbleManager.typewriter.getCadenceDelay(token))""") == [140, 290, 360]
    assert bubble.locator("button").count() == 0
    page.wait_for_function("() => !SpeechBubbleManager.isTyping")
    assert page.evaluate("state.messages.at(-1).id") == current_id
    assert page.locator(".table-speech-bubble.visible .typewriter-content").text_content() == text
    assert page.locator(".table-speech-bubble.visible").is_visible()
    page.wait_for_function("(id) => state.humanTurn || state.messages.at(-1).id > id || state.speakingRemaining === 0", arg=current_id)
    finish_auto_turns(page)
    assert page.evaluate("state.humanTurn || state.speakingRemaining === 0")


def finish_auto_turns(page):
    for _ in range(1500):
        if page.evaluate("!busy && (state.humanTurn || state.speakingRemaining === 0)"):
            pause_table(page)
            return
        page.wait_for_timeout(60)
    raise AssertionError("Autoplay failed to stop")


def check_card_hud(page):
    for width, height in VIEWPORTS:
        resize(page, width, height)
        panel = page.locator("#action-panel").bounding_box()
        track = page.locator("#quest-track").bounding_box()
        confirm = page.locator("#action-panel > .btn.primary").bounding_box()
        assert panel["y"] > track["y"] + track["height"], (width, height, panel, track)
        assert confirm["width"] < panel["width"] / 2, (width, height, panel, confirm)
        assert page.locator("#action-panel > .btn.primary").inner_text() == "确认"
        assert page.locator("#action-panel").evaluate("(el)=>getComputedStyle(el).backgroundColor") == "rgba(0, 0, 0, 0)"
    resize(page, *VIEWPORTS[0])


def check_next_nomination(page):
    for _ in range(15):
        if page.evaluate("state.speakingRemaining === 0"):
            break
        send(page, "PASS" if page.evaluate("state.humanTurn") else "NEXT_SPEAKER")
    if page.evaluate("state.leader === 1"):
        page.get_by_role("button", name="确认", exact=True).click()
    else:
        assert page.locator("#action-panel button").count() == 0
        resume_table(page)
    page.wait_for_function("() => state.phase === 'VOTE' && !busy")
    intro = page.locator("#phase-intro")
    intro.wait_for()
    assert intro.inner_text() == "全员公投"
    assert page.locator(".vote-select").count() == 0
    assert page.locator("#app").evaluate("(app) => app.inert")
    assert page.evaluate("() => action('VOTE', {approve:'true'})") is False
    intro.wait_for(state="hidden")
    assert page.locator("#phase-name").inner_text() == "全员公投"
    assert not page.locator("#app").evaluate("(app) => app.inert")
    check_card_hud(page)
    assert page.evaluate("Object.keys(state.votes).length === 0")
    send(page, "VOTE", approve="true")
    assert page.evaluate("Object.keys(state.votes).length === 6")
    assert page.locator(".seat-vote-token").count() == 5
    assert "你投了赞成" in page.locator("#self-vote-badge").inner_text()
    assert page.locator("#table-brief").is_hidden()
    vote_badge, track = page.evaluate("""() => ['#self-vote-badge','#quest-track']
        .map(selector => document.querySelector(selector).getBoundingClientRect().toJSON())""")
    assert not overlaps(vote_badge, track)
    snapshot(page, "ballot.png")
    assert page.locator("#action-panel button").count() == 0
    resume_table(page)
    page.wait_for_function("() => state.phase !== 'VOTE_REVEAL' && !busy && !phaseIntro")
    pause_table(page)
    if page.evaluate("state.phase === 'QUEST'"):
        check_card_hud(page)
        assert page.locator(".quest-card .card-label").all_inner_texts() == ["成功", "失败"]
        if page.evaluate("state.selfFaction === 'GOOD'"):
            assert page.get_by_role("button", name="失败", exact=True).is_disabled()
        send(page, "MISSION", fail="false")
    if page.evaluate("state.phase === 'QUEST_REVEAL'"):
        fails = page.evaluate("state.questFails")
        page.locator("#phase-intro").wait_for(state="hidden")
        assert page.locator("#phase-name").inner_text() == ("任务失败" if fails else "任务成功")
        assert page.locator("#round-name").inner_text() == (f"{fails} 张失败卡" if fails else "")
        assert page.locator("#table-brief").is_hidden()
        assert page.locator("#action-panel").inner_text() == ""
        snapshot(page, "quest.png")
        assert page.locator("#action-panel button").count() == 0
        resume_table(page)
        page.wait_for_function("() => state.phase !== 'QUEST_REVEAL' && !busy && !phaseIntro")
        pause_table(page)
    propose_if_needed(page)
    if page.evaluate("state.humanTurn"):
        send(page, "PASS")
    page.evaluate("""() => {
        const observer = new MutationObserver(changes => {
            for (const change of changes) {
                if (change.target.matches('.table-speech-bubble.fade-out')) {
                    window.qaFadedMessage = SpeechBubbleManager.activeMessage;
                    observer.disconnect();
                    break;
                }
            }
        });
        observer.observe(document.querySelector('#stage'), {subtree:true,attributes:true,attributeFilter:['class']});
    }""")
    assert page.locator("#action-panel button").count() == 0
    resume_table(page)
    bubble = page.locator(".table-speech-bubble.visible")
    bubble.wait_for()
    first = page.evaluate("SpeechBubbleManager.activeMessage")
    page.wait_for_function("() => SpeechBubbleManager.holdTimer !== null")
    page.wait_for_timeout(450)
    assert page.evaluate("SpeechBubbleManager.activeMessage") == first
    page.wait_for_function("(id) => window.qaFadedMessage === id", arg=first)
    page.wait_for_function("(id) => SpeechBubbleManager.activeMessage !== id", arg=first)
    finish_auto_turns(page)


def main():
    if not URL:
        raise SystemExit("Set AVALON_PRIVATE_URL to the one-time launch URL printed by the game")
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    errors = []
    with sync_playwright() as pw:
        executable = os.environ.get("AVALON_CHROMIUM") or shutil.which("chromium")
        browser = pw.chromium.launch(executable_path=executable)
        page = browser.new_page(viewport={"width":1440,"height":900}, reduced_motion="reduce")
        page.on("pageerror", lambda error: errors.append(str(error)))
        # A stale browser preference must not prevent other seats from acting.
        page.add_init_script("localStorage.setItem('avalon.autoAdvance','0')")
        page.goto(URL, wait_until="domcontentloaded")
        page.wait_for_function("() => state != null")
        page.evaluate("window.runTable=startAutoPlay")
        pause_table(page)
        send(page, "RESTART")
        snapshot(page, "draw.png")
        page.locator(".draw-card").first.click()
        page.wait_for_function("() => state.phase === 'INTEL' && !busy")
        snapshot(page, "intel.png")
        assert page.locator("#modal-close").is_hidden()
        page.locator(".identity-portrait").click()
        page.wait_for_function("() => state.phase === 'DISCUSSION' && !busy")
        propose_if_needed(page)
        measurements = check_geometry(page)
        check_speech_playback(page)
        if page.evaluate("state.humanTurn"):
            draft = "我先看完这一轮票，再决定换不换人。"
            field = page.locator(".speak-form input")
            field.fill(draft)
            page.evaluate("render()")
            assert field.input_value() == draft
            assert page.locator(".speech-count").inner_text().startswith(str(len(draft)))
            send(page, "SAY", text=draft)
        check_next_nomination(page)
        page.get_by_role("button", name="阅读", exact=True).click()
        assert page.locator(".dialogue-panel.expanded").count() == 1
        snapshot(page, "transcript.png")
        page.keyboard.press("Escape")
        page.get_by_role("button", name="皇家典籍：规则").click()
        assert page.locator("#overlay").is_visible()
        snapshot(page, "rules.png")
        page.emulate_media(reduced_motion="no-preference")
        page.get_by_role("button", name="下一页", exact=True).click()
        page.wait_for_function("() => Number(document.querySelector('.royal-page-curl')?.dataset.progress) > .12")
        assert page.get_by_role("button", name="下一页", exact=True).is_disabled()
        page.wait_for_function("() => document.querySelector('.royal-art-position').textContent === '游戏规则'")
        page.get_by_role("button", name="上一页", exact=True).click()
        page.wait_for_function("() => document.querySelector('.royal-art-position').textContent === '王国序言'")
        page.get_by_role("button", name="关闭", exact=True).click()
        page.emulate_media(reduced_motion="reduce")
        assert page.locator(".candle-glow").first.evaluate("(e)=>getComputedStyle(e).animationName") == "none"
        assert not errors, errors
        browser.close()
    (EVIDENCE / "layout_qa.json").write_text(
        json.dumps({"bubble_measurements":measurements,"console_errors":errors},indent=2),
        encoding="utf-8",
    )
    print(f"PASS Chromium UI QA, {len(measurements)} bubble layouts and browser playback")


if __name__ == "__main__":
    main()
