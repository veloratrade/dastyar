# Velora 2.32.5 (vc95): fixes from the 2.32.4 device log, root-cause audit of existing natural-talk features, personality-spec gaps

Source: the owner's SM-A266B (Android 17, SDK 37), 2026-12-20 15:54–16:01, full «عیب‌یابی صدا» and the short app log
(copies without secrets: `docs/specs/evidence/device-2.32.4-audio-diag.txt`, `device-2.32.4-app-log.txt`; the old 12:21 crash:
`crash-2.30.1-12-21.txt`). User spec: `docs/specs/personality-voice-spec.md`.
Tests: `app/src/test/java/ir/dastyar/agent/Device2325Test.kt` (+ all earlier tests). UI untouched (no layout/asset change).

**Nothing here was tested on the phone.** Items marked *hypothesis* are the best explanation from the log, not proven.

## خلاصه‌ی فارسی
- «سارا + دستور» در یک نفس: پیش‌صدا دیگر به ۱٫۵ ثانیه بریده نمی‌شود (تا شروع اسم/جمله)، و اگر رونویسی ابری اولِ دستورِ Vosk را
  نداشت دیگر اجرا نمی‌شود: یک بار کل صدا دوباره رونویسی، وگرنه فقط فرمان سریع پخش، وگرنه یک سؤال کوتاه.
- بیدارباش بی دستور (رونویسی خالی/خطا/لغو) مثل «اسم تنها»: «جانم؟» ذخیره‌شده و ۸ ثانیه گوش دادن؛ هر بستن گفت‌وگو حالا علتش را ثبت می‌کند.
- آهنگ خود ولورا با پژواک خودش مکث نمی‌شود: آستانه‌ی بالاتر تا AEC واقعاً آماده شود و مکث فقط بعد از ۴۰۰ میلی‌ثانیه شواهد گفتار.
- درخواست دوم رونویسی/جواب از زمان‌های واقعی اخیر (ذخیره‌شده) و نه ۱٫۵/۲٫۵ ثانیه‌ی ثابت ⇒ فراخوانی کمتر.
- ساختن صدای سلام‌ها وقتی بیدارباش شروع شد عقب می‌افتد؛ سلامِ «باز کاری با … داری؟» دیگر بله/نه نیست و «ببین گوش بده» «آره» حساب نمی‌شود.
- بازبینی ریشه‌ای: «نه » در «خونه/می‌تونه» اصلاح حافظه حساب می‌شد (فراخوانی اضافه)، «را » در «سارا» رسمی، «فوت» در «فوتبال» غم،
  «وای» در «وای‌فای» تعجب؛ صدای ذخیره‌شده‌ی سلام بعد از اصلاح تلفظ کهنه می‌ماند؛ اسم خود دستیار «شخص» سلام می‌شد؛ لحن خنثی ثبت نمی‌شد.
- شخصیت: هفت حال تازه (+ناامیدی)، نشانه‌ی نرم صدا (سرعت/بلندی نسبت به پایه‌ی خود کاربر)، لحن و طول جواب بر اساس حال، چهار سطح خنده،
  مکث/نفس فقط در دستورالعمل صدا، قاعده‌های تازه‌ی پرامپت (بله‌قربان‌گو نباش، ادعای بی‌شاهد نه، «منظورم این نبود»، جواب کوتاه).

## 1. Inline command lost (15:57:50–15:58:06)
- Evidence: `command capture done: 12600ms (pre-roll 1500ms of 6000ms [vosk times did not match, energy cut], after hit 11100ms) … inline=true`;
  cloud STT «اینا تایپ کرده بود…» vs Vosk «سارا آهنگ رو قطع کن برو توی تلگرام درحالی‌که اینو تایپ کرده…»;
  `second-stage: name missing but transcript matches vosk command … → accept`; `route: task (long request (23 words))`.
- Cause (a): the pre-roll cut. `WakeLead.keepFromName` returns null when the name start + 300 ms pad does not fit in the buffer.
  The buffer (`utter`) was reset by the previous Vosk final at 15:57:45, so the name was at its very start: need ≈ 61 frames, available 60
  → null → energy cut, which stops at the first 600 ms pause (`GAP_FRAMES = 6`) → 1500 ms. *Hypothesis* for the exact numbers (Vosk word
  times are not in the log), but every branch that prints «vosk times did not match» is this null.
- Cause (b): `WakeVerify.decideWithVosk` accepted on ≥ 2 shared words anywhere — a tail match.
- Fix: `WakeLead.keepFromNameInline` (inline only: may be longer than the energy cut, up to 10 s; a pad-only overflow keeps the whole buffer),
  `WakeLead.keepFramesInline` (energy cut to the utterance start with 1.2 s gaps) — `WakeWordService`; the whole available pre-roll is also kept
  and passed as `wakeFullPcm`. `WakeVerify.coversStart` (one of the first 3 content words of the Vosk command must be in the transcript and the
  first shared word may skip ≤ 25 %; function words ignored) → new `Decision.MISSING_START` → `AgentService`: re-transcribe the full captured
  audio once (6 s cap); if it covers the start use it; else if the Vosk command is a safe local media command (`MediaCommands.parse`) run only that
  locally; else ask «اولِ حرفت رو درست نشنیدم؛ یه بار دیگه بگو؟». The truncated text is never executed.
- Tests: `inlinePreRoll_keepsTheWholeCommandStart`, `wakeVerify_tailOnlyTranscriptIsNotAccepted`.

## 2. Silent dead wake (15:58:55)
- Evidence: `command capture done: 5500ms … voiced=0ms … inline=true … inline words after name=false`, `plan: …cloud_stt_wake_clip`, `stt gain`
  at 15:58:56.177 (STT started), then **no** `latency: stt` line, and the wake loop resumed at 15:58:59 (session over). `crashes: 0`.
- Cause: *not proven*. The only way to leave the session loop between the STT start and its `latency: stt` line without an error record is a
  `CancellationException`: either the session was cancelled from outside (`endVoiceSession` — nothing logged its caller) or a stray cancellation
  (e.g. an internal timeout) escaped the STT coroutine and ended the whole session silently.
- Fix: (a) the STT block converts a stray `CancellationException` (session job still active) into an STT error; (b) a wake turn with no transcript
  (error/stray cancel) or an empty command after the name now behaves like a bare-name wake: cached «جانم؟» + 8 s listening (`WakeEmpty`; also
  replaces the old «بله؟ نشنیدم، دوباره بگو.» Live line for an empty transcript); (c) evidence for next time: every session end logs
  `session: ended … stage=… cancelled=…`, a wake session that ended with nothing spoken logs `ended without any reply`, and
  `endVoiceSession` logs its caller (`SessionTrace`).
- Test: `emptyWakeCommand_greetsLikeBareName`. Next log decides between external cancel (caller line) and stray cancel (`stt: stray cancellation`).

## 3. Own music paused by its own echo (15:54:51, 15:55:37)
- Evidence: onset rms 3160 vs thr 1118 (2.8×, above the 2.5× warm-up factor) and onset rms 712 vs thr 383 after `ERLE≈3.9dB` counted as
  «converged» (≥ 3 dB); both turns `voiced=300ms`, snr 5.3/6.1, empty STT, player paused ~4 s.
- Fix: `OwnAecTap.onsetReady` = delay locked and (warm filter or ERLE ≥ 6 dB) (`OwnEchoPause.aecReady`); warm-up factor 2.5 → 3.0; over own
  playback the onset no longer pauses the player — `OwnEchoPause.Gate` pauses only after 400 ms of voiced evidence (loud, zcr 0.015–0.28, and the
  AEC removed < 45 % of the frame = near-end). If the capture ends first, the music is never paused (logged `own playback NOT paused`).
- Test: `ownEcho_doesNotPauseOwnMusic`. Thresholds are heuristics, untested on the phone; a very short real command over music («بعدی») is
  still captured and handled, just without pausing.

## 4. Latency/quota: hedges on nearly every turn
- Evidence: `stt: no answer … after 1504/1502/1503ms → second request` with answers at 2.4–2.7 s; `quick: … after 2500ms → hedged` with the
  model answering at 2.9–4.0 s; `calls today … total 119`. The app had restarted at 15:54:11.
- Cause: latency samples lived only in memory (every app start = cold start → 1.5 s), cold needed 3 successful samples of the primary, and the
  quick hedge was max(2.5 s, 1.4×EWMA).
- Fix: `SttLatency` keeps the last 12 (latency, audio length) samples per model, persisted in `Prefs.latencyState` (numbers only) and loaded once
  per process; hedge = p75 of length-normalised latency (150 ms per audio second) × 1.4, 2.0–4.2 s (STT) and 2.5–6 s (quick). Early 1.5 s hedge
  only with no samples at all or within 10 min after an STT timeout. After > 4.5 min idle the shared pool is evicted before the request (fresh
  connection without a second request). A winning quick hedge records the primary's loss. Log line `stt: hedge after Nms (adaptive…)`.
- Test: `hedge_adaptsToMeasuredLatencyAndPersists` (+ updated expectations in earlier tests still hold).
- **Not done:** skipping the post-turn STT using the live transcript (plan-2.30 §6). The live transcript has no confidence score, no context
  vocabulary and runs on a different model; using it as the command text could execute misheard commands. Left for a measured follow-up.

## 5. Minor
- (a) `Socket closed / not cached (incomplete audio)` at 15:55:02 and 15:55:15: a wake started while greetings were generated in the
  background. Now «idle» also means no wake hit being captured (`WakeWordService.hitInProgress`); an incomplete item while not idle stops the batch
  (`PrefetchDefer`), logs `deferred`, and retries 30 s later. Test: `prefetch_defersWhenAWakeStarts`.
- (b) 15:56:41 `context greeting answer verdict=yes text=«ببین گوش بده»`: «بده» is in the yes-word list. The person greeting is no longer a
  yes/no question («جانم؟ اگه با … کاری داری بگو.»), the greeting answer uses `GreetAnswer.verdict` (only a pure short yes/no counts; a command is a new
  request and is not routed as a confirmation). The «person» in that greeting was «سارا» = the wake name itself (see audit). Test:
  `greetingAnswer_commandIsNotAYes`.
- 12:21 crash: `PatternSyntaxException … \{([^{}\n]{1,70})}` in `StageDirections` — from 2.30.1, fixed since 2.30.2 (brace escaped). Confirmed in
  source; `audit_icuCrashOf1221IsFixed` guards it; `icu_regex_check.py src` 274 literals, 0 bad.

## 6. بازبینی ریشه‌ای قابلیت‌های موجود (root-cause audit of existing features)
Traced in code, path by path. «wired» = reaches every reply path that should use it.

| feature | wired? | bug found | cause | fix / test | evidence |
|---|---|---|---|---|---|
| `CorrectionCue` / `LearnCues` (gradual learning) | yes (AgentRunner.afterTurn, task+quick; not local fast paths — by design) | **yes**: «برو خونه…»، «می‌تونه…»، and a bare «نه» were «corrections» | substring `"نه "` matched word endings; CORRECTION has no rate limit ⇒ one extra extraction model call per such turn (quota) | whole-word «نه» with ≥ 2 other words; clear correction phrases; `audit_correctionCueNoLongerFiresOnWordsEndingInNe` | code; consistent with 119 calls/day (*hypothesis* that it contributed) |
| `StyleMirror` | yes (clean owner turns, prompt line) | **yes**: «را » counted formal inside «سارا/چرا/برا»; «اره» inside «دوباره» | substring cue counting | whole-word `StyleMirror.hasWord`; `audit_styleAndMoodMatchWholeWords` | code |
| `UserMood` cue lists | yes (ToneGuard in `onReply`) | **yes**: «فوتبال»→SAD (no laugh, gentle), «وایسا/وای‌فای»→SURPRISE; «خخخخ» (4) not humor | substring match / fixed-length laugh cues | word-start match, short cues whole-word, laugh by regex; same test | code |
| ToneGuard / tone logging | finish/ask_user pass model tone + user text (task and quick) | no `tone` lines in the 2.32.4 log | *verified, not a bug*: neutral tone was never logged; local/canned replies pass no user text (neutral by design); Live ignores tone by design (2.30.1) | every decision now logged `voice: tone <id> (model=…, mood=…)` | log has 2 model replies (quick), both neutral or absent |
| Cached greetings + PronunciationDict | yes | **yes**: after «X رو Y بخون» cached greeting audio kept the old pronunciation forever | cache key = raw text only | key includes the final spoken form (`QuickKey`); one-time re-generation of cached greetings after update; test in `prefetch_defersWhenAWakeStarts` | code |
| `ContextGreeting` | yes (cached only) | **yes** (1) yes/no person greeting + «بده»=yes (item 5b); (2) person = assistant's own name | model's `person` field filled with the wake name | `ContextGreeting.isAssistant` filter; `greetingAnswer_commandIsNotAYes` | log 15:56:29 «باز کاری با سارا داری؟» with wake name «سارا» |
| `SpeechGuard` | verified OK: `speakImpl`, `speakQuick` (dirty check), `Expressive.LIVE/PLAIN.render` (Live + system-TTS fallback), `LivePayload.turn`, `tts.speak` | — | — | new sigh/pause cases in `moodHint_retract_andPromptRules`; `Speech2324Test.sourceScan_*` still guards entry points | code |
| `SpeechPrep` (+ homographs, ezafe) | verified OK on Live and system-TTS via `spokenForm` (switch read per call); greetings via prefetch | homograph context rules look at the whole reply (not the neighbour words) | design limit, not changed | — | code |
| `PastReference` | verified OK (task + quick prompts via `corefNote`, memory on + natural on) | — | — | existing tests | code |
| Structured memory (`FactKind`, `UserFacts`) | verified OK: persisted in encrypted prefs, read back into `systemBlock` (task + quick prompts) | — | — | existing `MemoryTest` | code |
| `NaturalTalk.promptBlock` | verified OK: both system prompts (task + quick) when natural on and language fa | — | — | `moodHint_retract_andPromptRules` | code |
| «گفت‌وگوی طبیعی» switch | verified OK: `SettingsActivity "ai.natural" → prefs.naturalTalk`, read at use time everywhere | — | — | — | log `settings naturalTalk=` when toggled |
| `LiveTranscript` | verified OK, display-only | — | — | — | log `live transcript ready in 687–990ms` |
| Context-greeting / reply-question yes/no path | partially | the generic `ReplyQuestion` path still uses `yesNoVerdict` (a command after Velora's own yes/no question may still be read as «yes»; the model gets a hint, not an action) | not changed in this build | — | — |

## 7. Personality / voice spec gaps (behind «گفت‌وگوی طبیعی»; provider-neutral, all in `Natural.kt`)
- Moods: + ANXIETY, TIRED, FRUSTRATION, CONFUSION, EXCITEMENT, RELIEF, CURIOSITY, DISAPPOINTMENT with colloquial cues. `UserMood.read` scores cues,
  returns a confidence (one signal = LOW, never certain); with no text cue the result is always NONE.
- Voice cues: `VoiceCues.voicedDbfs` (loudest 30 % of 20 ms frames) and words per voiced second, against `VoiceBaseline` (EWMA of the owner's
  clean turns, ready after 5, persisted as two numbers in `Prefs.voiceBaseline`). Fast+loud supports anger/frustration/excitement/happy,
  slow+quiet supports tired/sad/disappointment — only as +0.5 on a text cue. Logged `mood: read …`.
- Tone mapping (`ToneGuard`): tired/sad → GENTLE, anxiety/fear → REASSURING (slower), anger/frustration → FIRM_CALM, excitement → EXCITED;
  per-turn program note (`MoodHint`, «شاید/به احتمال زیاد…») asks the model for a shorter/softer/clearer answer; SpeechGuard drops it if echoed.
- Laughter: `Laugh` SUBTLE / CHUCKLE / FRIENDLY / ENTHUSIASTIC chosen from the user's humour strength; never on sad/fear/pain/anger/anxiety/
  frustration/disappointment/tired; once per 4 sentences (else smile), enthusiastic once per 8. Phone TTS: small pitch/rate change only.
  **Live cannot get a per-sentence direction without the 2.30.0 read-aloud risk**, so Live gets the four levels, sighs and expressive pauses
  only in its one-time `LIVE_RULE` system instruction and chooses from meaning; the chosen level is logged (`tone … laugh=…`).
- «نه نه گوش بده، منظورم این نبود»: `RetractCue` drops the pending question and adds a program note to abandon the wrong interpretation.
- Prompt rules: don't blindly agree (correct mistakes politely), no success claim without tool evidence, short answers for simple questions,
  facts vs assumptions in technical topics, transparent AI identity, no claims of real feelings, no emotional dependency.
- Tests: `mood_newKinds`, `mood_voiceCuesAreOnlyASoftSignal`, `tone_mapsMoodsAndLaughLevels`, `moodHint_retract_andPromptRules`.

## 8. Not done / limits
- Live-transcript-based STT skip (item 4) — not done, reason above.
- Root cause of item 2 not proven; the build adds the evidence lines and a safe fallback.
- Generic `ReplyQuestion` yes/no parsing still uses `yesNoVerdict` (table above).
- Mood from audio is energy/rate only (no pitch/prosody model); thresholds and the 400 ms pause gate are untested on the phone.
- Cached greetings are regenerated once after updating (new cache key): the very first wake after install may have no cached greeting (beep +
  listen, as in 2.32.2 when nothing is cached).

## 9. Device test steps
1. Install over 2.32.4. Open «عیب‌یابی صدا» once, then leave the phone idle ~1 min (greetings regenerate; look for `quick: … prepared`).
2. Say in one breath «سارا آهنگ رو قطع کن برو توی تلگرام». Expect the whole command executed; log: `pre-roll …ms of …ms [… inline]`. If the
   transcript lacks the start: `second-stage: transcript lacks the start … → re-transcribing` and `recover → …`; never a half command.
3. Say «سارا» then nothing (or a cough): expect «جانم؟» and listening, never silence. Look for `session: ended …` lines; if a wake ever ends
   silently again, send the log (`ended without any reply` + `endVoiceSession … from …`).
4. Play a song via Velora, stay quiet during the follow-up window: the song must not pause (`own playback NOT paused` / no `paused for
   listening`). Then say «بعدی» or «قطعش کن» over the music: it must still work.
5. Use Velora for several turns; `stt: hedge after ~2.8–4.2s (adaptive…)`, far fewer `second request`/`hedged` lines; compare «calls today».
6. After a song/person greeting, say a command («ببین گوش بده …»): log `context greeting answer verdict=none (new request)`.
7. Natural talk: say «خیلی خسته‌ام، فقط بگو ساعت چنده» (short, soft reply; `mood: read tired`), «استرس دارم» (reassuring), a joke with «خخخخخ»
   (laugh, `tone amused laugh=…`), «حالم بده» (no laugh), «نه نه گوش بده منظورم این نبود» after a wrong answer, «۲ و ۲ می‌شه ۵ دیگه؟» (polite correction).
8. Teach «ولورا رو وِلورا بخون», wait ~1 min idle, wake: the greeting uses the new pronunciation.
