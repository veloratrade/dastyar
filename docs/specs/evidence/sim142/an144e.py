import sys,glob,numpy as np
sys.path.insert(0,'/workspace/work/diag143'); sys.path.insert(0,'.')
from lib144 import *
clip=rd('a30/api30/audio/_cmd_bg_other_owner.wav')
sc=lambda x:(lambda v: fused(v,S) if v is not None else float('nan'))(emb(x))
def splice(x,seg=514,rep=23):
    out=[];i=0
    while i<len(x):
        out.append(x[i:i+seg]); i+=seg-rep
    return np.concatenate(out)
def splice_loss(x,seg=514,rep=23):
    out=[];i=0
    while i<len(x):
        out.append(x[i:i+seg]); i+=seg+rep
    return np.concatenate(out)
for s,e in [(0.60,1.58),(0.85,1.94),(1.26,2.31),(1.58,2.66),(1.94,3.02),(2.31,3.38),(2.66,3.74),(3.02,4.09)]:
    x=clip[int(s*16000):int(e*16000)]
    print(f"clip {s:.2f}-{e:.2f}: clean={sc(x):.2f} splice-repeat23={sc(splice(x)):.2f} repeat46={sc(splice(x,rep=46)):.2f} loss23={sc(splice_loss(x)):.2f}")
