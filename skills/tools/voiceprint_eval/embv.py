import json, sys, numpy as np, pickle
from vosk import Model, SpkModel, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
m = Model("vosk-model-small-en-us-0.15"); sm = SpkModel("vosk-model-spk-0.4")
def embed(x):
    r = KaldiRecognizer(m, 16000, sm)
    b = x.tobytes(); parts = []
    for o in range(0, len(b), 6400):
        if r.AcceptWaveform(b[o:o+6400]):
            j = json.loads(r.Result())
            if 'spk' in j: parts.append((np.array(j['spk']), j['spk_frames']))
    j = json.loads(r.FinalResult())
    if 'spk' in j: parts.append((np.array(j['spk']), j['spk_frames']))
    parts = [p for p in parts if p[1] > 0]
    if not parts: return None, 0
    f = sum(p[1] for p in parts); v = sum(p[0]*p[1] for p in parts)/f
    return v, f
segs = pickle.load(open("segs.pkl","rb"))
s = sys.argv[1]; d = segs[s]
o = {'enr': [embed(x) for x in d['enr']], 'enr_n': [embed(x) for x in d['enr_n']], 'tests': {k: [embed(x) for x in v] for k, v in d['tests'].items()}}
pickle.dump(o, open("v_%s.pkl" % s, "wb"))
