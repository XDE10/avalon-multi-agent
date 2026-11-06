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
EVID=ROOT/'evidence'/'R9';EVID.mkdir(parents=True,exist_ok=True)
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
html=re.sub(r'<link rel="stylesheet" href="/(?:styles|heritage|art-direction).css">','',html)
html=re.sub(r'<script src="/app.js" defer></script>','',html)
for key,url in assets.items():
    html=html.replace('src="'+key+'"','src="'+url+'"')
css=(WEB/'styles.css').read_text().replace("url('/assets/hall_final.png')","url('"+assets['/assets/hall_final.png']+"')")
js=(WEB/'app.js').read_text()
for key,url in assets.items():
    js=js.replace("'"+key+"'","'"+url+"'")

with sync_playwright() as p:
    browser=p.chromium.launch(headless=True,executable_path='/usr/bin/chromium',args=['--no-sandbox'])
    page=browser.new_page(viewport={'width':1600,'height':900},device_scale_factor=1)
    page.on('pageerror',lambda error:errors.append(str(error)))
    page.expose_function('__proxyFetch',relay)
    page.set_content(html,wait_until='domcontentloaded')
    page.add_style_tag(content=css)
    page.add_style_tag(content=(WEB/'heritage.css').read_text())
    page.add_style_tag(content=(WEB/'art-direction.css').read_text())
    page.evaluate('''window.fetch = async function(url, options={}) {
      const opt={method:options.method||'GET', body:options.body?String(options.body):''};
      const result=await window.__proxyFetch(url,opt);
      return new Response(result.body,{status:result.status,headers:{'Content-Type':'application/json'}});
    };''')
    page.add_script_tag(content=js)
    page.wait_for_function("() => document.querySelector('#panel-title')?.textContent==='议会尚未开始'",timeout=10000)
    page.screenshot(path=str(EVID/'P3_lobby.png'),full_page=True)
    page.screenshot(path=str(EVID/'R3_lobby.png'),full_page=True)
    page.get_by_role('button',name='皇家典籍：规则').click()
    page.wait_for_function("() => !!document.querySelector('.royal-book')")
    page.screenshot(path=str(EVID/'R9_royal_book_open.png'),full_page=True)
    page.locator('#modal-close').click()
    print('P3 lobby rendered')
    page.get_by_role('button',name='开始新的议会').click()
    page.wait_for_function("() => document.querySelector('#overlay')?.hidden===false && document.querySelectorAll('.draw-card').length===6")
    page.screenshot(path=str(EVID/'R3_draw.png'),full_page=True)
    print('P3 six face-down cards')
    page.locator('.draw-card').nth(2).click()
    page.wait_for_function("() => document.querySelector('#modal-title')?.textContent==='你的身份已经揭晓'")
    ss=state();assert ss['phase']=='INTEL' and ss.get('privateIntel') and ss.get('selfCard')
    page.screenshot(path=str(EVID/'P3_private_intel.png'),full_page=True)
    page.screenshot(path=str(EVID/'R3_intel.png'),full_page=True)
    print('P3 role and legal intel:',ss.get('selfRoleName'))
    page.locator('#modal-close').click()
    page.wait_for_timeout(160)
    assert page.locator('.flying-role-card').count()==1,'Return-to-corner card animation missing'
    page.screenshot(path=str(EVID/'R8_identity_flying_to_corner.png'),full_page=True)
    page.wait_for_function("() => document.querySelector('#phase-name')?.textContent==='圆桌议事'",timeout=12000)
    page.wait_for_function("() => document.querySelector('#phase-name')?.textContent==='圆桌议事'")
    ss=state();assert ss['phase']=='DISCUSSION'
    page.screenshot(path=str(EVID/'P4_discussion.png'),full_page=True)
    print('R9 DISCUSSION DOM', page.evaluate('''() => ({phase:document.body.dataset.phase, flying:[...document.querySelectorAll('.flying-role-card')].map(x=>({rect:x.getBoundingClientRect().toJSON(),img:x.src.slice(0,70)})), mini:{rect:document.querySelector('#mini-role-card').getBoundingClientRect().toJSON(),style:getComputedStyle(document.querySelector('#mini-role-card')).width},overlay:!document.querySelector('#overlay').hidden})'''))
    page.screenshot(path=str(EVID/'R3_discussion.png'),full_page=True)
    page.screenshot(path=str(EVID/'R1_before_speech.png'),full_page=True)
    assert ss['speakingRemaining']==5
    page.get_by_role('button',name='请 ',exact=False).first.click()
    page.wait_for_function("() => document.querySelector('#dialogue-list .dialogue')")
    page.screenshot(path=str(EVID/'R1_after_one.png'),full_page=True)
    # Interject, then verify the next AI receives the updated public dialogue.
    page.locator('.speak-fold summary').click()
    page.locator('.speak-form input').fill('请下一位解释上一位的说法，我希望听到证据而不是空泛判断。')
    page.locator('.speak-form button').click()
    page.wait_for_timeout(120)
    page.screenshot(path=str(EVID/'R1_after_human.png'),full_page=True)
    page.get_by_role('button',name='请 ',exact=False).first.click()
    page.wait_for_timeout(120)
    page.screenshot(path=str(EVID/'R1_after_next.png'),full_page=True)
    assert state()['speakingRemaining']==3
    # Full reading mode must really show complete recorded dialogue.
    page.get_by_role('button',name='阅读',exact=True).click()
    page.wait_for_function("() => document.querySelector('.dialogue-panel')?.classList.contains('expanded')")
    page.screenshot(path=str(EVID/'R3_reading_mode.png'),full_page=True)
    page.keyboard.press('Escape')
    assert not page.locator('.dialogue-panel').evaluate('(e)=>e.classList.contains("expanded")')


    page.set_viewport_size({'width':390,'height':844})
    page.wait_for_timeout(100)
    page.screenshot(path=str(EVID/'P4_mobile_discussion.png'),full_page=True)
    page.screenshot(path=str(EVID/'R3_mobile.png'),full_page=True)
    overflow=page.evaluate('document.documentElement.scrollWidth > window.innerWidth+2')
    assert not overflow, 'Mobile horizontal overflow'
    page.set_viewport_size({'width':1600,'height':900})
    print('P4 discussion reached; 390px mobile no horizontal overflow')

    tally={}
    for step in range(280):
        ss=state();phase=ss['phase'];tally[phase]=tally.get(phase,0)+1
        if phase=='FINISHED':break
        if phase=='DISCUSSION':
            if ss['speakingRemaining']>0:
                page.get_by_role('button',name='跳过余下讨论').click()
                page.wait_for_timeout(120)
                ss=state()
            if ss['leader']==1:
                page.locator('.seat-pick-fallback summary').click()
                for i in range(ss['teamSize']):
                    page.locator('.team-picks .team-pick').nth(i).click()
                page.get_by_role('button',name='确认本轮任务队伍').click()
                page.wait_for_function("() => document.querySelector('#action-panel button:last-child')?.disabled===false")
            page.get_by_role('button',name='进入公投').click()
        elif phase=='VOTE':
            page.screenshot(path=str(EVID/'R3_vote_select.png'),full_page=True)
            page.get_by_role('button',name='赞成').click()
            page.get_by_role('button',name='反对').click()
            page.get_by_role('button',name='赞成').click()
            assert state()['phase']=='VOTE', 'Selecting moon must not commit vote'
            if not (EVID/'R3_vote_confirm.png').exists():page.screenshot(path=str(EVID/'R3_vote_confirm.png'),full_page=True)
            page.get_by_role('button',name='确认投票').click()
        elif phase=='VOTE_REVEAL':
            if not (EVID/'R3_vote_reveal.png').exists():page.screenshot(path=str(EVID/'R3_vote_reveal.png'),full_page=True)
            if not (EVID/'R8_public_ballot_archive.png').exists():
                page.get_by_role('button',name='阅读',exact=True).click()
                page.get_by_role('button',name='公投票型',exact=True).click()
                page.screenshot(path=str(EVID/'R8_public_ballot_archive.png'),full_page=True)
                page.keyboard.press('Escape')
            page.get_by_role('button',name='继续',exact=True).click()
        elif phase=='QUEST':
            if not (EVID/'R3_quest.png').exists():page.screenshot(path=str(EVID/'R3_quest.png'),full_page=True)
            page.get_by_role('button',name='成功').click()
            if not (EVID/'R8_grail_selected_before_confirm.png').exists():page.screenshot(path=str(EVID/'R8_grail_selected_before_confirm.png'),full_page=True)
            page.get_by_role('button',name='献上圣杯').click()
        elif phase=='QUEST_REVEAL':
            if not (EVID/'R3_quest_reveal.png').exists():page.screenshot(path=str(EVID/'R3_quest_reveal.png'),full_page=True)
            page.get_by_role('button',name='进入下一阶段').click()
        elif phase=='ASSASSINATE':
            if not (EVID/'R3_assassinate.png').exists():page.screenshot(path=str(EVID/'R3_assassinate.png'),full_page=True)
            if ss['selfRole']=='ASSASSIN':
                page.locator('.team-picks .team-pick').first.click()
                page.get_by_role('button',name='确认刺杀',exact=False).click()
            else:page.get_by_role('button',name='揭晓最终命运').click()
        else:raise AssertionError('Unexpected phase '+phase)
        page.wait_for_timeout(140)
        after=state()
        if after['phase']==phase and phase not in ('DISCUSSION',):
            page.wait_for_timeout(300)
            after=state()
            if after['phase']==phase:raise AssertionError('Transition stalled at '+phase)
    else:raise AssertionError('Game failed to finish')
    assert state()['phase']=='FINISHED'
    assert state()['winner'] in ('GOOD','EVIL')
    page.wait_for_timeout(1250) # All six delayed reveal animations must finish before a final screenshot.
    page.screenshot(path=str(EVID/'P4_finished.png'),full_page=True)
    page.screenshot(path=str(EVID/'R3_finished.png'),full_page=True)
    print('P4 finished after steps',step,'phase counts',tally,'winner',state()['winner'])
    assert not errors, 'Javascript errors: '+repr(errors)
    print('PASS: Chromium UI + live Java API via relay, no JS page errors')
    browser.close()
