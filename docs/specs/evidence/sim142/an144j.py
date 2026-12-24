import sys,numpy as np,json
sys.path.insert(0,'/workspace/work/diag143'); sys.path.insert(0,'.')
from lib144 import *
clip=rd('a30/api30/audio/_cmd_bg_other_owner.wav')
rows=json.load(open(D+'owner_bg_lock1/check.json'))['all']['rows']
res=[]
for r in rows:
    a=int(round(r['at_ms']*16)); L=r['len']; c=r['clip_s']*16000
    x=allw[a:a+L]
    if np.std(x)<200: continue
    best=(-1,0,0)
    for fac in np.arange(0.90,1.101,0.005):
        for sh in np.arange(-8,8.1,0.5):
            t=c+sh+np.arange(L)*fac
            if t[-1]>=len(clip)-1: continue
            y=np.interp(t,np.arange(len(clip)),clip)
            cc=float(x@y/(np.linalg.norm(x)*np.linalg.norm(y)+1e-9))
            if cc>best[0]: best=(cc,fac,sh)
    res.append((r['corr'],)+best)
res=np.array(res); print("segments",len(res)); print("median corr at fac=1 (check.json)",np.median(res[:,0]),"best corr",np.median(res[:,1]))
print("factor median",np.median(res[:,2]),"quartiles",np.percentile(res[:,2],[25,75]))
