import sys,numpy as np,json
sys.path.insert(0,'/workspace/work/diag143'); sys.path.insert(0,'.')
from lib144 import *
clip=rd('a30/api30/audio/_cmd_bg_other_owner.wav')
rows=json.load(open(D+'owner_bg_lock1/check.json'))['all']['rows']
P=np.zeros(257);C=np.zeros(257);X=np.zeros(257,complex);E=np.zeros(257)
for r in rows:
    a=int(round(r['at_ms']*16)); L=r['len']; c=int(round(r['clip_s']*16000))
    x=allw[a:a+L]; y=clip[c:c+L]
    for i in range(0,L-512,256):
        fx=np.fft.rfft(x[i:i+512]*np.hanning(512)); fy=np.fft.rfft(y[i:i+512]*np.hanning(512))
        P+=abs(fx)**2; C+=abs(fy)**2; X+=fx*np.conj(fy)
H=X/(C+1e-9); coh=abs(X)**2/(P*C+1e-9)
f=np.arange(257)*16000/512
for b in [100,250,500,1000,2000,3000,4000,5000,6000,7000,7500,7900]:
    k=int(b/31.25); print(f"{b:5d} Hz |H|={abs(H[k]):.2f} dB={20*np.log10(abs(H[k])+1e-9):6.1f} coh={coh[k]:.2f} cap/clean pow dB={10*np.log10(P[k]/(C[k]+1e-9)):6.1f}")
