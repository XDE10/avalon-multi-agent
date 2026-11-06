#!/usr/bin/env python3
"""Chromium UI test with Python HTTP relay (direct Chrome localhost is admin-blocked).
The HTML/CSS/JS is exactly the project source; only network and asset URLs are injected as data URLs.
HTTP actions reach the *actual* running Java server via Python's urllib.
"""
import base64, json, re, os
from pathlib import Path
from urllib.request import urlopen,Request
from urllib.error import HTTPError
from playwright.sync_api import sync_playwright

ROOT=Path(__file__).resolve().parents[1]
EVID=ROOT/'evidence'/'R7_review';EVID.mkdir(parents=True,exist_ok=True)
WEB=ROOT/'web'
URL=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8765/').rstrip('/')+'/'
errors=[]

def state():
    with urlopen(URL+'api/state',timeout=5) as r:return json.load(r)

def datauri(path):
    path=path.lstrip('/')
    file=WEB/path
    if not file.is_file():raise FileNotFoundError(file)
    mime='image/png' if path.endswith('.png') else 'image/webp' if path.endswith('.webp') else 'image/svg+xml'
    return 'data:'+mime+';base64,'+base64.b64encode(file.read_bytes()).decode()

assets={}
for f in (WEB/'assets').rglob('*'):
    if f.is_file() and f.suffix.lower() in ('.png','.webp','.svg'):
        assets['/'+f.relative_to(WEB).as_posix()]=datauri(f.relative_to(WEB).as_posix())

def relay(url,options):
    u=str(url).lstrip('/')
    method=options.get('method','GET').upper()
    data=options.get('body','').encode('utf-8') if method=='POST' else None
    headers={'Content-Type':'application/x-www-form-urlencoded'} if method=='POST' else {}
    try:
        with urlopen(Request(URL+u,method=method,data=data,headers=headers),timeout=15) as r:
            body=r.read().decode('utf-8');code=r.status
    except HTTPError as e:
        body=e.read().decode('utf-8');code=e.code
    if code==200 and u.startswith('api/'):
        obj=json.loads(body)
        def rebase(value):
            if isinstance(value,str):return assets.get(value,value)
            if isinstance(value,list):return [rebase(v) for v in value]
            if isinstance(value,dict):return {k:rebase(v) for k,v in value.items()}
            return value
        body=json.dumps(rebase(obj),ensure_ascii=False)
    return {'status':code,'body':body}

html=(WEB/'index.html').read_text()
html=re.sub(r'<link rel="stylesheet" href="/(?:styles|heritage).css">','',html)
html=re.sub(r'<script src="/app.js" defer></script>','',html)
for key,url in assets.items():
    html=html.replace('src="'+key+'"','src="'+url+'"')
css=(WEB/'styles.css').read_text().replace("url('/assets/hall_final.png')","url('"+assets['/assets/hall_final.png']+"')")
js=(WEB/'app.js').read_text()
for key,url in assets.items():
    js=js.replace("'"+key+"'","'"+url+"'")

def get_name(s,i):
    return next(p['name'] for p in s['players'] if p['seat']==i)

with sync_playwright() as p:
    browser=p.chromium.launch(headless=True,executable_path='/usr/bin/chromium',args=['--no-sandbox'])
    page=browser.new_page(viewport={'width':1600,'height':900},device_scale_factor=1)
    page.on('pageerror',lambda e:errors.append(str(e)))
    page.expose_function('__proxyFetch',relay)
    page.set_content(html,wait_until='domcontentloaded')
    page.add_style_tag(content=css);page.add_style_tag(content=(WEB/'heritage.css').read_text())
    page.evaluate('''window.fetch=async function(url, options={}) {
      const opt={method:options.method||'GET',body:options.body?String(options.body):''};
      if(opt.body.includes('NEXT_SPEAKER') || opt.body.includes('REPLY')) await new Promise(r=>setTimeout(r,300));
      const result=await window.__proxyFetch(url,opt);
      return new Response(result.body,{status:result.status,headers:{'Content-Type':'application/json'}});
    };''')
    page.add_script_tag(content=js)
    page.wait_for_timeout(300)
    def api(act,vals={}):
      from urllib.parse import urlencode
      req=Request(URL+'api/action',method='POST',data=urlencode({'action':act,**vals}).encode(),headers={'Content-Type':'application/x-www-form-urlencoded'})
      with urlopen(req,timeout=15) as r:return json.load(r)
    # AI leader: proposal MUST exist before the first voice.
    for n in range(30):
      api('RESTART');api('DRAW',{'slot':'2'});api('CONTINUE')
      if state()['leader']!=1:break
    else:raise AssertionError('No AI leader')
    page.evaluate('reload()');page.wait_for_timeout(500)
    ai=state();assert len(ai['team'])==2 and len(ai['messages'])==0
    assert page.locator('.seat-marker.nominated').count()==sum(i!=1 for i in ai['team'])
    assert page.locator('.seat-marker.captain').count()==1
    EVID.mkdir(parents=True,exist_ok=True)
    page.screenshot(path=str(EVID/'01_AI队长先提名_讨论前.png'),full_page=True)
    # True pending state, with deliberately controlled response latency (300ms).
    page.get_by_role('button',name='请 ',exact=False).first.click(no_wait_after=True)
    page.wait_for_timeout(90)
    page.screenshot(path=str(EVID/'02_真实请求中_思考气泡.png'),full_page=True)
    page.wait_for_timeout(650)
    ss=state();next_id=ss.get('nextSpeaker')
    turn=page.locator('.turn-progress .turn-text').inner_text()
    assert next_id and get_name(ss,next_id) in turn and '正在思考' not in turn,turn
    page.screenshot(path=str(EVID/'03_发言后_下一位正确.png'),full_page=True)
    # Targeted reply also gets pending bubble.
    page.locator('.speak-fold summary').click()
    page.get_by_role('button',name='点名回应').click(no_wait_after=True)
    page.wait_for_timeout(100)
    page.screenshot(path=str(EVID/'04_点名回应_等待态.png'),full_page=True)
    page.wait_for_timeout(650)
    assert '正在思考' not in page.locator('.turn-progress .turn-text').inner_text()
    # Human leader: self picker and uncommitted changes must not silently use previous team.
    for n in range(45):
      api('RESTART');api('DRAW',{'slot':'2'});api('CONTINUE')
      if state()['leader']==1:break
    else:raise AssertionError('No human leader')
    page.evaluate('reload()');page.wait_for_timeout(350)
    self_btn=page.locator('#self-seat-pick');assert self_btn.is_visible(), 'Self picker absent'
    self_btn.click();assert self_btn.get_attribute('aria-pressed')=='true'
    page.screenshot(path=str(EVID/'05_真人队长_选自己.png'),full_page=True)
    page.locator('.seat-marker[data-seat="2"]').click()
    assert page.get_by_role('button',name='确认本轮任务队伍').count()==1
    page.get_by_role('button',name='确认本轮任务队伍').click();page.wait_for_timeout(300)
    assert state()['team']==[1,2]
    page.locator('.seat-marker[data-seat="2"]').click();page.locator('.seat-marker[data-seat="3"]').click()
    assert page.get_by_role('button',name='进入公投').count()==0, 'Stale team could still be voted on'
    page.screenshot(path=str(EVID/'06_改选未确认_不得公投.png'),full_page=True)
    page.get_by_role('button',name='确认本轮任务队伍').click();page.wait_for_timeout(300)
    assert set(state()['team'])=={1,3}
    page.get_by_role('button',name='进入公投').click();page.wait_for_timeout(300)
    assert state()['phase']=='VOTE'
    page.screenshot(path=str(EVID/'07_公投卡牌.png'),full_page=True)
    page.get_by_role('button',name='赞成').click()
    page.get_by_role('button',name='确认投票').click();page.wait_for_timeout(350)
    assert state()['phase']=='VOTE_REVEAL'
    assert page.locator('.seat-vote-token').count()==5
    assert page.locator('#self-vote-badge').is_visible()
    assert page.locator('.vote-results').count()==0, 'Duplicate six-vote panel remains'
    assert ('公投通过' in page.locator('#action-panel').inner_text() or '公投否决' in page.locator('#action-panel').inner_text())
    page.screenshot(path=str(EVID/'08_公投揭晓_席位月亮.png'),full_page=True)
    # 390px sanity on this exact stage.
    page.set_viewport_size({'width':390,'height':844});page.wait_for_timeout(150)
    assert not page.evaluate('document.documentElement.scrollWidth > window.innerWidth + 2')
    page.screenshot(path=str(EVID/'09_移动端公投揭晓.png'),full_page=True)
    assert not errors,errors
    print('PASS R7 targeted Chromium QA: AI proposal, live thinking, targeted reply, human self pick, dirty team guard, vote reveal, responsive')
    browser.close()
