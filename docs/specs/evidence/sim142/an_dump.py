# analyse one turn dump folder: app CAM++ vectors vs python CAM++ on the same inputs, scores vs the enrolled profile
import sys, glob, os, wave, numpy as np, re, json
import sherpa_onnx
ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model="/workspace/work/sim109/campp.onnx", num_threads=2))
def rd(p):
    w=wave.open(p); return np.frombuffer(w.readframes(w.getnframes()),np.int16).astype(np.float32)
def emb(x):
    s=ex.create_stream(); s.accept_waveform(16000,(x/32768.0).astype(np.float32)); s.input_finished()
    if not ex.is_ready(s): return None
    v=np.array(ex.compute(s)); return v
def cos(a,b): return float(a@b/np.linalg.norm(a)/np.linalg.norm(b))
def load_profile(path):
    t=open(path).read().strip()
    body=t.split('#',2)[2] if t.startswith('2#') else t
    en,ad=(body.split('|')+[''])[:2]
    f=lambda s:[np.array([float(x) for x in v.split(',')]) for v in s.split(';') if v]
    return f(en), f(ad)
def fused(v,S):
    c=np.mean([s/np.linalg.norm(s) for s in S],0)  # approx centroid of normalised
    return 0.7*cos(v,c)+0.3*max(cos(v,s) for s in S)
def cams(d):
    out=[]
    for txt in sorted(glob.glob(d+"/*_cam.txt")):
        wav=rd(txt[:-4]+".wav")
        for line in open(txt):
            m=re.match(r"(\w+) at=(\d+) off=(\d+) len=(\d+) vec=(.*)",line.strip())
            if not m: continue
            k,at,off,ln,vec=m.groups(); off=int(off); ln=int(ln)
            v=None if vec=="none" else np.array([float(x) for x in vec.split(',')])
            out.append((k,int(at),wav[off:off+ln],v))
    return out
if __name__=="__main__":
    prof=sys.argv[1]; d=sys.argv[2]
    S,A=load_profile(prof)
    print("profile",len(S),"+",len(A))
    for k,at,x,v in cams(d):
        pv=emb(x)
        same=cos(pv,v) if (pv is not None and v is not None) else None
        print(f"{k:6s} {len(x)/16000:5.2f}s app={fused(v,S) if v is not None else None!s:.6s} py={fused(pv,S) if pv is not None else None!s:.6s} app~py={same!s:.6s} rms={np.sqrt((x**2).mean()):.0f} zeros={(x==0).mean():.3f}")
