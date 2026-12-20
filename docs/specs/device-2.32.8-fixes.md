# Velora 2.32.9 (vc99): fixes from the 2.32.8 device logs (SM-A266B, Android 17, 2026-12-20 20:10–21:16)

Status (2026-12-20, Tehran): branch `hark-2.32.9` from `main` (784f6e4 = 2.32.8), PR → `main`. **Not tested on the phone. Not merged** — merge
only with the owner's explicit approval for this version. Rules: `docs/specs/policy-rules.md` §7–§11 (+ additions to §1 and §5). Tests:
`Policy2329Test` (table-driven, rule × input) + updated `CallConfirmTest`, `Speech2324Test`, `V2253Test`. UI unchanged (layout/views untouched;
one new raw sound `velora_wait_soft.wav`).

Evidence (copied verbatim from the owner's «کپی گزارش صدا»):
- `docs/specs/evidence/device-2.32.8-audio-diag-20-10.txt` — full diagnostics 20:10–21:10 (959 lines)
- `docs/specs/evidence/device-2.32.8-app-log-20-14.txt` — short app log 20:14–21:08
- `docs/specs/evidence/device-2.32.8-confirm.txt` — short app log 21:11–21:16 (call confirmation «آره» not accepted)

"Proven" below means: shown by a log line and/or by reading the code path; "hypothesis" means plausible but not shown.

## خلاصه‌ی فارسی
- **۲ (اثبات‌شده):** متن زیر اُرب (رونویسی زنده‌ی `gemini-3.5-transcribe-live`) از ۲.۳۰ «فقط نمایش» بود و اجرا از رونویسی دیگری (رونویسی ابری با
  زمینه) می‌آمد. ۲۱:۰۸:۳۳: رونویسی اجرا «آهنگ‌تونو» بود (لاگ)، مدل سریع از همین تکه‌ی بی‌فعل `play_media` زد ⇒ آهنگ تازه («GolGol Chadori»
  به‌جای «Khato Neshoon») که صاحب گوشی «آهنگ بعدی» شنید؛ خود صاحب گوشی بعداً گفت «گفتم آهنگ رو قطع کن زد آهنگ بعدی» (Vosk، ۲۱:۰۹:۲۴). متن زنده
  در لاگ ثبت نمی‌شد (حالا می‌شود)، پس «روی صفحه آهنگو قطع کن بود» از گزارش صاحب گوشی است. پارسر محلی و تأیید و پیام قدیمی **مقصر نبودند**
  (مسیر محلی اصلاً اجرا نشد؛ `route quick`). قانون‌های تازه: §7 یک متن نهایی (روی صفحه = اجرا؛ ناهم‌معنا ⇒ هیچ کار، یک سؤال)، §8 هر اقدام
  پخش/صدا/صفحه باید از همان متن درآمدنی باشد (لاگ: «صدامش قشنگ تر» ⇒ زیاد کردن صدا ×۲، «هوای تهران چطوره؟» ⇒ باز کردن صفحه).
- **۳ (اثبات‌شده در کد؛ صدای واقعی را فقط صاحب گوشی شنیده):** رشته‌ی کد درست است («صدات رو درست نشناختم»). ولی (الف) متن به مدل Live به‌شکل
  «پیام کاربر» می‌رفت (`role=user`) و مدل گاهی از زبان خودش می‌خواند، (ب) صدای همین جمله یک بار ساخته و **بی هیچ بررسی** ذخیره می‌شد و از آن
  به بعد همیشه همان پخش می‌شد (`quick line local`). حالا رونوشت صدای خروجی با متن مقایسه می‌شود (§9)؛ ناهم‌خوان ⇒ ذخیره نمی‌شود و یک بار سخت‌گیرانه‌تر
  ساخته می‌شود؛ همه‌ی صداهای ذخیره‌شده‌ی قبلی کنار گذاشته شد (نام تازه). R5 در `SelfLine` و تست روی همه‌ی رشته‌های فارسی کد.
- **۱ (بخشی اثبات‌شده):** روی صدای تمیز، از ۱۷ نوبت روشنِ صاحب گوشی فقط ۱ زیر آستانه بود (0.33)؛ شکست‌های واقعی جای دیگری بودند:
  (الف) دستور روی آهنگ خود ولورا اصلاً سنجیده نمی‌شد (۲/۲ شکست، ۲۱:۰۸:۰۶ و ۲۱:۰۸:۱۴، رونویسی هم خالی) و جمله‌ی «صدات رو نشناختم» علتش را
  اشتباه می‌گفت؛ (ب) جواب «آره»ی تأیید تماس (پایین). صدای تلویزیون/خبر (۲۰:۱۴:۵۳، ۲۰:۱۵:۰۴، ۲۰:۱۶:۱۷) درست رد شد. تغییرها: RepeatPlan (آهنگ
  خودش ⇒ مکث و «بگو»، بی مصرف دوباره‌پرسیدن)، تطبیق از دستورهای کوتاه واقعی با فاصله‌ی بیشتر، پیشنهاد ثبت دوباره از امتیازهای واقعی. آستانه‌ها
  پایین نیامد؛ صدای دیگر برای فرمان هنوز هرگز پذیرفته نمی‌شود.
- **تأیید تماس (اثبات‌شده با زمان و طول جمله‌ها):** تلاش اول ۹ ثانیه هیچ گفتاری نگرفت («منتظر جوابتم؛ آره یا نه؟» = ۳۳ نویسه، ۲۱:۱۶:۰۱)،
  تلاش دوم گفتار گرفت ولی پذیرفته نشد («جوابی نشنیدم؛ دکمه رو بزن.» = ۳۲ نویسه، ۲۱:۱۶:۰۹). §11: در کار صاحب گوشیِ تأییدشده، جواب پذیرفته مگر
  آشکارا صدای دیگری باشد.
- **«دارم فکر می‌کنم» (اثبات‌شده):** `WorkNarrator.ACK` و جمله‌های جایگزین و گزارش‌های میانه‌ی کار. §10: هرگز؛ فقط بوق نرم + اُرب و برای کار گوشیِ
  بیش از ۴ ثانیه یک «یه لحظه»؛ پرکننده‌های مدل در تنها جای تصمیم گفتار (`Speaker`) برداشته می‌شوند.

## 1. Item 2 — «آهنگو قطع کن» ⇒ "next track" (root cause proven)

### Per-turn trace (transcript → gate → route → tool → reply)
From `device-2.32.8-audio-diag-20-10.txt` (line numbers) and `device-2.32.8-confirm.txt`.

| time | executed text (cloud STT) | gate | route | tool / action | reply | where meaning was lost | proof |
|---|---|---|---|---|---|---|---|
| 20:13:20 | «هوای الان تهران چطوره؟» (typed or queued; no capture) | — | quick (chat/question) | `open_url` | «صفحه باز شد.» | **quick model** chose an action the sentence does not ask for (no weather tool in quick route) | L62–65 |
| 20:14:53 | TV news, 142 chars | IGNORE other 0.14 / 277 fr | — | — | — | correct (not the owner) | L111–112 |
| 20:15:04 | «نیست که در شرایطی که جنگ مستقیم هم باشه» (TV) | REPEAT −0.03 / 172 fr | — | — | re-ask | correct no-action; a re-ask was spoken for the TV | L133–136 |
| 20:15:34 | «سارا صدامش قشنگ تر» | OWNER 0.66 | quick (3 words) | `media_control volume_up` | «صدا تنظیم شد.» | **quick model** acted on a comment with no command verb | L164–175 |
| 20:15:55 | «صدامش قشنگ‌تره» | OWNER 0.62 | quick | `volume_up` again | «صدا تنظیم شد.» | same | L218–227 |
| 20:16:17 | TV news, 180 chars | REPEAT 0.17 / 153 fr | — | — | re-ask | correct no-action | L254–257 |
| 21:07:44 | «برام آهنگ بذار» | REPEAT 0.33 (= reject) | — | — | re-ask | owner false reject (score on the boundary) | L771–775 |
| 21:07:57 | «آهنگ بذار» | OWNER 0.45 | local play_media | played «Khato Neshoon» | «پخش …» | ok | L789–804 |
| 21:08:06 | «» (empty) | REPEAT dirty (own music over the whole 3.1 s) | — | — | «صدات رو درست نشناختم…» | **music not paused** (`only 60ms speech evidence`), clip unscorable, STT empty, wrong reason spoken | L814–829 |
| 21:08:14 | «» | IGNORE (already asked) | session closed | — | — | owner's command lost | L838–853 |
| 21:08:33 | **«آهنگ‌تونو»** (owner said «آهنگ رو قطع کن», screen showed it — owner's report) | OWNER 0.58 | quick (device command, 2 words) | `play_media(query=آهنگ)` → new song «GolGol Chadori» | 160-char sentence over the music | **STT text ≠ shown text**; **quick model** started a song from a verbless fragment; long technical reply | L897–917 |
| 21:09:24 | (wake listener, Vosk) «گفتم آهنگ رو قطع کن زد آهنگ بعدی» | — | — | — | — | the owner's own description of the bug | L954 |

Findings (proven):
1. Two transcribers: `LiveTranscript.kt` header said "only for display: understanding and execution stay on the old path". The overlay text and
   the executed text were never compared, and the live text was not logged.
2. The executed fragment «آهنگ‌تونو» has no verb. The quick model still called `play_media`; nothing checked that the action follows from the text.
   Same class: volume_up ×2 from «صدامش قشنگ…», open_url from a weather question.
3. Not the cause (checked): `MediaCommands.parse` («آهنگو قطع کن» ⇒ PAUSE — table test), `tryLocalMedia` (not reached; route was quick), the
   confirm step (none), a stale pending intent (none), STT second pass (no `action check`/`re-transcribing` line).
4. Hypothesis (not proven): the context transcription (`turns=6`, vocabulary of 76 incl. song titles) biased the 2-second clip toward «آهنگ‌…».

Rules (single decision points):
- **§7 `FinalTranscript.decide`** (AgentService, right after STT, before the cancel rule and every detector): the live text of this capture (final
  result only) vs the transcript. Same text or same intent (`TurnIntent` + `CancelRule`) ⇒ the transcript is used **and shown** (the overlay line is
  replaced by it); different intent ⇒ nothing executed, one question about what the user saw («منظورت «آهنگو قطع کن» بود؟»), «آره» runs exactly
  that text. Every turn logs `transcript shown=«…» stt=«…» → pick (why)`.
- **§8 `ActionAgreement.decide`** (AgentRunner, before every tool call of the model — quick and task): a classified action (media_control,
  play_media, open_url) must be derivable from the final transcript, or from Velora's question when the transcript is only an answer, or from the
  task being continued. Mismatch ⇒ nothing executed; one question about what the user said (or about the action if the text names nothing), and
  «آره» runs a canonical request that agrees with itself. Other tools are not in the table yet (calls/messages have their own confirmation).
- Offline (Vosk) media commands at wake time are shown before acting and may only be short media commands, never a song name from offline text.
- **§5 addition `ActionReply.spoken`**: a verified play/media action of the quick route is not spoken over the music (like the local path); other
  one-step results are shortened by `QuickSpeech`.

Tests: `turnIntent_mediaTable` (all media verbs incl. «آهنگو قطع کن، آهنگ رو قطع کن، قطعش کن، بسه، خاموشش کن، نگهش دار، بعدی، قبلی، پخش کن،
ادامه بده، صدا زیاد/کم»), `turnIntent_negations`, `finalTranscript_table`, `actionAgreement_table`, `actionAgreement_asksAboutWhatWasSaid_andCanonicalAgrees`.

## 2. Item 3 — «صدامو نشناختم» (root cause proven in code; the audio itself not available)
- The string is correct second person (`OwnerGate.repeatLine`, audit below).
- `LivePayload.turn` sends the line as a `role=user` turn; a native-audio model can treat it as something said **to** it and answer from its own
  point of view. The system instruction did not say the text is addressed to the listener.
- `Speaker.speakQuick`/`prefetchQuick` cached the audio of fixed lines on first synthesis **without any check** of what was actually said, and
  2.32.8 plays the re-ask line from that cache (`quick line local finished after 3944ms`, 20:15:08, 20:16:21, 21:07:48, 21:08:10). One bad synthesis ⇒ the same wrong sentence
  every time. Which synthesis was wrong cannot be proven from the log (output transcription was not logged).

Rule §9 (`PersonCheck`, `VerbatimCheck`, single decision point = the end of every Live synthesis in `LiveTts.speakWith`):
- Live system instruction: the text is a line spoken to the listener, never change pronouns/person, never add filler.
- After each synthesis the output transcription is compared with the text: first person about the user, "your"→"my" possessive flip, < 70 % of
  the words in order, too many extra words, or an added filler ⇒ `DEVIATED`: logged (`⚠ Live did not read verbatim …`), stricter instruction from
  the next connection, and **never cached**. Background cache: one strict retry, else not cached.
- All previously cached audio is ignored (`v9_` prefix for quick lines, `ack9_` for «یه لحظه»).
- `SelfLine` R5: no line of Velora's may speak about the user's voice/words in first person. `person_allFixedLinesInSource` checks every Persian
  string literal in `src/main/java` (0 found).
- Wording audit of fixed spoken lines: all perception lines are second person («صدات رو…», «اولِ حرفت رو…», «دستور تماسی نشنیدم»); the
  confirm end line said «جوابی نشنیدم» even when speech was heard but not accepted — now «صدات رو مطمئن نشناختم؛ دکمه رو بزن.» in that case.
  Register is informal everywhere except `VoiceInput` («دوباره بگویید», screen text only, left unchanged — UI rule).
- Untestable here: whether `gemini-4-live` returns output transcription for every turn (if not, the result is UNKNOWN and caching continues as before).

## 3. Item 1 — owner not recognised (partly proven)
Owner turns (clear owner by content/context) in the 2.32.7 + 2.32.8 logs, clean audio, ≥ 80 frames: 0.63 0.46 0.47 0.50 0.66 0.62 0.33 0.45 0.58
0.72 0.69 0.51 0.70 0.75 (+ short ones 0.58/68, 0.59/73, 0.53/64 — all ≥ accept 0.45). **Measured first-try false reject on clean speech: 1 of 17
(≈ 6 %, 95 % CI roughly 0.2–29 %, small sample)**; the one reject was re-asked and the repeat passed (21:07:57). TV/radio voices: 0.14, −0.03, 0.17
(never accepted).

Where the owner really failed (proven):
- Commands over Velora's own music: the clip overlapped the player from the first frame, the player was not paused (`own playback NOT paused: only
  60ms speech evidence`), nothing could be scored, STT returned empty, and the gate said «صدات رو نشناختم» then ignored the repeat — **2 of 2
  failed**. 
- Confirmation answers (§4 below).
- 2.32.7: self-echo and burnt re-asks (fixed in 2.32.8).

Changes (all inside rule §1; thresholds unchanged, "unsure is never the owner for a command" unchanged):
- **`RepeatPlan.of`**: own music over the command and the player is playing ⇒ pause it, say «آهنگ رو نگه داشتم؛ بگو.» and listen (the one re-ask is
  not used up); empty transcript ⇒ «نفهمیدم، دوباره بگو.» (no claim about the voice); only an unsure voice ⇒ «صدات رو درست نشناختم…».
- **Adaptation**: also from real short commands (≥ 80 frames) when the score is ≥ accept + 0.10 (was: only ≥ 150 frames). In the logs owner commands are
  89–144 frames, so the adaptive "real use" cluster almost never grew. Thresholds come only from enrolment and never drop (test).
- **`RuntimeVoiceHealth`**: if the median of the owner's last 10 clean accepted scores is within 0.08 of accept, the re-enrol notification is shown
  (domain mismatch: enrolment LOO 0.85 vs real use 0.45–0.75).
- Expected false reject after the change (**hypothesis**, needs the phone): clean commands ≈ 5–10 % first try, ≈ 1–3 % after the one re-ask; commands
  over Velora's music should behave like clean ones after the automatic pause.
- Not done: scoring changes inside CAM++ (voiced-frame scoring already since 2.32.2), lowering thresholds.

## 4. Call confirmation «آره» never accepted (proven by timing; one step hypothesis)
`device-2.32.8-confirm.txt`: 21:15:48 `speak: 23 chars` (the question) → 21:15:52 capture → 21:16:01 `speak: 33 chars` = «مُنتَظِرِ جَوابِتَم؛ آرِه یا
نَه؟» (exactly 33 characters, exactly 9 s = `waitForSpeechMs` after the capture started ⇒ **attempt 1 captured nothing**) → 21:16:05 capture → 21:16:09
`speak: 32 chars` = «جَوابی نَشنیدَم؛ دُکمه رو بِزَن.» (32 characters, ~4 s after the capture started ⇒ **speech was captured but not accepted**).
- Proven in code: 2.32.8 judged the answer with the normal turn table with `retried=true`: UNSURE (80–199 frames, between reject and accept) and any
  clip touched by Velora's sound ⇒ **silently ignored**; a short «آره» below reject ⇒ ignored. No line of this was in the short log.
- Hypothesis: attempt 1 missed because the owner said «آره» during/right after the question (the confirm capture opens after the question ends + 250 ms)
  or quietly below the onset threshold. The full diagnostics of that minute were not in the copy.

Rule §11 `ConfirmGate.decide` (single decision point, `listenYesNo` → `VoiceSecurityHub.confirmDecision`): VERIFIED ⇒ accept; clearly another voice
(clean, ≥ 80 frames, below reject) ⇒ ignore; task started by a VERIFIED owner turn and score ≥ reject ⇒ accept (continuity); otherwise (too short, no
voiceprint, overlapped Velora's sound) ⇒ one audible «صدات واضح نبود؛ آره یا نه؟» and one extra attempt. Owner-only (guest) tasks unchanged.
Capture opens 60 ms after the question (was 250 ms); every attempt is in the short log (`confirm: attempt N captured …`, `confirm: voice ACCEPT…`).
Residual risk (documented): another person's «آره» inside the owner's verified task is accepted if it scores ≥ reject (CAM++ other-speaker scores
0.14 ± 0.09 ⇒ ≈ 2 % per answer). Test: `confirmGate_table`, `confirmGate_clearlyOtherNeverAccepted`.

## 5. «دارم فکر می‌کنم» (proven)
Sources: `WorkNarrator.ACK` («یه لحظه، دارم فکر می‌کنم…», played at step 1 of every task — `ack local first audio 61ms`, 21:11:21 in the confirm log),
`Vary.ACKS` alternatives («صبر کن، دارم نگاه می‌کنم…»), progress narration («دارم آهنگ رو پیدا می‌کنم») and any filler the model writes.
Rule §10: `WaitSpeech.decide` (AgentRunner ticker, the only wait-sound decision): one soft 220 ms tone after 1.2 s; only for a phone task (not a
question) after 4 s one «یه لحظه», once per turn; no narration. `FillerRule.strip` in `Speaker.speakImpl` (the one entry of all speech) removes
whole filler clauses from any source; «فکر می‌کنم فردا بارون بیاد» (content) is kept. Screen texts («دارم فکر می‌کنم…» under the orb) are unchanged (UI rule).

## 6. Review passes (owner's standing instruction: whole-app audit, ≥ 2 passes)
Honest scope: I traced every turn of the three new logs and the 2.32.7 log end to end through the code (voice → gate → transcript → route → tool →
reply → speech), and re-read every function changed in this version. I did not re-read the whole code base line by line (≈ 180 files); zero bugs
cannot be guaranteed without the phone test.

| pass | finding | proven / hypothesis | fix |
|---|---|---|---|
| 1 | shown text ≠ executed text (two transcribers) | proven (code + 21:08:33) | §7 |
| 1 | model actions not derivable from the text (volume_up ×2, play_media, open_url) | proven (L172–175, 224–227, 904–913, 62–65) | §8 |
| 1 | own music over a follow-up: never scored, wrong re-ask reason, command lost | proven (L814–853) | RepeatPlan |
| 1 | confirm answers silently ignored; capture started late; no log | proven (code + timing) / capture miss hypothesis | §11 + logs |
| 1 | cached fixed lines never verified; Live given text as a user turn | proven in code / the bad synthesis itself not logged | §9 |
| 1 | thinking filler and progress narration | proven | §10 |
| 1 | 160-char tool result read over the music (21:08:36) | proven (L914–917) | ActionReply |
| 1 | adaptive voiceprint almost never grows from real commands | proven (profile 8+5 → 8+7 over the three logs; owner commands 89–144 frames) | two-tier adaptation |
| 1 | live transcript text never logged | proven | `transcript shown=` line |
| 2 | §8 too strict for answers («شادمهر» to «چه آهنگی؟», «ادامه بده») | found in review | task/question context |
| 2 | offline Vosk text could start a song by name and was never shown | found in review (code) | offline ⇒ short media commands only, shown |
| 2 | waiting up to 0.6 s for a live final that never comes | found in review | wait only if live text exists, 0.4 s |
| 2 | filler rule removed «ام» (a real word/suffix) | found by scanning all literals | removed from list |
| 3 | VERIFIED confirm answer over Velora's sound was asked again | found in review | VERIFIED always accepted |
| 3 | (no new finding in the third pass of the changed code) | — | — |
| — | quick route has no current-weather answer (opens a page) | proven (L62–65) | not changed (feature — see suggestions) |
| — | call monitor "in call" 2 min with line IDLE, mode 3 not ours (20:34:44–20:36:45) | unclear (could be a real VoIP call) | not changed |
| — | STT latency 1–7 s, hedge every few turns | proven, unchanged | next version |

## Untested on the device
Everything above, in particular: whether the live transcript's final result arrives before the decision (else §7 falls back to the transcript),
how often §7/§8 ask (expected rare: only when intents differ), output transcription availability for verbatim checks, the tone volume, the
automatic pause over own music, confirm capture timing, adaptation from short commands, ICU regexes on the phone (sandbox ICU: all literals ok).

## Phone test steps
1. Install over 2.32.8 (same key). Lock on. Speaker, no headphones.
2. «سارا آهنگ بذار» → music, **no spoken sentence over it**. Then «سارا» → «جانم؟» → «آهنگو قطع کن» ⇒ music stops (never another song).
   Also «قطعش کن»، «بسه»، «آهنگ بعدی»، «صدا رو کم کن».
3. During the music, without the name, say a command: Velora pauses and says «آهنگ رو نگه داشتم؛ بگو.» → say it again ⇒ done.
4. Say something that is not a command («صداش قشنگ‌تره») ⇒ no action; at most one question («صدا رو زیاد کنم؟») → «نه» ⇒ «باشه، دوباره بگو.»
5. Wait for a re-ask («صدات رو درست نشناختم…»): it must say «صدات»; never «صدامو».
6. «به [contact] زنگ بزن» → «زنگ بزنم؟» → «آره» (once, normal voice) ⇒ call. A second person answering «آره» ⇒ not accepted.
7. A task taking long («تو تلگرام به … پیام بده …») ⇒ only a soft tone, then one «یه لحظه», never «دارم فکر می‌کنم».
8. Send «کپی گزارش صدا» (full diagnostics): lines `transcript shown=`, `agreement:`, `confirm: attempt`, `repeat plan:`, `⚠ Live did not read verbatim`.
