# Velora 2.32.7 (vc97): fixes from the 2.32.6 device log + root-cause audit

Status (2026-12-20, Tehran): branch `hark-2.32.7`, PR → `main`. **Not tested on the phone.** Not merged — merge only with the owner's explicit
approval for this version. Rules: `docs/specs/policy-rules.md`. Tests: `Policy2327Test` (table-driven) + updated older gate tests.
Evidence: `docs/specs/evidence/device-2.32.6-app-log-18-17.txt`; the «آهنگ نذار» case is the owner's verbal report (no log).

## خلاصه‌ی فارسی
- **قانون ۱ — یک دروازه‌ی صدا (OwnerGate):** همه‌ی مسیرها (بیدارباش، نوبت بعد، حرف وسط جواب، وسط کار، جواب آره/نه، صف، مهمان) از یک جدول
  می‌گذرند. «نامطمئن» دیگر هرگز «صاحب گوشی» نیست: یک بار «صدات رو درست نشناختم؛ یه بار دیگه بگو.»، بار دوم بی‌صدا نادیده؛ وسط کار
  فوراً نادیده. صدای آشکارا دیگر (تمیز، ≥ ۲ ثانیه، زیر مرز رد) بی‌صدا نادیده. ادامه‌ی کوتاه («آره») فقط بعد از یک نوبت تأییدشده‌ی همین
  گفت‌وگو و بالای مرز رد. صدای اسم دیگر به دستور چسبانده نمی‌شود. مهمان مثل قبل.
- **قانون ۲ — جمله‌های خود ولورا (SelfLine):** بی گیومه/نشانه، بی سؤال بله/نه (جز تأیید یک کار)، بی متن خام حافظه، کوتاه (سلام ≤ ۵ کلمه).
  سلام‌های «دوباره «آهنگ» بذارم؟» و «درباره‌ی پخش آهنگ بهرام از گوشی بگو» دیگر ساخته/گفته نمی‌شوند؛ پیشنهاد ادامه «کار قبلی نیمه‌کاره
  موند؛ ادامه بدم؟» شد.
- **قانون ۳ — ایمنی اقدام:** همان یک قاعده‌ی ActionSafety؛ حالا نوبت بیدارباشِ روی پخش هم «آلوده» حساب می‌شود.
- **قانون ۴ — نفی/لغو (CancelRule):** پیش از هر تشخیص دستور و داخل خود پارسرها: «آهنگ نذار»، «زنگ نزن»، «نمی‌خوام»، «بیخیال» (در جواب سؤال)
  ⇒ هیچ کاری، کار/سؤال در انتظار رها، فقط «باشه.». وسط کار هم لغو محلی. الگوی میان‌بر فقط برای جواب «فقط مقدار».
- **ممیزی:** ۶ باگ دیگر پیدا و ریشه‌ای رفع شد (پایین، §5)؛ ۶ مورد برای نسخه‌ی بعد (§7).

## 1. Second person answered with the voice lock on — proven (log)
- Evidence: 18:17:37 `owner-lock: session start unsure → accepted, verify on next clean turn` → `route: quick` → reply spoken.
- Cause (proven in code): `OwnerGate.decide` returned OWNER with `pending=true` for any new-session turn that was UNSURE, too short or contaminated
  (2.32.2 design). Four more lenient branches existed: owner session «not clearly another voice» ⇒ OWNER (only ≥ 200-frame rejects ignored),
  contaminated/unreliable ⇒ OWNER, wake-hit «continue (never rejected)» on playback, and the bare-name wake joining the owner's name audio to the
  next command before scoring.
- Fix: one rule table (`OwnerGate.evidence` + `decide`, policy-rules §1). New `Who.REPEAT` (spoken once via `OwnerGate.repeatLine`, then
  `retried=true` ⇒ IGNORE). `sessionVerified` replaces `pending`. `confirmAccepted` (yes/no) calls the same table; `VoiceSecurityHub.confirmAccepted`
  with no check ⇒ not accepted. Name audio is no longer joined. Every decision is logged in the short app log with score / frames / audio ms / clean.
- Tests: `Policy2327Test.gate_ruleTable` (29 rows incl. the 18:17:37 case), `gate_unsureIsNeverAnAnswer` (exhaustive grid: no UNSURE/REJECTED/short/
  dirty combination in an unverified session is ever answered), `gate_repeatLineAndConfirmUseTheSameTable`, `gate_wakeHitIgnoresOnlyClearRejects`.
  Older tests that encoded the removed branches were rewritten (FastWake2322, OwnerLock232, WakeGreet2321, Audit2323, Device2326).
- Hypothesis / untested: that the 18:17:37 voice was the second person (owner's report; the log has no score line in the short log — now it has).

## 2. Weird greetings — proven (log)
- Evidence: 18:17:21 `greeting «جانم؟ دوباره «آهنگ» بذارم؟»`; 18:19:10 `«جانم؟ درباره‌ی پخش آهنگ بهرام از گوشی بگو.»`;
  `greeting done in 3306ms` / `6135ms`, `hit→listening 3965ms` / `6662ms`.
- Cause (proven in code): `ContextGreeting` built lines from free memory text (song title, topic = raw last request) including a yes/no offer with
  quotes; no length limit; the continue offer quoted the raw pending task.
- Fix: `SelfLine` (policy-rules §2) — one validator for greetings, the continue offer, fallbacks and the re-ask; greeting candidates carry slots and are
  filtered by it (SONG/TOPIC always fail R3; PERSON fails R4); `greet()` vets the final line (failure ⇒ «جانم؟»); the continue offer is a fixed
  slot-free confirm line; `WakeVerify.ASK` is a request, not a question.
- Latency: the long lines took 2.6–5.4 s of audio before listening started; with ≤ 5 words the greeting should end in ≈ 1–1.5 s. **Hypothesis** —
  measure `hit→listening` on the phone.
- Tests: `selfLine_ruleTable`, `selfLine_everyFixedSelfLinePasses` (all fixed self-initiated lines), `selfLine_contextGreetingsNeverAskOrQuoteMemory`
  (grid over hour × formal × name × topic × song).

## 3. «آهنگ نذار» after the music shortcut played music — cause partly hypothesis
- Evidence: owner's verbal report only.
- Proven in code: `ShortcutAsk.request` treated any answer containing «آهنگ» as a music request (`verbs` contained «آهنگ») and any other answer as
  the template argument («نه» ⇒ «آهنگ نه رو پخش کن», «نمی‌دونم» ⇒ «آهنگ نمی‌دونم رو پخش کن»); no negation check existed before the
  model/fast paths. Whether the model or the context STT produced the playback in the owner's case is a **hypothesis** (no log).
- Fix: `CancelRule` (policy-rules §4) before every detector + inside `MediaCommands.parse/parseSong`, `FastIntent.parse`, `TaskInterrupt.precheck`;
  CANCEL drops every pending question and says «باشه.». `ShortcutAsk` template only for bare values (`isValue`), otherwise the sentence + a note.
- Tests: `cancel_ruleTable` (31 rows incl. near-misses: «نرگس»، «ساعت نه»، «نکنه»، «نذاشتی»، «نشون بده»، «نگه دار», guest commands),
  `cancel_blocksEveryLocalDetector`, `shortcut_intentIsOnlyAHint`.
- Not covered: if the STT itself drops the «ن» («آهنگ بذار»), no text rule can help.

## 4. Logging (rule 5)
Short app log per gated turn: `owner-lock: OWNER|REPEAT|IGNORE (reason) score= frames= audio=ms clean=yes|no(why)`; full diag adds
`evidence= sessionVerified= retried`; `cancel rule: … → nothing executed`; `self-line … rejected (R?)`.

## 5. Audit — other bugs found and fixed (by user impact)
| # | bug | root cause | fix | proof |
|---|---|---|---|---|
| A1 | «زنگ نزن» / «پیام نفرست» / «آهنگ نذار» said **during a task** did not cancel it; the task (e.g. the call) went on and the sentence was queued | `TaskInterrupt.precheck` only knew «نکن»; other negations went to the model with a 1.2 s timeout (model takes 2–6 s per the 2.25 logs) ⇒ `ENQUEUE (fallback)` | `precheck` asks `CancelRule` first ⇒ local CANCEL | unit test `cancel_duringTaskIsLocalCancel` (old code returned null for «زنگ نزن») |
| A2 | Shortcut answers forced into the template: «نه» ⇒ «آهنگ نه رو پخش کن», «نمی‌دونم» ⇒ play «نمی‌دونم» | template applied to any answer | `ShortcutAsk.isValue` + hint | `shortcut_intentIsOnlyAHint` |
| A3 | Owner's name + second person's command scored as one clip | `namePcmForGate` joined audio | command scored alone | code; effect on CAM++ scores is a hypothesis |
| A4 | Yes/no answer accepted when no voice check could be made | `confirmAccepted`: `c == null ⇒ !strict` | not accepted (the confirm loop asks again) | code; `gate_repeatLineAndConfirmUseTheSameTable` |
| A5 | Wake turn said over Velora's own music bypassed the action-safety rule | `contaminated = !wakeTurn && …` | wake clip audit counts too | code (wiring not unit-tested) |
| A6 | Continue offer read raw memory text as a yes/no («ادامه‌ی «…»؟») | same class as bug 2 | fixed slot-free confirm line | `selfLine_contextGreetingsNeverAskOrQuoteMemory`, `MemoryTest` |

## 6. Untested on the device
Everything above. In particular: how often the owner is now asked to repeat (depends on real CAM++ scores), barge-in with the lock on (always asked
again), short commands over music with the lock on, greeting latency, CancelRule on real transcripts, `TaskInterrupt` local cancel during a real call
task, ICU regexes on the phone (checked with libicu in the sandbox: 281 source + 101 inventory patterns, 0 bad).

## 7. Not done — next version
1. Barge-in with the lock on: score the clean part after Velora stops instead of asking to repeat (needs capture changes).
2. Short commands at session start with the lock on («بعدی»): score name and command separately (both ≥ reject) instead of joining — needs evidence.
3. Merge `SttConfirm` into `ActionSafety` (two confirmation mechanisms today).
4. STT latency (`end-of-speech→stt 3623ms` in the 2.32.6 log).
5. Context-greeting prefetch spends Live calls on lines; now fewer, but a quota budget is still missing.
6. Engine unavailable ⇒ lock is OPEN (logged + re-enrol prompt); a «lock without engine» policy is the owner's decision.

## 8. Phone test steps
1. Install over 2.32.6 (same key). Lock on («فقط به صدای من جواب بده»).
2. **Second person:** owner says «سارا»; after «جانم؟» a second person gives a command ⇒ no answer, or once «صدات رو درست نشناختم؛ یه بار دیگه
   بگو.»; second person repeats ⇒ silence. Log: `owner-lock: REPEAT (…)` then `IGNORE (… again after asking to repeat)` or `IGNORE (other voice)`.
3. Second person wakes and commands in one breath ⇒ same. Second person speaks mid-conversation and during a task ⇒ ignored
   (`during task: …`).
4. Owner normal use: «سارا، ساعت چنده؟» ⇒ answer (`OWNER (owner verified)`); then «آره»/«نه» short follow-ups ⇒ accepted.
5. Guest: owner «به این صدا جواب بده» ⇒ guest asks the time ⇒ answered; «دیگه به اون جواب نده» ⇒ revoked (not a cancel).
6. Music shortcut ⇒ «چه آهنگی پخش کنم؟» ⇒ «آهنگ نذار» / «بی‌خیال» / «نه» ⇒ «باشه.», no music. Log `cancel rule: …`.
7. Start a call task, say «زنگ نزن» while it works ⇒ stopped (`during-task … CANCEL local`).
8. Bare «سارا» ×5 at different times ⇒ only short greetings, never a yes/no, never memory text; `hit→listening` ≈ 1.5 s.
9. Send «کپی گزارش صدا» after steps 2–8.
