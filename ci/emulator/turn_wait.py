#!/usr/bin/env python3
"""2.32.22 harness timing decisions (one decision point each, table-tested):

    turn_wait.py --selftest      table tests for every decision in this file

1. reply_wait_cap_s(audio_ms): how long the harness waits, after «capture end», for the app to finish the turn (its «[app] speak:» /
   «[turn] reply «» / error line). Replaces the fixed 9 s window of audio_turn. Root cause (run 51079657034 API 30 speech_flat_lock0):
   the first STT request got no answer in 3250 ms, the app sent its second request 3.77 s after capture end, and the harness read the log
   at 9 s — before the app's own deadline SttPolicy.deadlineMs(25620 ms) = 15 s ⇒ «no [stt] path=… text= line» was the harness, not the app.
   Cap = the app's worst case: first transcription (deadline) + §102 second opinion (same deadline) + the 4 s latin re-ask + REPLY_MARGIN_S.
   The deadline formula is read from the app source (SttPolicy.deadlineMs), never copied by hand.
2. wake_delivery(...): where the time between «clip start» and «[wake] HIT» went — delivery (the name reached the listener late) or the
   app (HIT long after the name arrived). Evidence only; the PASS rule (HIT ≤ 10 s after the clip start) is unchanged.
"""
import os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
STT_KT = os.path.join(ROOT, "app/src/main/java/ir/dastyar/agent/OnDeviceStt.kt")

# the app's turn is over when it speaks (reply, background line, error line) or reports that the turn ended without a reply
TURN_DONE_RE = r"\[app\] speak: |\[turn\] reply «|ended without any reply|\[session\] ended"
LATIN_REASK_S = 4.0     # AgentService: withTimeoutOrNull(4000) { gemini.transcribe(...) } (script fix re-ask)
REPLY_MARGIN_S = 10.0   # reply generation (local or model) after the text, before «[app] speak:»

_DEADLINE = re.compile(r"fun\s+deadlineMs\(audioMs:\s*Long\):\s*Long\s*=\s*\((\d[\d_]*)L\s*\+\s*audioMs\.coerceAtLeast\(0\)\s*/\s*(\d+)\)"
                       r"\.coerceAtMost\((\d[\d_]*)L\)")


def deadline_formula(src):
    """(base_ms, divisor, cap_ms) of SttPolicy.deadlineMs from the app source; raises if the formula changed shape"""
    m = _DEADLINE.search(src)
    if not m:
        raise ValueError("SttPolicy.deadlineMs not found in its known form — update turn_wait.py with the app")
    return int(m.group(1).replace("_", "")), int(m.group(2)), int(m.group(3).replace("_", ""))


def deadline_ms(audio_ms, formula):
    base, div, cap = formula
    return min(base + max(audio_ms, 0) // div, cap)


def reply_wait_cap_s(audio_ms, formula):
    """the one decision: the longest the app can legitimately take from capture end to its spoken answer"""
    d = deadline_ms(audio_ms, formula) / 1000
    return 2 * d + LATIN_REASK_S + REPLY_MARGIN_S


def app_formula():
    return deadline_formula(open(STT_KT, encoding="utf-8").read())


def wake_delivery(clip_start_s, name_in_clip_s, listen_start_s, vosk_name_start_s, hit_s):
    """splits clip-start→HIT into delivery lag (name reached the listener's stream late) and app time (name arrival→HIT).
    Vosk word times count samples since the listener's recognizer started, which reads in real time (AudioRecord)."""
    arrive = listen_start_s + vosk_name_start_s
    return {"delivery_lag_s": round(arrive - (clip_start_s + name_in_clip_s), 2), "app_hit_after_name_s": round(hit_s - arrive, 2),
            "hit_after_clip_start_s": round(hit_s - clip_start_s, 2)}


def selftest():
    n = 0
    real = 'fun deadlineMs(audioMs: Long): Long = (9000L + audioMs.coerceAtLeast(0) / 2).coerceAtMost(15_000L)'
    f = deadline_formula(real)
    assert f == (9000, 2, 15000), f; n += 1
    for bad in ("fun deadlineMs(audioMs: Long): Long = 9000L", "val x = 1"):
        try:
            deadline_formula(bad); raise AssertionError("must raise: " + bad)
        except ValueError:
            n += 1
    for audio, want in [(0, 9000), (2040, 10020), (4000, 11000), (12000, 15000), (25620, 15000), (-5, 9000)]:
        assert deadline_ms(audio, f) == want, (audio, deadline_ms(audio, f)); n += 1
    # run 51079657034 API 30 speech_flat_lock0: 25620 ms audio, second request at +3.77 s ⇒ the cap must exceed 15 s (the old 9 s did not)
    for audio, want in [(25620, 44.0), (2040, 34.04), (4000, 36.0), (0, 32.0)]:
        got = reply_wait_cap_s(audio, f)
        assert abs(got - want) < 1e-9 and got > deadline_ms(audio, f) / 1000, (audio, got); n += 1
    for line, done in [("[app] speak: 24 chars", True), ("[turn] reply «ساعت ۳» (success=true)", True),
                       ("[turn] ended without any reply: stage=after-stt", True), ("[session] ended (idle)", True),
                       ("[stt] hedge after 4200ms", False), ("[stt] path=gemini:x chars=0 audio=1ms text=«»", False),
                       ("[app] stt: no answer from m after 3250ms → second request", False)]:
        assert bool(re.search(TURN_DONE_RE, line)) == done, line; n += 1
    # run 51079657034 API 30 wake (listening 197.619, name at Vosk 48.99 s, HIT 249.430, clip start ≈ 233.3) vs run 51065926601 (PASS)
    for args, want in [((233.3, 1.0, 197.619, 48.99, 249.43), (12.31, 2.82, 16.13)),
                       ((416.83, 1.0, 404.765, 17.49, 425.271), (4.43, 3.02, 8.44))]:
        r = wake_delivery(*args)
        assert (r["delivery_lag_s"], r["app_hit_after_name_s"], r["hit_after_clip_start_s"]) == want, (args, r); n += 1
    print(f"turn_wait selftest: {n} table rows OK")
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        sys.exit(selftest())
    f = app_formula()
    print("SttPolicy.deadlineMs =", f, "cap for 25620 ms:", reply_wait_cap_s(25620, f))
