#!/usr/bin/env python3
"""Velora 2.32.10 §16 — sensitive-tier voice acceptance, Monte-Carlo estimate (HYPOTHESIS-GRADE, not a device measurement).
Model: CAM++-like embeddings in 192 dims; owner clip noise calibrated so single-clip scores match the 26 owner-verified scores in the
2.32.7–2.32.9 device logs (mean 0.625, sd 0.097). Impostors: a generic voice (single-clip mean 0.20, as CAM++ other-voice logs 0.14–0.30)
and a deliberately close 'similar voice' (mean 0.40, e.g. a sibling) — the latter is assumed, there is no device data for it.
Clips are independent draws; real clips from one session are correlated, so the combined-evidence gain is likely overstated for both
the owner and the similar voice. Output: sim-2.32.10-sensitive-tier.txt. Run: python3 sim-2.32.10-sensitive-tier.py
"""
import numpy as np
rng=np.random.default_rng(7)
D=192
emp=np.array([.63,.46,.47,.66,.62,.45,.58,.59,.72,.69,.53,.51,.70,.75,.61,.58,.54,.68,.52,.77,.73,.69,.63,.80,.73,.62])
def unit(x): return x/np.linalg.norm(x,axis=-1,keepdims=True)
o=unit(rng.normal(size=D))
def voice(rho):
    r=unit(rng.normal(size=D)); r=unit(r-r@o*o); return unit(rho*o+np.sqrt(1-rho**2)*r)
# enrolment profile: 8 anchors of the owner, sigma 0.8
anch=unit(o+0.8*unit(rng.normal(size=(8,D))))
p=unit(anch.mean(0))
def clip(v,sig,n):  # n clips, per-clip sigma array
    return unit(v+sig[:,None]*unit(rng.normal(size=(n,D))))
def sc(e): return e@p
# calibrate sigma distribution: lognormal(mu,s) to match owner mean/sd
best=None
for mu in np.linspace(-.3,.6,46):
  for s in np.linspace(.05,.6,23):
    sig=np.exp(rng.normal(mu,s,4000)); x=sc(clip(o,sig,4000))
    err=(x.mean()-emp.mean())**2+(x.std()-emp.std())**2
    if best is None or err<best[0]: best=(err,mu,s,x.mean(),x.std())
_,MU,S,m,sd=best
print("owner sigma lognormal mu=%.2f s=%.2f -> mean %.3f sd %.3f (empirical %.3f %.3f, n=%d)"%(MU,S,m,sd,emp.mean(),emp.std(),len(emp)))
def sig(n): return np.exp(rng.normal(MU,S,n))
# impostors calibrated by single-clip mean
def rho_for(target):
    lo,hi=0,1
    for _ in range(30):
        mid=(lo+hi)/2; v=voice(mid); x=sc(clip(v,sig(3000),3000)).mean()
        lo,hi=(mid,hi) if x<target else (lo,mid)
    return mid
V={"owner":o}
for name,t in [("generic(0.20)",0.20),("similar(0.40)",0.40)]:
    r=rho_for(t); V[name]=voice(r); print(name,"rho=%.2f"%r)
ACC=0.45; BAR=0.55; N=200000
def run(v):
    e1=clip(v,sig(N),N); e2=clip(v,sig(N),N); ew=clip(v,sig(N),N)  # command, second utterance, wake-name clip
    s1,s2,sw=sc(e1),sc(e2),sc(ew)
    c12=sc(unit(e1+e2)); cw1=sc(unit(e1+ew))
    turn=s1>=ACC  # turn accepted at all (low tier)
    out={}
    out["single s1>=bar"]=turn&(s1>=BAR)
    # previous agent rule
    a2=(s1>=ACC+.05)&(s2>=ACC+.05)&((s1+s2)/2>=BAR-.03)
    out["prev: single or pair(+.05,mean>=bar-.03)"]=turn&((s1>=BAR)|a2)
    # new: second utterance, combined embedding of both clips
    n2=(s2>=ACC)&(c12>=BAR)
    out["new: single or (s2>=acc & comb12>=bar)"]=turn&((s1>=BAR)|n2)
    n3=(s2>=ACC)&(np.maximum(c12,np.maximum(s1,s2))>=BAR)
    out["alt: single or (s2>=acc & max(comb,s1,s2)>=bar)"]=turn&((s1>=BAR)|n3)
    # continuity: wake-name verified in same breath (sw>=ACC) -> comb(wake,cmd) counts as first evidence
    first=np.where(sw>=ACC,np.maximum(s1,cw1),s1)
    out["new+cont: (s1|comb(wake,cmd))>=bar or second"]=turn&((first>=BAR)|n2)
    asked={"single":0,"new":(turn&(s1<BAR)).mean(),"cont":(turn&(first<BAR)).mean()}
    return {k:v.mean() for k,v in out.items()},asked
N=300000
CM=0.08
def draws(v):
    e1=clip(v,sig(N),N); e2=clip(v,sig(N),N); ew=clip(v,sig(N),N)
    return sc(e1),sc(e2),sc(ew),sc(unit(e1+e2)),sc(unit(e1+ew))
DR={k:draws(v) for k,v in V.items()}
print("\nFinal rule (OwnerGate.forAction 2.32.10): first = max(turn, session best) >= bar, or continuity comb(prev verified clip, this clip) >= bar+%.2f;"%CM)
print("else one «یه بار دیگه بگو»; second: s2 >= accept and comb(cmd, second) >= bar+%.2f (no vectors: s2 >= bar)"%CM)
for bar in [0.55,0.60,0.65]:
  for label,cont,vec in [("no continuity",False,True),("continuity",True,True),("no vectors (fallback)",False,False)]:
    r={};ask=0
    for k,(s1,s2,sw,c12,cw1) in DR.items():
        turn=s1>=ACC
        firstok=(s1>=bar)|((sw>=ACC)&(cw1>=bar+CM)) if cont else (s1>=bar)
        sec=(s2>=ACC)&(c12>=bar+CM) if vec else (s2>=bar)
        r[k]=(turn&(firstok|sec)).mean()
        if k=="owner": ask=(turn&~firstok).mean(); single=(turn&firstok).mean()
    print("bar=%.2f %-22s owner: asked again %.1f%%, FRR single-turn %.1f%%, FRR after second %.1f%% | FAR generic %.4f%% | FAR similar voice %.2f%%"%(bar,label,100*ask,100*(1-single),100*(1-r["owner"]),100*r["generic(0.20)"],100*r["similar(0.40)"]))
s1=DR["similar(0.40)"][0]; print("reference: similar voice passes the LOW tier (accept 0.45) on %.1f%% of turns; single-turn sensitive (>=0.55) %.2f%%"%(100*(s1>=ACC).mean(),100*(s1>=0.55).mean()))
