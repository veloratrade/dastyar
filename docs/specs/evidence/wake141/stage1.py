# offline stage-1 (Vosk vosk-model-small-fa-0.42, maxAlternatives 7, words) with the app's WakeMatcher.spot / partial rules
import json, re, sys, wave, glob, os, numpy as np
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
M=Model("/workspace/work/wakeneg/vosk-model-small-fa-0.42")
TARGETS={"ولورا","ولوورا","ولیورا","ولاورا","ولوارا","velora"}
def norm(s):
    s=s.lower()
    for a,b in [('ي','ی'),('ى','ی'),('ك','ک'),('ة','ه'),('ۀ','ه'),('أ','ا'),('إ','ا'),('آ','ا'),('ٱ','ا')]: s=s.replace(a,b)
    return re.sub('[\u064B-\u065F\u0670\u0640\u200c\u200d\u200e\u200f]','',s)
def tokens(t): return [w for w in re.split(r'\s+', re.sub(r'[!-/:-@\[-`{-~،؛؟«»…–—"\'’`]',' ',norm(t))) if w]
PH={'ص':'س','ث':'س','ذ':'ز','ض':'ز','ظ':'ز','ط':'ت','ح':'ه','ع':'ا','ق':'غ'}
def phon(w):
    out=''
    for c in norm(w):
        c=PH.get(c,c)
        if not out or out[-1]!=c: out+=c
    return out
TP={phon(t) for t in TARGETS}
def is_target(j): return j in TARGETS or (phon(j) and phon(j) in TP)
def contains(text):
    t=tokens(text); mx=max(len(x) for x in TARGETS)
    for i in range(len(t)):
        sb=''
        for j in range(i,min(len(t),i+4)):
            sb+=t[j]
            if len(sb)>mx+2: break
            if is_target(sb): return True
    return False
def spot(alts,s):
    if not alts: return None
    k=2+s//20; margin=1.0+s/60.0; top=alts[0][1]
    for idx,(t,sc) in enumerate(alts[:k]):
        if sc>=top-margin and contains(t): return idx
    return None
def alts_of(js):
    o=json.loads(js); a=o.get("alternatives")
    l=[(x.get("text",""),x.get("confidence",0.0)) for x in a] if a else ([(o.get("text",""),0.0)] if o.get("text") else [])
    return [] if all(not x[0] for x in l) else l
def run(path, sens, playback=False, gain=1.0, music=None, mlev=0.0):
    w=wave.open(path); x=np.frombuffer(w.readframes(w.getnframes()),np.int16).astype(np.float32)
    x=x*gain
    if music is not None:
        m=np.resize(music,len(x)); x=x+m*mlev
    x=np.clip(x,-32768,32767).astype(np.int16).tobytes()
    r=KaldiRecognizer(M,16000); r.SetMaxAlternatives(7); r.SetWords(True)
    s=min(100,sens+20) if playback else sens
    hits=[]
    for i in range(0,len(x),3200):
        if r.AcceptWaveform(x[i:i+3200]):
            a=alts_of(r.Result()); g=spot(a,s)
            if g is not None: hits.append(("final",g,a[0][0],a[g][0]))
        elif playback:
            p=json.loads(r.PartialResult()).get("partial","")
            if p and contains(p): hits.append(("partial",-1,p,p)); 
    a=alts_of(r.FinalResult()); g=spot(a,s)
    if g is not None: hits.append(("final",g,a[0][0],a[g][0]))
    return hits
if __name__=="__main__":
    sens=int(sys.argv[1]); pb=sys.argv[2]=="pb"
    res={}
    for f in sorted(glob.glob("/workspace/work/wakeneg/clips/*.wav")):
        n=os.path.basename(f)[:-4]; h=run(f,sens,pb); res[n]=h
    neg=[n for n in res if n.startswith("neg")]; pos=[n for n in res if n.startswith("pos")]
    fa=[n for n in neg if res[n]]; tp=[n for n in pos if res[n]]
    print(f"sens={sens} playback={pb}: false wakes {len(fa)}/{len(neg)}  recall {len(tp)}/{len(pos)}")
    for n in fa: print("  FA",n,res[n][:2])
    for n in pos:
        if not res[n]: print("  MISS",n)
        else: print("  hit",n,[(h[0],h[1]) for h in res[n]][:2])
