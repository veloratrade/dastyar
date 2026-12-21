# Run from app/src/main/res: python3 skills/tools/orb_normalize/measure.py && python3 .../norm.py <outdir>. Measured on the ORIGINAL (2.32.13) orbs; circle = TARGET of the side, centred (2.32.14 §53).
from PIL import Image; import glob, numpy as np, json, sys
out={}
for f in sorted(glob.glob('drawable-nodpi/velora_orb_*')):
    a=np.asarray(Image.open(f).convert('RGB')).astype(float)
    H,W,_=a.shape
    best=(0,0,0,0)
    rows=[]
    for y in range(0,H,2):
        r=a[y]
        bg=np.median(np.concatenate([r[:30],r[-30:]]),axis=0)
        d=np.abs(r-bg).max(axis=1)
        idx=np.nonzero(d>45)[0]
        if len(idx)>0:
            w=idx.max()-idx.min(); rows.append((y,idx.min(),idx.max(),w))
    # diameter: robust max width (95th percentile of top widths)
    ws=sorted(r[3] for r in rows)
    dmax=ws[int(len(ws)*0.97)]
    cand=[r for r in rows if r[3]>=dmax*0.985]
    cy=np.mean([r[0] for r in cand]); cx=np.mean([(r[1]+r[2])/2 for r in cand])
    out[f]=dict(cx=float(cx),cy=float(cy),d=float(dmax))
    print(f.split('/')[-1][11:-5].ljust(16), 'cx %.0f cy %.0f d %.0f'%(cx,cy,dmax))
json.dump(out,open('measure.json','w'),indent=1)
print('--- top based')
for f,v in out.items():
    a=np.asarray(Image.open(f).convert('RGB')).astype(float)
    cx=int(v['cx']); d=v['d']
    tops=[]
    for x in range(cx-int(d*0.1), cx+int(d*0.1), 4):
        col=a[:,x]; bg=np.median(col[:20],axis=0); dd=np.abs(col-bg).max(axis=1)
        idx=np.nonzero(dd>45)[0]
        if len(idx): tops.append(idx.min())
    top=float(np.median(tops)); v['top']=top; v['cy2']=top+d/2
    print(f.split('/')[-1][11:-5].ljust(16),'top %.0f cy2 %.0f (cy %.0f)'%(top,top+d/2,v['cy']))
json.dump(out,open('measure.json','w'),indent=1)
