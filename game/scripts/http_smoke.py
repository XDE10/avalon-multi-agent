#!/usr/bin/env python3
import json, os, re
from urllib.request import Request,urlopen
from urllib.error import HTTPError

BASE=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8765').rstrip('/')
PRIVATE_URL=os.environ.get('AVALON_PRIVATE_URL','')
checks=0
capability=''

if not PRIVATE_URL:
    raise SystemExit('Set AVALON_PRIVATE_URL to the unused private launch URL printed by avalon.Server')
with urlopen(PRIVATE_URL,timeout=8) as response:
    bootstrap=response.read().decode('utf-8')
match=re.search(r'<meta name="avalon-capability" content="([A-Za-z0-9_-]+)">',bootstrap)
if not match:raise SystemExit('Private launch response did not contain an API capability')
capability=match.group(1)

def http(path='/',method='GET',data=None,headers=None):
    h=dict(headers or {})
    if path.startswith('/api/'):h.setdefault('X-Avalon-Capability',capability)
    if path=='/api/action' and method=='POST':h.setdefault('Origin',BASE)
    req=Request(BASE+path,method=method,data=data,headers=h)
    try:
        with urlopen(req,timeout=8) as r:return r.status,dict(r.headers),r.read()
    except HTTPError as e:return e.code,dict(e.headers),e.read()

def check(condition,why):
    global checks
    checks+=1
    if not condition:raise AssertionError(why)

status,h,body=http('/')
check(status==200,'home status')
check(b'charset="utf-8"' in body,'home content')
check('DENY'==h.get('X-frame-options'),'frame policy')
check('no-referrer'==h.get('Referrer-policy'),'referrer')
check('Content-security-policy' in {k.lower().capitalize():v for k,v in h.items()} or 'Content-security-policy' in h,'CSP')
for path in ['/styles.css','/app.js','/assets/hall_final.png','/assets/avalon-tokens/vote-approve-moon.webp','/assets/avalon-tokens/quest-success-grail.webp']:
    s,_,body=http(path)
    check(s==200 and len(body)>100, 'missing '+path)
for path in ['/not-here','/%2e%2e/server.py','/assets/%2e%2e/%2e%2e/server.py']:
    s,_,_=http(path)
    check(s in (400,404), 'unexpected path status for '+path)
check(http('/api/state','POST',b'')[0]==405,'state POST not allowed')
check(http('/api/action','GET')[0]==405,'action GET not allowed')
check(http('/api/action','POST',b'{}',{'Content-Type':'application/json'})[0]==415,'media-type enforcement')
check(http('/api/action','POST',b'action=START&extra='+b'x'*9000,{'Content-Type':'application/x-www-form-urlencoded'})[0]==413,'body cap')
check(http('/api/action','POST',b'action=START',{'Origin':'http://evil.example','Content-Type':'application/x-www-form-urlencoded'})[0]==403,'cross-site POST rejected')
check(http('/api/state',headers={'X-Avalon-Capability':'invalid'})[0]==401,'invalid capability rejected')
# Restart is permitted from an active game, so this check is repeatable.
_,_,before=http('/api/state')
phase=json.loads(before).get('phase')
start_action=b'action=START' if phase in ('LOBBY','FINISHED') else b'action=RESTART'
s,_,b=http('/api/action','POST',start_action,{'Content-Type':'application/x-www-form-urlencoded'})
check(s==200 and json.loads(b).get('ok'),'legitimate start or restart')
s,_,b=http('/api/state')
check(json.loads(b).get('phase')=='DRAW','state after start')
check('selfRole' not in json.loads(b),'no role leak before draw')
print('PASS:',checks,'HTTP status/static/security and state checks')
