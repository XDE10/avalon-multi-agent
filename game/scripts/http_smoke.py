#!/usr/bin/env python3
import json, os, socket
from urllib.parse import urlsplit
from urllib.request import Request,urlopen
from urllib.error import HTTPError

BASE=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8765').rstrip('/')
checks=0

def http(path='/',method='GET',data=None,headers=None):
    h=headers or {}
    req=Request(BASE+path,method=method,data=data,headers=h)
    try:
        with urlopen(req,timeout=8) as r:return r.status,dict(r.headers),r.read()
    except HTTPError as e:return e.code,dict(e.headers),e.read()

def check(condition,why):
    global checks
    checks+=1
    if not condition:raise AssertionError(why)

def partial_action():
    endpoint=urlsplit(BASE)
    sock=socket.create_connection((endpoint.hostname,endpoint.port or 80),timeout=2)
    target=(endpoint.path.rstrip('/') if endpoint.path else '')+'/api/action'
    request=(f'POST {target} HTTP/1.1\r\nHost: {endpoint.netloc}\r\n'
             'Content-Type: application/x-www-form-urlencoded\r\n'
             'Content-Length: 100\r\nConnection: close\r\n\r\naction=')
    sock.sendall(request.encode('ascii'))
    return sock

def closes_within(sock,seconds):
    sock.settimeout(seconds)
    try:
        while sock.recv(4096):pass
        return True
    except ConnectionResetError:return True
    except socket.timeout:return False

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
partial_actions=[]
try:
    for _ in range(8):partial_actions.append(partial_action())
    check(http('/api/state')[0]==200,'state remains responsive during partial action bodies')
    check(all(closes_within(sock,7) for sock in partial_actions),'partial action bodies exceed their receive deadline')
finally:
    for sock in partial_actions:sock.close()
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
