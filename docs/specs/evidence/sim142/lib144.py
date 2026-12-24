import sys,glob,json,numpy as np
sys.path.insert(0,'/workspace/work/diag143')
from an_dump import emb,fused,load_profile,rd
D='a30/api30/audio/stt-dump/'
S,_=load_profile(glob.glob(D+'enroll/*voiceprint_profile.txt')[0])
allw=rd(glob.glob(D+'owner_bg_lock1/*_turn_all.wav')[0])
sc=lambda x:(lambda v: fused(v,S) if v is not None else float('nan'))(emb(x))
def runs(x,lo=48,hi=640):
    z=np.concatenate([[0],(x==0).astype(np.int8),[0]]); d=np.diff(z)
    st=np.where(d==1)[0]; en=np.where(d==-1)[0]
    return [(a,b) for a,b in zip(st,en) if lo<=b-a<=hi]
def strip(x,dedupe=False):
    out=[];p=0;ds=[]
    for a,b in runs(x):
        seg=x[p:a]
        if dedupe and out:
            # overlap between end of previous kept piece and start of this one
            prev=np.concatenate(out)[-80:]; best=(1e18,0)
            for d in range(4,64):
                if len(seg)<d: break
                e=np.mean((prev[-d:]-seg[:d])**2)/(np.mean(prev[-d:]**2)+1e-6)
                if e<best[0]: best=(e,d)
            if best[0]<0.05: seg=seg[best[1]:]; ds.append(best[1])
        out.append(seg); p=b
    out.append(x[p:]); return np.concatenate(out),ds
