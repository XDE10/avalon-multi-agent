#!/usr/bin/env python3
"""Real Chromium asset/use screenshots. Page JS -> HTTP relay -> live Java server."""
import base64,json,re,os
from pathlib import Path
from urllib.request import urlopen,Request
from urllib.error import HTTPError
from playwright.sync_api import sync_playwright
ROOT=Path(__file__).resolve().parents[1]
WEB=ROOT/'web';E=ROOT/'evidence'/'R10';E.mkdir(parents=True,exist_ok=True)
URL=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8895/').rstrip('/')+'/'
errors=[]
def state():
 with urlopen(URL+'api/state',timeout=10) as r:return json.load(r)
def uri(f):
 p=WEB/f.lstrip('/');data=p.read_bytes();mime={'png':'image/png','webp':'image/webp','svg':'image/svg+xml'}[p.suffix[1:]]
 return 'data:'+mime+';base64,'+base64.b64encode(data).decode()
assets={}
for f in (WEB/'assets').rglob('*'):
 if f.is_file() and f.suffix.lower() in ['.png','.webp','.svg']:
  assets['/'+f.relative_to(WEB).as_posix()]=uri(f.relative_to(WEB).as_posix())

def relay(url,options):
 u=str(url).lstrip('/');method=options.get('method','GET').upper();data=(options.get('body') or '').encode() if method=='POST' else None
 try:
  with urlopen(Request(URL+u,data=data,method=method,headers={'Content-Type':'application/x-www-form-urlencoded'} if data else {}),timeout=18) as r: body=r.read().decode();code=r.status
 except HTTPError as err:body=err.read().decode();code=err.code
 if code==200 and u.startswith('api/'):
  obj=json.loads(body)
  def substitute(o):
   if isinstance(o,str):return assets.get(o,o)
   if isinstance(o,list):return [substitute(v) for v in o]
   if isinstance(o,dict):return {k:substitute(v) for k,v in o.items()}
   return o
  body=json.dumps(substitute(obj),ensure_ascii=False)
 return {'status':code,'body':body}
html=(WEB/'index.html').read_text()
html=re.sub(r'<link rel="stylesheet" href="/(?:styles|heritage|art-direction|user-art).css">','',html)
html=html.replace('<script src="/app.js" defer></script>','')
for key,u in assets.items():html=html.replace('src="'+key+'"','src="'+u+'"')
styles=[]
for cssfile in ['styles.css','heritage.css','art-direction.css','user-art.css']:
 css=(WEB/cssfile).read_text()
 for key,u in assets.items():css=css.replace(key,u)
 styles.append(css)
js=(WEB/'app.js').read_text()
for key,u in assets.items():js=js.replace("'"+key+"'","'"+u+"'")
with sync_playwright() as p:
 b=p.chromium.launch(executable_path='/usr/bin/chromium',headless=True,args=['--no-sandbox'])
 page=b.new_page(viewport={'width':1600,'height':900},device_scale_factor=1)
 page.on('pageerror',lambda err:errors.append(str(err)))
 page.expose_function('__proxyFetch',relay)
 page.set_content(html,wait_until='domcontentloaded')
 for css in styles:page.add_style_tag(content=css)
 page.evaluate('''window.fetch = async function(url,options={}){const r=await window.__proxyFetch(url,{method:options.method||'GET',body:options.body?String(options.body):''});return new Response(r.body,{status:r.status,headers:{'Content-Type':'application/json'}})}''')
 page.add_script_tag(content=js)
 page.wait_for_function("() => document.querySelector('#phase-name').textContent==='准备入席'",timeout=12000)
 def shot(name):
  page.screenshot(path=str(E/name),full_page=True,animations='disabled');print('screenshot',name,flush=True)
 def src_name(selector):return page.locator(selector).first.get_attribute('src') or ''
 assert src_name('#rules-open img')==assets['/assets/user-art/royal-cover.png'],'Uploaded royal cover not mounted'
 shot('01_lobby_uploaded_book.png')
 page.get_by_role('button',name='皇家典籍：规则').click()
 page.wait_for_function("() => !!document.querySelector('.royal-art-book')")
 assert src_name('.royal-art-page')==assets['/assets/user-art/royal-open-intro.png']
 shot('02_royal_book_uploaded_intro.png')
 page.get_by_role('button',name='下一页').click()
 assert src_name('.royal-art-page')==assets['/assets/user-art/royal-open-rules.png']
 shot('03_royal_book_uploaded_rules.png')
 page.locator('.royal-art-transcript summary').click()
 assert page.locator('.royal-art-rule').count()==7
 shot('04_book_accurate_rules.png')
 page.locator('#modal-close').click()
 page.get_by_role('button',name='开始新的议会').click()
 page.wait_for_function('() => document.querySelectorAll(".draw-card").length === 6',timeout=12000)
 assert all(s==assets['/assets/user-art/identity-back-tree.png'] for s in page.locator('.draw-card img').evaluate_all('(xs)=>xs.map(x=>x.src)'))
 shot('05_draw_uploaded_back.png')
 page.locator('.draw-card').first.click()
 page.wait_for_function("() => document.querySelector('#modal-title').textContent==='你的身份已经揭晓'",timeout=12000)
 shot('06_private_identity.png')
 page.locator('#modal-close').click()
 page.wait_for_function("() => document.body.dataset.phase==='DISCUSSION'",timeout=14000)
 shot('07_table_discussion.png')
 saw_vote=False;saw_quest=False;saw_reveal=False
 for step in range(180):
  s=state();phase=s['phase']
  if phase=='FINISHED':break
  if phase=='DISCUSSION':
   if s['speakingRemaining']>0:
    page.get_by_role('button',name='跳过余下讨论').click();page.wait_for_timeout(180);s=state()
   if s['leader']==1:
    # Use the actual clickable seat/selection UI, not direct state edits.
    page.locator('.seat-pick-fallback summary').click()
    for i in range(s['teamSize']):page.locator('.team-picks .team-pick').nth(i).click()
    page.get_by_role('button',name='确认本轮任务队伍').click();page.wait_for_timeout(250)
   page.get_by_role('button',name='进入公投').click()
  elif phase=='VOTE':
   assert page.get_by_role('button',name='赞成').count()==1
   if not saw_vote:
    saw_vote=True;shot('08_vote_selection.png')
   page.get_by_role('button',name='赞成').click();page.get_by_role('button',name='确认投票').click()
  elif phase=='VOTE_REVEAL':
   if not saw_reveal:
    saw_reveal=True
    assert src_name('.seat-vote-token') in [assets['/assets/user-art/moon-approve.png'],assets['/assets/user-art/moon-reject.png']]
    shot('09_public_vote_uploaded_moons.png')
   page.get_by_role('button',name='继续',exact=True).click()
  elif phase=='QUEST':
   if not saw_quest:
    saw_quest=True
    assert src_name('.quest-select .physical-card img')==assets['/assets/user-art/grail-success.png']
    shot('10_quest_uploaded_grails.png')
   page.get_by_role('button',name='成功').click();page.get_by_role('button',name='献上圣杯').click()
  elif phase=='QUEST_REVEAL':
   shot('11_quest_reveal.png') if not (E/'11_quest_reveal.png').exists() else None
   page.get_by_role('button',name='进入下一阶段').click()
  elif phase=='ASSASSINATE':
   if s['selfRole']=='ASSASSIN':
    page.locator('.assassin-picks .team-pick').first.click()
    page.get_by_role('button',name='确认刺杀',exact=False).click()
   else:page.get_by_role('button',name='揭晓最终命运').click()
  else:raise AssertionError('unexpected '+phase)
  page.wait_for_timeout(150)
  if saw_vote and saw_quest and saw_reveal:break
 print('visited:',{'vote':saw_vote,'quest':saw_quest,'reveal':saw_reveal},flush=True)
 assert saw_vote and saw_reveal and saw_quest,'Missing critical screenshot stage'
 page.set_viewport_size({'width':390,'height':844})
 page.wait_for_timeout(200);shot('12_mobile_with_uploaded_art.png')
 assert page.evaluate('document.documentElement.scrollWidth <= innerWidth+2'),'Mobile horizontal overflow'
 assert not errors, errors
 print('PASS: uploaded assets really used by Chromium; frontend interactions; zero page errors',flush=True)
 b.close()
