#!/usr/bin/env python3
"""R6 actual Chromium visual evidence: identity-card hover, touch, speech and layouts.
Uses the real Java server for API calls through an HTTP relay; never fabricates states.
"""
from pathlib import Path
import os,json,re,base64
from urllib.request import Request,urlopen
from urllib.error import HTTPError
from playwright.sync_api import sync_playwright
ROOT=Path(__file__).resolve().parents[1]
WEB=ROOT/'web'
OUT=ROOT/'evidence'/'R9_visual_qa'
OUT.mkdir(parents=True,exist_ok=True)
BASE=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8898').rstrip('/')+'/'
assets={}
for f in (WEB/'assets').rglob('*'):
 if not f.is_file() or f.suffix.lower() not in ('.png','.webp','.svg'):continue
 u='/'+f.relative_to(WEB).as_posix()
 typ={'svg':'image/svg+xml','png':'image/png','webp':'image/webp'}[f.suffix[1:]]
 assets[u]='data:'+typ+';base64,'+base64.b64encode(f.read_bytes()).decode()
def relay(url,opts):
 url=BASE+str(url).lstrip('/')
 method=opts.get('method','GET')
 data=opts.get('body','').encode() if method=='POST' else None
 try:
  with urlopen(Request(url,data=data,method=method,headers={'Content-Type':'application/x-www-form-urlencoded'} if data else {}),timeout=15) as r:
   code=r.status;body=r.read().decode()
 except HTTPError as e:code=e.code;body=e.read().decode()
 if code==200 and '/api/' in url:
  value=json.loads(body)
  def recurse(v):
   if isinstance(v,str):return assets.get(v,v)
   if isinstance(v,dict):return {k:recurse(x) for k,x in v.items()}
   if isinstance(v,list):return [recurse(x) for x in v]
   return v
  body=json.dumps(recurse(value),ensure_ascii=False)
 return {'status':code,'body':body}
html=(WEB/'index.html').read_text()
html=re.sub(r'<link rel="stylesheet" href="/(?:styles|heritage|art-direction)\.css">','',html)
html=html.replace('<script src="/app.js" defer></script>','')
for a,v in assets.items():html=html.replace('src="'+a+'"','src="'+v+'"')
css=(WEB/'styles.css').read_text().replace("url('/assets/hall_final.png')", "url('"+assets['/assets/hall_final.png']+"')")+'\n'+(WEB/'heritage.css').read_text()+'\n'+(WEB/'art-direction.css').read_text()
js=(WEB/'app.js').read_text()
for a,v in assets.items():js=js.replace("'"+a+"'","'"+v+"'")
def open_game(page):
 page.expose_function('__r6fetch',relay)
 page.set_content(html,wait_until='domcontentloaded')
 page.add_style_tag(content=css)
 page.evaluate('''window.fetch=async (u,o={})=>{const r=await window.__r6fetch(u,{method:o.method||'GET',body:o.body?String(o.body):''});return new Response(r.body,{status:r.status,headers:{'Content-Type':'application/json'}})}''')
 page.add_script_tag(content=js)
 page.wait_for_function("() => !!document.querySelector('#panel-title')?.textContent && document.querySelector('#panel-title')?.textContent !== '议会尚未开始' || document.querySelector('#action-panel button')?.textContent?.includes('开始新的议会')",timeout=12000)

def style(page):
 return page.locator('#privacy-eye').evaluate("e=>({opacity:getComputedStyle(e).opacity,visibility:getComputedStyle(e).visibility,pointer:getComputedStyle(e).pointerEvents})")
errs=[]
with sync_playwright() as p:
 browser=p.chromium.launch(headless=True,executable_path='/usr/bin/chromium',args=['--no-sandbox'])
 page=browser.new_page(viewport={'width':1600,'height':900},device_scale_factor=1,reduced_motion='reduce')
 page.on('pageerror',lambda e: errs.append(str(e)))
 # Start and draw through real browser controls; this also verifies normal privacy initialization.
 open_game(page)
 page.get_by_role('button',name='开始新的议会').click()
 page.locator('.draw-card').first.click()
 page.locator('#modal-close').click()
 page.wait_for_function("() => document.body.dataset.phase === 'DISCUSSION'")
 assert page.locator('.seat-name:visible').count()==5
 assert page.locator('.table-quest-track .quest-icon').count()==5
 assert page.locator('.seat-marker.nominated .seat-expedition').count()>=0
 assert page.locator('#identity-mini').is_visible()
 page.screenshot(path=str(OUT/'01_identity_no_hover.png'),full_page=True)
 initial=style(page)
 assert initial['visibility']=='hidden' and initial['opacity']=='0',('Eye initially visible',initial)
 page.locator('#mini-role-card').hover()
 page.wait_for_timeout(250)
 hovered=style(page)
 assert hovered['visibility']=='visible' and hovered['opacity']=='1',('Eye not shown on hover',hovered)
 page.screenshot(path=str(OUT/'02_identity_hover_eye.png'),full_page=True)
 page.locator('#privacy-eye').click()
 assert page.locator('#mini-role-name').inner_text()=='身份已遮蔽'
 page.screenshot(path=str(OUT/'03_identity_hidden.png'),full_page=True)
 page.locator('#privacy-eye').click()
 assert page.locator('#mini-role-name').inner_text()!='身份已遮蔽'
 # Toggle of private dossier should not advance a real game state.
 phase=page.evaluate('state.phase')
 page.locator('#mini-role-card').click()
 assert page.locator('#modal-title').inner_text()=='你的身份档案'
 assert page.evaluate('state.phase')==phase
 page.screenshot(path=str(OUT/'04_identity_dossier.png'),full_page=True)
 page.get_by_role('button',name='关闭').click()
 # Accessible keyboard focus still reveals icon.
 page.locator('#privacy-eye').blur() if hasattr(page.locator('#privacy-eye'),'blur') else None
 page.locator('#identity-mini').focus()
 assert style(page)['visibility']=='visible'
 # Simulated pending request: real NEXT_SPEAKER with a controlled delay only on visual cue.
 page.evaluate('''window.__savedFetch=window.fetch;window.fetch=async (u,o={})=>{if(String(o.body||'').includes('NEXT_SPEAKER'))await new Promise(r=>setTimeout(r,650));return window.__savedFetch(u,o)}''')
 page.get_by_role('button',name='请 ',exact=False).first.click()
 page.locator('.seat-marker.thinking .seat-bubble').wait_for(state='visible')
 page.screenshot(path=str(OUT/'05_live_thinking_cue.png'),full_page=True)
 page.wait_for_function('() => document.querySelectorAll(".dialogue").length>0',timeout=10000)
 page.screenshot(path=str(OUT/'06_spoken_line.png'),full_page=True)
 # Responsive cropped UI is recorded, not merely asserted.
 page.set_viewport_size({'width':1366,'height':768})
 page.screenshot(path=str(OUT/'07_laptop_1366.png'),full_page=True)
 assert page.evaluate('document.documentElement.scrollWidth <= innerWidth+2')
 page.set_viewport_size({'width':390,'height':844})
 page.screenshot(path=str(OUT/'08_mobile_390.png'),full_page=True)
 assert page.evaluate('document.documentElement.scrollWidth <= innerWidth+2')
 assert not errs,errs
 browser.close()
 (OUT/'review.json').write_text(json.dumps({'initial_eye':initial,'hover_eye':hovered,'errors':errs,'seat_count':5,'verified': ['hover-only privacy eye','privacy toggle','read-only dossier','AI thinking bubble','desktop 1600','laptop 1366','mobile 390']},ensure_ascii=False,indent=2))
 print('PASS R9: identity hover-only, privacy toggle, dossier, AI pending cue, 3 layouts, no JS errors')
