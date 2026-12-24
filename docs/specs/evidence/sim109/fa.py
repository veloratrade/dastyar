import sys, numpy as np, json
sys.argv=[sys.argv[0],'/workspace/work/ci51476800255/api30/api30/audio']
from sim import *
res={}
for mode in ['clean','api30','strip']:
    oth=[];mus=[];mad=[];wo=[]
    for k in range(12):
        rng=np.random.default_rng(300+k)
        S,acc,rej,loo=profile(mode,rng)
        def wins(name,a,b):
            x=noise(rd(name),rng)
            if mode!='clean': x=damage(x,rng)
            f=1.34 if mode!='clean' else 1
            x=x[int(a*f*R):int(b*f*R)]
            out=[]
            for e in range(1500, len(x)//16, 500):
                w=x[(e-1500)*16:e*16]
                if mode=='strip': w=strip_zero_runs(w)
                if len(w)>=R: out.append(fused(emb(w),S))
            return out
        oth+=wins('cmd_bg_other_owner',4.0,11.6); mus+=wins('music',0.6,16); mad+=wins('madahi',0.6,16)
        x=noise(rd('wake_cmd_other'),rng)
        if mode!='clean': x=damage(x,rng)
        if mode=='strip': x=strip_zero_runs(x)
        vo,_=voiced(x); wo.append(fused(emb(vo),S))
    res[mode]={k:dict(max=round(max(v),3),p95=round(float(np.percentile(v,95)),3),median=round(float(np.median(v)),3),n=len(v)) for k,v in [('other_voice_windows',oth),('music_windows',mus),('madahi_windows',mad),('stranger_wake_turn',wo)]}
    print(mode,json.dumps(res[mode]),flush=True)
json.dump(res,open('/workspace/work/sim109/false_accept.json','w'),indent=1)
