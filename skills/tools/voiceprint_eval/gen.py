import wave, numpy as np, glob, os, pickle
rng = np.random.default_rng(7)
files = sorted(glob.glob("wav/*.wav")); spk = {}
def load(p):
    w = wave.open(p); return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32)
allwav = {f: load(f) for f in files}
for f in files: spk.setdefault(os.path.basename(f).split('_')[0], []).append(f)
def chan(x):
    X = np.fft.rfft(x); fr = np.linspace(0, 8000, len(X))
    tilt = rng.uniform(-6, 6); g = 10 ** ((tilt * (fr/8000 - 0.5)) / 20)
    g *= 1/(1+(fr/rng.uniform(2500,5000))**4)
    y = np.fft.irfft(X*g, n=len(x))
    ir = np.zeros(int(16000*0.25)); ir[0]=1; t=np.arange(len(ir)); ir += rng.normal(0,1,len(ir))*np.exp(-t/(16000*0.06))*0.3
    y = np.convolve(y, ir)[:len(x)]
    p = np.mean(y**2)
    other = allwav[files[rng.integers(len(files))]]; o = other[:len(y)] if len(other)>=len(y) else np.pad(other,(0,len(y)-len(other)))
    y = y + o*np.sqrt(p/(np.mean(o**2)+1e-9)*10**(-15/10)) + rng.normal(0,1,len(y))*np.sqrt(p*10**(-15/10))
    return y
out = {}
for s, fl in sorted(spk.items()):
    if len(fl) < 18: continue
    d = {'enr': [], 'enr_n': [], 'tests': {}}
    for f in fl[:10]:
        x = allwav[f]; seg = x[4800:4800+40000]; d['enr'].append(seg.astype(np.int16)); d['enr_n'].append(np.clip(chan(seg),-32767,32767).astype(np.int16))
    for L in [1.0, 1.5, 2.5, 4.0]:
        for cond in ['clean','noisy']:
            lst = []
            for f in fl[10:18]:
                x = allwav[f]; n = int(L*16000)
                if len(x) < n + 8000: continue
                o = int(rng.integers(0, len(x)-n)); seg = x[o:o+n]
                if cond == 'noisy': seg = chan(seg)
                lst.append(np.clip(seg,-32767,32767).astype(np.int16))
            d['tests'][(L,cond)] = lst
    out[s] = d
pickle.dump(out, open("segs.pkl","wb")); print(len(out))
