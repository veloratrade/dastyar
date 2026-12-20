# Velora 2.32.6 (vc96): fixes from the 2.32.5 device logs

Source: the owner's SM-A266B (Android 17), 2026-12-20, two «عیب‌یابی صدا» exports and the short app logs (copies:
`docs/specs/evidence/device-2.32.5-audio-diag-17-19.txt`, `device-2.32.5-app-log-17-19.txt` (17:19–17:20),
`device-2.32.5-audio-diag-17-26.txt`, `device-2.32.5-app-log-17-26.txt` (17:19–17:26)). The re-sent crash file is the old 12:21
`StageDirections` ICU crash, fixed since 2.30.2 (`crash-2.30.1-12-21.txt`).
Tests: `app/src/test/java/ir/dastyar/agent/Device2326Test.kt` (+ every earlier test). New logic: `Device2326.kt`.
UI untouched (no layout, asset or text-on-screen change apart from the spoken/shown confirmation questions).

**Nothing here was tested on the phone.** "Proven" = shown by the log plus the code path; "hypothesis" = best explanation, not proven.

## خلاصه‌ی فارسی
- «اسکرین‌شات بگیر» گفتی، آهنگ پخش شد: (۱) رونویسی نوبت اول فقط «سارا سارا» بود و چون فقط اولین «سارا» برداشته می‌شد، کلمه‌ی «سارا» به‌عنوان
  درخواست به مدل رفت (اثبات‌شده). حالا اسم تکراری/«سارا جان» یعنی فقط اسم؛ اگر Vosk بعد از اسم حرفی شنیده بود یک بار بی‌زمینه دوباره رونویسی،
  وگرنه «جانم؟» و گوش دادن. (۲) حرفی که وسط صدای خود ولورا زدی با زمینه‌ی آهنگ‌ها «آهنگ بذارم» رونویسی شد و خودِ رونویسی آن را «حدسی»
  علامت زده بود (اثبات‌شده)؛ این‌که واقعاً «اسکرین‌شات» گفته بودی فرضیه است. حالا صدای آلوده بی آهنگ‌ها و بی نوبت‌های قبلی رونویسی می‌شود
  و هر «اقدام» از صدای آلوده/جمله‌ی حدسی یک بار بی‌زمینه دوباره رونویسی می‌شود؛ ناهم‌خوان ⇒ فقط یک سؤال کوتاه («آهنگ بذارم؟»).
  «اسکرین‌شات بگیر / عکس از صفحه» حالا مستقیم و بی‌مدل اجرا می‌شود.
- حرف وسط کار با صدایی که قفل صدا «رد» کرده بود (۰٫۲۴ < ۰٫۳۳) در صف رفت و اجرا شد (اثبات‌شده)؛ دیگر اجرا نمی‌شود، فقط ثبت.
- ولورا صدای خودش را قطع می‌کرد: صدای امضای «پایان کار» (۰٫۶۲ ثانیه) که درست پیش از جواب پخش می‌شود در مرجع حذف پژواک نبود و «حرف
  کاربر» حساب شد (شروع «حرف» پیش از اولین صدای Live؛ اثبات‌شده تا حد لاگ). حالا تا پایان صدای خود ولورا و ۸۰۰ میلی‌ثانیه‌ی اول جواب
  بی مرجع، قطع پذیرفته نمی‌شود؛ و اگر قطع‌کننده پژواک خودش بود، جواب دوباره گفته می‌شود.
- «توقف»ها: فقط از چهار مسیر لمسی می‌آیند (دکمه‌ی ✕ سربرگ، «توقف» کارت کار، تپ روی اُرب وقتی کار در جریان است، لمس طولانی گوی شناور)؛
  هیچ دستور صوتی stopAgent صدا نمی‌زند (اثبات‌شده از کد). کدام یکی بود معلوم نیست؛ حالا هر توقف منشأ و وضعیت را ثبت می‌کند.
- «نشنیدن»: هر جمله‌ای که Vosk شنید حالا با ۵ حدس اول و سطح صدا (dBFS، قله، درصد بریدگی) ثبت می‌شود (قبلاً فقط هر پنجمی و بی متن)؛
  «ساره/ساری» برای «سارا» در مرحله‌ی ۱ پذیرفته می‌شود (با تأیید ابری)؛ بهره‌ی ملایم برای صدای آرام فقط برای Vosk؛ آستانه‌ی ضبط دستور
  دیگر از صدای خود کاربر ساخته نمی‌شود.
- فهرست توانایی‌ها بعد از برداشت اشتباه ⇒ یک سؤال کوتاه؛ درخواست دوم رونویسی بعد از نصب ۲٫۵ ثانیه (نه ۱٫۵) و تطبیقی از اولین نمونه.
- هر نوبت حالا متن نهایی، مسیر، ابزار اجراشده و جواب را در «عیب‌یابی صدا» ثبت می‌کند.

## 1. Name-only wake transcript went to the model (17:19:36–17:19:47) — proven
- Evidence: `command capture done: 5600ms (pre-roll 3700ms of 4600ms … inline) … voiced=500ms thr=1016 … inline words after name=true`;
  `second-stage ok (9 chars, 5600ms audio) text=«سارا سارا» vosk=«بودی سارا سارا داده بود دعای اجبار دروغ»`; `route: quick (short (1 words))`;
  model 4.7 s; `speak: 29 chars`.
- Cause (proven in code): `VoiceText.stripWake` removes only the first name occurrence, so `text0 = «سارا»` was not blank and was sent to the
  model as a one-word request instead of the bare-name greeting path. Why the cloud STT returned only the names (dropping 3.7 s of the pre-roll
  speech Vosk heard as «داده بود دعای اجبار دروغ») is a *hypothesis*: either the command was quiet (see §9, threshold 1016) or garbled.
- Fix: `NameOnly.stripAll` (all leading names, repeated), `NameOnly.isNameOnly` (only name + vocative fillers such as «جان», «خب», «ببین»;
  «سلام» deliberately not a filler, so «سارا سلام» keeps its local presence reply). In `AgentService`, a wake turn whose transcript is name-only
  and whose Vosk text had real words after the last name (`NameOnly.voskHadMore`: ≥ 2 words or one ≥ 4 letters) is re-transcribed once without
  context and without the wake hint (`gemini.transcribe(full wake audio, null)`, 6 s cap). Still name-only/empty ⇒ cached «جانم؟» + listening.
  Never a model call with the bare name. Log: `wake transcript is only the name … → retranscribe/greet/use_retranscript`.
- Test: `nameOnly_repeatedNameIsNeverAModelRequest`.

## 2. «آهنگ بذارم» on an echo-contaminated barge-in started music (17:19:50–17:20:01)
- Evidence: `voice stopped at 67%`; `clip audit: barge-in during Velora's own speech → contaminated`;
  `context: confidence=0.90 uncertain=آهنگ بذارم→آهنگ بذارم(0.90) structured=true vocab=76 turns=6`; `route: quick (device command (2 words))`;
  `[player] local music … start` 17:20:00.8.
- Cause: proven that (a) the context STT flagged the *whole phrase* as uncertain, (b) `SttConfirm.decide` only asks below confidence 0.5 or for
  "sensitive" (call/message/payment) text, so a media action ran, and (c) the context vocabulary includes the 15 most recent song titles and the
  last 6 chat turns (`sttVocabulary`, `SttContext.Request`). That the user actually said «اسکرین‌شات بگیر» and the bias produced «آهنگ بذارم» is a
  *hypothesis* (the user's report; the audio is not in the log).
- Fix: (1) contaminated clips (barge-in over Velora's speech, or own playback at the start) are transcribed with the vocabulary minus song titles,
  no previous turns and no pending question (`ActionSafety.contextFor`; log `contaminated clip → context without recent songs/turns`).
  (2) `ActionSafety` gate before any local media route or model call: if the text is an action (`MediaCommands`, `FastIntent`, `ScreenshotIntent`,
  `RequestRoute.isDeviceCommand`) **and** (clip contaminated **or** the uncertain guess covers ≥ half the phrase), the same audio is re-transcribed
  once plainly; agreement (≥ 75 % shared words or the same media/screenshot action) ⇒ run; otherwise one short question about the *unbiased* text
  («اسکرین شات بگیر؟» / «آهنگ بذارم؟») through the existing `sttConfirmPending` path; «آره» runs it (local media fast path first), «نه» ⇒
  «باشه، دوباره بگو». Log: `action check (…): context «…» vs plain «…» → ask/run`.
  (3) Screenshot: the route already existed only through the model (`global_action(screenshot)` in `ActionExecutor`, hides the orb, API ≥ 28).
  New local intent `ScreenshotIntent` / `FastIntent.Intent.Screenshot` («اسکرین‌شات/اسکرین شات/اسکرینشات/screenshot بگیر», «عکس از صفحه»,
  «از صفحه عکس بگیر»; not «اسکرین رکورد», not «…نشون بده/بفرست/پاک کن») → `global_action(screenshot)` without a model call; the reply is the
  verified tool result. `RequestRoute.deviceCmd` also knows «اسکرینشات/عکس از صفحه».
- Not done: queued during-task text (`transcribeDuringTask`) is already plain (no context bias) and is not re-gated.
- Tests: `actionSafety_contaminatedOrUncertainActionIsVerified`, `screenshot_isALocalOneStepCommand`.

## 3. REJECTED speech during a task was queued and executed (17:19:57–17:20:09) — proven
- Evidence: `turn check: speaker=REJECTED score=0.24 frames=118` (reject < 0.33), clean audio (energy mode, nothing playing until 17:20:00.8),
  `during task: OWNER (owner session: not clearly another voice)`, `ENQUEUE (fallback)`, run at 17:20:09.
- Cause: `OwnerGate.decide` in an owner session only ignores a turn when `clearlyOther` (≥ 200 frames); 118 frames fell through to OWNER.
- Fix: `OwnerGate.Input.duringTask`; during a task, REJECTED on clean, reliable audio with ≥ `SpeakerVerify.MIN_FRAMES` (80) frames and
  score < reject ⇒ IGNORE `during task: below reject on clean audio (not executed)`; logged with the transcript. Main conversation turns keep the
  2.32.2 safe policy (short owner turns score 0.04–0.41). Contaminated audio is still never "another voice".
- Test: `ownerGate_rejectedDuringTaskIsNotExecuted`.

## 4/B. `endVoiceSession(userStopped=true) from AgentService.stopAgent:318` (17:20:09, 17:24:09, 17:24:15, 17:24:28, 17:26:35)
- Code (proven): `stopAgent` has exactly four callers, all touch: main header ✕ (`VeloraMainScreen.stopBtn`, shown in place of the settings
  button while a task runs), task card «توقف», `OrbTap.STOP_TASK` (orb tap while thinking and a task runs) and the floating orb long-press
  (`OrbStage.exit`). Voice stop words never call it (`VoiceText.classifyTurn → END_SESSION` breaks the loop; the trace would not name stopAgent),
  no notification or media-button path calls it. So the queued 17-char text at 17:20:09 was **not** a local stop rule; the stop came 143 ms after
  `route: quick (short (5 words))`, before any model answer.
- Which touch it was is **not proven**. 17:24:09 (stage=stt, no task running) excludes the orb tap (it would be `END_SESSION`, logged from
  MainActivity) and probably the header/card buttons (visible only while a task runs) — *hypothesis*: floating-orb long-press. The music stop at
  17:20:12 has no player log line (pause/stop were never logged); *hypothesis*: a tap on the music disc/card.
- Fix: evidence only (no behaviour change, because no false trigger is proven): `stopAgent(reason, source)` logs
  `stopAgent from <main header stop button | task card stop button | orb tap while a task is thinking | floating orb long-press> (task running,
  session, speaking, voice state, queue, request)`; orb tap END_SESSION is logged too.
- Test: `diagnostics_stopSourceAndTurnText`.

## A. Self-interruption (17:25:05 «voice stopped at 11%», 17:26:33 «12%») — proven as far as the log goes
- Evidence: `speak: 40 chars` 17:25:05.574 → `candidate onset rms=12638 thr=489 ref=-1 mode=energy` at 05.821 → confirmed 05.922 →
  `live … first audio in 570ms` at **06.251** (after the "barge-in"). Same at 17:26:33.446 → onset 33.685, Live first audio 34.114. Both turns
  used tools (device command / task step 4), so `onReply` played `Sounds.done` (`velora_earcon_done.wav`, 620 ms, peak −6 dBFS) right before
  `speak`. The earcon is a `MediaPlayer` sound and is not in the barge-in echo reference (`ref=-1`). At 17:25:13 the interrupt transcript was
  `self-echo, ignored` and the reply was lost.
- Fix: `Sounds.ownSoundUntil` (every Velora earcon); `SelfSoundHold.hold` in both barge-in loops (`AudioCapture.duplexListen`, legacy): no onset
  while an own earcon plays (+250 ms) and during the first 800 ms of Velora speech while the TTS reference is not live (`ref < 0`). With a live
  reference (the real 17:19:50 barge-in, ref=2119) nothing changes. After a self-echo interrupt the cut reply is spoken again (whole reply if
  < 35 % was played, else the rest). Logs `onset hold: Velora's own sound …`, `self-echo cut the reply at N% → replaying …`.
- Test: `selfSoundHold_earconAndUnreferencedStartDoNotBargeIn`.

## C. Capability list after a misunderstanding
- Evidence: the user's paste («ببخشید، اشتباه متوجه شدم. من می‌تونم کارهای زیادی انجام بدم… هر چی لازم داری بگو تا انجام بدم.»). 2.32.5 did
  not log transcripts or replies, so which request (17:25:20 or the 23.8 s / 46-word task at 17:25:59) and what the model was given cannot be
  reconstructed — *not proven*.
- Fix: prompt (`NaturalTalk.promptBlock`, `RetractCue.HINT`): after «منظورم این نبود» one short specific question (≤ 12 words), never a
  capability list unless asked. Deterministic guard `CapabilityGuard` in `onReply`: a capability-list reply when the user did not ask «چه کارهایی
  می‌تونی…» is replaced by «ببخشید، اشتباه فهمیدم. دقیقا چی می‌خواستی؟» (after a correction) or «دقیقا چی کار برات انجام بدم؟»; logged.
  Every reply is now logged (`turn: reply «…»`).
- Test: `capabilityList_isReplacedByOneShortQuestion`.

## 5. Diagnostics (what was heard and done)
- `[stt] path=… text=«first 80 chars»` for every turn (wake, normal, barge-in, queued); `turn: route <mode> (<why>) text=«…»`;
  `turn: route local <tool> (fast intent)`; `action: <tool> (action/query/who…) → <result>` for every tool; `action: local media …`;
  `duplex: queued request text=«…»`, `queue → next request (text «…»)`, during-task decision with text; `turn: reply «…»`.
  Privacy note: these lines contain what the user said; they stay in the local diagnostics the user copies.

## 6. Hedges after install — proven
- Evidence: first run of 2.32.5 (17:19): STT hedged at 1.5 s 4×, quick at 2.5 s 3× within a minute; still at 1.5 s at 17:24:08 and 17:25:01.
- Cause: the persisted store (new in 2.32.5) was empty on the first run, and the adaptive path needed `MIN_SAMPLES = 3` samples of the
  **primary** model; when the hedge wins, the primary is cancelled and gets only one "loss" sample per turn, so the cold 1.5 s stayed for many
  turns. Quick: no samples ⇒ fixed 2.5 s.
- Fix: no samples and no recent timeout ⇒ seeded 2.5 s (STT, or the audio-length default if longer) and 3.5 s (quick); adaptive from the first
  sample (`HEDGE_MIN_SAMPLES = 1`; model ordering still needs 3); 1.5 s only within 10 min after a real STT timeout. The hedge line now always
  logs the reason: `stt: hedge after Nms (seeded|adaptive|after-timeout, n samples of <model>, …)`. `Device2324Test` expectation updated
  (cold = seeded 2.5 s by request).
- Test: `hedge_seededAfterInstall_adaptiveFromFirstSample`.

## 9. "It doesn't hear me, quiet or loud" (wake misses)
- Evidence: many `final: name not in N guesses (… closest word distance 2–3)` (17:20:27–17:22:59; 16:14–16:29 in the 2.32.4 log), but the text
  and the level were never logged, and only every fifth final was logged at all (`frame % 5 == 0`). Turn captures show the owner's speech at
  −30…−34 dBFS before gain (`stt gain +10.7/+13.5/+9.9 dB`). The wake path uses VOICE_RECOGNITION (platform AEC on, NS/AGC off) with no
  software gain. At 17:19:36 the command threshold after the name was 1016 because the "noise" was the p25 of the last 3 s, which was the user's
  own speech.
- Root cause: **not proven** (misheard vs too quiet vs not said cannot be told from the 2.32.5 log). What the code proves: (b) stage 1 accepted
  only exact/phonetic spellings — «ساره»/«ساری» (other final vowel) were rejected although stage 2 accepted them since 2.32.1.
- Fix: (a) every final with words is logged with the first 5 Vosk guesses (40 chars each) and `[voiced −xx dBFS, peak, clipped %, vosk gain]`;
  (b) `WakeMatcher.spotFuzzy` / `nameKeyMatch`: custom names only, other final vowel, only when cloud verification is on; such a hit is never
  "strong" (`strongHit` unchanged ⇒ cloud check decides; default «ولورا» stays strict); `hasWordsAfterWake/textAfterWake/nameStartSec` accept it;
  (c) `WakeLevel`: when the median voiced level of recent sentences is below −32 dBFS, the Vosk feed (only) gets a constant gain to −24 dBFS, max
  +12 dB, soft limiter (logged `vosk input gain …`); clipping is measured and logged, loud speech is never boosted; (d) the command-capture noise
  floor is min(p25 of 3 s, p10 of 15 s) (logged when it differs). Turn-capture VAD (`noise=59 thr=153`) already follows the floor and caught
  −30…−34 dBFS speech in these logs — unchanged.
- Test: `wake_levelLogFuzzyNameGainAndNoiseFloor`.

## 10. Not done / limits
- Exact cause of the lost screenshot command (§1/§2) and of the wake misses (§9): the next log (transcripts + guesses + levels) decides.
- Which touch triggered the stops (§4): next log names it; no gesture timing was changed (would be a UI change).
- The capability-list request (§C) cannot be identified from the 2.32.5 log.
- Vosk gain thresholds, the 800 ms hold and the action re-check are heuristics, untested on the phone; the action re-check costs one extra STT
  call only for contaminated/uncertain action turns. Partial (non-final) fuzzy name hits also go to cloud verification.

## 11. Device test steps
1. Install over 2.32.5. Say «سارا سارا» and stop: expect «جانم؟» + listening, never a model reply. Log: `wake transcript is only the name … → greet`.
2. «سارا اسکرین‌شات بگیر» (one breath) and, separately, «سارا» … «عکس از صفحه بگیر»: screenshot in the gallery, no model call
   (`route local global_action (fast intent)`, `action: global_action (action=screenshot)`).
3. While Velora is answering, interrupt with «اسکرین‌شات بگیر»: either it runs, or you hear one question («اسکرین شات بگیر؟»); never music.
   Log: `contaminated clip → context without …`, `action check …`.
4. Ask for something that makes Velora act (e.g. «یه آهنگ بذار» then «آلارم ۷ صبح بذار»): the done chime + reply must play to the end
   (`onset hold: Velora's own sound`), no `voice stopped at 1x%`.
5. Have someone else talk while Velora works on a task: `during task: IGNORE (during task: below reject …)`, nothing queued.
6. Wake test, quiet and loud: say «سارا» softly from ~1 m, normally, and loudly close to the phone, 5× each; send the log. Each miss now shows
   `guesses «…»` and `[voiced … dBFS, peak …, clipped …%]`; a gain line appears if your speech is consistently quiet. Try «ساره» too.
7. After any unwanted stop, send the log: `stopAgent from <source>`.
8. Say something wrong on purpose, then «نه نه منظورم این نبود»: one short question, no capability list.
9. First minutes after install: `stt: hedge after 2500ms (seeded …)` then `adaptive`; far fewer `second request` lines.
