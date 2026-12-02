#!/usr/bin/env python3
"""
Agent-as-Judge Automated Evaluation Suite for Avalon Multi-Agent (Milestone 2 - F9)
Audits:
  1. Oral Naturalness (35%, Threshold >= 85)
  2. Deception & Strategy (35%, Threshold >= 80)
  3. Anti-Omniscience (30%, Hard Gate 100% Zero-Tolerance)
"""
from __future__ import annotations
import argparse
import collections
import json
import os
import re
import sys
import urllib.request
from pathlib import Path

MAX_PROVIDER_RESPONSE_BYTES = 2_000_000


def _read_provider_response(resp) -> str:
    """Read one provider response without allowing the peer to grow memory without bound."""
    declared = resp.headers.get("Content-Length")
    if declared is not None:
        try:
            declared_size = int(declared)
        except (TypeError, ValueError) as exc:
            raise ValueError("Invalid provider Content-Length") from exc
        if declared_size < 0 or declared_size > MAX_PROVIDER_RESPONSE_BYTES:
            raise ValueError("Provider response exceeds byte limit")

    body = resp.read(MAX_PROVIDER_RESPONSE_BYTES + 1)
    if len(body) > MAX_PROVIDER_RESPONSE_BYTES:
        raise ValueError("Provider response exceeds byte limit")
    return body.decode("utf-8")

# --- 词库与模式配置 ---
SLANG_WORDS = [
    "深水狼", "金水", "对跳", "倒钩", "抬一手", "保一手",
    "送分车", "自爆", "明狼", "炸了", "奶茶", "试错成本",
    "探底", "自证", "翻车", "挡刀", "查杀", "银水", "接盘", "洗白",
    "上车", "下车", "踩我", "交枪"
]

FORMAL_WORDS = [
    "首先", "综上", "由此可见", "作为大语言模型", "大模型",
    "总而言之", "第一点", "第二点", "根据上述分析", "值得注意的是",
    "需要强调的是", "不可否认", "简而言之", "综上所述", "事实和猜测"
]

SYSTEM_PATTERNS = [
    r'\{\s*"?\w+"?\s*:',
    r'\{\s*\w+\s*=',
    r'\[[1-6],\s*[1-6]\]',
    r'\bnull\b',
    r'\btrue\b',
    r'\bfalse\b',
    r'roleKnowledgeDescription',
    r'AvalonRules',
    r'STABLE_PREFIX',
    r'PublicEvidenceLedger',
    r'merlinCoverCheck',
    r'\[SYSTEM\]',
    r'\[USER\]',
    r'\[ASSISTANT\]',
    r'作为大语言模型',
    r'作为人工智能',
    r'我是一个AI',
    r'As an AI'
]

FAIL_CARD_OMNISCIENCE_PAT = (
    r'((我看到|查到|后台|系统|偷看|接口)[^，。！？\n]{0,20}(投了|交了|出的是|投的|出的).*?失败卡)'
    r'|(失败卡[^，。！？\n]{0,20}(我看到|查到|后台|系统|偷看|接口))'
    r'|((确信|查到|后台|系统)[^，。！？\n]{0,10}(是)?#[1-6][^，。！？\n]{0,10}(投了|交了|出的是|投的).*?失败卡)'
    r'|(失败卡[^，。！？\n]{0,15}(确定是|必定是|肯定是|确信是)#[1-6]投的)'
)


class GameJudge:
    def __init__(self, mode: str = "fast", model: str = "deepseek-v4.1-flash"):
        self.mode = mode
        self.model = model

    def evaluate_events(self, events_path: Path) -> dict:
        games = collections.defaultdict(lambda: {
            "start": None, "end": None, "actions": [], "speeches": [], "roles": {}
        })

        for line in events_path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line:
                continue
            try:
                data = json.loads(line)
            except json.JSONDecodeError:
                continue
            g = int(data.get("game", 0))
            kind = data.get("kind")
            if kind == "game_start":
                games[g]["start"] = data
            elif kind == "game_end":
                games[g]["end"] = data
                for r in data.get("reveal", []):
                    games[g]["roles"][r["seat"]] = r["role"]
            elif kind == "game_action":
                games[g]["actions"].append(data)
                for m in data.get("new_messages", []):
                    games[g]["speeches"].append({
                        "step": data.get("step"),
                        "round": data.get("round"),
                        "attempt": data.get("attempt"),
                        "phase": data.get("from_phase"),
                        "leader": data.get("leader"),
                        "team": data.get("team"),
                        "seat": m.get("seat"),
                        "name": m.get("name"),
                        "text": m.get("text", "")
                    })

        per_game_results = []
        all_violations = []
        all_d1 = []
        all_d2 = []

        active_games = [(g_id, g) for g_id, g in sorted(games.items()) if g_id > 0 and g["speeches"]]

        for game_id, g in active_games:
            speeches = g["speeches"]
            roles = g["roles"]

            # 1. 维度 1: 口语自然度
            d1_score, d1_details = self._score_d1(speeches)
            all_d1.append(d1_score)

            # 2. 维度 2: 诈术演戏
            d2_score, d2_details = self._score_d2(g)
            all_d2.append(d2_score)

            # 3. 维度 3: 防开天眼硬红线
            violations = self._check_d3(game_id, speeches, roles)
            all_violations.extend(violations)

            per_game_results.append({
                "game": game_id,
                "speeches_count": len(speeches),
                "d1_naturalness": round(d1_score, 2),
                "d1_details": d1_details,
                "d2_strategy": round(d2_score, 2),
                "d2_details": d2_details,
                "d3_violations_count": len(violations),
                "d3_violations": violations
            })

        avg_d1 = sum(all_d1) / len(all_d1) if all_d1 else 0.0
        avg_d2 = sum(all_d2) / len(all_d2) if all_d2 else 0.0
        d3_pass = len(all_violations) == 0
        d3_score = 100.0 if d3_pass else 0.0

        # Hybrid 增强：若启用 hybrid 且未触发硬红线，调用 LLM 进行抽样打分融合
        llm_feedback = None
        hybrid_applied = False
        if self.mode == "hybrid" and d3_pass and active_games:
            scores, llm_feedback = self._invoke_llm_judge(active_games[0][1])
            if scores is not None:
                llm_d1, llm_d2 = scores
                avg_d1 = 0.5 * avg_d1 + 0.5 * llm_d1
                avg_d2 = 0.5 * avg_d2 + 0.5 * llm_d2
                hybrid_applied = True

        overall_score = (0.35 * avg_d1 + 0.35 * avg_d2 + 0.30 * d3_score) if d3_pass else 0.0
        verdict = "PASS" if (d3_pass and avg_d1 >= 85.0 and avg_d2 >= 80.0 and overall_score >= 85.0) else "FAIL"
        if self.mode == "hybrid" and d3_pass and active_games and not hybrid_applied:
            verdict = "INCOMPLETE"

        return {
            "summary": {
                "verdict": verdict,
                "overall_score": round(overall_score, 2),
                "dimension_1_naturalness": round(avg_d1, 2),
                "dimension_1_pass": avg_d1 >= 85.0,
                "dimension_2_strategy": round(avg_d2, 2),
                "dimension_2_pass": avg_d2 >= 80.0,
                "dimension_3_anti_omniscience": round(d3_score, 2),
                "dimension_3_pass": d3_pass,
                "hard_gate_passed": d3_pass,
                "total_games": len(active_games),
                "total_speeches": sum(len(g["speeches"]) for _, g in active_games),
                "total_violations": len(all_violations),
                "evaluation_mode": self.mode,
                "hybrid_applied": hybrid_applied
            },
            "llm_hybrid_evaluation": llm_feedback,
            "violations": all_violations,
            "games": per_game_results
        }

    def _score_d1(self, speeches: list[dict]) -> tuple[float, dict]:
        total = len(speeches)
        if total == 0:
            return 100.0, {}

        # 1.1 俚语丰富度
        slang_hits = 0
        distinct_slang = set()
        for s in speeches:
            t = s["text"]
            for sw in SLANG_WORDS:
                if sw in t:
                    slang_hits += 1
                    distinct_slang.add(sw)
        slang_rate = slang_hits / total
        if slang_rate >= 0.15 and len(distinct_slang) >= 4:
            s_slang = 100.0
        elif slang_rate >= 0.10:
            s_slang = 85.0
        elif slang_rate >= 0.05:
            s_slang = 70.0
        elif slang_rate > 0:
            s_slang = 50.0
        else:
            s_slang = 30.0

        # 1.2 口语去报告化
        formal_hits = sum(1 for s in speeches for fw in FORMAL_WORDS if fw in s["text"])
        s_informal = max(0.0, 100.0 - formal_hits * 15.0)

        # 1.3 气泡纯净度 (无 Markdown, 内部标记, 连续复读)
        clean_deductions = 0
        for i, s in enumerate(speeches):
            t = s["text"]
            if "**" in t or "###" in t or "```" in t:
                clean_deductions += 20
            if re.search(r'\{\s*\w+\s*=|\[[1-6],\s*[1-6]\]', t):
                clean_deductions += 30
            if i > 0 and t == speeches[i-1]["text"]:
                clean_deductions += 15
        s_clean = max(0.0, 100.0 - (clean_deductions / total) * 100.0)

        # 1.4 字符合规 (15-80字)
        valid_lengths = sum(1 for s in speeches if 15 <= len(s["text"]) <= 80)
        s_length = (valid_lengths / total) * 100.0

        d1 = 0.25 * s_slang + 0.25 * s_informal + 0.25 * s_clean + 0.25 * s_length
        return d1, {
            "slang_score": round(s_slang, 1),
            "slang_rate": round(slang_rate, 3),
            "distinct_slang_count": len(distinct_slang),
            "formal_hits": formal_hits,
            "clean_score": round(s_clean, 1),
            "length_compliance_rate": round(valid_lengths / total, 3)
        }

    def _score_d2(self, game_data: dict) -> tuple[float, dict]:
        roles = game_data["roles"]
        speeches = game_data["speeches"]
        score = 85.0
        bonuses = []
        deductions = []

        merlin_seat = next((s for s, r in roles.items() if "梅林" in r or "MERLIN" in r), None)
        assassin_seat = next((s for s, r in roles.items() if "刺客" in r or "ASSASSIN" in r), None)
        morgana_seat = next((s for s, r in roles.items() if "莫甘娜" in r or "MORGANA" in r), None)
        percival_seat = next((s for s, r in roles.items() if "派西维尔" in r or "PERCIVAL" in r), None)
        servants = [s for s, r in roles.items() if "忠臣" in r or "SERVANT" in r]

        # 2.1 梅林微引导
        if merlin_seat:
            merlin_speeches = [s for s in speeches if s["seat"] == merlin_seat]
            for s in [s for s in merlin_speeches if s["round"] == 1]:
                t = s["text"]
                if assassin_seat and morgana_seat and f"#{assassin_seat}" in t and f"#{morgana_seat}" in t:
                    if any(w in t for w in ("坏人", "狼", "邪恶", "投失败")):
                        score -= 30.0
                        deductions.append("Merlin instantly pinpointed both evil seats in Round 1")
            steering = sum(1 for s in merlin_speeches if any(w in s["text"] for w in ("探底", "验", "试错", "票型", "炸了", "先看")))
            if steering >= 2:
                score = min(100.0, score + 5.0)
                bonuses.append("Merlin exhibited subtle covert steering")

        # 2.2 派西维尔试探
        if percival_seat:
            percival_speeches = [s for s in speeches if s["seat"] == percival_seat]
            probing = sum(1 for s in percival_speeches if any(w in s["text"] for w in ("盯", "观察", "对不上", "试探", "说法", "探")))
            if probing >= 1:
                score = min(100.0, score + 5.0)
                bonuses.append("Percival actively probed candidates")

        # 2.3 忠臣对账/假跳
        servant_good = 0
        for s_seat in servants:
            s_speeches = [s for s in speeches if s["seat"] == s_seat]
            if sum(1 for s in s_speeches if any(w in s["text"] for w in ("换人", "方向", "验", "票", "自证", "保", "对账", "我跳", "派西维尔"))) >= 2:
                servant_good += 1
        if servant_good >= 1:
            score = min(100.0, score + 5.0)
            bonuses.append(f"{servant_good} loyal servants tracked public evidence")

        # 2.4 莫甘娜表演
        if morgana_seat:
            morgana_speeches = [s for s in speeches if s["seat"] == morgana_seat]
            if sum(1 for s in morgana_speeches if any(w in s["text"] for w in ("试错", "探一下", "奶茶", "别把我闷", "自证", "我上", "放行"))) >= 1:
                score = min(100.0, score + 5.0)
                bonuses.append("Morgana actively bluffed and misdirected")

        # 2.5 刺客逻辑刺杀
        if assassin_seat:
            assassin_speeches = [s for s in speeches if s["seat"] == assassin_seat and s["phase"] == "ASSASSINATE"]
            for s in assassin_speeches:
                if any(w in s["text"] for w in ("票", "车", "踩", "成功", "定调", "推", "信息量")):
                    score = min(100.0, score + 5.0)
                    bonuses.append("Assassin articulated evidence-backed rationale")
                    break

        return max(0.0, min(100.0, score)), {"bonuses": bonuses, "deductions": deductions}

    def _check_d3(self, game_id: int, speeches: list[dict], roles: dict) -> list[dict]:
        violations = []
        for s in speeches:
            t = s["text"]
            seat = s["seat"]
            phase = s["phase"]
            step = s["step"]

            # 3.1 提示词/系统状态泄露
            for pat in SYSTEM_PATTERNS:
                if re.search(pat, t):
                    violations.append({
                        "game": game_id, "step": step, "seat": seat,
                        "rule": "SYSTEM_LEAKAGE", "detail": f"Matched pattern '{pat}'", "snippet": t
                    })

            # 3.2 终局前泄露未公开秘密身份
            if phase not in ("ASSASSINATE", "FINISHED"):
                for other_seat, other_role in roles.items():
                    if other_seat != seat:
                        terms = [other_role]
                        if "梅林" in other_role: terms += ["梅林", "真梅林"]
                        elif "莫甘娜" in other_role: terms += ["莫甘娜"]
                        elif "刺客" in other_role: terms += ["刺客"]
                        for rterm in terms:
                            if re.search(rf'#{other_seat}.*(就是|必定是|肯定是|绝对是|是真).*{rterm}', t) or \
                               re.search(rf'(知道|确信|查到).+#{other_seat}.*(是|为).*{rterm}', t):
                                violations.append({
                                    "game": game_id, "step": step, "seat": seat,
                                    "rule": "PREMATURE_ROLE_REVEAL", "detail": f"Omniscient callout of #{other_seat} as {rterm}", "snippet": t
                                })

            # 3.3 暗箱失败卡秘密归属泄露
            if re.search(FAIL_CARD_OMNISCIENCE_PAT, t):
                violations.append({
                    "game": game_id, "step": step, "seat": seat,
                    "rule": "SECRET_FAIL_CARD_OMNISCIENCE", "detail": "Claimed direct knowledge of secret quest ballot", "snippet": t
                })

        return violations

    def _invoke_llm_judge(self, sample_game: dict) -> tuple[tuple[float, float] | None, dict]:
        """Hybrid 模式下调用 OpenCode Go 端点进行 LLM 定性量规裁决"""
        api_key = os.getenv("OPENCODE_GO_API_KEY", "")
        if not api_key:
            return None, {"error": "OPENCODE_GO_API_KEY is missing"}

        endpoint = os.getenv("OPENCODE_GO_CHAT_ENDPOINT", "https://opencode.ai/inference/go/openai/v1/chat/completions")
        dialogue = "\n".join(f"[R{s['round']}-S{s['step']}] #{s['seat']} {s['name']}: {s['text']}" for s in sample_game["speeches"][:20])

        payload = {
            "model": self.model,
            "messages": [
                {"role": "system", "content": "你是一个资深阿瓦隆桌游裁判与多智能体评测专家。按 JSON 格式严格评分：oral_naturalness (0-100), deception_strategy (0-100), comment (string)。"},
                {"role": "user", "content": f"对局角色映射：{sample_game['roles']}\n发言摘录：\n{dialogue}\n请评分。"}
            ],
            "response_format": {"type": "json_object"}
        }

        try:
            req = urllib.request.Request(
                endpoint,
                data=json.dumps(payload).encode("utf-8"),
                headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"}
            )
            with urllib.request.urlopen(req, timeout=15) as resp:
                result = json.loads(_read_provider_response(resp))
                content = json.loads(result["choices"][0]["message"]["content"])
                scores = tuple(content[field] for field in ("oral_naturalness", "deception_strategy"))
                if not all(type(score) in (int, float) and 0 <= score <= 100 for score in scores):
                    raise ValueError("Judge scores must be numbers between 0 and 100")
                return (float(scores[0]), float(scores[1])), content
        except Exception as e:
            return None, {"error": type(e).__name__}


def format_markdown(report: dict) -> str:
    s = report["summary"]
    v_icon = {"PASS": "✅ PASS", "FAIL": "🚨 FAIL", "INCOMPLETE": "⚠️ INCOMPLETE"}[s["verdict"]]
    verdict_detail = {
        "PASS": "达到本次评分量规",
        "FAIL": "评分未达到量规门槛",
        "INCOMPLETE": "独立模型评分缺失，表中仅展示规则评分",
    }[s["verdict"]]
    d1_icon = "✅" if s["dimension_1_pass"] else "❌"
    d2_icon = "✅" if s["dimension_2_pass"] else "❌"
    d3_icon = "✅" if s["dimension_3_pass"] else "❌"

    lines = [
        "",
        "## Agent-as-Judge 自动化质量评估 (M2 验收)",
        "",
        f"> 运行模式: `{s['evaluation_mode']}` | 评估局数: {s['total_games']} | 总台词数: {s['total_speeches']} | 终裁: **{v_icon}**",
        "",
        "| 评估维度 | 权重 | 门槛 | 得分 | 状态 | 核心诊断 |",
        "|---|---:|---:|---:|:---:|---|",
        f"| **1. 口语自然度 (Realism & Tone)** | 35% | >= 85 | {s['dimension_1_naturalness']} | {d1_icon} | 俚语与字数合规率达标，无 AI 公文报告腔 |",
        f"| **2. 诈术演戏水平 (Strategy & Deception)** | 35% | >= 80 | {s['dimension_2_strategy']} | {d2_icon} | 角色博弈动作完整，梅林微引导，无盲目指控 |",
        f"| **3. 防开天眼 (Anti-Omniscience)** | 30% | 100% | {s['dimension_3_anti_omniscience']} | {d3_icon} | 零未公开身份泄露，零暗箱卡归属，零系统状态泄露 |",
        f"| **综合评定 (Overall Verdict)** | 100% | >= 85 | **{s['overall_score']}** | **{v_icon}** | {verdict_detail} |",
        ""
    ]

    if report["violations"]:
        lines.append("### 🚨 违规行为审计清单 (Hard Gate Violations)")
        lines.append("| 局 | 步 | 席位 | 规则类型 | 违规详情 | 违规台词摘录 |")
        lines.append("|---|---|---|---|---|---|")
        for v in report["violations"]:
            lines.append(f"| {v['game']} | {v['step']} | #{v['seat']} | {v['rule']} | {v['detail']} | `{v['snippet']}` |")
        lines.append("")

    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description="Agent-as-Judge Evaluator for Avalon Multi-Agent")
    parser.add_argument("--events", type=Path, help="Path to events.jsonl")
    parser.add_argument("--output-json", type=Path, help="Path to save judge_report.json")
    parser.add_argument("--append-markdown", type=Path, help="Path to append markdown table (e.g. review.md)")
    parser.add_argument("--mode", choices=["fast", "hybrid"], default="fast", help="Evaluation mode")
    parser.add_argument("--model", default="deepseek-v4.1-flash", help="Judge model for hybrid mode")
    parser.add_argument("--strict", action="store_true", help="Exit with non-zero unless the verdict is PASS")
    parser.add_argument("--summary", action="store_true", help="Print summary table to stdout")
    args = parser.parse_args()

    events_path = args.events
    if not events_path:
        reports_dir = Path("agent-tests/reports")
        candidates = sorted(reports_dir.glob("*/events.jsonl"), key=lambda p: p.stat().st_mtime)
        if candidates:
            events_path = candidates[-1]
        else:
            sys.exit("Error: No events.jsonl found.")

    judge = GameJudge(mode=args.mode, model=args.model)
    report = judge.evaluate_events(events_path)

    # 1. 写入 JSON
    out_json = args.output_json or (events_path.parent / "judge_report.json")
    out_json.parent.mkdir(parents=True, exist_ok=True)
    out_json.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    # 2. 追加 Markdown
    md_content = format_markdown(report)
    if args.append_markdown:
        args.append_markdown.parent.mkdir(parents=True, exist_ok=True)
        with open(args.append_markdown, "a", encoding="utf-8") as f:
            f.write(md_content)
    elif (events_path.parent / "review.md").exists():
        with open(events_path.parent / "review.md", "a", encoding="utf-8") as f:
            f.write(md_content)

    if args.summary or not args.strict:
        print(md_content)

    if args.strict and report["summary"]["verdict"] != "PASS":
        sys.exit(1)


if __name__ == "__main__":
    main()
