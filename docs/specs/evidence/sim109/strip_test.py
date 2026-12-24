import wave,numpy as np,sys
def rd(f):
    w=wave.open(f); return np.frombuffer(w.readframes(w.getnframes()),np.int16).astype(np.float32)
def strip(x,minrun=16):
    z=(x==0); d=np.diff(np.concatenate([[0],z.astype(int),[0]])); s=np.where(d==1)[0]; e=np.where(d==-1)[0]
    keep=np.ones(len(x),bool)
    for a,b in zip(s,e):
        if b-a>=minrun: keep[a:b]=False
    return x[keep]
dump=sys.argv[1]; clip=rd(sys.argv[2])
x=rd(dump); y=strip(x)
print("dump",len(x)/16000,"stripped",len(y)/16000)
# blockwise alignment of stripped dump against the clip: for each 200ms block of y find best lag in clip and normalized corr
B=int(sys.argv[3]) if len(sys.argv)>3 else 3200
res=[]
for i in range(0,len(y)-B,B):
    blk=y[i:i+B]
    if np.sqrt((blk**2).mean())<300: continue
    c=np.correlate(clip,blk,'valid'); 
    n=np.sqrt(np.convolve(clip**2,np.ones(B),'valid'))*np.sqrt((blk**2).sum())+1e-9
    r=c/n; k=int(np.argmax(r)); res.append((i/16000,k/16000,round(float(r[k]),3)))
for t,k,r in res: print(f"stripped t={t:.2f}s -> clip {k:.3f}s offset {k-t:+.3f} corr {r}")
