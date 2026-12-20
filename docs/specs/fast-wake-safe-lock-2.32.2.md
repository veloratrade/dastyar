# Velora 2.32.2 (versionCode 92): instant wake + safe owner-lock

> **خلاصه‌ی فارسی:** ۱) «سارا» تنها: همان لحظه گوی و سلامِ ذخیره‌شده (پخش محلی، بدون اینترنت) و بلافاصله گوش دادن؛ دیگر نه ۱٫۶–۳ ثانیه
> انتظار برای دستور، نه رونویسی ابری اسم. صدای سلام‌ها بی‌صدا از قبل ساخته می‌شود. پایان حرف زودتر (۶۰۰–۷۰۰ میلی‌ثانیه سکوت به‌جای
> ۷۵۰–۹۰۰)، مدل رونویسیِ سریع‌تر اول، زمان هر مرحله در «عیب‌یابی صدا» (`timing:`). ۲) قفل صدا: علت اصلی ردِ صاحب گوشی صدای آلوده بود
> (حرف وسط جواب ولورا با صدای خودش، اسمِ روی آهنگ در بافر بیدارباش، چسباندن آن اسم به دستور بعدی) و جمله‌های کوتاه (کمتر از ۱ ثانیه
> گفتار) که هیچ مدلی قابل اتکا نمی‌سنجد. حالا صدای آلوده اصلاً سنجیده نمی‌شود، فقط قاب‌های گفتار به مدل می‌رسد، و «صدای دیگر» فقط
> وقتی است که روی صدای تمیز، دست‌کم ۲ ثانیه گفتار، زیر مرز رد باشد. شروع گفت‌وگو با صدای کوتاه/آلوده پذیرفته و با نوبت تمیز بعدی
> سنجیده می‌شود. **یعنی قفل حالا برای جمله‌های کوتاه عملاً باز است (فقط ثبت در لاگ)** — صادقانه: روی این گوشی جمله‌ی کوتاه قابل تفکیک نیست.
> ظاهر هیچ صفحه‌ای عوض نشده. روی گوشی آزموده نشده.

## 1. Evidence (SM-A266B, 2.32.1, 14:00–14:03, CAM++ profile 8+1, LOO 0.85±0.04, accept 0.45, reject 0.33)

### Latency
| stage (log) | 2.32.1 | cause in code |
|---|---|---|
| hit → wake capture done | 1.5–3.1 s (`after hit 1600–3100ms`, `voiced=200–300ms`) | `WakeCapture`: after a name-only final hit it waits for a command; 200–300 ms of beep echo / music tail set `commandStarted` → `nameOnly=false` → slow serial path |
| wake clip → cloud STT | 1.85–4.6 s (often `+hedge`) | the name-only clip was transcribed by Gemini before anything else happened |
| STT → greeting first audio | 0.6–0.7 s, greeting done 2.2–2.8 s | first use of each greeting line goes through Gemini Live (`quick: cached …` afterwards) |
| hit → first audio | **5.9 / 6.7 / 7.5 s** | all of the above in series |
| end-of-speech silence | 750 ms (wake), 750–900 ms (turns) | `WakeEos`, `EndOfSpeech` |
| quick route model | 3.4 s, hedged after 2.5 s to the *same* model | fixed 2.5 s hedge doubles cost when the model is simply slow |
| first wake-hit voice check | 1416 ms | CAM++ model loaded lazily at the first check |

### Owner-lock rejections
| time | situation | score / speech frames | why it is not the owner's voice that was scored |
|---|---|---|---|
| 14:01:57 | barge-in 8.4 s during Velora's reply (ERLE 0 dB) | REJECTED 0.08 / 424 | clip overlaps Velora's own TTS (Live kept playing 12.6 s) → vector is mostly Velora's voice |
| 14:02:51, 14:02:56, 14:03:33 | wake hits under music | 0.12 / 50, 0.06 / 130, 0.15 / 53 → "IGNORED, no beep" | hit audio = wake-buffer pre-roll captured while the song played (own NLMS ERLE 6–10 dB) |
| 14:03:01 → 14:03:17 | bare name under music, then first command after greeting | REJECTED 0.09 / 436 | 4400 ms name clip (2300 ms music pre-roll) **concatenated** to a quiet clean 2960 ms command (−37 dBFS) |
| 14:03:25 | wake under music, name only | REJECTED 0.16 / 383 | 3100 ms music pre-roll; energy VAD counted music frames as "speech" (383) → looked like enough speech to reject |
| 14:00:53, 14:01:15, 14:01:21 | clean bare names | 0.04 / 42, 0.37 / 60, 0.12 / 54 | 0.4–0.6 s of speech: CAM++ is not reliable below ~1 s (spec 2.32.0 §3: 50 % FRR at 1 s noisy) |
| 14:01:06 | clean name+command | UNSURE 0.41 / 93 | 0.9 s of speech |
| 14:01:33, 14:02:08, 14:02:29 | clean longer turns | **VERIFIED 0.52 / 183, 0.51 / 117, 0.54 / 424** | correct; but only ~0.06 above accept |

**Root causes** (code + data):
1. **Contaminated audio was scored** — `AgentService.secDropped` embedded every clip whole: barge-in clips (own TTS), wake pre-roll from the wake ring buffer recorded during playback, and the bare-name clip was concatenated to the next command even when it was music. `SpeechSpan.analyze` took the span from first to last loud frame, so music between/around words was in the vector and counted as "speech frames" → `REJECTED` with "enough" frames.
2. **Short clips are inherently unverifiable** on this phone (0.04–0.41 for the owner's 0.4–0.9 s clips) yet a new session required `VERIFIED` → owner silently ignored.
3. **Enrolment/runtime domain mismatch**: 8 read sentences, 2–3 s, close to the mouth, one session → LOO 0.85 (too optimistic); runtime clean commands reach 0.51–0.54. The enrolment "conversation path" also had **AGC on** while real turns run `agc=false`. Adaptation needed `score ≥ accept + 0.08 = 0.53` and 160 frames → practically never adapted (profile shows 8+**1**). Mic source / sample rate are the same (VOICE_RECOGNITION, 16 kHz) — not a cause. Gain normalisation: CAM++ fbank + CMN is gain-insensitive; SoftAgc applies to STT only — not a cause.

## 2. Fixes
### Latency
- **`FastWake`** (pure): Vosk *final* result whose best guess is only the name, no playback, not energy-forced → `BARE_NOW`: the wake loop stops immediately, the orb shows, a **cached greeting PCM** plays locally (no beep when a greeting is cached — the greeting is the feedback), then listening (8 s). No wait for a command, **no cloud STT of the name** (stage 1 confident). `FastWake.nameOnlyAfterCapture`: other paths treat < 400 ms of loud audio with no Vosk words after the name as "name only" (was: beep echo = command).
- Name-only with confident stage 1 → cloud name check skipped; with weak stage 1 it still runs **in parallel** with listening.
- **Greetings are only ever played from cache** (`WakeGreeting.pick(…, available)`); missing ones are generated **silently** in the background (`Speaker.prefetchQuick`, `LiveTts.speak(silent = true)`) 15 s after service start and 4 s after every session. If none is cached yet: beep, then listen at once.
- End-of-speech silence: wake `WakeEos` 600/600/700 ms (was 700/750/900), turns `EndOfSpeech` 700 short / 600 flowing / cap 1200 (was 900/750/1400); the user's own learned pauses still extend it. Music grace 5 → 3.5 s.
- **`SttLatency`**: per-model EWMA of transcription time; the faster model goes first (only if > 20 % faster, ≥ 3 samples); the second request fires after 1.4 × the primary's typical time (1.6–3.5 s) instead of a fixed 2.2 s. Quick route: same-model hedge after max(2.5 s, 1.4 × typical) so a consistently slow model is not doubled on every turn.
- CAM++ extractor is warmed when the wake word starts listening (first check was 1.4 s).
- **`StageTiming`** log lines: `timing: hit→feedback`, `hit→greeting audio`, `hit→listening`, `end-of-speech→stt (end-of-speech wait …)`, `end-of-speech→first audio (stt→first audio …)`, plus `wake: plan: serial=…→… parallel=…`.

### Owner-lock (`ClipAudit`, `OwnerGate`, `SpeechSpan.voiced`, adaptation)
- **Never score contaminated audio** (`ClipAudit`): barge-in clips → not scored at all; turns that started while Velora's player was audible → scored only after it paused (+300 ms, `AudioCapture.Result.ownAudioMs`); wake clips under playback → only audio after the hit (+300 ms); the bare-name clip is joined to the command only when it was clean. A partial clip with < 80 clean speech frames counts as contaminated. Logged as `owner-lock: clip audit: …`.
- **Only voiced frames** go to CAM++ (`SpeechSpan.voiced`, 3-frame hangover) instead of the first-to-last-loud span.
- **Safe policy** (`OwnerGate.decide`):
  | situation | 2.32.1 | 2.32.2 |
  |---|---|---|
  | VERIFIED | owner | owner |
  | in the owner's session, anything not *clearly other* | short only | **answered** |
  | *clearly other* = REJECTED **and** clean **and** ≥ 200 speech frames (2 s) | — | ignored (in or out of session) |
  | new session, short / unsure / contaminated | ignored silently | **answered, `pending-verify`**; next clean turn is checked again (VERIFIED clears it, clearly-other is ignored) |
  | wake hit | ignored if ≥ 50 frames & < reject | ignored only if clean **and** ≥ 200 frames & < reject; **never under playback** |
  | yes/no confirmation (not guest-related) | needed score ≥ reject | accepted unless clearly other |
  | guest rules | — | unchanged |
- **Runtime-domain adaptation**: a turn is added to the profile when it is clean (no barge-in, no playback, not partial), ≥ 150 speech frames, VERIFIED (≥ accept + 0.03), phone unlocked, no guest; up to 12 adapted samples; with ≥ 3 adapted samples the runtime cluster scores separately (`score = max(fused(all), fused(adapted))`). Thresholds stay calibrated on the enrolment LOO.
- **Enrolment path = runtime path**: conversation-path phrases now record exactly like turns (VOICE_RECOGNITION, NS on, **AGC off**); wake-path phrases unchanged. Re-enrolment is optional (existing profile stays valid).

## 3. Expected latency per stage (estimates from the 2.32.1 log, not measured on 2.32.2)
| stage | 2.32.1 | 2.32.2 expected |
|---|---|---|
| hit → orb (+ beep if no greeting cached) | ~50–200 ms after the owner check | ~50–150 ms (bare name: no owner check) |
| hit → greeting audio (cached) | 5.9–7.5 s | **~100–300 ms** (local PCM, no network) |
| hit → listening | 7–10 s | greeting length + ~0.1 s (≈ 1.1–2.0 s) |
| end-of-speech wait | 750–900 ms | 600–700 ms |
| end-of-speech → STT | 1.5–4.6 s | 1.3–3.5 s (Gemini over the user's network is the floor) |
| STT → first answer audio | 0.7–5 s (route model 3.4 s + Live 0.7 s) | unchanged for model-routed answers; local media commands ≈ 0.1–0.5 s |
| end-of-speech → first answer audio | 4.3–7.8 s | **~2.5–5 s typical; < 2.5 s only for local commands or fast STT** — the target is not reachable while every turn needs a Gemini STT round trip from this phone |

## 4. Honest reliability of the lock after 2.32.2
- Owner's clean turns with ≥ 1.2 s speech scored 0.51–0.54 (VERIFIED). Owner's clean clips < 1 s: 0.04–0.41 — overlapping where a stranger would score, so **short clips cannot be gated on this phone** with CAM++. 2.32.2 therefore **fails open for short/contaminated audio** (answered, logged `pending-verify`) and only ignores a voice that is clearly another person on ≥ 2 s of clean speech.
- Consequence: a stranger saying a short command when the owner has not spoken is **answered** (sensitive tools still need unlock on a locked phone and the usual confirmations; guest rules unchanged). Long clean speech from someone else (another person talking ≥ 2 s) is still ignored when it scores below the reject line (0.33); in 2.32.0's offline test (LibriSpeech, not this phone) impostor scores sat mostly below that line, but that was not measured here.
- No impostor audio from this phone exists yet, so the false-accept rate on the device is **unknown**.

## 5. Visual impact
None. No new view, row or indicator. Only the listening status line text when no greeting is cached («گوش می‌دم…», an existing string).

## 6. Tests
`FastWake2322Test` (14 tests: fast-wake decision, name-only after capture, serial/parallel plan, cached-only greeting pick, stage timing with a fake clock, STT latency ordering/hedge, clip audit, contaminated/short/clear-other gate decisions from the real log values, wake-hit under playback, short "yes", adaptation from clean turns + runtime cluster, voiced-frame selection). Updated expectations (deliberate policy/threshold changes): `OwnerLock232Test`, `WakeGreet2321Test`, `V227SecurityTest`, `WakeEosTest`, `WakeV225Test`, `TurnTakingTest`, `AgentBehaviorTest`. 836 JVM tests / 90 classes green; ICU check 251 literals + 78 static, 0 bad.

## 7. Device check
1. Say «سارا» (quiet room): greeting within a blink, then speak. Log: `wake: bare name (vosk final…) → greeting now`, `timing: hit→greeting audio …ms`, `timing: hit→listening …ms`.
2. «سارا آهنگ بذار»; then «سارا» over the music → beep (never "IGNORED"), then command.
3. Interrupt Velora mid-reply → answered (`clip audit: barge-in … not scored`).
4. «کپی گزارش صدا»: `timing:` lines, `voiceprint adapted from a clean runtime turn` after a few longer clean commands, any `owner-lock … pending-verify`.

## 8. Not verified / not done
On-device timings; silent Live synthesis for the greeting cache (`silent=true` path) on the phone; that Vosk's final for a bare name arrives soon enough after the name (endpointing is Vosk's own); streaming/early STT (the Live transcript under the orb is still display-only — not used as the command text, quality unknown); impostor rates on this phone.
