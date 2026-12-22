#!/usr/bin/env python3
"""2.32.21: proves or refutes the WakeLead pre-roll truncation hypothesis from the exact WAV the app sent to the cloud STT in the wake turn.

    stt_dump_check.py <source_clip.wav> <dump_raw.wav> [<dump_stt.wav>]  → JSON on stdout

The dump is what the app saved (Policy23221.kt SttDump, emulator test build only): *_raw.wav = the wake turn's PCM, *_stt.wav = the bytes
sent to the cloud (after SttTrim + SoftAgc). The source clip is the synthetic clip the harness injected (gen_clips.py: 1 s silence,
name, 0.25 s, command, 3 s silence). Method:
  * speech segments of the clip (20 ms frames, rms > 300): first segment = the name, the rest = the command;
  * global offset of the clip inside the dump (normalised cross-correlation, FFT) → where the clip's t=0 lies in the dump;
  * per 200 ms block of the clip's speech, the best local offset (±300 ms) and its correlation → blocks whose offset differs from the
    global one by > 10 ms were shifted by inserted/dropped audio inside the dump; blocks with low correlation are missing or damaged.
Verdict: «name cut» if the dump starts after the name onset, «command cut» if it starts after the command onset or ends before the
command end, «damaged inside» if any speech block is shifted/missing, else «intact».
"""
import json
import sys
import wave

import numpy as np


def load(p):
    w = wave.open(p)
    a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float64)
    if w.getnchannels() == 2:
        a = a.reshape(-1, 2).mean(1)
    return a, w.getframerate()


def segments(x, sr, thr=300.0, fr_ms=20, gap_ms=150):
    fr = sr * fr_ms // 1000
    n = len(x) // fr
    e = np.sqrt((x[: n * fr].reshape(n, fr) ** 2).mean(1))
    on = e > thr
    segs, start, quiet = [], None, 0
    for i, v in enumerate(on):
        if v:
            if start is None:
                start = i
            quiet = 0
        elif start is not None:
            quiet += 1
            if quiet * fr_ms > gap_ms:
                segs.append((start * fr_ms / 1000, (i - quiet + 1) * fr_ms / 1000))
                start, quiet = None, 0
    if start is not None:
        segs.append((start * fr_ms / 1000, (n - quiet) * fr_ms / 1000))
    return segs


def xcorr_offset(src, dst):
    """offset k (samples) maximising corr(dst[k + i], src[i]); k may be negative (dst starts after src's t=0)"""
    n = len(src) + len(dst)
    m = 1 << (n - 1).bit_length()
    f = np.fft.irfft(np.fft.rfft(dst, m) * np.conj(np.fft.rfft(src, m)), m)
    lags = np.concatenate([f[: len(dst)], f[m - len(src) + 1:]])
    idx = np.concatenate([np.arange(len(dst)), np.arange(-len(src) + 1, 0)])
    i = int(np.argmax(lags))
    return int(idx[i])


def ncc(a, b):
    a = a - a.mean(); b = b - b.mean()
    d = np.sqrt((a * a).sum() * (b * b).sum())
    return float((a * b).sum() / d) if d > 0 else 0.0


def analyse(src_p, raw_p):
    src, sr = load(src_p)
    dst, sr2 = load(raw_p)
    assert sr == sr2 == 16000, f"rates {sr}/{sr2}"
    segs = segments(src, sr)
    assert len(segs) >= 2, f"clip segments {segs}"
    name, cmd = segs[0], (segs[1][0], segs[-1][1])
    k = xcorr_offset(src, dst)  # dst[k + i] ~ src[i]
    clip0_in_dump_s = k / sr
    dump_start_in_clip_s = -clip0_in_dump_s
    dump_end_in_clip_s = (len(dst) - k) / sr
    blocks = []
    b = int(0.2 * sr)
    for s0, s1 in segs:
        t = int(s0 * sr)
        while t + b <= int(s1 * sr) + b // 2 and t + b <= len(src):
            blk = src[t:t + b]
            if t / sr < dump_start_in_clip_s - 0.005 or (t + b) / sr > dump_end_in_clip_s + 0.005:
                blocks.append({"clip_s": round(t / sr, 2), "shift_ms": None, "corr": None})
                t += b
                continue
            best, bo = -2.0, None
            for d in range(-int(0.3 * sr), int(0.3 * sr) + 1, 16):
                j = t + k + d
                if j < 0 or j + b > len(dst):
                    continue
                c = ncc(blk, dst[j:j + b])
                if c > best:
                    best, bo = c, d
            if bo is not None:  # refine ±16 samples
                for d in range(bo - 16, bo + 17):
                    j = t + k + d
                    if 0 <= j and j + b <= len(dst):
                        c = ncc(blk, dst[j:j + b])
                        if c > best:
                            best, bo = c, d
            blocks.append({"clip_s": round(t / sr, 2), "shift_ms": None if bo is None else round(bo * 1000 / sr, 1), "corr": round(best, 3)})
            t += b
    out_of_dump = [x for x in blocks if x["shift_ms"] is None]
    shifted = [x for x in blocks if x["shift_ms"] is not None and abs(x["shift_ms"]) > 10]
    weak = [x for x in blocks if x["shift_ms"] is not None and x["corr"] < 0.6]
    verdict = []
    if dump_start_in_clip_s > name[0]:
        verdict.append(f"name cut: the dump starts {dump_start_in_clip_s - name[0]:.2f}s after the name onset")
    if dump_start_in_clip_s > cmd[0]:
        verdict.append("command start cut")
    if dump_end_in_clip_s < cmd[1]:
        verdict.append(f"command end cut: the dump ends {cmd[1] - dump_end_in_clip_s:.2f}s before the command ends")
    out_of_dump = [x for x in out_of_dump if not (x["clip_s"] < dump_start_in_clip_s or x["clip_s"] > dump_end_in_clip_s - 0.2)] if not verdict else out_of_dump
    if shifted or weak or (out_of_dump and not verdict):
        verdict.append(f"damaged inside: {len(shifted)} shifted, {len(weak)} weak, {len(out_of_dump)} outside of {len(blocks)} speech blocks")
    return {
        "clip_name_s": [round(name[0], 2), round(name[1], 2)], "clip_command_s": [round(cmd[0], 2), round(cmd[1], 2)],
        "dump_ms": int(len(dst) * 1000 / sr), "dump_starts_at_clip_s": round(dump_start_in_clip_s, 3),
        "dump_ends_at_clip_s": round(dump_end_in_clip_s, 3),
        "pre_roll_margin_before_name_ms": int((name[0] - dump_start_in_clip_s) * 1000),
        "global_corr": round(ncc(src[max(0, -k):max(0, -k) + min(len(src), len(dst))],
                                 dst[max(0, k):max(0, k) + min(len(src), len(dst))]) if len(dst) else 0.0, 3),
        "blocks": blocks, "verdict": verdict or ["intact: the whole name and command are in the WAV, in order, no gap"],
    }


def envelope(src_p, raw_p):
    """2.32.21: on API 30 (Intel HDA) the waveform does not correlate (run 51021020729: global 0.105) although the speech is there, so the
    start/end check is repeated on the 20 ms log-energy envelope: alignment, the dump's speech segments vs the clip's."""
    src, sr = load(src_p); dst, _ = load(raw_p)
    fr = sr // 50
    def env(x):
        n = len(x) // fr
        return np.sqrt((x[: n * fr].reshape(n, fr) ** 2).mean(1))
    es, ed = env(src), env(dst)
    ls, ld = np.log(es + 30), np.log(ed + 30)
    best = (-2.0, 0)
    for k in range(-len(ld) + 20, len(ls) - 20):
        a0, b0 = max(0, k), max(0, -k)
        n = min(len(ls) - a0, len(ld) - b0)
        if n < 50 or ls[a0:a0 + n].std() == 0 or ld[b0:b0 + n].std() == 0:
            continue
        c = float(np.corrcoef(ls[a0:a0 + n], ld[b0:b0 + n])[0, 1])
        if c > best[0]:
            best = (c, k)
    c, k = best
    start = k * 0.02  # clip time at the dump's first sample
    segs_c, segs_d = segments(src, sr), [(a + start, b + start) for a, b in segments(dst, sr)]
    name0 = segs_c[0][0]
    v = []
    if start > name0:
        v.append(f"name cut (envelope): dump starts {start - name0:.2f}s after the name onset")
    if start + len(dst) / sr < segs_c[-1][1]:
        v.append("command end cut (envelope)")
    dur_c = sum(b - a for a, b in segs_c); dur_d = sum(b - a for a, b in segs_d if b > name0 - 0.2)
    return {"env_corr": round(c, 3), "dump_starts_at_clip_s": round(start, 2), "pre_roll_margin_before_name_ms": int((name0 - start) * 1000),
            "clip_segments_s": [[round(a, 2), round(b, 2)] for a, b in segs_c], "dump_segments_s": [[round(a, 2), round(b, 2)] for a, b in segs_d],
            "speech_duration_ratio": round(dur_d / dur_c, 2) if dur_c else None,
            "verdict": v or ["name and command present (envelope): nothing cut at the start or the end"]}


if __name__ == "__main__":
    r = {"raw": analyse(sys.argv[1], sys.argv[2]), "envelope": envelope(sys.argv[1], sys.argv[2])}
    if len(sys.argv) > 3:
        # the STT WAV is the raw PCM after SttTrim (cut) + SoftAgc (gain): same timing check
        r["stt"] = analyse(sys.argv[1], sys.argv[3])
    print(json.dumps(r, ensure_ascii=False, indent=1))
