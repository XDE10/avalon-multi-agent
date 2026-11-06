#!/usr/bin/env python3
"""Read-only Avalon real-game progress monitor. Python >=3.8, stdlib only.

Uses the project-local reports/ directory (works with Windows Git Bash + Python).
Never prints private prompts, model response bodies, environment secrets or API keys.
"""
import argparse
import datetime as dt
import json
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ROOT / 'reports'


def choose_log(explicit=None):
    if explicit:
        p = Path(explicit).expanduser().resolve()
        if p.is_dir():
            p = p / 'events.jsonl'
        return p
    candidates = (p for p in REPORTS.glob('*/events.jsonl') if p.is_file())
    return max(candidates, key=lambda p: p.stat().st_mtime, default=None)


def read_progress(log):
    counters = dict(start=0, end=0, crash=0, actions=0, calls=0,
                    failures=0, retries=0, fallbacks=0, validations=0)
    completed = set()
    games_started = set()
    most_recent_game = 0
    last_action = {}
    last_call = {}
    last_crash = {}
    last_ts = ''
    # Read only events.jsonl; tolerate half-written lines and malformed older records.
    with log.open('r', encoding='utf-8-sig', errors='replace') as f:
        for line in f:
            try:
                e = json.loads(line)
            except (ValueError, TypeError):
                continue
            if not isinstance(e, dict):
                continue
            kind = e.get('kind', '')
            game = e.get('game', 0)
            if isinstance(game, int) and game > 0:
                most_recent_game = max(most_recent_game, game)
            if e.get('timestamp'):
                last_ts = str(e['timestamp'])
            if kind == 'game_start':
                counters['start'] += 1
                if isinstance(game, int):
                    games_started.add(game)
            elif kind == 'game_end':
                counters['end'] += 1
                if isinstance(game, int):
                    completed.add(game)
            elif kind == 'game_crash':
                counters['crash'] += 1
                last_crash = e
            elif kind == 'game_action' and isinstance(game, int) and game > 0:
                counters['actions'] += 1
                last_action = e
            elif kind == 'model_call' and isinstance(game, int) and game > 0:
                counters['calls'] += 1
                counters['failures'] += int(e.get('outcome') != 'success')
                attempts = e.get('retries', 0)
                if isinstance(attempts, int) and attempts > 0:
                    counters['retries'] += attempts
                last_call = e
            elif kind == 'agent_fallback' and isinstance(game, int) and game > 0:
                counters['fallbacks'] += 1
            elif kind == 'model_validation_failure' and isinstance(game, int) and game > 0:
                counters['validations'] += 1
    return counters, completed, most_recent_game, last_action, last_call, last_crash, last_ts


def format_status(log, total):
    counts, done, current, action, call, crash, last_ts = read_progress(log)
    age = max(0, int(time.time() - log.stat().st_mtime))
    if crash and crash.get('game') == current:
        label = '本局异常（查看 runner_stderr.log）'
    elif len(done) >= total:
        label = '全部完赛'
    elif current == 0:
        label = '模型预检／准备阶段'
    elif age > 180:
        label = '长时间无新日志，请排查网络／进程'
    elif age > 70:
        label = '模型可能正在等待或重试'
    else:
        label = '正在推进'
    lines = [
        '[%s] %s | 完赛 %d/%d | 当前第 %s 局 | 最新记录 %ds 前' %
        (dt.datetime.now().strftime('%H:%M:%S'), label, len(done), total, current or '-', age),
        '已记录：模型调用 %d 次，调用异常 %d，重试 %d，规则回退 %d，游戏操作 %d' %
        (counts['calls'], counts['failures'], counts['retries'], counts['fallbacks'], counts['actions'])
    ]
    if action:
        lines.append('最近操作：第 %s 轮 / 提名 %s | %s → %s | 操作序号 %s' %
                     (action.get('round', '?'), action.get('attempt', '?'),
                      action.get('from_phase', '?'), action.get('to_phase', '?'), action.get('step', '?')))
    if call:
        lines.append('最近完成请求：席位 #%s %s | %s | %.0f ms' %
                     (call.get('seat', '?'), call.get('model', '?'), call.get('outcome', '?'),
                      float(call.get('latency_ms') or 0)))
    if crash and crash.get('game') == current:
        lines.append('异常类型：%s' % crash.get('reason', 'unknown'))
    lines.append('日志：%s' % log.parent)
    return '\n'.join(lines), (len(done), current, counts['calls'], counts['actions'], counts['fallbacks'], age // 30, counts['crash'])


def main():
    parser = argparse.ArgumentParser(description='Avalon R12.1 项目内实时进度监控（只读，不中断游戏）')
    parser.add_argument('--dir', help='指定运行目录或 events.jsonl；默认自动寻找 reports/ 最新日志')
    parser.add_argument('--interval', type=float, default=5, help='轮询间隔，默认 5 秒')
    parser.add_argument('--games', type=int, default=10, help='目标局数，单局测试设置为 1')
    parser.add_argument('--once', action='store_true', help='只输出一次')
    args = parser.parse_args()
    if args.interval < 1 or not 1 <= args.games <= 1000:
        parser.error('--interval 必须 >=1，--games 必须在 1..1000 之间')
    print('Avalon R12.1 实时监控（只读）| 项目目录：%s' % ROOT)
    print('仅查看项目内 reports/；Ctrl+C 只关闭监控，不影响正在运行的对局。\n')
    previous_log = None
    last_sig = None
    last_print = 0
    try:
        while True:
            log = choose_log(args.dir)
            if log is None or not log.exists():
                if args.once:
                    print('尚未找到 events.jsonl。先运行 bash scripts/run_10_real_games.sh。')
                    return 2
                if time.monotonic() - last_print >= 20:
                    print('尚无对局日志，等待项目 reports/ 下生成 events.jsonl ...', flush=True)
                    last_print = time.monotonic()
            else:
                try:
                    view, sig = format_status(log, args.games)
                    now = time.monotonic()
                    if log != previous_log or sig != last_sig or now - last_print >= 30 or args.once:
                        print(view, end='\n\n', flush=True)
                        previous_log, last_sig, last_print = log, sig, now
                    if args.once or sig[0] >= args.games or sig[-1] > 0:
                        return 0
                except (OSError, ValueError) as err:
                    print('读取进行中的日志失败：%s' % err, file=sys.stderr)
                    if args.once:
                        return 2
            time.sleep(args.interval)
    except KeyboardInterrupt:
        print('\n监控已停止，游戏仍在原终端运行。')
        return 0


if __name__ == '__main__':
    sys.exit(main())
