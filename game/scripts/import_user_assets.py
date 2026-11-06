"""Import the five exact user-provided images into the playable Avalon web project.
Only crop/mask existing pixels. No generative redraw or synthesized ornamentation.
"""
from PIL import Image, ImageDraw, ImageFilter, ImageOps
from pathlib import Path
import shutil, json
ROOT=Path(__file__).resolve().parents[1]/'web/assets/user-art/originals'
DEST=ROOT.parent
SOURCES=ROOT
DEST.mkdir(parents=True,exist_ok=True);SOURCES.mkdir(exist_ok=True)
files={
 'identity_back':'09ebdca1-87c4-426c-bc34-72aae1e5308d.png',
 'grail_pair':'a4e4c017-e96b-4045-86de-a8a7b136accc.png',
 'moon_votes':'5a37188f-b9f4-48a1-a722-f8464acf23d8.png',
 'team_sample':'8890e938-52e9-4fe0-af42-4215bf6e0eac.png',
 'royal_atlas':'b7ff5952-5f76-48f9-9586-85a6376ce036.png',
}
for key,f in files.items():assert (SOURCES/f).is_file(),f'Missing original: {f}'

def save(im,n):
 im.save(DEST/n,optimize=True)
 print(n, im.size, im.mode)

# Black borders are the supplied visual, we crop off only the explanation label.
identity=Image.open(ROOT/files['identity_back']).convert('RGBA')
save(identity.crop((2,1,114,162)),'identity-back-tree.png')

# This actual card image is inside a screenshot; mask the empty black outside the rounded cards.
pair=Image.open(ROOT/files['grail_pair']).convert('RGBA')
for name,box in [('grail-success',(10,2,81,124)),('grail-fail',(85,2,157,124))]:
 card=pair.crop(box)
 # alpha only outside rounded rectangle. Preserve real card artwork, including its worn borders.
 w,h=card.size
 mask=Image.new('L',(w,h),0)
 d=ImageDraw.Draw(mask)
 d.rounded_rectangle((0,0,w-1,h-1),radius=7,fill=255)
 mask=mask.filter(ImageFilter.GaussianBlur(.65))
 card.putalpha(mask)
 save(card,name+'.png')

# The screenshot has five identical-sized public vote coins (not a card).
moon=Image.open(ROOT/files['moon_votes']).convert('RGBA')
for name,box in [('moon-approve',(1,4,40,43)),('moon-reject',(43,4,83,43)),('moon-approve-b',(127,4,167,43)),('moon-reject-b',(84,4,124,43))]:
 coin=moon.crop(box);w,h=coin.size
 mask=Image.new('L',(w,h),0)
 d=ImageDraw.Draw(mask)
 d.ellipse((1,1,w-2,h-2),fill=255)
 mask=mask.filter(ImageFilter.GaussianBlur(.75))
 coin.putalpha(mask)
 save(coin,name+'.png')

# Reuse the actual gilded plus icon, never static/incorrect photos from the concept snippet.
team=Image.open(ROOT/files['team_sample']).convert('RGBA')
plus=team.crop((263,59,306,103)); w,h=plus.size
mask=Image.new('L',(w,h),0);ImageDraw.Draw(mask).ellipse((1,1,w-2,h-2),fill=255)
mask=mask.filter(ImageFilter.GaussianBlur(.8));plus.putalpha(mask)
save(plus,'team-plus.png')

# Use visual sections from the uploaded full-size royal codex artwork, not the earlier replacement cover.
board=Image.open(ROOT/files['royal_atlas']).convert('RGBA')
# Clip the leaning emerald book using an irregular mask, suppressing candle/still-life background.
cover=board.crop((16,45,625,565))
# silhouette polygon measured from actual source board, coordinates in the crop
poly=[(3,459),(37,178),(117,74),(426,5),(475,26),(606,431),(584,473),(499,510),(113,514),(39,490)]
mask=Image.new('L',cover.size,0);ImageDraw.Draw(mask).polygon(poly,fill=255)
mask=mask.filter(ImageFilter.GaussianBlur(2.3));cover.putalpha(mask)
save(cover,'royal-cover.png')
# The open spreads are faithful stills. They contain decorative generated text;
# live HTML copy (instead of image text) remains the authoritative game rules.
for name,box in [
 ('royal-open-intro',(635,10,1125,275)),
 ('royal-open-rules',(1137,10,1640,276)),
 ('royal-open-roles',(643,279,1126,579)),
 ('royal-open-quests',(1139,278,1637,580)),
 ('royal-flip-reference',(551,604,1535,735))]:
 save(board.crop(box),name+'.png')

manifest={'original_files':files,
 'derived':{'identityBack':'identity-back-tree.png','questSuccess':'grail-success.png','questFail':'grail-fail.png','publicYes':'moon-approve.png','publicNo':'moon-reject.png','teamPlus':'team-plus.png','royalCover':'royal-cover.png','royalPages':['royal-open-intro.png','royal-open-rules.png','royal-open-roles.png','royal-open-quests.png']},
 'license_note':'Assets supplied in the conversation; this import is crop/mask only. Source board includes generated decorative text; live DOM rules remain authoritative.'}
(DEST/'asset-manifest.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf-8')
