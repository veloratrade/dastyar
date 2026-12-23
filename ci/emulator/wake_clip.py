#!/usr/bin/env python3
"""2.32.22 (owner task 1): the CI wake clip «<assistant name> + <command>», rebuilt from two synthetic renders, and its cloud-STT pre-check.

Why: runs 51033414792 + 51045586795 (stt_ab.py, 4 jobs): the reference cloud STT read the old clip clips/wake_cmd_owner.flac right 0/39 times
(with the name prompt 0/21, without 0/18) while the clock command render clips/cmd_clock_owner.flac alone was read right 30/30. The old clip
was a SEPARATE render of the same words; its command part is what the cloud mis-hears («… تو چنده»). So the wake fixture could not judge the app.

    wake_clip.py build <out.flac> <out.json>     builds the clip: the name render (clips/wake_owner.flac) + 0.25 s + the command render heard
                                                30/30 (clips/cmd_clock_owner.flac), both trimmed to their speech. The name is read from the app's
                                                config (WakeMatcher.DEFAULT_PHRASE) and must equal what clips/manifest.json says the name render
                                                says — a renamed assistant fails the FIXTURE (stale render), never the app. No name is hardcoded here.
    wake_clip.py check <clip.flac> <out.json>    pre-validation BEFORE the app is judged: the clip goes to the cloud STT (the app's quick models
                                                and the app's wake prompt). Exit 0 = usable; 2 = the cloud cannot hear the command in the clip
                                                (fixture FAILED, evidence in out.json); 3 = not verified (too few valid answers: quota/5xx).
    wake_clip.py --selftest                      table tests for every decision in this file.

GEMINI_API_KEY comes from the environment and is never printed (scrubbed from every output).
"""
import array, base64, json, os, re, shutil, subprocess, sys, tempfile, time, urllib.request, wave

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
WAKE_KT = os.path.join(ROOT, "app/src/main/java/ir/dastyar/agent/WakeMatcher.kt")
FAST_KT = os.path.join(ROOT, "app/src/main/java/ir/dastyar/agent/FastPath.kt")
CLIPS = os.path.join(HERE, "clips")
R = 16000
LEAD_S, GAP_S, TAIL_S = 1.0, 0.25, 3.0     # same layout as the old clip (gen_clips.py: sil 1.0 + name + sil 0.25 + command + sil 3.0)
MODELS = ["gemini-3.5-flash-lite", "gemini-3.1-flash-lite"]   # the app's quick STT models (ModelQuota.quickChain default)
REPS = 2
MIN_VALID = 3          # fewer valid answers than this ⇒ «not verified» (quota / 5xx), never «pass»
PASS_SHARE = 0.75      # share of valid answers that must contain the command keyword
PACE_S = 3.0           # seconds between calls (the key is shared with the app under test)

# ───────────────────────────── config (the app's own source is the config: no name is hardcoded in CI)


def name_from_config(src):
    m = re.search(r'const\s+val\s+DEFAULT_PHRASE\s*=\s*"([^"]+)"', src)
    if not m:
        raise ValueError("DEFAULT_PHRASE not found in WakeMatcher.kt")
    return m.group(1).strip()


def velora_alias(src):
    """the app appends « (Velora)» to the wake prompt when the name's aliases contain the Latin brand (GeminiClient.transcribe)"""
    return '"Velora"' in src


def prompt_rule(src):
    m = re.search(r'PROMPT_RULE\s*=\s*"((?:[^"\\]|\\.)*)"\s*\+\s*"((?:[^"\\]|\\.)*)"', src)
    return (m.group(1) + m.group(2)) if m else ""


def wake_prompt(name, alias, rule):
    """the app's wake-turn STT prompt (GeminiClient.transcribe with wakeWord)"""
    return ("Transcribe exactly what is said, in its original language and script (usually colloquial Persian). "
            "Output only the transcript, nothing else. If there is no clear speech, output an empty string." + rule +
            f" The assistant's name is «{name}»" + (" (Velora)" if alias else "") +
            f"; only if the speaker clearly says that exact name, write it exactly as «{name}». "
            "Never insert it otherwise, and keep similar-sounding words or other names exactly as they were said.")


def manifest_check(manifest, name):
    """one decision: the name render must say the configured name; returns (ok, why)"""
    says = (manifest.get("wake_owner") or {}).get("says", "").strip()
    if says != name:
        return False, f"clips/wake_owner.flac says «{says}» but the app's name is «{name}» (WakeMatcher.DEFAULT_PHRASE): re-render the name (gen_clips.py)"
    return True, "name render matches the config"


def keyword(cmd_text):
    """the word the wake check looks for (smoke.py: «ساعت» in the transcript) = the command's first word"""
    return re.split(r"[\s،,.?؟!]+", cmd_text.strip())[0]

# ───────────────────────────── audio (pure python; sox or ffmpeg only to decode/encode FLAC)


def _tool():
    return "sox" if shutil.which("sox") else ("ffmpeg" if shutil.which("ffmpeg") else None)


def read_pcm(path):
    with tempfile.TemporaryDirectory() as d:
        w = os.path.join(d, "x.wav")
        t = _tool()
        if t == "sox":
            subprocess.run(["sox", path, "-r", str(R), "-c", "1", "-b", "16", w], check=True, capture_output=True)
        else:
            subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", path, "-ar", str(R), "-ac", "1", "-sample_fmt", "s16", w], check=True)
        with wave.open(w) as f:
            a = array.array("h"); a.frombytes(f.readframes(f.getnframes()))
    return list(a)


def write_audio(path, pcm):
    with tempfile.TemporaryDirectory() as d:
        w = os.path.join(d, "x.wav")
        with wave.open(w, "wb") as f:
            f.setnchannels(1); f.setsampwidth(2); f.setframerate(R); f.writeframes(array.array("h", pcm).tobytes())
        if path.endswith(".wav"):
            shutil.copy(w, path); return
        if _tool() == "sox":
            subprocess.run(["sox", w, path], check=True, capture_output=True)
        else:
            subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", w, path], check=True)


def speech_span(pcm, thr=0.02 * 32768, fr=160, pad=800):
    """(start, end) samples of the speech: first/last 10 ms frame whose peak ≥ thr (the trim gen_clips.py used), widened by pad (50 ms)"""
    loud = [i for i in range(0, len(pcm), fr) if max((abs(v) for v in pcm[i:i + fr]), default=0) >= thr]
    if not loud:
        return None
    return max(0, loud[0] - pad), min(len(pcm), loud[-1] + fr + pad)


def compose(name_pcm, cmd_pcm):
    a, b = speech_span(name_pcm), speech_span(cmd_pcm)
    if a is None or b is None:
        raise ValueError("a source render has no speech")
    sil = lambda s: [0] * int(R * s)
    out = sil(LEAD_S) + name_pcm[a[0]:a[1]] + sil(GAP_S) + cmd_pcm[b[0]:b[1]] + sil(TAIL_S)
    return out, {"name_ms": (a[1] - a[0]) * 1000 // R, "command_ms": (b[1] - b[0]) * 1000 // R,
                 "name_at_s": LEAD_S, "command_at_s": round(LEAD_S + (a[1] - a[0]) / R + GAP_S, 3), "total_s": round(len(out) / R, 3)}

# ───────────────────────────── pre-validation decision (one decision point)


def verdict(rows, kw):
    """rows: [{"text": …, "error": bool}] → ("PASS" | "FAIL" | "UNVERIFIED", why)"""
    valid = [r for r in rows if not r.get("error")]
    ok = sum(1 for r in valid if kw in r.get("text", ""))
    if len(valid) < MIN_VALID:
        return "UNVERIFIED", f"only {len(valid)} valid cloud answers (< {MIN_VALID}); {len(rows) - len(valid)} errors — fixture not verified"
    if ok >= PASS_SHARE * len(valid):
        return "PASS", f"cloud heard «{kw}» in {ok}/{len(valid)} valid answers"
    return "FAIL", f"cloud heard «{kw}» in only {ok}/{len(valid)} valid answers (need ≥ {int(PASS_SHARE * 100)}%) — the CLIP is unreadable, not the app"


def _call(key, model, wav, prompt):
    body = {"contents": [{"role": "user", "parts": [{"inlineData": {"mimeType": "audio/wav", "data": base64.b64encode(wav).decode()}},
                                                     {"text": prompt}]}],
            "generationConfig": {"temperature": 0, "maxOutputTokens": 256}}
    req = urllib.request.Request(f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
                                 data=json.dumps(body).encode(), headers={"Content-Type": "application/json", "x-goog-api-key": key})
    try:
        with urllib.request.urlopen(req, timeout=40) as r:
            j = json.loads(r.read())
        return "".join(p.get("text", "") for p in j["candidates"][0]["content"]["parts"] if not p.get("thought")).strip(), None
    except Exception as e:
        return "", f"{getattr(e, 'code', '')} {type(e).__name__}".strip()


def check(clip, out):
    key = os.environ.get("GEMINI_API_KEY", "").strip()
    meta = json.load(open(out, encoding="utf-8")) if os.path.exists(out) else {}
    wsrc = open(WAKE_KT, encoding="utf-8").read()
    name = name_from_config(wsrc)
    cmd = json.load(open(os.path.join(CLIPS, "manifest.json"), encoding="utf-8"))["cmd_clock_owner"]["says"]
    kw = keyword(cmd)
    prompt = wake_prompt(name, velora_alias(wsrc), prompt_rule(open(FAST_KT, encoding="utf-8").read()))
    rows = []
    if key:
        with tempfile.TemporaryDirectory() as d:
            w = os.path.join(d, "c.wav"); write_audio(w, read_pcm(clip)); wav = open(w, "rb").read()
        for m in MODELS:
            for i in range(REPS):
                t, err = _call(key, m, wav, prompt)
                if err and err.startswith("429"):
                    time.sleep(20); t, err = _call(key, m, wav, prompt)   # one patient retry per call on a per-minute quota answer
                rows.append({"model": m, "rep": i, "text": t, "error": err})
                time.sleep(PACE_S)
    v, why = verdict(rows, kw) if key else ("UNVERIFIED", "no GEMINI_API_KEY in this job")
    meta.update({"check": {"verdict": v, "why": why, "keyword": kw, "name": name, "prompt": "app wake prompt (GeminiClient.transcribe)",
                           "calls": rows}})
    s = json.dumps(meta, ensure_ascii=False, indent=1)
    if key:
        s = s.replace(key, "***")
    open(out, "w", encoding="utf-8").write(s)
    print(f"wake fixture pre-check: {v} — {why}")
    for r in rows:
        print(f"  {r['model']} #{r['rep']}: {('ERROR ' + r['error']) if r['error'] else '«' + r['text'] + '»'}")
    return {"PASS": 0, "FAIL": 2, "UNVERIFIED": 3}[v]


def build(out_clip, out_json):
    wsrc = open(WAKE_KT, encoding="utf-8").read()
    name = name_from_config(wsrc)
    man = json.load(open(os.path.join(CLIPS, "manifest.json"), encoding="utf-8"))
    ok, why = manifest_check(man, name)
    if not ok:
        print("::error::wake fixture: " + why); return 2
    pcm, info = compose(read_pcm(os.path.join(CLIPS, "wake_owner.flac")), read_pcm(os.path.join(CLIPS, "cmd_clock_owner.flac")))
    write_audio(out_clip, pcm)
    info.update({"name": name, "command": man["cmd_clock_owner"]["says"], "sources": ["clips/wake_owner.flac", "clips/cmd_clock_owner.flac"]})
    json.dump({"build": info}, open(out_json, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("wake fixture built:", json.dumps(info, ensure_ascii=False))
    return 0

# ───────────────────────────── table tests


def selftest():
    n = 0
    for src, want in [('    const val DEFAULT_PHRASE = "سارا"\n', "سارا"), ('const val DEFAULT_PHRASE="X Y"', "X Y")]:
        assert name_from_config(src) == want, src; n += 1
    try:
        name_from_config("val OTHER = 1"); raise AssertionError("missing DEFAULT_PHRASE must raise")
    except ValueError:
        n += 1
    for man, name, ok in [({"wake_owner": {"says": "سارا"}}, "سارا", True), ({"wake_owner": {"says": "سارا"}}, "مینا", False), ({}, "سارا", False)]:
        assert manifest_check(man, name)[0] == ok, (man, name); n += 1
    for cmd, kw in [("ساعت چنده؟", "ساعت"), ("  هوا چطوره", "هوا"), ("ساعت،چنده", "ساعت")]:
        assert keyword(cmd) == kw, cmd; n += 1
    T = 0.02 * 32768 + 1
    for pcm, want in [([0] * 1600, None), ([0] * 1600 + [int(T)] * 160 + [0] * 1600, (1600 - 800, 1600 + 160 + 800)),
                      ([int(T)] * 160 + [0] * 3200, (0, 160 + 800)), ([0] * 3200 + [-int(T)] * 160, (3200 - 800, 3360))]:
        assert speech_span(pcm) == want, (len(pcm), speech_span(pcm), want); n += 1
    name_pcm = [0] * 1600 + [8000] * 3200 + [0] * 1600
    cmd_pcm = [0] * 800 + [8000] * 6400 + [0] * 4800
    out, info = compose(name_pcm, cmd_pcm)
    assert info["name_ms"] == 300 and info["command_ms"] == 500, info
    assert len(out) == int(R * LEAD_S) + 4800 + int(R * GAP_S) + 8000 + int(R * TAIL_S), len(out)
    assert out[int(R * LEAD_S) + 800] == 8000 and out[0] == 0; n += 2
    ok = lambda t: {"text": t, "error": None}
    er = {"text": "", "error": "429 HTTPError"}
    for rows, want in [
        ([ok("ولورا، ساعت چنده؟")] * 4, "PASS"),
        ([ok("ساعت چنده")] * 3 + [ok("تو چنده")], "PASS"),          # 3/4 = 75 %
        ([ok("ساعت چنده")] * 2 + [ok("تو چنده")] * 2, "FAIL"),       # 2/4
        ([ok("ولورا، صبح‌بخیر.")] * 4, "FAIL"),                      # runs 51033414792/51045586795: the old clip, 0/39
        ([ok("ساعت چنده")] * 2 + [er] * 2, "UNVERIFIED"),            # 2 valid < MIN_VALID: never a pass on quota errors
        ([er] * 4, "UNVERIFIED"),
        ([ok("ساعت")] * 3 + [er], "PASS"),
        ([ok("")] * 3 + [er], "FAIL"),
    ]:
        assert verdict(rows, "ساعت")[0] == want, (rows, verdict(rows, "ساعت")); n += 1
    p = wake_prompt("سارا", False, " R.")
    assert "«سارا»" in p and "(Velora)" not in p and " R." in p; n += 1
    assert "(Velora)" in wake_prompt("x", True, ""); n += 1
    assert prompt_rule('const val PROMPT_RULE = " A " +\n        "B."') == " A B."; n += 1
    print(f"wake_clip selftest: {n} table rows OK")


if __name__ == "__main__":
    a = sys.argv[1:]
    if a == ["--selftest"]:
        selftest(); sys.exit(0)
    if len(a) == 3 and a[0] == "build":
        sys.exit(build(a[1], a[2]))
    if len(a) == 3 and a[0] == "check":
        sys.exit(check(a[1], a[2]))
    sys.exit(__doc__)
