# Velora 2.32.8 (vc98): fixes from the 2.32.7 device log (SM-A266B, Android 17, 19:20–19:23)

Status (2026-12-20, Tehran): same branch `hark-2.32.7`, PR #21 → `main`. **Not tested on the phone.** Not merged — merge only with the owner's
explicit approval. Rules: `docs/specs/policy-rules.md` (§1 rows added, §5 new, §6 self-echo). Tests: `Policy2328Test` (table-driven) +
updated `Policy2327Test`. Evidence: `docs/specs/evidence/device-2.32.7-audio-diag-19-20.txt`, `device-2.32.7-app-log-19-20.txt`.

## خلاصه‌ی فارسی
- **B (اثبات‌شده):** قطع کاذب ۱۹:۲۱:۰۴ دو علت داشت: (۱) تأخیر پژواک ۱۲۸ میلی‌ثانیه دیرتر از مُهرها بود و تا ۲ ثانیه بعد اندازه گرفته نشد؛ پنجره‌ی
  تشخیص صدای کاربر فقط ۶ بلوک بعد از مُهرها را می‌دید ⇒ صدای خود ولورا «صدای کاربر» شد. حالا تا قفل تأخیر، پنجره‌ی پهن (۳۸۴ میلی‌ثانیه).
  (۲) «voice stopped at 78%» دروغ بود: ماشین حالت گفت‌وگوی هم‌زمان حالت لحظه‌ی باز شدن میکروفون (وسط کار، ساکت) را داشت، پس TTS قطع نشد و ۸ ثانیه
  صدای خود ولورا ضبط و رونویسی شد. حالا حالت لحظه‌ی تصمیم. و قانون پژواک (SelfEcho) پیش از هر قانون دیگر (دروازه‌ی صدا) و برای رونویسی بلند ۶۰٪.
- **C (اثبات‌شده):** امتیاز VERIFIED 0.50 در ۱۹:۲۲:۲۸ روی صدای تمیز (پخش مکث بود) به‌خاطر پرچم کل گفت‌وگو (`mediaFollowUp`) «آلوده» شد. حالا آلودگی
  فقط از همین ضبط (`ClipAudit`). «سارا»ی تنها وسط گفت‌وگو دیگر از دروازه نمی‌گذرد (چیزی اجرا نمی‌کند) و فرصت «دوباره بگو» را نمی‌سوزاند. امتیاز
  پذیرش روی صدایی که فقط آهنگ خود ولورا در آن است پذیرفته است (آهنگ شباهت را فقط کم می‌کند).
- **A (بخشی اثبات‌شده، بخشی فرضیه):** دو مورد از سه «رد» صاحب گوشی نتیجه‌ی B و C بود (فرصت «دوباره بگو» سوخت). امتیازهای پایین 0.14 و 0.30
  **اثبات نمی‌کنند** که صدا مال صاحب گوشی بود: 0.14 روی ۱٫۱ ثانیه‌ی تمیز در محدوده‌ی «صدای دیگر» سنجش CAM++ است و باند پایینش ۸ dB با هر چهار
  نوبت تأییدشده‌ی صاحب گوشی فرق دارد. آستانه پایین آورده نشد. تازه: اسم بیدارباش جدا سنجیده می‌شود و اگر VERIFIED بود دستور کوتاهِ اول (≥ مرز رد)
  پذیرفته است؛ صدای بلندِ «رد» که دو نیمه‌اش هم‌صدا نیستند ⇒ یک بار «دوباره بگو» نه سکوت. تضمین ۲.۳۲.۷ باقی است: نامطمئن هرگز صاحب گوشی نیست.
- **D (بخشی):** سلام ≤ ۲ کلمه («جانم؟»؛ ۳٫۱ ← حدود ۱ ثانیه، فرضیه)، «دوباره بگو» از صدای ذخیره‌شده، اتصال گرم‌شده دیگر پیش از رونویسی دور ریخته
  نمی‌شود. زمان خود رونویسی (۲٫۳–۵٫۷ ثانیه) زمان مدل ابری است و در این نسخه کم نشد (صادقانه؛ §D).
- **E:** قانون ۵ (`QuickSpeech`): جواب گفتاری مسیر سریع ≤ ۱۴ کلمه، فهرست بلند ⇒ سه قلم اول + «و چند کار دیگه.»؛ متن کامل روی صفحه می‌ماند.

## A. Owner falsely blocked
Owner turns in the log (accept 0.45, reject 0.33, enrolment LOO 0.85±0.04 → accept clamped to the engine max 0.45):

| time | text | frames | score | lowBand | 2.32.7 decision | why |
|---|---|---|---|---|---|---|
| 19:20:45 | «حسین بخیر» | 34 | 0.16 | −0.9 dB | REPEAT | 340 ms voiced at −41 dBFS (gain +18 dB), SNR 3.9 — too little speech |
| 19:20:56 | «چیکار دیگه انجام میدی» | 95 | 0.63 | −14.0 | OWNER | |
| 19:21:16 | (Velora's own reply, 8.4 s) | 0 | — | −30.3 | REPEAT | self-echo (B) — **used up the one re-ask** |
| 19:21:29 | «آهنگ بذار» | 108 | 0.14 | −21.8 | IGNORE | unsure + `retried` (because of 19:21:16) |
| 19:21:38 | «چه کار دیگه‌ای می‌تونی بکنی؟» | 89 | 0.46 | −9.1 | OWNER | |
| 19:21:59 | «سارا آهنگ بذار» | 99 | 0.47 | −13.8 | OWNER | |
| 19:22:08 | «سارا» | 0 | — | −11.7 | REPEAT | own music in the first 720 ms, 0 clean frames — **used up the re-ask** |
| 19:22:28 | «سارا بزن آهنگ بعدی» | 149 | 0.50 VERIFIED | −13.9 | IGNORE | flagged unreliable by the session flag although the player was paused (C) |
| 19:22:44 | (wake under playback, 9.6 s) | 475 | 0.30 | −18.0 | IGNORE (other voice) | see C |

Proven:
- The two silent IGNOREs of the owner's commands (19:21:29, 19:22:28) were caused by a **burnt re-ask** (B, C) and by the **session-level
  "unreliable" flag** (C), not by the voice scoring itself.
- "Short commands score low" is **not** supported by this log: 89–149-frame owner commands scored 0.46–0.63. The low ones are either far too short
  (34 frames, quiet) or anomalous (0.14 on loud clean audio, 0.30 on a 4.4 s voiced capture).

Hypothesis (not proven, so no threshold was lowered):
- 0.14 at 19:21:29 may not be the owner: our CAM++ measurement (`skills/tools/voiceprint_eval/results.txt`, 1.0 s clean) gives other speakers
  0.14 ± 0.09 and the same speaker 0.59 ± 0.08; its low-band energy (−21.8 dB) is 8 dB below every verified owner turn (−9.1…−14.0). It could also be
  the owner speaking much louder/differently after being asked to repeat. Accepting 0.14 would accept most other people.
- Gain normalisation would not help: CAM++ features are log-fbank with per-utterance mean normalisation, so a level change is removed anyway
  (reasoning, not measured on the phone). Scoring already uses voiced frames only (`SpeechSpan.voiced`, since 2.32.2).

Changes (all inside rule 1, one decision point `OwnerGate.decide`):
1. The re-ask is no longer spent by non-user audio: self-echo transcripts are dropped before the gate (B), name-only turns are not gated (C).
2. **Wake name scored on its own** (never joined): the bare-name wake's name clip is checked in parallel; VERIFIED on clean audio ⇒ the first
   command is treated like a short follow-up in a verified session (SHORT and ≥ reject ⇒ OWNER). An UNSURE (≥ 80 frames) command stays REPEAT.
3. **Mixed long clips**: a REJECTED clip with ≥ 400 frames is split into two halves by speech; if either half scores ≥ reject the clip is "mixed"
   (owner + TV/another voice) ⇒ UNSURE (one re-ask), never a silent "other voice".
4. Short log line now carries `lowBand`, `name=verified`, `mixed`, `verified over own music` for the next device test.

Rows: `Policy2328Test.gate_2328RuleTable` (log cases 19:20:45, 19:21:29 before/after, 19:22:28 before/after, 19:22:44), exhaustive
`gate_unsureIsStillNeverAnActionOwner`.

## B. Self-echo barge-in (speaker) — proven
Evidence: 19:20:56 `[duplex] mic open while working (task=true)` (Velora silent); 19:20:59.6 reply starts; 19:21:04.634 `candidate confirmed …
mode=feature nearEnd=true … ERLE=1.9dB`; decision line `TTS AEC … delay=0.0ms … warm=false`; 19:21:06.503 `AEC delay locked at 128.1 ms`
(2 s **after** the decision); 19:21:12.598 `live … 588480 bytes in 12941ms` (= the full reply, same size as the uninterrupted 19:21:52 reply);
interrupt capture 8000 ms with 7540 ms voiced; 19:21:16 transcript = the later part of Velora's own reply.

Causes (proven in code + log numbers):
1. `NearEndDetector` predicted the echo from the reference `lag … lag+6` blocks after the timestamp position (≤ 128 ms incl. the 32 ms margin).
   The real echo came 128 ms later than the timestamps (≈ 160 ms) ⇒ outside the window ⇒ Velora's own voice exceeded the "predicted echo" in
   several bands ⇒ `nearEnd=true` ⇒ FEATURE-mode barge-in.
2. `DuplexMachine` kept the state from when the mic opened (WORKING, not speaking). `confirmed()` therefore returned NONE, not STOP_TTS: Velora
   was **not** stopped, yet the log said "voice stopped at 78%". The capture recorded 8 s of Velora's own voice.
3. `SelfEcho` ran after the owner gate, so the gate's DIRTY ⇒ REPEAT came first; and its 80 % in-order share missed a long, imperfect echo
   transcript (≈ 70 %).

Fixes (decision points):
- `NearEndDetector.process(…, aligned)`: until the echo delay is measured in this capture (`AecStream.delayKnown` = `DelayLock.locked != null`),
  the prediction uses the reference maximum over the whole plausible range (24 blocks = 384 ms; `HIST` 16 → 24). Coupling is still learned on the
  narrow window. Synthetic test (`nearEnd_unknownDelayUsesWideWindow`, phone-speaker model, echo 128 ms late): echo-only false "near" blocks
  34.8 % (narrow, 2.32.7) → 3.9 % (wide); user speech still detected in 58.8 % of blocks (aligned: 66.7 %).
- `DuplexMachine.onset/confirmed(now, speakingNow)`: the live speaking state at the decision; the log says "voice NOT stopped" when it was not.
- **One self-echo rule before everything** (`SelfEcho.isEcho(transcript, spokenAtBarge, lastReply)`, called right after STT for any clip recorded
  while Velora spoke, and in `decideDuringTask`): ≥ 8 words ⇒ 60 % in order, 3–7 words ⇒ 80 % (unchanged), tokens equal across ZWNJ/suffix
  («برنامه ها» = «برنامه‌ها»). Dropped silently, no re-ask, the cut reply is replayed (2.32.6 behaviour).
- Not changed: ERLE itself (own NLMS 2–8 dB on this speaker). Hypothesis: with the delay unknown the NLMS also converges late; a delay seed from
  the last lock (`AecMemory.keepCorrection` dropped 128 ms because ERLE was low) is a candidate for the next version.

Tests: `nearEnd_unknownDelayUsesWideWindow`, `duplex_stopsTtsThatStartedAfterTheMicOpened`, `selfEcho_table` (19:21:16 text vs the reply —
the log shows only the first 80 characters of the reply; the rest of the reply in the test is reconstructed from the echo transcript).

## C. Owner commands during music ignored — proven
Evidence: 19:22:06 `own playback audible in the first 720ms` → clean part 700 ms, 0 speech frames → DIRTY → REPEAT for a bare «سارا»;
19:22:22 `capture start ownPlaying=false … held=OWN_PAUSED`; 19:22:28 `IGNORE (… again after asking to repeat) score=0.50 frames=149 …
audio=unreliable(own playback, weak AEC) … evidence=dirty`.

Causes (proven in code): `unreliable = mediaFollowUp && ERLE unknown/low` — a session flag (`mediaFollowUp` was never cleared on the REPEAT path)
and `ERLE = NaN` because nothing was playing; and the bare name used up the re-ask.

Fixes:
- Contamination comes only from **this** capture (`ClipAudit.forTurn(bytes, bargeIn, ownAudioMs, otherAudio)`): Velora's speech, Velora's own
  music (partial/whole), another app's audible playback without a reference (new `Result.otherAudio`). The session flag is gone.
- A clip contaminated only by Velora's own player is also scored as a whole; a **VERIFIED** whole-clip score counts (`Input.ownPlaybackOnly`),
  anything lower stays DIRTY (re-ask, never "other voice"). Reasoning: Velora's own music is not the owner's voice and lowers similarity; it cannot
  lift a stranger above accept (2.32.2 log: name+music 0.09). Not proven on the phone.
- Name-only turns mid-session are not gated (nothing to execute) ⇒ «جانم؟» and listen; the next command is gated.
- 19:22:44 (IGNORE "other voice" 0.30, 9.6 s after a wake under playback): **not** Velora's music — the player was paused 35 ms before the hit was
  logged and the scored part starts 1400 ms into the clip (`clip audit … scored 1400ms later`). The capture ran 8.5 s with a 300 threshold
  (long-term floor 198) and 4.4 s "voiced", so it very likely contains more than the command (another voice/TV/room sound) — hypothesis. With the
  mixed-clip row such a clip is now a re-ask, not silence.
- Media commands over Velora's own playback: the pause after 400 ms of speech leaves the rest of the command clean, so «سارا آهنگ بعدی» is scored on
  the clean part; a one-word command said entirely over the music gets one re-ask (music stays paused) and the clean repeat passes. **Owner
  decision (not done):** whether media control of Velora's own player may run without a voice check (a guest is already allowed to do it).

Tests: `clipAudit_perTurnTable`, gate rows, `nameOnlyTurnTable`.

## D. Latency
Measured in the log (before):

| step | 2.32.7 |
|---|---|
| bare-name hit → greeting audio | 645 ms |
| greeting «جانم؟ عصرت بخیر، بگو.» | 3091 ms (hit → listening 3680 ms) |
| end-of-speech wait | 600–780 ms |
| STT (1.5–3 s audio) | 2263–5737 ms; hedge fired 3× (after 2.7–3.8 s), never clearly earlier than the primary |
| quick model | 1311–3092 ms |
| TTS first audio (Live, prewarmed) | 623–655 ms |
| wake → first audio (with REPEAT) | 10265 ms; end-of-speech → first audio 3.8–9.5 s |

Root causes: the greeting length (proven); the cloud STT time itself (the model's response time; the voice check is already parallel and takes
46–229 ms — not a cause); the REPEAT line spoken through a fresh Live turn; a code path that evicted the freshly prewarmed connection before the
first STT after > 4.5 min idle (proven in code, not visible in this log).

Changes: greeting ≤ 2 words (`SelfLine.MAX_GREETING_WORDS` 5 → 2; «جانم؟», «بله؟», «در خدمتم.»); re-ask lines pre-built and played locally;
prewarm also warms the hedge pool and a successful prewarm prevents the idle eviction.

After (estimates, **hypothesis** until measured on the phone): hit → listening ≈ 1.5–2.0 s (was 3.7 s); re-ask ≈ 0.6 s sooner; end-of-speech →
first audio unchanged at ≈ 3.5–8 s because STT (2.3–5.7 s) + quick model (1.3–3.1 s) remain. The 8 s lost to the self-echo capture is gone.
Not done (next): stream the turn audio to a streaming transcriber and start the quick model on its final text (Live transcription already runs
during capture for display, but its accuracy on commands is unmeasured); decide the voice gate before STT for clean clips.

## E. Replies too long and repeated — proven (log)
19:20:59 / 19:21:39: 128-character list, 12.9 s of audio, twice (the second ask followed the self-echo confusion). New rule 5 (`QuickSpeech.fit`,
policy-rules §5) on the spoken text of quick-route answers only: ≤ 14 words; several sentences ⇒ whole sentences up to 14 words; a long first
sentence that is a list (≥ 4 items) ⇒ first 3 items + «و چند کار دیگه.»; a long sentence without a list is kept (cutting mid-clause is worse).
The full answer is still shown in the chat. Test: `quickSpeech_table` (19:20:59 reply ⇒ 13 words).

## Other findings in the log
- `onset hold: Velora's own sound (earcon until +-1797781859642ms …)` — log formatting with no earcon; fixed ("earcon none").
- The duplex log line claimed "voice stopped" without a stop (B2) — fixed.
- The barge-in candidate line now carries `aligned=` (delay measured or not).

## Untested on the device
Everything above, in particular: barge-in on the speaker with the wide window (fewer false cuts expected; real interrupts may need ~0.1–0.3 s more
evidence until the delay locks), TTS actually stopping when the reply started after the mic opened, the self-echo rule on real transcripts, the wake
name check (how often the bare name scores VERIFIED), mixed-clip halves, whole-clip score over Velora's music, greeting/re-ask latency, QuickSpeech
on real model replies, ICU regexes on the phone (sandbox libicu: 284 source + 102 inventory patterns, 0 bad).

## Phone test steps
1. Install over 2.32.7 (same key). Lock on («فقط به صدای من جواب بده»). Speaker, no headphones.
2. Owner: «سارا» ⇒ only «جانم؟»/«بله؟» (≈ 1 s), then «ساعت چنده؟» ⇒ answer. Log: `timing: hit→listening`, `owner-lock: OWNER`,
   `wake name check: … owner's name verified`.
3. Owner: «سارا» then a one-word command («بعدی» while music plays, or «آره» after a question) ⇒ accepted if the name was verified.
4. Owner asks «چیکار می‌تونی بکنی؟» ⇒ short spoken answer (≤ 14 words, list cut); full text on screen. Let it finish without talking ⇒ no
   `user speech confirmed`; if a false cut appears, the log must show `voice stopped` **and** Velora must actually stop.
5. Talk over a long answer ⇒ Velora stops at once and answers you.
6. Music: «سارا آهنگ بذار»; during the music «سارا» ⇒ «جانم؟» (not «صدات رو نشناختم»); «آهنگ بعدی» ⇒ next song. Also in one breath:
   «سارا آهنگ بعدی». Then «قطع کن».
7. **Second person:** after the owner's «سارا»/«جانم؟», a second person says a command ⇒ silence or once «صدات رو درست نشناختم…», then silence.
   Second person wakes by themselves and commands, and also speaks during music ⇒ never executed. Log: `IGNORE`/`REPEAT`, never `OWNER`.
8. Send «کپی گزارش صدا» after steps 2–7.
