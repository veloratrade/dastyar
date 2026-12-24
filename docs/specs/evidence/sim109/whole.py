import sys, numpy as np
sys.argv=[sys.argv[0],'/workspace/work/ci51476800255/api30/api30/audio']
from sim import *
for k in range(3):
    rng=np.random.default_rng(1001+k)
    S,acc,rej,loo=profile('api30',rng)
    x=damage(noise(rd("cmd_bg_other_owner"),rng),rng)
    st=int((0.6*1.34-0.3)*R); out=x[st:st+16060*16]
    vo,fr=voiced(out); h=len(out)//2
    w111=[round(fused(emb(voiced(out[i:i+24000])[0]),S),2) for i in range(0,len(out)-24000,24000)]
    print('whole',round(fused(emb(vo),S),2),'frames',fr,'halves',round(fused(emb(voiced(out[:h])[0]),S),2),round(fused(emb(voiced(out[h:])[0]),S),2),'§111-like',w111)
