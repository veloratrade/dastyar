import sys, numpy as np
sys.argv=[sys.argv[0],'/workspace/work/ci51476800255/api30/api30/audio']
from sim import *
from faster_whisper import WhisperModel
m=WhisperModel("small", device="cpu", compute_type="int8")
for mode in ['clean','api30','strip']:
    for k in range(3):
        rng=np.random.default_rng(700+k)
        x=noise(rd("cmd_bg_other_owner"),rng)
        if mode!='clean': x=damage(x,rng)
        f=1.34 if mode!='clean' else 1
        seg=x[int(0.3*f*R):int(4.5*f*R)]
        if mode=='strip': seg=strip_zero_runs(seg)
        segs,_=m.transcribe((seg/32768).astype(np.float32),language="fa",beam_size=5)
        print(mode,k,'|'," ".join(s.text for s in segs),flush=True)
