from pathlib import Path
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import numpy as np, math
ROOT=Path(__file__).resolve().parents[1]/'web'/'assets'
DEST=ROOT/'cardcraft';DEST.mkdir(exist_ok=True)
fontser='/usr/share/fonts/opentype/noto/NotoSerifCJK-Regular.ttc'
fontlatin='/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf'
fonttitle=ImageFont.truetype(fontser,48)
fontsubtitle=ImageFont.truetype(fontlatin,24)
W,H=640,880
rng=np.random.default_rng(20261106)
y,x=np.ogrid[:H,:W]

def parchment(seed=0):
  rr=np.random.default_rng(100+seed)
  lo=rr.normal(0,6,(110,80)).astype('float32')
  coarse=np.array(Image.fromarray(np.uint8(np.clip(lo+128,0,255))).resize((W,H),Image.Resampling.BICUBIC),dtype=float)-128
  fine=rr.normal(0,2,(H,W))
  border=np.minimum.reduce([np.broadcast_to(x,(H,W)),np.broadcast_to(W-1-x,(H,W)),np.broadcast_to(y,(H,W)),np.broadcast_to(H-1-y,(H,W))])
  stain=np.exp(-border/55)*27
  tone=coarse*.50+fine-stain
  a=np.zeros((H,W,3),dtype=np.uint8)
  for c,b in enumerate((202,184,151)):a[:,:,c]=np.uint8(np.clip(b+tone,0,255))
  im=Image.fromarray(a).convert('RGBA');return im

def gold_lines(draw):
  for i,color in [(14,(82,51,27,245)),(17,(143,99,51,255)),(21,(230,193,121,220)),(26,(103,69,33,180)),(36,(127,91,46,135))]:
    draw.rounded_rectangle((i,i,W-i,H-i),radius=24,outline=color,width=2)
  for sx in (1,-1):
    for sy in (1,-1):
      cx=55 if sx==1 else W-55;cy=55 if sy==1 else H-55
      for k in (0,15,30):
        dx=sx*(18+k*.6);dy=sy*(18+k*.6)
        draw.arc((cx-46-k/2,cy-46-k/2,cx+46+k/2,cy+46+k/2),0,360,fill=(118,78,39,125),width=2)
      draw.polygon([(cx,cy-26),(cx+11,cy),(cx,cy+26),(cx-11,cy)],outline=(109,78,43),fill=(187,142,75,100))

def centered_text(draw,txt,y,font,fill):
  bb=draw.textbbox((0,0),txt,font=font);draw.text(((W-bb[2]+bb[0])/2,y),txt,font=font,fill=fill,stroke_width=0)

def card_face(name,en,icon_path,seed=0,sub=''):
  im=parchment(seed);d=ImageDraw.Draw(im,'RGBA');gold_lines(d)
  # Light printed heraldic embossing; stronger on cream stock
  d.ellipse((110,170,530,590),outline=(100,78,48,70),width=4)
  d.ellipse((123,183,517,577),outline=(236,212,155,130),width=2)
  for k in range(12):
    angle=k*math.pi/6
    cx,cy=320+230*math.cos(angle),382+230*math.sin(angle)
    d.ellipse((cx-2,cy-2,cx+2,cy+2),fill=(114,83,44,115))
  centered_text(d,name,85,fonttitle,(66,45,29,255))
  icon=Image.open(icon_path).convert('RGBA');icon.thumbnail((362,380),Image.Resampling.LANCZOS)
  shadow=Image.new('RGBA',im.size,(0,0,0,0));shadow.paste(Image.new('RGBA',icon.size,(34,25,14,115)),((W-icon.width)//2+7,340-icon.height//2+13),icon.getchannel('A'));shadow=shadow.filter(ImageFilter.GaussianBlur(16));im=Image.alpha_composite(im,shadow)
  im.alpha_composite(icon,((W-icon.width)//2,340-icon.height//2))
  d=ImageDraw.Draw(im,'RGBA')
  for j in (650,664): d.line((95,j,545,j),fill=(139,103,59,130),width=2)
  centered_text(d,en,700,fontsubtitle,(95,68,38,220))
  centered_text(d,sub,760,ImageFont.truetype(fontser,25),(99,76,54,245))
  return im.convert('RGB')

c=ROOT/'avalon-tokens'
roles=[('vote-approve','赞成','APPROVE','vote-approve-moon.webp','白月 · 公投'),('vote-reject','反对','REJECT','vote-reject-moon.webp','黑月 · 公投'),('quest-success','任务成功','SUCCESS','quest-success-grail.webp','金圣杯 · 远征'),('quest-fail','任务失败','FAIL','quest-fail-grail.webp','黑圣杯 · 远征')]
for i,(name,ch,en,src,sub) in enumerate(roles):
  im=card_face(ch,en,c/src,i,sub)
  p=DEST/(name+'.webp');im.save(p,'WEBP',quality=94,method=6);print(p)

# The role BACK has NO CHALICE, NO BOOK, NO SWORD or bookmark.
# Six meeting places around a roundtable, encircling an Arthurian eight-point heraldic rose.
rr=np.random.default_rng(42)
radial=np.sqrt((np.broadcast_to(x,(H,W))-W/2)**2/(W/2)**2+(np.broadcast_to(y,(H,W))-H/2)**2/(H/2)**2)
noise=rr.normal(0,4,(H,W))
imarr=np.zeros((H,W,3),dtype=np.uint8)
for j,b in enumerate((31,26,25)):
 imarr[:,:,j]=np.uint8(np.clip(b+12*(1-radial)+noise,0,255))
im=Image.fromarray(imarr).convert('RGBA')
d=ImageDraw.Draw(im,'RGBA');gold_lines(d)
center=(320,426)
for radius,color,w in [(226,(98,65,37,180),3),(214,(202,155,89,240),3),(203,(110,74,39,160),2),(169,(183,132,61,190),3),(151,(114,79,43,140),2)]:
 d.ellipse((center[0]-radius,center[1]-radius,center[0]+radius,center[1]+radius),outline=color,width=w)
for n in range(12):
 t=n*math.pi/6-math.pi/2
 # Little radiating notches and candlelit geometry
 p1=(center[0]+181*math.cos(t),center[1]+181*math.sin(t))
 p2=(center[0]+205*math.cos(t),center[1]+205*math.sin(t))
 d.line((p1,p2),fill=(200,159,94,190),width=4)
for n in range(6):
 t=n*math.tau/6-math.pi/2
 cx=center[0]+188*math.cos(t);cy=center[1]+188*math.sin(t)
 d.ellipse((cx-12,cy-12,cx+12,cy+12),fill=(30,25,20,240),outline=(211,163,94,250),width=3)
 # star needle toward center
 r1=114;r2=24
 pts=[]
 for rradius,angle in [(r1,t-.12),(r1+18,t),(r1,t+.12),(r2,t)]:
  pts.append((center[0]+rradius*math.cos(angle),center[1]+rradius*math.sin(angle)))
 d.polygon(pts,fill=(118,81,44,100),outline=(223,178,107,160))
# Centered six-sided table medallion
n=8
p=[]
for j in range(n):
 t=j*math.tau/n-math.pi/2
 p.append((320+68*math.cos(t),426+68*math.sin(t)))
d.polygon(p,fill=(33,25,19,245),outline=(222,180,114,255),width=5)
# abstract crest: rose diamond, not book or cup
d.polygon([(320,379),(344,423),(320,469),(296,423)],fill=(197,149,75,240),outline=(246,205,121,255),width=3)
d.ellipse((313,416,327,430),fill=(80,23,25,255),outline=(255,213,132,255),width=2)
centered_text(d,'THE ROUND TABLE',100,ImageFont.truetype(fontlatin,25),(193,143,78,230))
centered_text(d,'CAMELOT',713,ImageFont.truetype(fontlatin,29),(222,177,108,230))
back=DEST/'role-card-back.webp';im.convert('RGB').save(back,'WEBP',quality=95,method=6)
print(back)
# Contact sheet useful for A/B review
old=[c/'card-vote-approve.webp',c/'card-vote-reject.webp',c/'card-quest-success.webp',c/'card-quest-fail.webp']
new=[DEST/(x+'.webp') for x,_,__,___,____ in roles]
before=Image.open(ROOT/'role-cards/card-back-crest.webp')
old.insert(0,ROOT/'role-cards/card-back-crest.webp');new.insert(0,back)
comparison=Image.new('RGB',(5*225,2*340),(20,15,12));cd=ImageDraw.Draw(comparison)
for i in range(5):
 for row,src in enumerate((old[i],new[i])):
  tile=Image.open(src).convert('RGBA');tile.thumbnail((202,296));xx=i*225+(225-tile.width)//2;yy=row*340+(310-tile.height)//2;comparison.paste(tile,(xx,yy),tile)
  cd.text((i*225+12,row*340+316),'R7 original' if row==0 else 'R8 candidate',fill=(221,193,148))
comparison.save(ROOT.parent.parent/'R8_old_new_cards_comparison.jpg',quality=93)
