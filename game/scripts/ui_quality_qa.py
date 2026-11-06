#!/usr/bin/env python3
"""Screenshots and assertions for real Chromium UI; relays HTTP to real Java server."""
from pathlib import Path
import base64,json,os,re,time
from urllib.request import urlopen,Request
from urllib.error import HTTPError
from playwright.sync_api import sync_playwright

ROOT=Path(__file__).resolve().parents[1]
WEB=ROOT/'web'
EV=ROOT/'evidence'/'R5_visual_qa'
EV.mkdir(parents=True,exist_ok=True)
BASE=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8876').rstrip('/')+'/'
assets={}
for f in (WEB/'assets').rglob('*'):
 if f.is_file() and f.suffix.lower() in ('.png','.webp','.svg'):
  rel='/'+f.relative_to(WEB).as_posix()
  typ='image/'+('svg+xml' if f.suffix.lower()=='.svg' else 'webp' if f.suffix.lower()=='.webp' else 'png')
  assets[rel]='data:'+typ+';base64,'+base64.b64encode(f.read_bytes()).decode('ascii')

def relay(url,options):
 u=str(url).lstrip('/')
 method=options.get('method','GET').upper()
 data=options.get('body','').encode() if method=='POST' else None
 try:
  req=Request(BASE+u,method=method,data=data,headers={'Content-Type':'application/x-www-form-urlencoded'} if data else {})
  with urlopen(req,timeout=15) as res:
   body=res.read().decode();status=res.status
 except HTTPError as e:
  body=e.read().decode();status=e.code
 if status==200 and u.startswith('api/'):
  obj=json.loads(body)
  def rec(x):
   if isinstance(x,str):return assets.get(x,x)
   if isinstance(x,list):return [rec(i) for i in x]
   if isinstance(x,dict):return {k:rec(v) for k,v in x.items()}
   return x
  body=json.dumps(rec(obj),ensure_ascii=False)
 return {'status':status,'body':body}

def request(action):
 data='action='+action
 with urlopen(Request(BASE+'api/action',method='POST',data=data.encode(),headers={'Content-Type':'application/x-www-form-urlencoded'}),timeout=10) as r:return json.load(r)

errors=[]
html=(WEB/'index.html').read_text()
html=re.sub(r'<link rel="stylesheet" href="/(?:styles|heritage)\.css">','',html)
html=re.sub(r'<script src="/app\.js" defer></script>','',html)
for url,source in assets.items():html=html.replace('src="'+url+'"','src="'+source+'"')
css=(WEB/'styles.css').read_text().replace("url('/assets/hall_final.png')","url('"+assets['/assets/hall_final.png']+"')")+(WEB/'heritage.css').read_text()
js=(WEB/'app.js').read_text()
for url,source in assets.items():js=js.replace("'"+url+"'","'"+source+"'")
with sync_playwright() as p:
 b=p.chromium.launch(executable_path='/usr/bin/chromium',headless=True,args=['--no-sandbox'])
 page=b.new_page(viewport={'width':1600,'height':900},device_scale_factor=1, reduced_motion='reduce')
 page.on('pageerror',lambda e:errors.append(str(e)))
 page.expose_function('__relay',relay)
 page.set_content(html,wait_until='domcontentloaded')
 page.add_style_tag(content=css)
 # Artificial delay ONLY for the UI QA of a visible pending state; real backend unchanged.
 page.evaluate('''window.fetch=async function(url,options={}){
   const opts={method:options.method||'GET',body:options.body?String(options.body):''};
   if(opts.body.includes('NEXT_SPEAKER'))await new Promise(r=>setTimeout(r,800));
   const obj=await window.__relay(url,opts);
   return new Response(obj.body,{status:obj.status,headers:{'Content-Type':'application/json'}});
 };''')
 page.add_script_tag(content=js)
 page.wait_for_function("() => document.querySelector('#panel-title')?.textContent === '议会尚未开始'")
 def image(name):page.screenshot(path=str(EV/name),full_page=True)
 def audit(label):
  return page.evaluate('''(label)=>{
    const all=[...document.querySelectorAll('.seat-marker')];
    const rec=el=>{const b=el.getBoundingClientRect();return [b.x,b.y,b.width,b.height];};
    const roots=[document.documentElement,document.body];
    return {label,viewport:[innerWidth,innerHeight],scrollWidth:document.documentElement.scrollWidth,
      overflow:roots.some(el=>el.scrollWidth>innerWidth+2),seatNames:all.map(el=>({name:el.querySelector('.seat-name')?.textContent,display:getComputedStyle(el.querySelector('.seat-name')).display,box:rec(el)})),
      action:rec(document.querySelector('#action-panel')),stage:rec(document.querySelector('.stage'))};
  }''',label)
 reports=[]
 # Fresh start regardless of prior QA state.
 request('RESTART')
 page.reload() if False else None
 page.evaluate('reload()')
 page.wait_for_function("() => document.querySelector('#phase-name')?.textContent === '命运抽牌'")
 image('01_cards_back.png')
 page.locator('.draw-card').nth(0).click()
 page.wait_for_function("() => document.querySelector('#modal-title')?.textContent === '你的身份已经揭晓'")
 assert page.locator('.role-reveal img').count()>=1
 image('02_identity_black_gold.png')
 page.get_by_role('button',name='我已了解身份，开始议事').click()
 page.wait_for_function("() => document.body.dataset.phase === 'DISCUSSION'")
 reports.append(audit('desktop_1600x900'))
 assert len(page.locator('.seat-name:visible').all_text_contents())==5,'All five names must remain visible.'
 assert all(x['display']!='none' for x in reports[-1]['seatNames'])
 image('03_five_names_discussion.png')
 # Verify actor thinking UI before the mock-latency action is complete.
 btn=page.get_by_role('button',name='请 ',exact=False).first
 btn.click()
 page.locator('.seat-marker.thinking .seat-bubble').wait_for(state='visible',timeout=7000)
 image('04_ai_thinking_bubble.png')
 assert page.locator('.seat-marker.thinking').count()==1
 page.wait_for_function("() => document.querySelector('#dialogue-list .dialogue')")
 image('05_ai_spoke.png')
 # Human speech form must retain its draft while unrelated renders occur.
 page.locator('.speak-fold summary').click()
 page.locator('.speak-form input').fill('我先记住这支队伍，等下一位说完再判断。')
 draft=page.locator('.speak-form input').input_value()
 page.evaluate('render()')
 assert page.locator('.speak-form input').input_value()==draft,'Typed draft was discarded on re-render.'
 # Desktop and laptop sizes; don't assume a player has a wide monitor.
 for w,h in [(1920,1080),(1366,768),(1280,720),(1024,768),(390,844),(375,667)]:
  page.set_viewport_size({'width':w,'height':h})
  page.wait_for_timeout(120)
  t=audit(f'{w}x{h}')
  reports.append(t)
  assert not t['overflow'],f'Overflow at {w}x{h}: {t["scrollWidth"]}'
  assert len(t['seatNames'])==5 and all(n['display']!='none' for n in t['seatNames']),f'Missing name at {w}x{h}'
  image(f'06_responsive_{w}x{h}.png')
 # Basic modality + asset path checks.
 page.set_viewport_size({'width':1600,'height':900})
 page.get_by_role('button',name='阅读',exact=True).click()
 assert page.locator('.dialogue-panel').evaluate('(e)=>e.classList.contains("expanded")')
 image('07_record_reading.png')
 page.keyboard.press('Escape')
 page.get_by_role('button',name='皇家典籍：规则').click()
 assert page.locator('#overlay').evaluate('(el)=>!el.hidden')
 image('08_rules.png')
 page.get_by_role('button',name='关闭').click()
 # Reduced motion should suppress moving dots and light flicker, while fully readable.
 assert page.locator('.candle-glow').first.evaluate('(e)=>getComputedStyle(e).animationName')=='none'
 assert not errors,errors
 (EV/'layout_qa.json').write_text(json.dumps({'viewport_audits':reports,'console_errors':errors,'checks':{'thinking_bubble':True,'speech_draft':True,'five_names':True,'rules_modal':True,'reduced_motion':True}},ensure_ascii=False,indent=2))
 print('PASS R5 visual QA: seven viewports, thinking cue, speech draft, five names, rules and accessible reduced motion')
 b.close()
