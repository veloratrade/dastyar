# Run from app/src/main/res: python3 skills/tools/orb_normalize/measure.py && python3 .../norm.py <outdir>. Measured on the ORIGINAL (2.32.13) orbs; circle = TARGET of the side, centred (2.32.14 §53).
from PIL import Image; import json, numpy as np, sys
import re, os
# 2.32.15: the one source is OrbArt.CIRCLE_FRAC in the app code; this tool reads it (no second copy of the number)
_ORBART=os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','..','..','app','src','main','java','ir','dastyar','agent','OrbArt.kt')
TARGET=float(re.search(r'const val CIRCLE_FRAC = ([0-9.]+)f', open(_ORBART, encoding='utf-8').read()).group(1))  # circle diameter / image side
m=json.load(open('measure.json'))
outdir=sys.argv[1]
thumbs=[]
for f,v in m.items():
    im=Image.open(f).convert('RGB'); a=np.asarray(im)
    W=im.size[0]
    corner=tuple(int(c) for c in np.median(np.concatenate([a[:40,:40].reshape(-1,3),a[:40,-40:].reshape(-1,3)]),axis=0))
    s=TARGET*W/v['d']; side=W/s
    cx,cy=v['cx'],v['cy2']
    box=(cx-side/2,cy-side/2,cx+side/2,cy+side/2)
    big=Image.new('RGB',(W*3,W*3),corner); big.paste(im,(W,W))
    crop=big.crop(tuple(int(round(b+W)) for b in box)).resize((W,W),Image.LANCZOS)
    crop.save(outdir+'/'+f.split('/')[-1],'WEBP',quality=92)
    thumbs.append(crop.resize((160,160)))
sheet=Image.new('RGB',(160*7,160*3))
for i,im in enumerate(thumbs): sheet.paste(im,((i%7)*160,(i//7)*160))
sheet.save('after.png')
