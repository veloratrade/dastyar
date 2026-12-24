import sys,numpy as np,glob,json
sys.path.insert(0,'/workspace/work/diag143'); sys.path.insert(0,'.')
from lib144 import *
sc=lambda x:(lambda v: fused(v,S) if v is not None else float('nan'))(emb(x))
clip=rd('a30/api30/audio/_cmd_bg_other_owner.wav')
rows=json.load(open(D+'owner_bg_lock1/check.json'))['all']['rows']
print(len(rows), rows[-1])
# build reconstructions: capture-timeline arrays: recon (clean clip pieces at capture positions), zeros elsewhere
N=len(allw); recon=np.zeros(N,np.float32); mask=np.zeros(N,bool)
for r in rows:
    a=int(round(r['at_ms']*16)); L=r['len']; c=int(round(r['clip_s']*16000))
    recon[a:a+L]=clip[c:c+L]; mask[a:a+L]=True
print('covered',mask.mean(), 'nonzero in all', (allw!=0).mean())
for m in [2000,2500,3000,3500,4000,4500,5000]:
    seg=slice(int((m-1500)*16),int(m*16)); mk=mask[seg]
    cap=allw[seg][mk]; rc=recon[seg][mk]
    # clean continuous clip covering same clip range
    rs=[r for r in rows if (m-1500)<=r['at_ms']<m]
    c0=rs[0]['clip_s']; c1=rs[-1]['clip_s']+rs[-1]['len']/16000
    print(f"mark {m}: capture-pieces={sc(cap):.2f} clean-pieces={sc(rc):.2f} clean-continuous {c0:.2f}-{c1:.2f}={sc(clip[int(c0*16000):int(c1*16000)]):.2f}  len {len(cap)/16000:.2f}")
