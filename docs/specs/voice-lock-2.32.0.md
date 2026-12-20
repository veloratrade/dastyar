# Velora 2.32.0 (versionCode 90): owner-voice lock + 5-minute guest pass

> **خلاصه‌ی فارسی:** با کلید موجود «فقط به صدای من جواب بده» (همان ردیف قبلی تنظیمات؛ ردیف تازه‌ای اضافه نشد)، ولورا حالا به
> **هیچ صدای دیگری** جواب نمی‌دهد: کلمه‌ی بیدارباش، دستورها، ادامه‌ی گفت‌وگو، حرف وسط کار و جواب «آره/نه» همه با صدای ثبت‌شده
> سنجیده می‌شوند. صدای ناشناس کاملاً نادیده گرفته می‌شود (نه جواب، نه گفتار، نه صدای پایان) و فقط یک خط با امتیاز در «عیب‌یابی صدا»
> (برچسب `owner-lock`) ثبت می‌شود. صاحب گوشی می‌تواند بگوید «به این صدا جواب بده»: صدای بعدیِ متفاوت گرفته می‌شود و **دقیقاً ۵ دقیقه
> از همان لحظه** جواب می‌گیرد؛ «دیگه به اون جواب نده» زودتر تمامش می‌کند؛ پایانش با صدا گفته می‌شود. مهمان نمی‌تواند به کسی اجازه بدهد،
> تنظیمات یا صفحه را دست بزند یا به حافظه برسد؛ تماس/پیام مهمان فقط با «آره»ی صوتی صاحب گوشی.
> علت امتیازهای ضعیف ۲.۲۹ (۰٫۲۹–۰٫۴۵): خود مدل گوینده‌ی Vosk (x-vector تلفنی ۸ کیلوهرتزی برای diarization) + روش امتیاز و کف آستانه‌ی
> ۰٫۴۵ که بالاتر از شباهت خود نمونه‌های صاحب گوشی بود. حالا موتور اصلی CAM++ (sherpa-onnx، روی گوشی) است، ثبت صدا ۸ جمله در
> موقعیت‌های مختلف است، امتیاز «مرکز + بیشترین شباهت» و آستانه برای هر کاربر از پراکندگی نمونه‌های خودش ساخته می‌شود.
> **کاربر باید صدایش را دوباره ثبت کند** (۸ جمله؛ مدل ۲۷ مگابایتی یک بار دانلود می‌شود). **روی گوشی آزموده نشده.**

## 1. What the user asked for
- After enrolment the assistant responds to **no other voice**: wake word, commands and the continued conversation are all gated by
  speaker verification. Unknown voice → completely ignored, logged with its score in «عیب‌یابی صدا».
- Owner-only command «به صدایی که الان می‌شنوی جواب بده» / «به این صدا/شخص جواب بده» (+ natural variants) → the next *different*
  speaker is captured and allowed for exactly 5 minutes from that moment; owner can end it early («دیگه به اون جواب نده»); spoken
  confirmation on grant and on expiry/end; owner always allowed; guest cannot grant others / change settings / do risky actions.
- Owner scores were weak on the device (0.29–0.45 vs threshold 0.45 in 2.29.x) → improve accuracy first, report the trade-off honestly.
- Fallback when the owner is falsely rejected: touch/typing in the app always works for whoever holds the phone (phone lock = boundary).

## 2. Root cause of the weak owner scores (2.27–2.31)
| cause | evidence |
|---|---|
| **The embedding model.** `vosk-model-spk-0.4` is Kaldi's *callhome diarization* x-vector: 8 kHz telephone band (`mfcc.conf`: `--sample-frequency=8000 --high-freq=3700`), trained for clustering 1.5 s segments, scored here by plain cosine (no PLDA). | Measured on real speech (§3): same-speaker cosine on 1–2.5 s commands only 0.32–0.53; other speakers 0.15–0.30. Equal-error rate 10–15 % in quiet, **23–31 % with noise/reverb**. |
| **Threshold above the owner's own spread.** accept = mean pairwise similarity of the 4 samples − 0.12, floored at **0.45**. The user's samples had pairwise mean 0.41 (min 0.33) → accept 0.45 = higher than his own samples resembled each other. | Old method on the dataset: owner false-reject **50–94 %** for 1–2.5 s commands (§3 table). Matches the device log (0.29–0.45). |
| **Scoring against single short samples** (mean of the 2 best of 4 cosine values). Every enrolment sample is one noisy 1–2 s phrase; a centroid averages the noise out. | Fused centroid score: +0.05–0.10 for the owner, impostors unchanged. |
| **Channel mismatch.** Enrolment recorded without AGC/NS; most turns are captured with the phone's AGC/NS (`AudioCapture`: `agc = effects, ns = effects`). | Enrolment in 2.27 alternated only wake/session sources, both without effects. |
| **Wake-only check missing.** The gate only ran after STT; the earcon and orb played for any voice, and REJECTED wake turns *spoke* «صدات رو نشناختم». | Code review (`AgentService` 2.31 `secDropped`). |
| **No embedding without the wake word.** `SpeakerEmbedder.embedShared` returned UNAVAILABLE when the wake service was off (session from the mic button) → speaker=UNAVAILABLE → answered. | Code review. |

## 3. Measurement (sandbox, honest scope)
Tools in `skills/tools/voiceprint_eval/` (`gen.py` segments, `embv.py` Vosk, `embs.py` sherpa-onnx, `analyze.py`, `tune.py`, `guest.py`; raw
output `results.txt`). Data: Mini-LibriSpeech dev-clean-2 (21 speakers, read English, 16 kHz). Per speaker: enrolment = 8 phrases of 2.5 s
(4 clean + 4 degraded), tests = 8 other utterances cut to 1.0/1.5/2.5/4.0 s, *clean* and *noisy* (random EQ tilt ±6 dB, low-pass 2.5–5 kHz,
250 ms reverb tail, babble of another speaker at −15 dB and white noise at −15 dB). Impostors = 3 segments of each of the other 20 speakers.
**This is not Persian, not the user's phone, not far-field**; real numbers on the device will differ. EER = equal error rate.

| engine / scoring | 1.0 s quiet | 1.0 s noisy | 1.5 s quiet | 1.5 s noisy | 2.5 s quiet | 2.5 s noisy | 4 s quiet | 4 s noisy |
|---|---|---|---|---|---|---|---|---|
| Vosk spk-0.4, old 2.31 method — owner FRR at its threshold | 82 % | 94 % | 50 % | 89 % | 23 % | 70 % | 5 % | 59 % |
| Vosk spk-0.4, EER | 12–15 % | 23–31 % | 10–11 % | 25–31 % | 5–10 % | 18–26 % | 4–7 % | 17–22 % |
| **CAM++ (3D-Speaker, sherpa-onnx), new method, EER** | **1.8 %** | **9.5 %** | **0.4 %** | **9.1 %** | **0.0 %** | **4.9 %** | **0.0 %** | **2.0 %** |
| WeSpeaker ResNet34 (same pipeline), EER | 1.8 % | 18 % | 0.8 % | 13 % | 0.7 % | 9.9 % | 0.9 % | 5.3 % |

At the shipped CAM++ thresholds (per-user accept = clamp(LOO mean − 2·sd, 0.30, 0.45), reject = accept − 0.12):

| test length | quiet: owner falsely ignored / stranger accepted | noisy: owner falsely ignored / stranger accepted |
|---|---|---|
| 1.0 s | 5 % / 0.6 % | 50 % / 1.0 % |
| 1.5 s | 0 % / 0.5 % | 21 % / 2.8 % |
| 2.5 s | 0 % / 0.8 % | 7 % / 4.2 % |
| 4.0 s | 0 % / 0.7 % | 2 % / 4.6 % |

Vosk fallback (only if the native library cannot load or the model never downloads), accept clamp(…, 0.34, 0.50): owner false-ignore
7 %/38 % (1.5 s quiet/noisy) and stranger accepted **13–32 %** → the Vosk fallback is a weak lock; the report and the enrolment screen say
so when it is used (log `engine=vosk-spk-0.4`).

Guest (one captured turn as the guest model, CAM++, threshold 0.36): quiet 2.2 %/0.8 % (guest false-ignore / third person accepted) for a
1.5 s capture; noisy 30–50 % / 5 % → a guest in a noisy room may have to repeat; every accepted long guest turn is added to the guest model.

**Trade-off in words:** in a quiet room a stranger is accepted about 1 time in 100–200 commands and the owner is almost never ignored for
commands ≥ 1.5 s. In noise (TV, street, far from the phone) the owner is ignored on 1 short command in 5 and 1 in 15 longer ones; a
stranger gets through about 1 time in 25–35. Very short follow-ups («آره», «بعدی», < 0.8 s of speech) cannot be verified by any of these
models; inside the owner's own conversation they are accepted when not clearly another voice (§4) — that is the weakest point.

## 4. Design
### 4.1 Engine and enrolment
- `SherpaSpeaker` (`SpeakerId.kt`): sherpa-onnx 2.0.4 static AAR (Apache-2.0, `app/libs/sherpa-onnx-static-2.0.4-arm64.aar`, arm64-v8a only,
  onnxruntime statically linked, needs only system libs, 16 KB-aligned), model `3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx`
  (27 MB, SHA-256 `53cab20b…4574b`) downloaded once from the sherpa-onnx GitHub release into `files/spk/` and verified. The embedding is
  computed on the voiced part only (`SpeechSpan`, energy VAD, 150 ms margin); `frames` = speech frames (10 ms).
- `SpeakerEmbedder.enrollEngine()`: CAM++ if the native library loads, else Vosk. Profiles carry their engine (`2#<engine>#…`); a turn is
  always embedded with the profile's engine. 2.27–2.31 profiles decode as **legacy Vosk** (still work, flagged weak → re-enrol notification).
- Vosk path fixed too: `embedForTurn` loads the speech model itself when the wake service is not running (kept 3 min).
- Enrolment (`VoiceEnrollActivity`): **8 phrases** (2–3 s each) with a situation hint (in hand ×4, phone on the table one step away ×2,
  quieter ×1, louder ×1), rotating three capture paths: wake path raw, conversation path **with the phone's AGC/NS** (like most turns),
  conversation path raw. Each sample needs ≥ 120 speech frames. Outlier sample (leave-one-out score < 0.15 or < mean − 3·sd) is dropped and
  one more phrase is asked. Result logged: pairwise mean/min, LOO mean ± sd, accept/reject.

### 4.2 Scoring and thresholds (`SpeakerVerify`, `SpkEngines`)
- score(v) = 0.7 · cos(v, centroid of unit vectors) + 0.3 · max cos(v, sample) over enrolled + adapted samples.
- Calibration from the user's own spread: LOO score of each enrolled sample vs the other 7 → mean μ, sd σ (floor 0.04);
  accept = clamp(μ − 2σ, engine min, engine max), reject = max(accept − margin, floor). CAM++: [0.30, 0.45], margin 0.12, floor 0.15;
  Vosk: [0.34, 0.50], margin 0.10. Weak profile: μ < 0.50 (CAM++) / 0.40 (Vosk), or legacy.
- Verdict: VERIFIED ≥ accept; REJECTED < reject (only with ≥ 80 speech frames); otherwise UNSURE.
- Gradual adaptation: a turn ≥ 160 speech frames, ≥ accept + 0.08, phone unlocked, **no guest pass active/awaiting** → added (max 8).

### 4.3 Gate (`OwnerGate`, pure; wired in `AgentService`, `WakeWordService`, `VoiceSecurityHub`)
| situation | decision |
|---|---|
| lock off (switch off or nothing enrolled) | as before |
| replay of a recording | ignored |
| owner VERIFIED | OWNER |
| guest pass awaiting, turn not the verified owner, transcript not empty | CAPTURE_GUEST (5 min start now) |
| guest active and the voice matches the guest (≥ 0.36 CAM++, ≥ 0.42 when short) better than the owner | GUEST |
| inside a conversation the owner started, < 80 speech frames, score ≥ reject, not closer to the guest | OWNER (short follow-up) |
| anything else (new conversation not verified, long but unsure, REJECTED, guest expired) | **IGNORED — no reply, no speech, no end earcon**; `owner-lock` log line with score/thresholds/guest state |
| speaker model unavailable (files deleted) | answered + logged (fail-open, otherwise the owner is locked out) |

- **Wake word:** at the hit, *before* the beep/orb, the hit audio is embedded on a side thread (the loop keeps recording). Clearly another
  voice (≥ 50 speech frames and below reject) → no beep, no orb, paused playback resumes, the loop re-arms. A bare name is too short to
  judge → beep as before; the command turn is then fully verified and an unknown voice ends the session silently.
- **Confirmations** («آره/نه» for risky actions, `listenYesNo`): a clearly other voice is ignored; while a guest pass is active or when the
  guest asked for the action, only the owner counts (long answer VERIFIED, short answer ≥ reject and closer to the owner than to the guest).
- **During-task speech** and barge-in turns use the same gate; if an ignored voice cut Velora's reply, the rest of the reply is spoken.
- «صدات رو نشناختم» is never spoken any more. Three ignored *unsure* turns within 10 min → the existing «صدات رو دوباره ثبت کن»
  notification (max every 6 h).

### 4.4 Guest pass (`GuestPass`, `GuestCommand`, `GuestPolicy`)
- Grant/revoke are parsed locally (`GuestCommand.parse`, no model call), only accepted from the **verified** owner. Grant targets must be
  someone present («این صدا», «صدایی که…», «این شخص/آقا/خانم/نفر»، «مهمون»، «صدای بعدی»، «کسی که الان داره حرف می‌زنه», «اجازه بده دوستم
  باهات حرف بزنه»…); «به علی جواب بده», «جواب پیام مریم رو بده», «به صدای من گوش کن» are *not* grants. Revoke: «دیگه به اون جواب نده»,
  «فقط به من جواب بده», «اجازه‌ی مهمان رو لغو کن»…
- Spoken: grant «باشه؛ به صدای بعدی که بشنوم، تا پنج دقیقه جواب می‌دم.», end «باشه؛ دیگه فقط به صدای خودت جواب می‌دم.», expiry (timer,
  not during a phone call) «پنج دقیقه تموم شد؛ از حالا فقط به صدای خودت جواب می‌دم.», nobody to revoke, guest tries to grant/revoke.
- If nobody speaks within 2 min after the grant, it lapses silently. A new grant replaces the previous guest. The guest voice vector lives
  only in memory (never saved).
- Guest permissions: answers, music/media control, alarm/timer, flashlight → allowed. Call / message / share / open URL / camera / video /
  schedule → Velora asks the **owner** «مهمان می‌خواد به … زنگ بزنه؛ اجازه می‌دی؟» and only the owner's voice «آره» (or a tap) approves;
  the tool's own confirmation is then not asked again. Screen control, settings, memory, files, scheduled-task management → refused
  («فقط صاحب گوشی…»). Guest turns never read or write memory and cannot teach pronunciations.

## 5. Visual impact (rule: approved main + chat pixel-identical)
- **No new settings row, no new indicator, no change to main/chat/settings/drawer.** The lock reuses the existing row «فقط به صدای من جواب
  بده» (Privacy & security) and «ثبت یا آزمایش صدای من». The guest timer is announced by voice only and shown in «عیب‌یابی صدا».
- Changed (not part of the approved designs, flagged): the **voice enrolment screen** (`VoiceEnrollActivity`, old UiKit screen) text —
  8 phrases, a situation line per phrase, download size 27 MB, legacy/weak hints, «مرز پذیرش» in the test result. Same components/layout.
- New chat lines (assistant messages in the existing bubble style) for grant/revoke/expiry.

## 6. What the user must do
1. Install 2.32.0. 2. Settings → حریم خصوصی و امنیت → «ثبت یا آزمایش صدای من» → «ثبت دوباره‌ی صدا» (internet once for the 27 MB model).
3. Say the 8 phrases where the screen says (in hand, a bit farther, on the table, quieter, louder). 4. «آزمایش» a few full sentences.
5. Make sure «فقط به صدای من جواب بده» is on. If Velora often ignores you, re-enrol in the place you use it most; typing and taps always work.

## 7. Not verified on a device
CAM++ native library load and speed on the SM-A266B (expected 30–120 ms per turn), model download from GitHub in Iran, real Persian
far-field scores, wake-hit check latency (beep delayed by the embedding time), guest flow end-to-end, expiry speech timing, confirmation
gating with short «آره». Live transcript under the orb still shows words of an ignored voice while it is recording (display only).
