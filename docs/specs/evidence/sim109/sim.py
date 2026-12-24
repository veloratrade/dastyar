#!/usr/bin/env python3
"""§109 offline reproduction (2.32.42 root-cause work).

Scores the CI clip cmd_bg_other_owner the way the app does (CAM++ = the app's model file, SHA-256 checked; profile = 8 enrolment
clips through SpeechSpan.voiced + fused score; §109 windows = last 1500 ms every 500 ms through embedWhole; OwnerTrack.decide) under:
  clean  : no emulator damage (phone-like)
  api30  : the API 30 emulator mic pattern measured in the CI wake dumps (one digital-zero run of ≈14.5 ms every ≈61 ms, content
           delayed, not lost) on BOTH the enrolment and the scene, with a random phase and a random capture start
  api30+strip : same audio, digital-zero runs (≥ MIN_RUN samples of exact 0) removed before every embedding (candidate fix)
"""
import wave, sys, json, numpy as np, sherpa_onnx, random, os
R = 16000
CL = sys.argv[1]
MIN_RUN = int(os.environ.get("MIN_RUN", "48"))  # 3 ms
ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model="/workspace/work/sim109/campp.onnx", num_threads=2))

def rd(n):
    w = wave.open(f"{CL}/_{n}.wav"); return np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.int32)

def noise(x, rng):  # the harness' room bed (Mic sigma 30) added on the host before the emulator
    return np.clip(x + np.round(rng.normal(0, 30, len(x))).astype(np.int32), -32768, 32767)

def damage(x, rng):
    """API 30 pattern from the CI wake dumps: a zero run of 13.7–14.9 ms every ≈61 ms (some 76 ms), content delayed (insertion)"""
    from scipy.signal import resample_poly
    x = np.round(resample_poly(x.astype(float), 31, 30)).astype(np.int32) if os.environ.get("RESAMPLE", "1") == "1" else x
    out = []; i = 0; t = rng.uniform(0, 61)  # ms until the first run (phase)
    while i < len(x):
        n = int(t * 16); out.append(x[i:i + n]); i += n
        out.append(np.zeros(int(rng.uniform(13.7, 14.9) * 16), np.int32))
        t = 76.0 if rng.random() < 0.1 else rng.uniform(60.6, 61.2)
    return np.concatenate(out)[: int(len(x) * 1.35)]

def strip_zero_runs(x):
    z = (x == 0).astype(np.int8); d = np.diff(np.concatenate([[0], z, [0]])); s = np.where(d == 1)[0]; e = np.where(d == -1)[0]
    keep = np.ones(len(x), bool)
    for a, b in zip(s, e):
        if b - a >= MIN_RUN: keep[a:b] = False
    return x[keep]

def voiced(pcm, hang=3):  # SpeechSpan.voiced
    F = 160; n = len(pcm) // F
    fr = pcm[: n * F].reshape(n, F) / 32768.0
    db = 10 * np.log10((fr ** 2).mean(1) + 1e-10)
    floor = np.sort(db)[min(int(n * 0.2), n - 1)]; thr = max(floor + 10, -55)
    sp = np.where(db > thr)[0]; keep = np.zeros(n, bool)
    for f in sp: keep[max(0, f - hang): min(n, f + hang + 1)] = True
    return pcm[: n * F].reshape(n, F)[keep].reshape(-1), len(sp)

def emb(pcm):
    s = ex.create_stream(); s.accept_waveform(R, (pcm / 32768.0).astype(np.float32)); s.input_finished()
    if not ex.is_ready(s): return None
    v = np.array(ex.compute(s)); return v / np.linalg.norm(v)

def fused(v, S):
    c = np.mean(S, 0); c /= np.linalg.norm(c)
    return 0.7 * float(v @ c) + 0.3 * max(float(v @ s) for s in S)

def profile(mode, rng):
    S = []
    for i in range(1, 9):
        x = noise(rd(f"enroll{i}_owner"), rng)
        if mode != "clean": x = damage(x, rng)
        if mode == "strip": x = strip_zero_runs(x)
        vo, _ = voiced(x); S.append(emb(vo))
    loo = [fused(S[i], [s for j, s in enumerate(S) if j != i]) for i in range(8)]
    m = np.mean(loo); sd = max(np.std(loo), 0.04)
    acc = min(max(m - 2 * sd, 0.30), 0.45)  # SpkEngines CAMPP accept range (logs: accept=0.45 with loo≈0.84)
    return S, acc, max(acc - 0.12, 0.15), m

def level(w):
    n = len(w) // 320; r = np.sort(np.sqrt((w[: n * 320].reshape(n, 320).astype(float) ** 2).mean(1))); return r[min(n * 3 // 4, n - 1)]

def decide(marks):  # OwnerTrack.decide (OWNER_ENDED part; the level-background branch needs §83 level, not used by this clip)
    heard = any(m[2] == "O" for m in marks)
    own = [m[3] for m in marks if m[2] == "O"]; own = sorted(own)[len(own) // 2] if own else None
    gone = lambda m: m[2] != "O" and own is not None and m[3] <= 0.71 * own
    tr = 0
    for m in reversed(marks):
        if gone(m): tr += 1
        else: break
    return heard and tr >= 3

def scene(mode, S, acc, rej, rng):
    x = noise(rd("cmd_bg_other_owner"), rng)
    if mode != "clean": x = damage(x, rng)
    # app's `out` starts at onset − pre-roll: speech starts 0.6 s into the clip; random start of the capture buffer within ±0.25 s of it
    st = int(max(0, 0.6 + rng.uniform(-0.55, -0.1)) * R) if mode == "clean" else int(max(0, 0.6 * 1.3 + rng.uniform(-0.55, -0.1)) * R)
    out = x[st:]
    marks = []; ended = None; best_owner = 0
    for end in range(1500, min(len(out) // 16, 16000), 500):
        w = out[(end - 1500) * 16: end * 16]
        if mode == "strip": w = strip_zero_runs(w)
        if len(w) < R: continue
        v = emb(w); sc = fused(v, S)
        seg = "O" if sc >= acc else ("A" if sc < rej else "U")
        marks.append((end, sc, seg, level(out[(end - 1500) * 16: end * 16])))
        if end <= 5000: best_owner = max(best_owner, sc)
        if decide(marks): ended = end; break
    return ended, best_owner, marks

if __name__ == "__main__":
    N = int(sys.argv[2]) if len(sys.argv) > 2 else 20
    res = {}
    for mode in os.environ.get("MODES","clean,api30,strip").split(","):
        ok = 0; bests = []; accs = []
        for k in range(N):
            rng = np.random.default_rng(1000 + k)
            S, acc, rej, loo = profile(mode, rng)
            ended, best, marks = scene(mode, S, acc, rej, rng)
            ok += ended is not None; bests.append(best); accs.append(acc)
            if k < 3: print(mode, k, f"loo={loo:.2f} acc={acc:.2f}", "ended" if ended else "NO END", " ".join(f"{m[0]}:{m[1]:.2f}{m[2]}" for m in marks[:10]), flush=True)
        res[mode] = dict(n=N, owner_ended=ok, best_owner_window_min=round(min(bests), 3), best_owner_window_median=round(float(np.median(bests)), 3),
                         below_accept=sum(b < a for b, a in zip(bests, accs)), accept_median=round(float(np.median(accs)), 3))
        print(mode, json.dumps(res[mode]), flush=True)
    json.dump(res, open(f"/workspace/work/sim109/result_N{N}_run{MIN_RUN}.json", "w"), indent=1)
