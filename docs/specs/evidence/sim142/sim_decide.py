import sys,numpy as np
sys.path.insert(0,'/workspace/work/diag143'); sys.path.insert(0,'.')
from lib144 import *
sc=lambda x:(lambda v: fused(v,S) if v is not None else float('nan'))(emb(x))
def level(p):
    n=len(p)//320
    r=np.sort(np.sqrt((p[:n*320].reshape(n,320)**2).mean(1))); return r[min(n*3//4,n-1)]
def seg(s): return 'O' if s>=0.45 else ('A' if s<0.33 else 'U')
def decide(marks):
    heard=any(m[2]=='O' for m in marks)
    own=[m[3] for m in marks if m[2]=='O']; own=sorted(own)[len(own)//2] if own else np.nan
    tr=0
    for m in reversed(marks):
        if m[2]!='O' and not np.isnan(own) and m[3]<=0.71*own: tr+=1
        else: break
    return heard and tr>=3
def sim(content):
    marks=[]
    for m in range(1500,int(len(allw)/16)+1,500):
        if content:
            st,_=strip(allw[max(0,int((m-4500)*16)):int(m*16)]); w=st[-24000:]
        else:
            w=allw[int((m-1500)*16):int(m*16)]
            wl=w; w,_=strip(w)
        lv=level(w if content else wl)
        s=sc(w); marks.append((m,s,seg(s),lv))
        if decide(marks): return marks,m
    return marks,None
for c in (False,True):
    mk,end=sim(c)
    print('content' if c else 'capture-time', 'end at',end, ' '.join(f"{m}:{s:.2f}{g}/{20*np.log10(l/32768+1e-9):.0f}" for m,s,g,l in mk))
