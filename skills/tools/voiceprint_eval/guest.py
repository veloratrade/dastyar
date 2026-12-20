import pickle, sys, numpy as np
data = pickle.load(open(sys.argv[1],'rb')); spks=sorted(data)
def n(v): return v/(np.linalg.norm(v)+1e-9)
def fused(v,E,W=0.7):
    c=n(np.mean([n(e) for e in E],axis=0)); return W*float(np.dot(n(v),c))+(1-W)*max(float(np.dot(n(v),n(e))) for e in E)
for capL in [1.5, 2.5]:
  for cond in ['clean','noisy']:
    for thr in map(float, sys.argv[2:]):
        fr=[];fa=[]
        for g in spks:
            caps=[v for v,f in data[g]['tests'][(capL,cond)] if v is not None]
            if len(caps)<2: continue
            E=[caps[0]]
            for L in [1.5,2.5]:
                gen=[v for v,f in data[g]['tests'][(L,cond)][1:] if v is not None]
                fr+=[fused(v,E)<thr for v in gen]
                for o in spks:
                    if o==g: continue
                    fa+=[fused(v,E)>=thr for v,f in data[o]['tests'][(L,cond)][:2] if v is not None]
        print(f"capture {capL}s {cond} thr={thr}: guest FRR={np.mean(fr)*100:.1f}% FAR={np.mean(fa)*100:.1f}%")
