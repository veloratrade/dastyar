import sys, numpy as np, pickle, sherpa_onnx
name = sys.argv[1]
cfg = sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=name, num_threads=1)
ex = sherpa_onnx.SpeakerEmbeddingExtractor(cfg)
def embed(x):
    st = ex.create_stream(); st.accept_waveform(16000, (x.astype(np.float32) / 32768.0)); st.input_finished()
    if not ex.is_ready(st): return None, 0
    return np.array(ex.compute(st)), len(x) // 160
segs = pickle.load(open("segs.pkl","rb"))
out = {}
for s, d in segs.items():
    out[s] = {'enr': [embed(x) for x in d['enr']], 'enr_n': [embed(x) for x in d['enr_n']], 'tests': {k: [embed(x) for x in v] for k, v in d['tests'].items()}}
pickle.dump(out, open("s_%s.pkl" % name.split('_')[0][:12] + name.split('_')[2][:6], "wb"))
print("done", ex.dim)
