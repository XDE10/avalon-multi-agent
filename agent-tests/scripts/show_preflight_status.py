#!/usr/bin/env python3
"""Print only safe model preflight metadata; never print prompts, API keys or text completions."""
import json
import sys
from pathlib import Path

def main():
    if len(sys.argv) != 2:
        print('Usage: python scripts/show_preflight_status.py PATH_TO_EVENTS_JSONL')
        return 2
    source = Path(sys.argv[1]).expanduser()
    if source.is_dir():
        source = source / 'events.jsonl'
    if not source.is_file():
        print('Not found: {}'.format(source))
        return 2
    count = 0
    with source.open(encoding='utf-8') as f:
        for raw in f:
            try:
                event = json.loads(raw)
            except (ValueError, TypeError):
                continue
            if event.get('kind') != 'model_call' or event.get('game') != 0:
                continue
            print('#{} {:<25} outcome={:<30} HTTP={} error={}'.format(
                event.get('seat'),event.get('model'),event.get('outcome'),
                event.get('http_status'),event.get('exception_class') or '-'))
            count += 1
    if not count:
        print('No preflight calls recorded; make sure this is the events.jsonl from the failed run.')
        return 1
    return 0

if __name__ == '__main__':
    sys.exit(main())
