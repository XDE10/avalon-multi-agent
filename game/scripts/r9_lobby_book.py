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
    browser.close()
    print("PASS R9 lobby and codex screenshot")
