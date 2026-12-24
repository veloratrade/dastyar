#!/usr/bin/env python3
"""
2.32.43 (owner 2026-12-24): what the app really heard in one turn vs the clip the harness injected.

    turn_dump_check.py <source_clip.wav> <turn_all.wav> [<stt_sent.wav>]   → JSON on stdout
    turn_dump_check.py --selftest

Input: the app's SttDump files of one capture (`*_turn_all.wav` = the whole capture, emulator kernel + debug.velora.sttdump=1 only).
Measures, per transport segment (the audio between two runs of exact digital zeros):
  * zero runs: count, length, period, share of the capture (API 30: ≈ 14.5 ms every ≈ 61 ms)
  * where each segment sits in the clip (normalised cross-correlation) → the clip offset per segment; the offset change across a run is
    content REPEATED (negative step: the next segment starts before the previous one ended) or LOST (positive step)
  * correlation inside a segment (resampling / effects would lower it), gain vs the clip (AGC/attenuation)
Nothing here judges the app; it describes the transport. Pure numpy.
"""
import json, sys, wave

import numpy as np

R = 16000
MIN_RUN, MAX_RUN = 48, 640  # same bounds as DigitalGap (§140)


def rd(p):
    with wave.open(p) as w:
        assert w.getsampwidth() == 2 and w.getnchannels() == 1, p
        return np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float64), w.getframerate()


def zero_runs(x, lo=MIN_RUN, hi=MAX_RUN):
    z = np.concatenate([[0], (x == 0).astype(np.int8), [0]])
    d = np.diff(z)
    s, e = np.where(d == 1)[0], np.where(d == -1)[0]
    return [(int(a), int(b)) for a, b in zip(s, e) if lo <= b - a <= hi]


def segments(x, runs, piece=1600):
    """the audio between the runs; long stretches (no runs: a phone, API 34, a gap-free STT file) in 100 ms pieces"""
    out, b = [], 0
    for a, e in runs + [(len(x), len(x))]:
        while a - b > 2 * piece:
            out.append((b, b + piece)); b += piece
        out.append((b, a)); b = e
    return out


def ncc_best(seg, src, lo, hi):
    """best (corr, offset) of seg inside src[lo:hi+len(seg)] (FFT correlation, normalised per offset)"""
    lo = max(0, lo); hi = min(len(src) - len(seg), hi)
    if hi <= lo:
        return -1.0, lo
    part = src[lo:hi + len(seg)]
    n = 1 << int(np.ceil(np.log2(len(part) + len(seg))))
    c = np.fft.irfft(np.fft.rfft(part, n) * np.conj(np.fft.rfft(seg, n)), n)[: hi - lo + 1]
    e = np.concatenate([[0], np.cumsum(part ** 2)])
    en = np.sqrt(np.maximum(e[len(seg):len(seg) + hi - lo + 1] - e[: hi - lo + 1], 1e-9))
    r = c / (en * (np.linalg.norm(seg) + 1e-9))
    k = int(np.argmax(r))
    return float(r[k]), lo + k


def analyse(src, x, search_s=12.0):
    runs = zero_runs(x)
    segs = segments(x, runs)
    rep = {"capture_ms": int(len(x) * 1000 / R), "zero_runs": len(runs),
           "zero_ms": round(sum(b - a for a, b in runs) * 1000 / R, 1)}
    if runs:
        L = np.array([b - a for a, b in runs]) * 1000 / R
        P = np.diff([a for a, _ in runs]) * 1000 / R
        rep.update(run_ms_median=round(float(np.median(L)), 2), run_ms_range=[round(float(L.min()), 2), round(float(L.max()), 2)],
                   period_ms_median=round(float(np.median(P)), 2) if len(P) else None,
                   zero_share=round(sum(b - a for a, b in runs) / max(1, len(x)), 3))
    # place each loud segment in the clip; the first one is searched over the whole clip, the next ones near the expected position
    rows, prev = [], None
    for a, b in segs:
        seg = x[a:b]
        if len(seg) < 320 or np.std(seg) < 80:
            prev = None if prev is None else prev  # keep the chain through quiet segments
            continue
        if prev is None:
            c, off = ncc_best(seg, src, 0, int(search_s * R))
        else:
            exp = prev[1] + (a - prev[0])  # offset if nothing was repeated or lost, counted in capture samples minus the runs between
            gap = sum(e - s for s, e in runs if prev[0] <= s < a)
            exp -= gap
            c, off = ncc_best(seg, src, exp - 480, exp + 480)
        h = len(seg) // 2
        c1, _ = ncc_best(seg[:h], src, off - 8, off + 8)
        c2, _ = ncc_best(seg[h:], src, off + h - 8, off + h + 8)
        g = float(np.std(seg) / max(1e-9, np.std(src[off:off + len(seg)])))
        rows.append({"at_ms": round(a * 1000 / R, 1), "len": int(len(seg)), "clip_s": round(off / R, 4), "corr": round(c, 3),
                     "inner": round(min(c1, c2), 3), "gain": round(g, 3)})
        prev = (a, off) if c >= 0.6 else prev
    # step of the clip offset across each zero run between two well-placed consecutive segments
    steps = []
    for r0, r1 in zip(rows, rows[1:]):
        if r0["corr"] < 0.8 or r1["corr"] < 0.8:
            continue
        a0, a1 = int(r0["at_ms"] * R / 1000), int(r1["at_ms"] * R / 1000)
        gap = sum(e - s for s, e in runs if a0 <= s < a1)
        if gap == 0 or a1 - a0 - gap > r0["len"] + 2:
            continue  # not adjacent across exactly one run chain
        expected = r0["clip_s"] * R + r0["len"]
        steps.append(int(round(r1["clip_s"] * R - expected)))
    good = [r for r in rows if r["corr"] >= 0.8]
    rep["segments"] = len(rows)
    rep["placed"] = len(good)
    if good:
        rep["corr_median"] = round(float(np.median([r["corr"] for r in good])), 3)
        rep["inner_median"] = round(float(np.median([r["inner"] for r in good])), 3)
        rep["gain_median"] = round(float(np.median([r["gain"] for r in good])), 3)
        rep["clip_from_s"], rep["clip_to_s"] = good[0]["clip_s"], round(good[-1]["clip_s"] + good[-1]["len"] / R, 3)
    if steps:
        st = np.array(steps)
        rep["splice_step_samples_median"] = int(np.median(st))
        rep["splice_repeat_share"] = round(float(np.mean(st < -4)), 3)
        rep["splice_loss_share"] = round(float(np.mean(st > 4)), 3)
        rep["splices_measured"] = len(steps)
    v = []
    if not runs:
        v.append("no transport zero runs")
    else:
        v.append(f"{len(runs)} zero runs ≈{rep['run_ms_median']} ms every ≈{rep.get('period_ms_median')} ms ({rep['zero_share'] * 100:.0f} %)")
    if steps:
        m = rep["splice_step_samples_median"]
        v.append(f"at each run the next segment starts {-m} samples ({-m / 16:.1f} ms) BEFORE the previous one ended (content repeated)" if m < -4
                 else f"at each run {m} samples ({m / 16:.1f} ms) of the clip are LOST" if m > 4 else "segments contiguous across the runs (delayed, nothing repeated or lost)")
    if good:
        v.append(f"segments are the clip itself: corr {rep['corr_median']}, inside {rep['inner_median']}, gain {rep['gain_median']}")
    rep["rows"] = rows[:400]
    rep["verdict"] = v
    return rep


def selftest():
    rng = np.random.default_rng(3)
    src = rng.normal(0, 3000, R * 4)
    # clean: identical
    r = analyse(src, src[R:3 * R].copy())
    assert r["zero_runs"] == 0 and r["placed"] >= 1 and abs(r["clip_from_s"] - 1.0) < 0.01, r["verdict"]
    # API 30 model: 46 ms segments, 14.5 ms zeros, the next segment starts 24 samples early
    out, i = [], R
    while i < 3 * R:
        out.append(src[i:i + 736]); i += 736 - 24
        out.append(np.zeros(232))
    x = np.concatenate(out)
    r = analyse(src, x)
    assert r["zero_runs"] >= 40 and r["splice_step_samples_median"] == -24, (r["splice_step_samples_median"], r["verdict"])
    # loss model: 10 samples lost at each run
    out, i = [], R
    while i < 3 * R:
        out.append(src[i:i + 736]); i += 736 + 10
        out.append(np.zeros(232))
    r = analyse(src, np.concatenate(out))
    assert r["splice_step_samples_median"] == 10, r["verdict"]
    print("turn_dump_check selftest OK")


if __name__ == "__main__":
    if sys.argv[1:2] == ["--selftest"]:
        selftest(); sys.exit(0)
    src, _ = rd(sys.argv[1])
    x, _ = rd(sys.argv[2])
    out = {"all": analyse(src, x)}
    if len(sys.argv) > 3:
        s, _ = rd(sys.argv[3])
        out["stt"] = {k: v for k, v in analyse(src, s).items() if k != "rows"}
    print(json.dumps(out, ensure_ascii=False, indent=1))
