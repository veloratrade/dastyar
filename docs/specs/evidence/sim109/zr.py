import wave,numpy as np,sys,glob
for f in sys.argv[1:]:
    w=wave.open(f); x=np.frombuffer(w.readframes(w.getnframes()),np.int16); sr=w.getframerate()
    z=(x==0).astype(np.int8)
    # runs of exact zeros >= 3 ms
    d=np.diff(np.concatenate([[0],z,[0]])); s=np.where(d==1)[0]; e=np.where(d==-1)[0]; L=e-s
    m=L>=int(0.003*sr)
    print(f.split('/')[1] if 'green' not in f else f.split('/')[1]+'/'+f.split('/')[2], f"dur {len(x)/sr:.2f}s runs {m.sum()} zero_s {L[m].sum()/sr:.2f} ({100*L[m].sum()/len(x):.0f}%) median_run_ms {np.median(L[m])*1000/sr if m.any() else 0:.1f}")
