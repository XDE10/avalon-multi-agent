#!/usr/bin/env python3
"""Pack reviewable audit results without copying the API key.

Default: includes full per-model prompts/responses (role-private information after
completion); use --public-only to omit them. Always review before sharing.
"""
from __future__ import annotations
import argparse, json, re, zipfile
from pathlib import Path
KEY_PATTERNS = [
    re.compile(r'oc_sk_[A-Za-z0-9_-]{8,}'),
    re.compile(r'(?i)\bBearer\s+[A-Za-z0-9_.~+/-]{12,}'),
    re.compile(r'(?i)(api[_-]?key\s*[:=]\s*["\']?)[^\s"\']{8,}'),
]
SENSITIVE_KEYS={'authorization','api_key','apikey','secret','password','credential','x-api-key'}
PRIVATE_FIELDS={'system_prompt','user_prompt','raw_completion'}
def clean(value,public_only=False):
    if isinstance(value,dict):
        return {k:clean(v,public_only) for k,v in value.items()
                if k.lower() not in SENSITIVE_KEYS and (not public_only or k not in PRIVATE_FIELDS)}
    if isinstance(value,list):return [clean(v,public_only) for v in value]
    if isinstance(value,str):
        for p in KEY_PATTERNS:value=p.sub('[REDACTED_API_CREDENTIAL]',value)
    return value

def main():
    ap=argparse.ArgumentParser(description='Sanitize and zip Avalon 10-game result files')
    ap.add_argument('audit_dir',type=Path)
    ap.add_argument('--public-only',action='store_true',help='omit private model prompts and raw responses')
    a=ap.parse_args();d=a.audit_dir.expanduser().resolve()
    if not d.is_dir():ap.error(f'not a directory: {d}')
    rows=[]
    p=d/'events.jsonl'
    if not p.is_file():ap.error('missing events.jsonl')
    for num,line in enumerate(p.read_text(encoding='utf-8').splitlines(),1):
        try: rows.append(json.dumps(clean(json.loads(line),a.public_only),ensure_ascii=False))
        except json.JSONDecodeError:ap.error(f'invalid JSONL at line {num}')
    import io
    filename=d.name+('_public' if a.public_only else '_detailed')+'_for_review.zip'
    dest=d.parent/filename
    with zipfile.ZipFile(dest,'w',zipfile.ZIP_DEFLATED) as z:
        z.writestr('events.jsonl','\n'.join(rows)+'\n')
        for name in ['summary.json','review.md','runner_stdout.log','runner_stderr.log']:
            source=d/name
            if source.is_file():
                try:
                    if name.endswith('.json'):body=json.dumps(clean(json.loads(source.read_text('utf-8')),a.public_only),ensure_ascii=False,indent=2)
                    else:body=clean(source.read_text(encoding='utf-8'),a.public_only)
                    z.writestr(name,body)
                except (ValueError,UnicodeError):print('Skipped unreadable file:',name)
        z.writestr('NOTICE.txt', 'API key patterns have been redacted, but automatic redaction is not a guarantee. Inspect files manually before uploading.\nIf full detail mode: prompts and hidden role knowledge remain in this archive.\n')
    print('Created:',dest)
    print('Review the archive content before sharing. Do not upload API key or .env files.')
if __name__=='__main__':main()
