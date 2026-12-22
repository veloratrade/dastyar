#!/usr/bin/env python3
"""2.32.21: is the wake turn's wrong transcript the audio, the name in the clip, or the prompt? (diagnostic only, no app change)

    stt_ab.py <out.json> <label>=<wav> [<label>=<wav> …]     (GEMINI_API_KEY from the environment; never printed)

Sends each WAV to the same two quick models the app uses, with the app's two plain prompts (GeminiClient.transcribe):
  wake  = the wake-verify prompt (name instruction for the default name), as the wake turn sends it;
  plain = the same prompt without the name instruction.
REPS repetitions each (temperature 0 like the app). Writes every transcript and an «ok» flag (contains «ساعت») per call.
"""
import base64, json, os, sys, time, urllib.request

KEY = os.environ.get("GEMINI_API_KEY", "").strip()
MODELS = ["gemini-3.5-flash-lite", "gemini-3.1-flash-lite"]
REPS = 3
RULE = (" Write Persian speech ONLY in Persian (Arabic) script — never transliterate Persian words into Latin letters "
        "(e.g. write «آهنگ بذار», never «ahang bezar» or «hang bizzar»). Keep Latin letters only for genuine English brand or app names (YouTube, Telegram).")
BASE = ("Transcribe exactly what is said, in its original language and script (usually colloquial Persian). "
        "Output only the transcript, nothing else. If there is no clear speech, output an empty string." + RULE)
NAME = "ولورا"  # the app's default wake name, the one the synthetic clips say (gen_clips.py)
PROMPTS = {
    "wake": BASE + f" The assistant's name is «{NAME}» (Velora); only if the speaker clearly says that exact name, write it exactly as «{NAME}». "
                   "Never insert it otherwise, and keep similar-sounding words or other names exactly as they were said.",
    "plain": BASE,
}


def call(model, wav, prompt):
    body = {"contents": [{"role": "user", "parts": [{"inlineData": {"mimeType": "audio/wav", "data": base64.b64encode(wav).decode()}},
                                                     {"text": prompt}]}],
            "generationConfig": {"temperature": 0, "maxOutputTokens": 256}}
    req = urllib.request.Request(f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
                                 data=json.dumps(body).encode(), headers={"Content-Type": "application/json", "x-goog-api-key": KEY})
    try:
        with urllib.request.urlopen(req, timeout=40) as r:
            j = json.loads(r.read())
        return "".join(p.get("text", "") for p in j["candidates"][0]["content"]["parts"] if not p.get("thought")).strip()
    except Exception as e:
        return f"ERROR {getattr(e, 'code', '')} {type(e).__name__}"[:80]


def main():
    out, inputs = sys.argv[1], [a.split("=", 1) for a in sys.argv[2:]]
    if not KEY:
        json.dump({"skipped": "no GEMINI_API_KEY"}, open(out, "w")); return
    rows = []
    for label, path in inputs:
        if not os.path.exists(path):
            continue
        wav = open(path, "rb").read()
        for m in MODELS:
            for pn, p in PROMPTS.items():
                for i in range(REPS):
                    t = call(m, wav, p)
                    rows.append({"input": label, "model": m, "prompt": pn, "rep": i, "text": t, "ok": "ساعت" in t})
                    time.sleep(0.3)
    summ = {}
    for r in rows:
        k = f"{r['input']} | {r['model']} | {r['prompt']}"
        s = summ.setdefault(k, [0, 0]); s[0] += r["ok"]; s[1] += 1
    res = {"summary": {k: f"{v[0]}/{v[1]} contain «ساعت»" for k, v in summ.items()}, "calls": rows}
    s = json.dumps(res, ensure_ascii=False, indent=1).replace(KEY, "***")
    open(out, "w", encoding="utf-8").write(s)
    print(json.dumps(res["summary"], ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
