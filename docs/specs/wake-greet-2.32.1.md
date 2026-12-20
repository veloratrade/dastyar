# Velora 2.32.1 (versionCode 91): human-like wake (greeting + patient listening), custom-name matching, owner-lock follow-ups

> **خلاصه‌ی فارسی:** بعد از گفتن فقط اسم («سارا»)، ولورا دیگر بی‌صدا خاموش نمی‌شود: یک سلام کوتاه و متنوع می‌گوید («جانم؟»، «بله؟»،
> «بله، بفرمایید.»، «جانم، بفرمایید.»، «در خدمتم.»، «سلام، چه کاری انجام بدم؟») و تا حدود ۸ ثانیه صبورانه گوش می‌دهد؛ اگر کسی حرفی
> نزد، آرام با صدای پایان بسته می‌شود. اگر دستور در همان نفسِ اسم گفته شود، سلامی گفته نمی‌شود. صدای سلام بعد از اولین بار روی گوشی
> ذخیره و فوری پخش می‌شود. اسم دلخواه با املاهای دیگر («ساره»، «صارا»، «Sara») شناخته می‌شود. قفل صدا: «بعدی/آره»ی کوتاه صاحب گوشی
> وسط گفت‌وگوی خودش (و روی آهنگ خودش با حذف پژواک ضعیف) دیگر نادیده گرفته نمی‌شود. خط تازه‌ی «عیب‌یابی صدا»: موتور، مدل، نمایه و
> آستانه‌ها. نمایه‌ی ناسازگار → یک جمله‌ی روشن برای ثبت دوباره. **ظاهر هیچ صفحه‌ای عوض نشده.** روی گوشی آزموده نشده.

## 1. Device report (SM-A266B, 2.32.0) and root causes found in code
| symptom (log) | root cause |
|---|---|
| 13:30:23 `wake: second-stage rejected (name absent from transcript)` → silent close | `WakeMatcher.verifyReason` matched a **custom** name only exactly (+ phonetic only for split words). Gemini writes «سارا» as «ساره»/«Sara»/… → "absent" → `WakeVerify.decideWithVosk` REJECT (no Vosk words after the name) → `break` with no word spoken. An empty transcript of a name-only clip was also REJECT. The transcript was never logged in the visible log. |
| bare name → beep/orb → closes, also on the lock screen | (a) with the owner-lock on, the wake turn whose transcript was only the name went through `secDropped` → `OwnerGate` "too short to verify" (new session) → IGNORE → `quietEnd; break`. (b) after a bare-name wake the *command* turn is a "new session" turn and must be VERIFIED; a short command (< 80 speech frames) is UNSURE → ignored → session closed silently. (c) the parallel name check of the `nameOnly` path could reject *after* the user had already said the command. No greeting existed (second beep or «بله؟» only when sounds were off). The lock screen uses the same paths. |
| 13:30:50 `owner-lock: turn ignored (too short to verify) speaker=UNSURE score=-0.03 frames=51` | `OwnerGate` accepted a short in-session follow-up only if `score ≥ reject`. The turn was a follow-up over Velora's own music with ERLE 2.2 dB (AEC barely working) → the CAM++ vector is mostly music → −0.03. Spec §3 says short follow-ups inside the owner's conversation are accepted unless clearly another voice; the score floor contradicted it. |
| engine unknown from the log | no line said which speaker engine (CAM++/Vosk) was used, whether the model/library were present, or the profile's engine/version/dimension. Incompatible profiles failed open (UNAVAILABLE → answered) or silently disabled the lock (unknown engine → empty profile). |
| stt 4–7 s with `+hedge` | fixed 3.5 s hedge: a slow primary model made a 1.4 s clip take 4.7 s. The 16.9 s clip after the bare name was mostly silence/noise sent as is. |

Could not be determined from the log: whether CAM++ actually loaded on the phone (2.32.1 logs it now). The −0.03 is explained by music
contamination regardless of engine; if `engine=` shows `Vosk` or `health≠ok`, re-enrolment is the fix.

## 2. Fixes
- **Custom name matching (stage 2):** `WakeMatcher.fuzzyName` — name key = phonetic + final vowel (ه/ی/ا → ا), one or two joined words,
  Latin transliteration (`latinMatches`: consonants equal, short vowels may be unwritten), one-letter distance only for names ≥ 5 letters.
  Default «ولورا» unchanged (still rejects «لورا»/«فلورا»/«Valora»). `VoiceText.stripWake` strips the same variants. Rejects log the transcript.
- **`GreetFlow`** (pure): bare name → `GREET_THEN_LISTEN`; name + command → `RUN_COMMAND` (no greeting). Stage-2 reject → greet when the
  transcript is empty or ≤ 2 words, or when stage 1 was strong (`WakeMatcher.strongHit`: name in Vosk's top final guess, passed from
  `WakeWordService` as `wakeStrong`); only a long transcript without the name and a weak stage 1 (TV) closes silently. The name-only
  parallel check rejects only in that same case.
- **Greeting** (`WakeGreeting`): 6 short lines, never the same twice in a row, only «جانم؟»/«بله؟» when called again within 60 s, «سلام…»
  only after 30 min. Spoken with `Speaker.speakQuick`: first time via the normal engine (Live), audio cached per voice in `files/quick/`,
  then played locally (~50 ms, no network). Then listening waits **8 s** for speech; silence → normal end chime.
- **Owner-lock and the bare name:** the bare-name wake turn is not gated (the wake moment is checked before the beep); the first command
  after it is checked on **name audio + command audio** (more speech → stronger vector). In a greeted session an UNSURE first command (not
  "other voice") is ignored but listening continues (max 2), instead of closing.
- **`OwnerGate`:** short in-session follow-ups of the owner are accepted unless REJECTED or closer to an active guest (no score floor);
  new `unreliableAudio` (follow-up over playback with ERLE < 3 dB or no AEC) → in the owner's session accepted unless REJECTED with ≥ 1.5 s
  of speech. New sessions unchanged (must be VERIFIED).
- **Diagnostics:** every session logs `owner-lock: engine=CAM++|Vosk… lib=loaded|missing campp-model=present|absent vosk-spk=… profile=v2/<engine>/dim<N>/<n>+<adapted> accept= reject= loo=… health=…`;
  `decideTurn` lines carry `engine=` and `audio=unreliable(…)`.
- **Incompatible profile** (`ProfileHealth`): not enrolled with the switch on, CAM++ profile but library missing, model file missing, unknown
  engine, dimension mismatch, legacy → at the next greeting one clear Persian sentence (every 12 h) + the existing re-enrol notification.
- **Speed:** hedge after `clamp(1.8 s + audio/4, 2.2 s, 3.5 s)` (`SttPolicy.hedgeMs`); clips ≥ 4 s have leading/trailing silence > 1 s trimmed
  (0.5 s margin, `SttTrim`) before transcription.

## 3. Visual impact
None. No new view, row or indicator. The greeting text appears only in the existing listening status line (where «بفرمایید…» was) and the
re-enrol sentence as a normal assistant reply.

## 4. Device check
1. Say only «سارا» (screen on, then locked): hear a short greeting, then say a command within ~8 s. Repeat quickly: the greeting gets shorter
   and changes. Say nothing: closes with the end chime after ~8 s.
2. «سارا آهنگ بذار» in one breath: no greeting, music starts. Then «بعدی» over the music: accepted.
3. «کپی گزارش صدا»: look for `owner-lock: engine=CAM++ … health=ok`, `wake: bare name (…) → greeting`, `latency: quick line local`,
   `second-stage rejected (…) text=«…» strong=… → …` if any.
