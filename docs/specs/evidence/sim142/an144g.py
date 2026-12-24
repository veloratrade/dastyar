import sys,numpy as np,glob
sys.path.insert(0,'/workspace/work/diag143'); sys.path.insert(0,'.')
from lib144 import *
sc=lambda x:(lambda v: fused(v,S) if v is not None else float('nan'))(emb(x))
def run(allw,marks,label):
    full,_=strip(allw)
    out=[]
    for m in marks:
        w,_=strip(allw[int((m-1500)*16):int(m*16)])
        s_end=len(strip(allw[:int(m*16)])[0]); w2=full[max(0,s_end-24000):s_end]
        out.append((m,sc(w),sc(w2),len(w)/16000,len(w2)/16000))
    print(label); [print(f"  mark {m}: now={a:.2f} ({la:.2f}s)  content-1.5s={b:.2f} ({lb:.2f}s)") for m,a,b,la,lb in out]
run(allw,[1500,2000,2500,3000,3500,4000,4500,5000,5500,6000,6500],"API30 run 51549762376 owner_bg_lock1 (owner ends ≈ capture 4.6–4.8 s)")
