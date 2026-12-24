import wave,numpy as np,sys
def rd(f):
    w=wave.open(f); return np.frombuffer(w.readframes(w.getnframes()),np.int16).astype(np.float64)
x=rd(sys.argv[1]); clip=rd(sys.argv[2])
# keep zero-run positions
z=(x==0).astype(int); d=np.diff(np.concatenate([[0],z,[0]])); s=np.where(d==1)[0]; e=np.where(d==-1)[0]
runs=[(a,b) for a,b in zip(s,e) if b-a>=48]
# for each non-zero segment between runs, find its exact offset in the clip
prev=0; segs=[]
for a,b in runs+[(len(x),len(x))]:
    seg=x[prev:a]
    if len(seg)>=200 and np.sqrt((seg**2).mean())>500:
        c=np.correlate(clip,seg,'valid'); n=np.sqrt(np.convolve(clip**2,np.ones(len(seg)),'valid'))*np.sqrt((seg**2).sum())+1e-9
        r=c/n; k=int(np.argmax(r)); segs.append((prev,a,k,r[k]))
    prev=b
for i,(p,a,k,r) in enumerate(segs[:40]):
    gap = (k - segs[i-1][2] - (segs[i-1][1]-segs[i-1][0])) if i else 0
    print(f"dump {p/16:7.1f}-{a/16:7.1f}ms len {(a-p)/16:5.1f}ms -> clip {k/16:7.1f}ms corr {r:.3f}  clip-skip-since-prev {gap/16:+.1f}ms")
