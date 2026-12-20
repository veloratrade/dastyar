# Velora 2.32.11 (vc101) — fixes from the owner's 2.32.10 device logs (23:43–23:48, 00:05)

Branch `hark-2.32.9`, PR #22 (same PR as 2.32.9/2.32.10). **Not merged; merge only with the owner's explicit approval.** UI layout unchanged.
**Not tested on the phone.** Rules: `docs/specs/policy-rules.md` §18–§27 (code: `Policy23211.kt`, §24 in `Policy23210.kt`).
Table tests: `Policy23211Test` (17 tests). Evidence: `docs/specs/evidence/device-2.32.10-{app-log,full-diag,false-wake,false-wake-diag}.txt`.

## خلاصه‌ی فارسی
- §18 هر جمله‌ی نتیجه از کد واقعی نتیجه‌ی ابزار (`ToolOutcome`)؛ کار ناموفق هرگز «انجام شد» گفته نمی‌شود.
- §19 جواب «با کدوم سیم؟» با رونویسی خراب هم فهمیده می‌شود («یک کارته دو»، «سیستم کارت دو»، اسم اپراتور)؛ نامفهوم ⇒ یک بار «سیم یک یا دو؟».
- §20 قانون تأییدشده‌ی صاحب پروژه برای تماس: مخاطب قطعی + سیم معلوم + صدا ≥ مرز حساس ⇒ تماس مستقیم بی «زنگ بزنم؟»؛ وگرنه **یک** سؤال
  برای همان مجهول‌ها («به سمانه زنگ بزنم؟ با سیم ۱ یا ۲»). شماره‌ی تازه همیشه یک تأیید. پیام هم همین قانون: گیرنده‌ی قطعی + صدای کافی ⇒ بی سؤال
  (متن پیام روی صفحه نشان داده می‌شود).
- §21 جواب «آره/نه» به هر سؤال ولورا با همان قانون تأیید §11 (`YesNoTurn` → `ConfirmGate`)؛ سؤال کم‌خطر (پخش، باز کردن) «آره»ی نامطمئن را می‌پذیرد، تماس/پیام نه.
- §22 «نه، به سمانه زنگ بزن» دیگر «ساعت نه» نیست (`ClockWords`)؛ اسم خراب‌شده‌ی مخاطب («زمان» ⇒ «سمانه») نامزد مبهم با یک سؤال (`PhoneticName`).
- §23 چند جمله در یک نوبت: فرمان پخش فقط از جمله‌ی آخر (`CommandClause`).
- §24 آرام کردن آهنگ خود ولورا: بعد از برگشت به بلندی کامل ۱٫۵ ثانیه دوباره آرام نمی‌شود و با ERLE منفی (AEC بی‌اعتبار) آرام نمی‌شود (آرام/کامل هر ~۴ ثانیه در لاگ).
- §25 هیچ متن «فکر می‌کنم» روی صفحه؛ انتظار فقط انیمیشن گوی (بعد از ۱۵ ثانیه «اینترنت کند است… N ثانیه»).
- §26 بیدارباش کاذب (لاگ ۰۰:۰۵:۴۸، آهنگ اپ دیگر): بیدارباش ضعیف (مرحله‌ی ۱ نامطمئن) **بی بوق، بی گوی، بی سلام** تا رونویسی ابری اسم را تأیید کند؛
  تأیید نشد ⇒ بی‌صدا بسته. «روی موزیک اسم لازم نیست» فقط برای بیدارباش مطمئن.
- §27 هویت: اسم دستیار = **اسم بیدارباشی که هر کاربر در تنظیمات گذاشته** (پیش‌فرض `WakeMatcher.DEFAULT_PHRASE`)، اسم صاحب گوشی از حافظه‌ی همان کاربر.
  هیچ اسم ثابتی (از جمله «سارا» که فقط مثال صاحب پروژه بود) در کد، پرامپت یا متن ثابت نیست؛ تست `noHardcodedExampleWakeNameInProductionCode` این را
  روی کل کد اصلی می‌سنجد و جدول هویت با چهار اسم (پیش‌فرض، «مریم»، «کیانا»، «سلام دستیار») اجرا می‌شود. اسم دستیار هرگز مخاطب تماس/پیام نیست،
  از متن دستور برداشته می‌شود، «اسمت چیه؟»/«اسم من چیه؟» محلی جواب می‌گیرد؛ معرفی تماس هوشمند هم همان اسم تنظیم‌شده است.

## 1. Logs → rule (proven = visible in the log; owner = from the owner's report)
| log | observation | rule |
|---|---|---|
| app-log / full-diag 23:43–23:48 (proven) | failed tool results (SIM_UNANSWERED, NOT_FOUND) followed by a success-sounding line | §18 `ToolOutcome` |
| full-diag 23:47:37–23:47:51 (proven) | SIM answer garbled by STT («یک کارته دو») ⇒ not understood; 47-char SIM question took 5.6 s | §19 `SimAnswer`, short `simQuestion` |
| full-diag 23:47:37 (proven) + owner | «همین الان بهش زنگ بزن» still asked «زنگ بزنم؟» | §20 `CallConfirm` (owner-approved rule 2026-12-21) |
| full-diag 23:44:17 (proven) | «آره» score 0.30 frames 27 in the verified owner's task went through the turn gate and was dropped | §21 `YesNoTurn` + `ConfirmGate` low-risk row |
| full-diag (proven) | «نه، به سمانه …» parsed as «ساعت نه»; «زمان» for «سمانه» | §22 `ClockWords`, `PhoneticName` |
| app-log (proven) | two sentences in one turn ⇒ song name built from both | §23 `CommandClause` |
| full-diag 23:46:36–23:46:55 (proven) | duck/full/duck every ~4 s, re-duck 3 ms after release, ERLE ≈ −2 dB | §24 `OwnPlaybackListen` REARM / AEC_UNTRUSTED |
| owner | «فکر می‌کنم» twice on screen | §25 `WaitText` |
| false-wake 00:05:48 (proven) | partial HIT under another app's playback, strong=false, beep+orb at once, greeting before the parallel cloud check, not rejected (musicRule) | §26 `WakeConfirm` |
| owner | the assistant's own (wake) name treated as a contact / third person | §27 `Identity` |

## 2. Changes in this agent's pass (after the previous agent's report)
| # | what | test |
|---|---|---|
| a | CI of part 1 (4e97e00) failed: `Policy23211Test` used `val M = CallConfirm.Match` (enum as value) ⇒ test compile error; fixed | `callConfirmTable`, `yesNoTurnUsesConfirmRule` |
| b | §26/§27 local work compiled and wired (WakeWordService silent weak hit, AgentService weak name-only wait ≤ 4.5 s, GreetFlow via `WakeConfirm`) | `wakeConfirmTable` |
| c | §27 owner clarification: no fixed name. `Identity.assistantName` default = `WakeMatcher.DEFAULT_PHRASE`; multi-word wake names stripped as a phrase; full agent prompt no longer says «تو «ولورا» هستی»; smart-call disclosure and system prompt use the configured wake name; model/UI examples that used «سارا» as a contact replaced («علی»، «مریم») | `identityFollowsConfiguredWakeName` (4 names), `identityQuestions`, `noHardcodedExampleWakeNameInProductionCode` |
| d | full suite 960 tests / 0 failures locally; ICU regex check 311 literals + 130 static, 0 bad | — |

## 3. Untested on the device
Everything. In particular: direct call / direct message without a question (needs CAM++ sensitive bar met), the combined call+SIM question,
SIM answers through real STT, silent weak wake under another app's music (and that a real weak «ولورا» still wakes after the cloud check —
expect ~1–4 s with no beep), duck re-arm on own music, identity answers and name stripping with a custom wake name, smart-call disclosure.

## 4. Phone test steps
1. Install over 2.32.10 (same cert). Settings unchanged.
2. Play music in another app; talk near the phone without the wake name for 2 minutes ⇒ no beep, no orb, no greeting.
3. Say the wake name alone over that music ⇒ after the cloud check (short pause) greeting; then «آهنگ بعدی».
4. «به <مخاطب دقیق> زنگ بزن» with the SIM known ⇒ call starts with no «زنگ بزنم؟». With no default SIM ⇒ one combined question; answer «سیم دو».
5. «نه، به <مخاطب> زنگ بزن» ⇒ call, not a 9 o'clock task.
6. «<wake name> اسمت چیه؟» ⇒ «من <wake name> هستم.»; «اسم من چیه؟» ⇒ your name if remembered, else one question. Change the wake name in settings and repeat.
7. «به <مخاطب> پیام بده سلام» ⇒ message prepared without «بفرستم؟» when the voice is verified; text shown on screen.
8. Play Velora's own music and speak ⇒ duck once, no pumping every few seconds.
9. Send the AudioDiag report.
