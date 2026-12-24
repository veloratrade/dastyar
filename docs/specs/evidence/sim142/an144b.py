import sys,glob,json,numpy as np
sys.path.insert(0,'/workspace/work/diag143')
from an_dump import emb,fused,load_profile,rd
D='a30/api30/audio/stt-dump/'
S,_=load_profile(glob.glob(D+'enroll/*voiceprint_profile.txt')[0])
clip=rd('a30/api30/audio/_cmd_bg_other_owner.wav')
j=json.load(open(D+'owner_bg_lock1/check.json'))['all']; rows=j['rows']
def c2clip(t_ms):
    # nearest row before t
    r=[x for x in rows if x['at_ms']<=t_ms]
    if not r: return None
    x=r[-1]; return x['clip_s']+min((t_ms-x['at_ms'])/1000, x['len']/16000)
sc=lambda x:(lambda v: fused(v,S) if v is not None else float('nan'))(emb(x))
marks=[1500,2000,2500,3000,3500,4000,4500,5000,5500,6000,6500]
app=[0.34,0.54,0.16,0.23,0.19,0.40,0.45,0.16,0.06,0.08,0.16]
print("owner speaks clip 0.60-3.69 s")
for m,a in zip(marks,app):
    s,e=c2clip(m-1500),c2clip(m)
    if s is None: s=0.6
    if e is None: print(m,'?'); continue
    seg=clip[int(s*16000):int(e*16000)]; seg15=clip[max(0,int((e-1.5)*16000)):int(e*16000)]
    print(f"mark {m}: clip {s:.2f}-{e:.2f} ({e-s:.2f}s content)  app={a:.2f}  clean_same={sc(seg):.2f}  clean_1.5s_ending_same={sc(seg15):.2f}")
