#!/usr/bin/env python3
"""Drive real Java states to ASSASSINATE without seeing secrets, then screenshot Chromium."""
import os,json,urllib.request,base64,re
from pathlib import Path
from playwright.sync_api import sync_playwright
ROOT=Path(__file__).resolve().parents[1]; WEB=ROOT/'web'; E=ROOT/'evidence'/'R8'; E.mkdir(parents=True,exist_ok=True)
BASE=os.environ.get('AVALON_TEST_URL','http://127.0.0.1:8876').rstrip('/')+'/'

def req(path,params=None):
 d=urllib.parse.urlencode(params).encode() if params is not None else None
 r=urllib.request.Request(BASE+path, data=d,method='POST' if d else 'GET',headers={'Content-Type':'application/x-www-form-urlencoded'} if d else {})
 with urllib.request.urlopen(r,timeout=20) as f: return json.loads(f.read())
import urllib.parse

def action(act,**kwargs):
 obj=req('api/action',{'action':act,**kwargs}); assert obj['ok'],(act,kwargs,obj.get('error'));return obj['state']

found=False
for trial in range(35):
 s=action('RESTART')
 s=action('DRAW',slot=str(trial%6));s=action('CONTINUE')
 for step in range(220):
  ph=s['phase']
  if ph=='ASSASSINATE':found=True;break
  if ph=='FINISHED':break
  if ph=='DISCUSSION':
   if s['leader']==1:s=action('PROPOSE',team=','.join(str(i) for i in range(1,s['teamSize']+1)))
   if s['speakingRemaining']:s=action('SKIP_DISCUSSION')
   s=action('OPEN_VOTE')
  elif ph=='VOTE':s=action('VOTE',approve='true')
  elif ph=='VOTE_REVEAL':s=action('CONTINUE')
  elif ph=='QUEST':s=action('MISSION',fail='false')
  elif ph=='QUEST_REVEAL':s=action('CONTINUE')
  else:raise ValueError(ph)
 if found:break
assert found,'Could not reach assassination phase after 35 full attempts'
print('Reached ASSASSINATE from real Java API in trial',trial+1,'role',s['selfRole'])
assets={}
for f in (WEB/'assets').rglob('*'):
 if f.is_file() and f.suffix.lower() in ('.png','.webp','.svg'):
  rel='/'+f.relative_to(WEB).as_posix(); mime='svg+xml' if f.suffix.lower()=='.svg' else f.suffix[1:]
  assets[rel]='data:image/'+mime+';base64,'+base64.b64encode(f.read_bytes()).decode()
html=(WEB/'index.html').read_text()
html=re.sub(r'<link rel="stylesheet" href="/(?:styles|heritage)\.css">','',html)
html=re.sub(r'<script src="/app\.js" defer></script>','',html)
for k,v in assets.items():html=html.replace('src="'+k+'"','src="'+v+'"')
css=(WEB/'styles.css').read_text().replace("url('/assets/hall_final.png')","url('"+assets['/assets/hall_final.png']+"')")+(WEB/'heritage.css').read_text()
js=(WEB/'app.js').read_text()
for k,v in assets.items():js=js.replace("'"+k+"'","'"+v+"'")
def relay(url,opts):
 u=str(url).lstrip('/');body=opts.get('body','')
 method=opts.get('method','GET').upper()
 data=body.encode() if method=='POST' else None
 with urllib.request.urlopen(urllib.request.Request(BASE+u,data=data,method=method,headers={'Content-Type':'application/x-www-form-urlencoded'} if data else {}),timeout=20) as r:obj=json.loads(r.read())
 def reb(v):
  if isinstance(v,str):return assets.get(v,v)
  if isinstance(v,list):return [reb(x) for x in v]
  if isinstance(v,dict):return {k:reb(x) for k,x in v.items()}
  return v
 return json.dumps(reb(obj),ensure_ascii=False)
with sync_playwright() as p:
 b=p.chromium.launch(executable_path='/usr/bin/chromium',headless=True,args=['--no-sandbox'])
 page=b.new_page(viewport={'width':1600,'height':900})
 errors=[];page.on('pageerror',lambda x:errors.append(str(x)))
 page.expose_function('__relay',relay);page.set_content(html)
 page.add_style_tag(content=css)
 page.evaluate('''window.fetch = async function(url,options={}) {
  const body=await window.__relay(url,{method:options.method||'GET',body:options.body?String(options.body):''});
  return new Response(body,{status:200,headers:{'Content-Type':'application/json'}});
};void 0;''')
 page.add_script_tag(content=js)
 page.wait_for_function('() => document.body.dataset.phase === "ASSASSINATE"')
 page.screenshot(path=str(E/'R3_assassinate.png'),full_page=True)
 assert not errors,errors
 print('PASS assassination state real Chromium screenshot')
 b.close()
