# Velora — Handoff (2026-12-21 13:50, main = 29e3365 = 2.32.15 merged; PR #27 = 2.32.16 vc106)

> **۲.۳۲.۱۶ (vc106، شاخه‌ی `fix/v2.32.16` بر پایه‌ی main `29e3365`، PR #27) — merge فقط با تأیید صریح صاحب پروژه.**
> فهرست کامل کارهای این نسخه با وضعیت، معیار پذیرش و شواهد: **`docs/HANDOFF-2.32.16.md`** (issueها با برچسب `v2.32.16`).
> §77–§84 در `Policy23216.kt` (تست `Policy23216Test`). شواهد: `docs/specs/evidence/device-2.32.15-full-diag.txt`, `device-2.32.15-app-log.txt`.

---

# Velora — Handoff (2026-12-21, main = 2.32.11; PR #23 = 2.32.12; #24 = 2.32.13; #25 = 2.32.14; PR #26 = 2.32.15 vc105)

> **۲.۳۲.۱۵ (vc105، شاخه‌ی `fix/v2.32.15` بر پایه‌ی ۲.۳۲.۱۴ `76f50b5`، PR #26 شامل #25/#24/#23) — merge فقط با تأیید صریح صاحب پروژه.**
> از اولین آزمون گوشی ۲.۳۲.۱۴ (۱۲:۳۲–۱۲:۴۳) و تصمیم‌های صاحب پروژه (۱۲:۳۹–۱۲:۴۵): §62 پاک‌سازی متن در خود موتور، §63 رونوشت عقب‌مانده‌ی Live،
> §64 هر اتصال Live یک جمله، §65 رونویسی دوم تماس، §66 یک سؤال و ۳۰ ثانیه گوش دادن بی‌صدا، §67 متن پیام = متن آماده‌شده، §68 بودجه‌ی ساخت سلام‌ها،
> §69 خط مرحله‌های نوبت، §70 دستور محلی وقتی مدل‌ها ۵xx، §71–§74 تصمیم‌های باز (تایمر با صدای کوتاه، بی «ادامه بدم؟» بعد از لمس طولانی، حذف
> «اعراب‌گذاری کامل»، میان‌بر هنگام گوش دادن)، §75 صفحه‌ی تازه‌ی «گوی ولورا»، §76 شنیدن (آستانه‌ی نگه‌داشت، مکث پایانی حرف کوتاه، پنجره‌ی دوم، NS).
> جزئیات: `docs/specs/device-2.32.14-fixes.md`. **روی گوشی آزموده نشده.**

| 2.32.15 | where |
|---|---|
| §62–§74, §76 | `Policy23215.kt`; callers `LiveTts.speak` (SpokenSink, LiveReuse, VerbatimCheck audioMs), `Policy2329.VerbatimCheck`, `Speaker` (logs, PrerenderBudget), `Overlay` (log), `AgentRunner` (CallVerify2, ModelDown, StageTiming.model), `AgentService` (ConfirmListen in listenYesNo, ShortVoiceLow in secDropped, ContinueOffer in stopAgent, timer on duplex interrupt), `ActionExecutor` (SendDraft/prepared), `FastWake.StageTiming` (TurnStages), `MainActivity` (ShortcutWhileListening, long-press stop), `Prefs.diacritics`/`SettingsModel` (§73), `VadGate(hold)`, `TurnTaking.EndOfSpeech` (Hangover), `AudioCapture.record` (ShortCapture, NsChoice) |
| §75 | `OrbPicker.kt` (new sheet), `SettingsActivity.orbDialog`, `OrbArt.CIRCLE_FRAC/EMBLEM_CIRCLE_FRAC`, `skills/tools/orb_normalize/norm.py` |
| Tests | `Policy23215Test` (16), `OrbPickerLayoutTest` (Robolectric, 3), `ScreenRenderTest.orbPickerBeforeAfter`, `SettingsModelTest` (56 items) |

---

# Velora — Handoff (2026-12-21, main = 2.32.11; PR #23 = 2.32.12 vc102; PR #24 = 2.32.13 vc103; PR #25 = 2.32.14 vc104)

> **۲.۳۲.۱۴ (vc104، شاخه‌ی `fix/v2.32.14` بر پایه‌ی ۲.۳۲.۱۳) — merge فقط با تأیید صریح صاحب پروژه.** از اولین آزمون گوشی ۲.۳۲.۱۳ (۱۱:۲۹–۱۱:۳۲) و
> درخواست‌های صاحب پروژه (۱۱:۳۳–۱۱:۴۶): §45 نگهبان ادعای ابزار فقط وقتی همان ابزار خواسته شده، §46 لمس پرده/میان‌بر گفت‌وگو را نمی‌بندد، §47 سؤال کهنه‌ی
> میان‌بر دستور تازه را نمی‌بلعد، §48 جواب «به X چی بنویسم؟» = متن پیام، §49 زنجیره‌ی مدل پلکانی با سقف ۱۵ ثانیه، §50 یک متن گفتاری بی اِعراب برای همه‌ی
> موتورها، §51 پایان جمله‌ی Live، §52 بیدارباش سریع‌تر، §53 اندازه‌ی یکسان گوی‌ها، §54 جای اُرب با حرف صاحب گوشی، §55 یک متن وضعیت، §56 گفت‌وگوی جدید
> حافظه را پاک نمی‌کند، §57 سربرگ‌ها، §58–§61 پیشنهادهای تأییدشده. جزئیات: `docs/specs/device-2.32.13-fixes.md`. **روی گوشی آزموده نشده.**

| 2.32.14 | where |
|---|---|
| §45–§52, §54–§56, §58, §60, §61 | `Policy23214.kt`; callers `AgentRunner` (unbackedClaim, bindBody/askBodyIfMissing, plainMismatch, archive note, DOWN_SHOWN), `AgentService` (shortcut answer, ShortVerify/plainCheck, TurnLog), `GeminiClient.race`, `LiveTts` (generationComplete grace), `Speaker` (PcmTrim, cache names), `Natural.Expressive` (SpokenText), `WakeWordService` (WakeEarly), `MainActivity` (OrbPlace, StatusText, ScreenTap, newThread), `VeloraOrbLayer.onTouchEvent`, `ChatStore.newThread/archived`, `MemoryStore.startThread`, `Prefs`/`SettingsModel` (`info.turns`), `CardTransfer.holderName` |
| §53 | `skills/tools/orb_normalize/` (measure.py, norm.py, before/after) — orb webp assets |
| §57 | `VeloraSpec.RECTS` + `design/mockup-slicer/layout.json`, `VeloraMain` (no «ولورا» text), `VeloraChat` (no gear) |
| §59 | `Overlay.showQuestion`, `ActionExecutor.confirm(onScreen)` |
| Tests | `Policy23214Test` (12 table tests); updated `ClickTargetsTest`, `CallConfirmTest`, `SettingsModelTest` |

---

> **۲.۳۲.۱۳ (vc103، شاخه‌ی `fix/v2.32.13` بر پایه‌ی ۲.۳۲.۱۲) — merge فقط با تأیید صریح صاحب پروژه.** تصمیم‌های صاحب پروژه: فهرست ALWAYS_ASK برداشته شد؛
> حداکثر یک سؤال برای هر اقدام (بی زنجیره)، برای پرداخت/حذف/نصب/تنظیم امنیتی فقط «[X]، همینه؟»؛ §36 کارت به کارت: تنها سؤال = خواندن اسم دارنده‌ی کارت مقصد
> «[اسم]، همینه؟ برای ایشون کارت به کارت کنم؟»؛ پنج پیشنهاد تأییدشده (§37–§40 + صدای ازپیش‌ساخته‌ی «ادامه بدم؟»)؛ رفع‌های لاگ ۲.۳۲.۱۲ (§41–§43).
> جزئیات: `docs/specs/device-2.32.12-fixes.md`. **روی گوشی آزموده نشده.**

| 2.32.13 | where |
|---|---|
| §28 rewrite | `Policy23212.kt` `ConfirmPolicy` (`decide`, `ask`, `IDENTITY_ONLY`, `remembersYes`, `identityQuestion`); `ConfirmScope.markAnswered/answered`; `ActionExecutor.confirm` |
| §36–§44 | `Policy23213.kt`; callers `ActionExecutor.transferStep/confirm`, `Overlay.askConfirmation(failSpoken)`, `SpeakerId.sessionOwnerEvidence`, `AgentService` (confirmSessionVerified, askOnceAll, orb hint, turnVoskAlts, turnPlainLater, prewarm), `AgentRunner` (localMissing, local call names), `CommActions.askSim`, `WakeWordService` (n-best), `GeminiClient.FRESH_HTTP`, `MainActivity.orbTouched`, `Prefs.orbHintSaid` |
| Tests | `Policy23213Test` (20 tests, full §28 grid 8 risks × 32 rows) |

---

# Velora — Handoff (2026-12-21, main = 2.32.11; branch fix/v2.32.12 / PR = 2.32.12 vc102)

> **۲.۳۲.۱۲ (vc102، شاخه‌ی `fix/v2.32.12`) — merge فقط با تأیید صریح صاحب پروژه.** از لاگ‌های گوشی ۲.۳۲.۱۱: §28 یک قانون تأیید برای همه‌ی ابزارها
> (قطعی + صدای کافی ⇒ بی سؤال؛ وگرنه یک سؤال گفتاری؛ پرداخت/حذف/نصب/تنظیم امنیتی فعلاً یک سؤال)، §29 تأیید فقط با صدا (همه‌ی دکمه/کارت‌های تأیید
> برداشته شد)، §30 لمس اُرب (کوتاه = برگشت به نشان، طولانی = توقف، کف دست نادیده)، §31 دستور کامل «آره» نیست، §32 شواهد صدا فقط همین گفت‌وگو،
> §33 جواب سؤال مدل سبک با همان مدل، §34 اسم مخاطب از همه‌ی رونویسی‌های نوبت، §35 کش مخاطبین. جزئیات: `docs/specs/device-2.32.11-fixes.md`.
> **روی گوشی آزموده نشده.**

| 2.32.12 | where |
|---|---|
| §28–§35 | `Policy23212.kt`; callers `CallConfirm.decide`, `CommActions` (sendMessage, smartCall, probe, contactsSnapshot), `ActionExecutor.confirm/shareFile`, `SpeakerId.kt` (`beginSession`, `voiceOkNow`), `Overlay.askConfirmation`, `MainActivity.orbTouched`, `VeloraOrbLayer.onTouchEvent`, `AgentService` (startVoiceSession, offer answer, turnAlternates), `AgentRunner` (local call names, ask_user light), `Tools.kt` |
| Tests | `Policy23212Test` (13 table tests) |

---

# Velora — Handoff for the next agent (2026-12-21, main = 2.32.8; branch hark-2.32.9 / PR #22 = 2.32.9 + 2.32.10 + 2.32.11)

> **وضعیت:** `main` = ۲.۳۲.۸ (vc98). **۲.۳۲.۱۱ (vc101)** روی شاخه‌ی `hark-2.32.9` (PR #22) — **merge فقط با تأیید صریح صاحب پروژه.**
> **۲.۳۲.۱۱ (لاگ‌های گوشی ۲.۳۲.۱۰):** ده قانون با یک نقطه‌ی تصمیم (`policy-rules.md` §18–§27): نتیجه‌ی صادق ابزار، جواب سیم با رونویسی خراب،
> تماس/پیام مستقیم با مخاطب قطعی + سیم معلوم + صدای کافی (وگرنه یک سؤال ترکیبی)، «آره» با قانون تأیید، «نه،» ساعت نیست + اسم آوایی مخاطب،
> فرمان از جمله‌ی آخر، آرام کردن آهنگ بی نوسان، بی متن «فکر می‌کنم»، بیدارباش ضعیف بی‌صدا تا تأیید ابری اسم، هویت = اسم بیدارباش تنظیم‌شده‌ی
> هر کاربر (هیچ اسم ثابتی). جزئیات: `docs/specs/device-2.32.10-fixes.md` (تست `Policy23211Test`). ظاهر دست نخورده. **روی گوشی آزموده نشده.**

**Next:** device test of 2.32.11 (device-2.32.10-fixes.md §4). Check `wake: weak hit` lines for real wakes delayed or dropped by §26 before changing anything;
check `call stage=plan` / `message stage=plan` lines for how often the direct path is taken.

| 2.32.11 | where |
|---|---|
| §18–§23, §25–§27 | `Policy23211.kt`; callers: `AgentRunner` (ToolOutcome, Identity, WaitText), `RequestRoute`, `CommActions` (CallConfirm, SimAnswer, direct message), `VoiceSecurityHub.confirmFromTurn/voiceOkFor`, `CallNorm` (ClockWords), `ContactMatch` (PhoneticName), `MediaCommands` (CommandClause), `WakeWordService.onWakeStart(silent)`, `AgentService` (weak name-only wait, Identity.stripName), `GreetFlow`, `CallIntent`/`ActionExecutor` (isSelf), `Tools` prompts, `calls/CallBridge`+`SmartCall` |
| §24 | `Policy23210.kt` `OwnPlaybackListen` (REARM_MS, MIN_ERLE_DB) |
| Tests | `Policy23211Test` (17); full suite 960 |

---

## (previous) 2.32.10 handoff


> **وضعیت:** `main` = ۲.۳۲.۸ (vc98). **۲.۳۲.۱۰ (vc100)** روی همان شاخه‌ی `hark-2.32.9` (PR #22، بالای ۲.۳۲.۹) — **merge فقط با تأیید صریح صاحب پروژه.**
> **۲.۳۲.۱۰ (لاگ‌های گوشی ۲.۳۲.۹، ۲۲:۱۲–۲۲:۱۹):** شش قانون تازه با یک نقطه‌ی تصمیم (`docs/specs/policy-rules.md` §12–§17): §12 گوش دادن روی آهنگ خود
> ولورا (آرام شدن ۱۵ dB همان لحظه‌ی حرف، میکروفون بی‌جا باز نمی‌شود، بیدارباش ضعیفِ «لورا/ولی را» همیشه به سنجش ابری اسم می‌رسد)، §13 سیم تماس
> (`SimRule` + `placeCall` با سیم)، §14 قفل صفحه (یک بار «اول قفل گوشی رو باز کن»)، §15 کار بی‌صدا تمام نمی‌شود + گیرنده/متن پیام اول، §16 کار
> حساس با مرز بالاتر فقط برای CAM++ و یک «یه بار دیگه بگو» با شواهد ترکیبی (رد کاذب صاحب گوشی ≈۲۱٪ → ≈۶٪، تخمین شبیه‌سازی)، §17 یادگیری صدا
> امن (فقط CAM++، نوشتن نمایه فقط با تغییر واقعی). جزئیات، اثبات‌شده/فرضیه، آزمون گوشی: `docs/specs/device-2.32.9-fixes.md` (تست `Policy23210Test`).
> ظاهر دست نخورده. **روی گوشی آزموده نشده.**

**Next:** device test of 2.32.10 (device-2.32.9-fixes.md §5). Measure the real owner false-reject of §16 from the `owner-lock: tier=sensitive`
lines before touching any number; if the owner is asked «یه بار دیگه بگو» often, lower nothing — check continuity first. Then STT latency.

## 2.32.10 in one table (English)
| what | where |
|---|---|
| §12 duck own music on near-end voice; AEC reference gain timeline; mic kept open | `Policy23210.kt` → `OwnPlaybackListen` (Detector/Controller), `WakeReopen`; `EchoReference.kt` → `GainTimeline`, `PlaybackEchoRef.gainChange`, `OwnAecTap` (blockTap, `releaseDuck`); `EchoCancel.kt` → `AecStream.blockTap/holdAdaptation`; `LocalPlayer.listenDuck/listenKeep`; `WakeWordService` (WakeReopen) |
| §12 variant wake → cloud check decides | `WakeMatcher.playbackVariant/spotPlayback`; `WakeWordService.wakeIn` (`lastSpotVariant`, `hitVariant`) → `onWakeDone(variant)` → `AgentService.startVoiceSession(wakeVariant)`; `VariantWake.musicRule/decide` in the stage-2 block |
| §13 SIM | `SimRule`, `SimPhrase`, `SimChooser`; `CommActions` (place call), `CallIntent` (`SIM_UNANSWERED`), `CallText`; `Prefs.contactLastSim`; `AgentService.askOnce` |
| §14 locked | `LockedPath`; `AgentRunner` (first task step); `VoiceSecurityHub.gate` (one unlock line per task) |
| §15 | `TaskEnd` (`AgentService.runTask`, `replyCount`); `MessageSlots` (`AgentRunner.slotGate`), `EVERYDAY_WORD_APPS` |
| §16 | `RiskTier`, `SensitiveBar` (`applies`, `COMBINED_MARGIN`), `VoiceCombine`; `OwnerLock.kt` → `OwnerGate.forAction`; `VoiceSecurityHub.gate` (`turnVec`, `sessionVecs`, `scoreVec`); `AgentService.secondUtterance/askOnce` |
| §17 | `AdaptRule` (`changed`, `prune`), `ClipSnr`; `VoiceSecurityHub.accept` (CAM++ only), `Prefs.ownerScoreHistory/adaptDay` |
| Tests / evidence | `Policy23210Test` (23 tests); `PlaybackWakeSim`; `docs/specs/evidence/device-2.32.9-*.txt`, `sim-2.32.10-sensitive-tier.{py,txt}`; playback sim tools were in the agent workspace only (`simwake/`) |

---

## (previous) 2.32.9 handoff

> **وضعیت:** `main` = ۲.۳۲.۸ (vc98، 784f6e4). **۲.۳۲.۹ (vc99)** روی شاخه‌ی `hark-2.32.9` با PR تازه به main — **merge فقط با تأیید صریح صاحب پروژه.**
> **۲.۳۲.۹ (لاگ‌های گوشی ۲.۳۲.۸، ۲۰:۱۰–۲۱:۱۶):** پنج قانون تازه با یک نقطه‌ی تصمیم (`docs/specs/policy-rules.md` §7–§11): §7 متن روی صفحه = متن اجرا
> (`FinalTranscript`)، §8 اقدام باید از همان متن درآمدنی باشد (`ActionAgreement`)، §9 هر جمله دوم‌شخص و کلمه‌به‌کلمه (`PersonCheck`/`VerbatimCheck`،
> صداهای ذخیره‌شده‌ی قبلی کنار رفت)، §10 هرگز «دارم فکر می‌کنم» — فقط بوق نرم و یک «یه لحظه» (`WaitSpeech`/`FillerRule`)، §11 جواب «آره» در کار
> صاحب گوشیِ تأییدشده (`ConfirmGate`)؛ و RepeatPlan (آهنگ خودش ⇒ مکث)، تطبیق از دستورهای کوتاه، `ActionReply`. جدول نوبت‌به‌نوبت، اثبات‌شده/فرضیه،
> سه دور بازبینی و آزمون گوشی: `docs/specs/device-2.32.8-fixes.md` (تست `Policy2329Test`). ظاهر دست نخورده. **روی گوشی آزموده نشده.**

**Next:** device test of 2.32.9 (device-2.32.8-fixes.md §Phone test steps). Then: STT latency (streaming / gate before STT), current-weather answer
in the quick route, extend §8 table to more tools only with log evidence, confirm capture during the question (barge) if the new log shows misses.

## 2.32.9 in one table (English)
| what | where |
|---|---|
| §7 final transcript (live text vs STT, ask once on intent mismatch, log `transcript shown=`) | `Policy2329.kt` → `TurnIntent`, `FinalTranscript`; `LiveTranscript.kt` (`fullText`, `finalAfterEnd`); `AgentService` (`liveTurnText`, block after `var text = text0`) |
| §8 action agreement (model tools), offline Vosk text limited + shown | `ActionAgreement`; `AgentRunner` (before each tool call, `taskRequest`); `AgentService.askAgreement/lastQuestion/takeAgreementTask`, `tryLocalMedia(offlineText)` |
| §9 person + verbatim, cache invalidation | `PersonCheck`, `VerbatimCheck`; `LiveTts` (`lastVerbatim`, `forceStrict`, system text); `Speaker` (cache only verbatim, `v9_`), `AckAudio.fileName` `ack9_`; `SelfLine` R5 |
| §10 wait sounds and filler | `WaitSpeech`, `FillerRule`; `AgentRunner` ticker; `Speaker.speakImpl/speakAck`; `Sounds.waitTone` + `res/raw/velora_wait_soft.wav`; `WorkNarrator.ACK`, `Vary.ACKS` |
| §11 confirm answers + logging | `ConfirmGate`; `VoiceSecurityHub.confirmDecision`; `AgentService.listenYesNo` (`confirmVoiceUnsure`); `Overlay.askConfirmation` end line |
| §1 RepeatPlan, adaptation, runtime voice health | `RepeatPlan`; `AgentService.sayRepeat(blank)`, `lastGateCheck`; `SpeakerVerify.shouldAdapt` (`ADAPT_MARGIN_SHORT`); `RuntimeVoiceHealth`, `VoiceSecurityHub.accept/takeReenrollSuggestion` |
| §5 ActionReply | `ActionReply`; `AgentRunner` QuickTurn REPLY_LOCAL |
| Tests | `Policy2329Test` (15 tests, ~150 rows); `CallConfirmTest`, `Speech2324Test`, `V2253Test` updated |

---

## (previous) 2.32.8 handoff

> **وضعیت:** `main` = ۲.۳۲.۶ (vc96). **۲.۳۲.۸ (vc98)** روی همان شاخه‌ی `hark-2.32.7` (PR #21، بالای ۲.۳۲.۷) — **merge فقط با تأیید صریح صاحب پروژه.**
> **۲.۳۲.۸ (رفع‌های لاگ گوشی ۲.۳۲.۷، ۱۹:۲۰–۱۹:۲۳):** (B) قطع کاذب با صدای خود ولورا: پنجره‌ی پهن تشخیص صدای کاربر تا قفل تأخیر پژواک، توقف
> واقعی TTS (ماشین حالت با حالت لحظه‌ی تصمیم)، قانون پژواک پیش از هر قانون دیگر؛ (C) آلودگی صدا فقط از همین ضبط (نه پرچم گفت‌وگو)، «سارا»ی تنها
> از دروازه نمی‌گذرد، امتیاز پذیرش روی آهنگ خود ولورا؛ (A) اسم بیدارباش جدا سنجیده (دستور کوتاه بعد از اسمِ تأییدشده)، صدای بلندِ آمیخته ⇒ «دوباره بگو»؛
> آستانه پایین نیامد (0.14 احتمالاً صدای دیگری است — فرضیه)؛ (D) سلام ≤ ۲ کلمه، «دوباره بگو» محلی، اتصال گرم دور ریخته نمی‌شود — زمان رونویسی ابری
> کم نشد؛ (E) قانون ۵ `QuickSpeech`. جزئیات، اثبات‌شده/فرضیه، آزمون گوشی: `docs/specs/device-2.32.7-fixes.md` (تست `Policy2328Test`). ظاهر دست
> نخورده. **روی گوشی آزموده نشده.**
> **۲.۳۲.۷:** چهار قانون کلی با یک نقطه‌ی تصمیم (`docs/specs/policy-rules.md`) — جزئیات `docs/specs/device-2.32.6-fixes.md`.

**Next:** device test of 2.32.8 (device-2.32.7-fixes.md §Phone test steps). Then: STT latency (streaming transcript / gate before STT), seed the
echo delay from the last lock, owner decision on media control of Velora's own player without a voice check, merge `SttConfirm` into `ActionSafety`.
Owner's standing rule: general rules / single decision points (policy-rules.md), table-driven tests, no per-phrase special cases.

## 2.32.8 in one table (English)
| what | where |
|---|---|
| Wide echo window until the echo delay is measured (false barge-in on own voice, delay 128 ms late) | `EchoCancel.kt` → `NearEndDetector.process(aligned)`, `HIST` 24, `AecStream.delayKnown`; `EchoReference.delayKnown`; `aligned=` in barge log |
| TTS really stops on a confirmed barge-in when the reply started after the mic opened | `Duplex.kt` → `DuplexMachine.onset/confirmed(now, speakingNow)`; `AgentService.duplexListenOnce` (truthful log) |
| Self-echo rule first (before the gate), long transcripts 60 %, tolerant tokens | `SelfEcho.isEcho(t, spoken, lastReply)`; `AgentService` (after STT; `decideDuringTask`) |
| Contamination only from this capture; other-app playback flag; session `unreliable` removed | `ClipAudit.forTurn(…, otherAudio)`, `Clip.ownPlaybackOnly`; `AudioCapture.Result.otherAudio`; `AgentService.secDropped` |
| VERIFIED over Velora's own music counts; mixed long clips are not "other voice"; wake name scored on its own | `OwnerGate.Input.ownPlaybackOnly/mixedSpeakers/wakeNameVerified`, `evidence`, `decide`; `VoiceSecurityHub.compute/decideTurn`; `SpeechSpan.halfSplit`; `AgentService` (`wakeNameCheck`) |
| Name-only turn mid-session not gated | `AgentService` (`nameOnlyMid`) |
| Greeting ≤ 2 words; re-ask lines cached/local; prewarm keeps the connection | `SelfLine.MAX_GREETING_WORDS`; `WakeGreeting` id 5; `AgentService.greet/sayFallback/prefetchGreetings`; `GeminiClient.prewarm/lastPrewarmOkAt` |
| Rule 5: short quick spoken answers | `Policy2328.kt` → `QuickSpeech`; `AgentRunner` finish |
| Tests | `Policy2328Test` (gate rows + exhaustive, ClipAudit, SelfEcho, DuplexMachine, NearEnd synthetic, QuickSpeech, greeting, name-only, halfSplit); `Policy2327Test` greeting rows |

---

## 2.32.7 in one table (English)
| what | where |
|---|---|
| Rule 1: one voice gate, evidence classes, REPEAT once, `sessionVerified`/`retried`, confirm uses the same table, no name+command join, per-turn log | `OwnerLock.kt` → `OwnerGate.evidence/decide/repeatLine/confirmAccepted`; `SpeakerId.kt` → `decideTurn`; `AgentService` (`secDropped`, `sayRepeat`, `sessionVerified`, `repeatAsked`) |
| Rule 2: self-initiated lines | `Policy2327.kt` → `SelfLine`; `ContextGreeting.candidates/raw` + slots; `AgentService.greet/sayFallback`; `Continuity.offer`; `WakeVerify.ASK_*` |
| Rule 3: action safety incl. wake clip | `AgentService` (contaminated for the wake turn) |
| Rule 4: negation/cancel | `Policy2327.kt` → `CancelRule`; `AgentService` (before shortcut/local/model); `MediaCommands.parse/parseSong`, `FastIntent.parse`, `TaskInterrupt.precheck`; `ShortcutAsk.isValue/hint` |
| Tests | `Policy2327Test` (gate 29 rows + exhaustive grid, cancel 31 rows, self-line tables, during-task cancel, shortcut); older gate tests rewritten |

---

## (previous) after 2.32.6

> **۲.۳۲.۶ (versionCode 96):** رفع‌های لاگ‌های گوشی ۲.۳۲.۵: «سارا سارا» دیگر درخواست یک‌کلمه‌ای به مدل نیست (فقط اسم ⇒ یک بار رونویسی
> بی‌زمینه، وگرنه «جانم؟»)؛ اقدام از صدای آلوده (حرف وسط صدای ولورا) یا جمله‌ی «حدسی» مستقیم اجرا نمی‌شود: رونویسی بی آهنگ‌ها/نوبت‌های قبلی،
> یک بار دوباره بی‌زمینه، ناهم‌خوان ⇒ یک سؤال کوتاه («آهنگ بذارم؟»)؛ «اسکرین‌شات بگیر / عکس از صفحه» محلی و بی‌مدل؛ حرف وسط کار با صدای
> «رد»شده اجرا نمی‌شود؛ ولورا با صدای امضای «پایان کار» خودش را قطع نمی‌کند و اگر پژواک خودش بود جواب را دوباره می‌گوید؛ هر «توقف» منشأ
> لمسی‌اش را ثبت می‌کند؛ فهرست توانایی‌ها بعد از برداشت اشتباه ⇒ یک سؤال کوتاه؛ «نشنیدن»: هر جمله‌ی Vosk با ۵ حدس و سطح صدا، «ساره» برای
> «سارا» (با تأیید ابری)، بهره‌ی ملایم برای صدای آرام، کف نویز بلندمدت؛ درخواست دوم رونویسی بعد از نصب ۲٫۵ ثانیه و تطبیقی از اولین نمونه؛ متن،
> مسیر، ابزار و جواب هر نوبت در «عیب‌یابی صدا». جزئیات، اثبات‌شده/فرضیه، کارهای انجام‌نشده و آزمون گوشی: `docs/specs/device-2.32.5-fixes.md`
> (تست `Device2326Test`). ظاهر دست نخورده. **روی گوشی آزموده نشده.**
> **ادغام‌ها:** ۲.۳۲.۵ (PR #19، head 1c5d2d85) با تأیید صریح صاحب پروژه در main ادغام شد (ab6812f4)؛ PR #18 هم بسته/ادغام‌شده. ۲.۳۲.۶ روی
> همان شاخه‌ی `hark-2.32` (بر پایه‌ی 1c5d2d85) با PR تازه‌ی #20 به main؛ صاحب پروژه ادغام همین نسخه را هم صریحاً تأیید کرد (۲۰۲۶-۱۲-۲۰) — فقط
> بعد از سبز شدن کامل CI (تست‌ها + APK امضاشده)، روش merge، با sha همان head سبز. نسخه‌های بعدی: بدون تأیید صریح merge نکن.

## 2.32.6 in one table (English)
| what | where |
|---|---|
| Name-only wake transcript («سارا سارا», «سارا جان») → re-transcribe once without context if Vosk heard more, else greeting; never a model call | `Device2326.kt` → `NameOnly`; `AgentService` (`wakeBare`, `text0`) |
| Context-STT action safety: contaminated clip → no songs/turns in context; action + (contaminated or whole-phrase uncertain) → plain re-transcription, disagree → one question | `ActionSafety`; `AgentService.sttInContext(contaminated)`, gate before `tryLocalMedia` |
| Local screenshot intent | `ScreenshotIntent`, `FastIntent.Intent.Screenshot`, `AgentRunner.localFast`, `RequestRoute.isDeviceCommand` |
| During-task REJECTED speech on clean audio not executed | `OwnerGate.Input.duringTask`, `belowRejectClean`; `VoiceSecurityHub.decideTurn(duringTask)` |
| No self barge-in on own earcon / first 800 ms without live reference; replay after self-echo | `SelfSoundHold`, `Sounds.ownSoundUntil`, `AudioCapture.selfHold`; self-echo branch in `AgentService` |
| Stop source tracing | `StopTrace`, `stopAgent(reason, source)`; `MainActivity.stopTask(source)`, `Overlay` |
| Capability-list guard + prompt rule | `CapabilityGuard` in `onReply`; `NaturalTalk.promptBlock`, `RetractCue.HINT` |
| Wake misses: guesses + level log, custom-name final-vowel stage-1 match (weak), quiet-speech Vosk gain, long-term noise floor | `WakeLevel`, `WakeMatcher.spotFuzzy/nameKeyMatch/isNameish`; `WakeWordService` |
| Hedge: seeded 2.5 s / 3.5 s after install, adaptive from the first sample, reason logged | `SttLatency` (`HEDGE_MIN_SAMPLES`, `SEED_STT_MS`, `QUICK_SEED_MS`, `samples`), `SttPolicy.hedgeAfter/hedgeReason`, `GeminiClient` |
| Per-turn transcript / route / tool / reply / queue logging | `AudioDiag.stt`, `AgentRunner` route lines, `AgentService.noteTool/onReply/decideDuringTask` |
| Evidence logs | `docs/specs/evidence/device-2.32.5-*` |

### Device check for 2.32.6
See `docs/specs/device-2.32.5-fixes.md` §11.

---

## (previous) after 2.32.5

> **۲.۳۲.۵ (versionCode 95):** رفع‌های لاگ گوشی ۲.۳۲.۴: «سارا + دستور» در یک نفس دیگر نصفه اجرا نمی‌شود (پیش‌صدا تا شروع اسم/جمله؛
> رونویسیِ بی اولِ دستور هرگز اجرا نمی‌شود: یک بار رونویسی کامل، وگرنه فقط فرمان سریع پخش، وگرنه یک سؤال کوتاه)؛ بیدارباش بی دستور =
> «جانم؟» و گوش دادن (هر بستن گفت‌وگو علتش را ثبت می‌کند)؛ آهنگ خود ولورا با پژواک خودش مکث نمی‌شود؛ درخواست دوم رونویسی/جواب از زمان‌های
> واقعیِ ذخیره‌شده (فراخوانی کمتر)؛ سلام‌سازی پس‌زمینه با بیدارباش عقب می‌افتد؛ سلامِ شخص دیگر سؤال بله/نه نیست. **بازبینی ریشه‌ای**
> قابلیت‌های موجود: نشانه‌ی اصلاح («نه » در «خونه»)، سبک («را » در «سارا»)، حال («فوت» در «فوتبال»)، کلید صدای ذخیره‌شده بعد از اصلاح تلفظ،
> اسم خود دستیار در سلام، ثبت لحن. **شخصیت:** هفت حال تازه + نشانه‌ی نرم صدا، لحن/طول جواب بر اساس حال، چهار سطح خنده، قاعده‌های پرامپت.
> جزئیات، فرضیه‌ها، کارهای انجام‌نشده و آزمون روی گوشی: `docs/specs/device-2.32.4-fixes.md` (تست `Device2325Test`). ظاهر دست نخورده.
> **روی گوشی آزموده نشده.** شاخه `hark-2.32`، PR #19 — **هرگز merge نکن.**

## 2.32.5 in one table (English)
| what | where |
|---|---|
| Inline wake pre-roll (to name/utterance start), full pre-roll kept | `WakeCapture.kt` → `WakeLead.keepFromNameInline/keepFramesInline`; `WakeWordService` (`hitFullPre`, `wakeFullPcm`) |
| Prefix-coverage wake verify + recovery (re-transcribe / safe local media / ask) | `ScreenPolicy.kt` → `WakeVerify.coversStart`, `Decision.MISSING_START`, `recover`; `AgentService` |
| Empty/failed wake command → greeting + listen; session-end evidence | `Device2325.kt` → `WakeEmpty`, `SessionTrace`; `AgentService` (`stage`, stray-cancel guard, `endVoiceSession` caller) |
| Own-echo pause gate, stricter AEC readiness, warm-up 3× | `Device2325.kt` → `OwnEchoPause`; `AudioCapture.captureWith`; `EchoReference.onsetReady` |
| Adaptive persisted hedge (STT + quick), idle pool eviction | `FastWake.kt` → `SttLatency`; `Device2325.kt` → `AdaptiveHedge`; `GeminiClient`; `OnDeviceStt.kt` → `SttPolicy.hedgeAfter`; `Prefs.latencyState` |
| Prefetch defer, greeting answers, person greeting | `PrefetchDefer`, `GreetAnswer`, `QuickKey` (`Device2325.kt`); `Speaker.prefetchQuick/quickFile`; `ContextGreeting` |
| Audit fixes | `Natural.kt` → `CorrectionCue`, `UserMood.hit`; `StyleMirror.hasWord`; `ContextGreeting.isAssistant`; tone log in `AgentService.onReply` |
| Personality gaps | `Natural.kt` → `UserMood` (new moods, `read`), `VoiceCue/VoiceCues/VoiceBaseline`, `ToneGuard` (+`Laugh`), `MoodHint`, `RetractCue`, `NaturalTalk.promptBlock`, `Expressive.LIVE_RULE` |
| Spec, evidence logs | `docs/specs/personality-voice-spec.md`, `docs/specs/evidence/` |

### Device check for 2.32.5
See `docs/specs/device-2.32.4-fixes.md` §9.

---

## (previous) after 2.32.4

> **۲.۳۲.۴ (versionCode 94):** رفع‌های لاگ گوشی ۲.۳۲.۳ (SM-A266B، اندروید ۱۷): رونویسی اول دیگر روی اتصال مرده‌ی مشترک گیر نمی‌کند
> (درخواست دوم روی اتصال تازه، زود در شروع سرد)، پخش‌کننده‌ی داخلی: هر تغییر فوکوس ثبت، یک بار فوکوس دوباره، سرویس پیش‌زمینه‌ی
> mediaPlayback (`PlayerService`) و نگهبان گیر کردن پخش؛ Spotify روی قفل ← همان آهنگ از خود گوشی؛ شروع حرف کاذب روی آهنگ تا AEC آماده
> نیست؛ خط‌های `hit→…` فقط برای همان بیدارباش؛ صدای نصفه‌ی سلام ذخیره نمی‌شود. **پاک‌کننده‌ی نهایی گفتار** (`SpeechGuard`): نشانه،
> تگ، شکلک، یادداشت برنامه و جمله‌ی دستورالعمل ابزار هرگز بلند خوانده نمی‌شود. تازه: سلام زمینه‌ای از حافظه (`ContextGreeting`)،
> جواب‌های محلی متنوع (`Vary`)، سبک حرف زدن کاربر (`StyleMirror`) و یادگیری تدریجی حافظه (`LearnCues`) — همه پشت «گفت‌وگوی طبیعی».
> جزئیات، فرضیه‌های اثبات‌نشده و آزمون‌ها: `docs/specs/device-2.32.3-fixes.md` (تست `Device2324Test`، `Speech2324Test`). ظاهر دست نخورده.
> **روی گوشی آزموده نشده.** شاخه `hark-2.32`، PR #19 — **هرگز merge نکن.**

---

## (previous) after 2.32.3

> **۲.۳۲.۳ (versionCode 93):** بازبینی ایستای ۲.۳۲.۰–۲.۳۲.۲ و رفع سه باگ قفل صدا/بیدارباش: دستورِ وسط سلام/جواب ولورا دیگر با صدای اسم
> چسبانده و «تمیز» سنجیده نمی‌شود؛ صدای آلوده مهمان را نمی‌گیرد؛ سنجش دیررس لحظه‌ی بیدارباش دیگر بوق وسط گفت‌وگو نمی‌زند (یک تصمیم برای
> هر بیدارباش). جزئیات و فهرست صادقانه‌ی موارد باز: `docs/specs/audit-2.32.3.md` (تست `Audit2323Test`). ظاهر دست نخورده.
> **روی گوشی آزموده نشده.** شاخه `hark-2.32`، PR #19 — **هرگز merge نکن.**

---

## (previous) after 2.32.2

> **۲.۳۲.۲ (versionCode 92):** «سارا» تنها → همان لحظه گوی + سلامِ ذخیره‌شده (پخش محلی) و گوش دادن؛ بی انتظار برای دستور و بی رونویسی ابری
> اسم (`FastWake`)، سلام‌ها بی‌صدا از قبل ساخته می‌شوند، سکوت پایان حرف ۶۰۰–۷۰۰، مدل رونویسی سریع‌تر اول (`SttLatency`)، خط‌های `timing:`.
> قفل صدا: صدای آلوده (حرف وسط جواب ولورا، اسم روی آهنگ) دیگر سنجیده نمی‌شود (`ClipAudit`)، فقط قاب‌های گفتار به CAM++، «صدای دیگر» فقط
> روی صدای تمیز با ≥ ۲ ثانیه گفتار؛ شروع کوتاه/آلوده پذیرفته و با نوبت تمیز بعدی سنجیده می‌شود (**برای جمله‌ی کوتاه قفل عملاً باز است**)،
> تطبیق نمایه از نوبت‌های تمیز واقعی. جزئیات و اعداد: `docs/specs/fast-wake-safe-lock-2.32.2.md` (تست `FastWake2322Test`). ظاهر دست نخورده.
> **روی گوشی آزموده نشده.** شاخه `hark-2.32`، PR #19 — **هرگز merge نکن.**

---

## (previous) after 2.32.1

> **۲.۳۲.۱ (versionCode 91):** اسم تنها («سارا») → سلام کوتاه و متنوع («جانم؟»…) و ~۸ ثانیه گوش دادن (روی قفل هم)، اسم دلخواه با
> املاهای دیگر («ساره»، «Sara») در مرحله‌ی ۲، رد مرحله‌ی ۲ دیگر بی‌صدا نمی‌بندد (مگر جمله‌ی بلند بی‌اسم + Vosk نامطمئن)، قفل صدا: ادامه‌ی
> کوتاه/روی آهنگِ صاحب گوشی پذیرفته، نوبت اسم تنها سنجیده نمی‌شود و دستور بعدش با «اسم + دستور» سنجیده می‌شود، خط موتور/نمایه در
> «عیب‌یابی صدا»، پیام ثبت دوباره برای نمایه‌ی ناسازگار، hedge کوتاه‌تر و بریدن سکوت. جزئیات: `docs/specs/wake-greet-2.32.1.md`
> (`WakeGreet.kt`, تست `WakeGreet2321Test`). ظاهر دست نخورده. **روی گوشی آزموده نشده.** شاخه `hark-2.32`، PR #19 — **هرگز merge نکن.**


> **۲.۳۲.۰ (versionCode 90), قفل صدای صاحب گوشی + مهمان پنج‌دقیقه‌ای:** با کلید موجود «فقط به صدای من جواب بده» ولورا به هیچ صدای
> دیگری جواب نمی‌دهد (بیدارباش پیش از بوق، هر نوبت، حرف وسط کار، جواب آره/نه)؛ صدای ناشناس بی‌صدا نادیده و فقط در «عیب‌یابی صدا»
> (`owner-lock`) ثبت می‌شود. «به این صدا جواب بده» (فقط صاحب گوشیِ تأییدشده) صدای بعدی را ۵ دقیقه مجاز می‌کند؛ «دیگه به اون جواب نده»
> لغوش می‌کند. موتور اصلی بردار صدا CAM++ روی sherpa-onnx شد (Vosk فقط پشتیبان)، ثبت صدا ۸ جمله، آستانه برای هر کاربر از پراکندگی
> نمونه‌های خودش. **کاربر باید دوباره صدا ثبت کند.** ظاهر صفحه‌ی اصلی/گفت‌وگو/تنظیمات دست نخورده (فقط متن صفحه‌ی ثبت صدا).
> گزارش کامل و سنجش‌ها: `docs/specs/voice-lock-2.32.0.md`. **روی گوشی آزموده نشده.** شاخه `hark-2.32`، PR به main — **هرگز merge نکن.**

## 2.32.0 in one table
| what | where |
|---|---|
| Design, root cause of weak scores, measured FRR/FAR, thresholds, user steps | `docs/specs/voice-lock-2.32.0.md` |
| Pure logic: grant/revoke parser, 5-min pass (injectable clock), gate, guest policy, engine params, speech span | `OwnerLock.kt` (`GuestCommand`, `GuestPass`, `OwnerGate`, `GuestPolicy`, `SpkEngines`, `SpeechSpan`) |
| Scoring/thresholds (centroid+max fusion, leave-one-out calibration, v2 profile `2#engine#…`) | `VoiceSecurity.kt` → `SpeakerVerify` |
| CAM++ engine (sherpa-onnx AAR in `app/libs`, model download + SHA-256), Vosk fallback, hub wiring, guest timer | `SpeakerId.kt` (`SherpaSpeaker`, `SpeakerEmbedder.embedFor`, `VoiceSecurityHub.decideTurn/wakeHitIgnored/confirmAccepted/gate`) |
| Wake-hit check before beep | `WakeWordService` (`hitCheckPending/hitIgnored`) |
| Turn gating, guest commands, expiry speech | `AgentService` (`secDropped`, `guestCommandReply`, `onGuestEvent`, `decideDuringTask`, `listenYesNo(ownerOnly)`) |
| 8-phrase enrolment | `VoiceEnrollActivity` |
| Offline evaluation scripts + raw results | `skills/tools/voiceprint_eval/` |
| Tests | 808 JVM tests / 88 classes green (new `OwnerLock232Test`, 22 tests); ICU check 251 literals + 78 static, 0 bad |

### Device check for 2.32.0
Re-enrol (8 phrases) → «آزمایش» a few sentences (look at «مرز پذیرش») → with «فقط به صدای من جواب بده» on: owner wake + commands;
another person says the wake word / a command (no beep or silence, nothing spoken; log `owner-lock … IGNORED`); owner «به این صدا جواب
بده» → guest asks the time / music → answered; guest «به علی زنگ بزن» → Velora asks the owner; after 5 min the expiry sentence; owner
«دیگه به اون جواب نده». Send «کپی گزارش صدا» (look for `engine=campplus-zh-en-v1`, `accept=`, `owner-lock`).

---

## (previous) after 2.31.0

> **۲.۳۱.۰ (versionCode 89), بازبینی پایداری بعد از ۲.۳۰.۱:** علت کرش‌های پشت‌سرهم ۲.۳۰.۱ و پیام «دسترسی را روشن کن» در حالی که
> روشن بود، یک regex با «}» آزاد در `SpeechClean.kt` بود (JVM می‌پذیرد، ICU اندروید نه ⇒ سرویس دسترس‌پذیری می‌مرد و «روشن ولی قطع»
> می‌ماند). رفع شد + لایه‌ی بی‌خطر `SafeSpeechText` + وضعیت یکپارچه‌ی `A11yCheck` + گزارش خطا روی گوشی (۵ تای آخر، «کپی/ارسال گزارش خطا»)
> + زنجیره‌ی 429 (سقف دقیقه‌ای فقط مدل را کنار می‌گذارد؛ «سهمیه‌ی امروز تموم شد» فقط وقتی همه سقف روزانه دارند) + say/wait روی قفل سخت +
> اعلان «پایان گفت‌وگو» + فوکوس صدا + محافظت میکروفون مسیر پشتیبان. همه‌ی regexها با خود ICU سنجیده می‌شوند
> (`skills/tools/icu_regex_check.py`). ظاهر عوض نشده (فقط متن بنر/راه‌اندازی). گزارش: `docs/specs/audit-2.31.0.md`.
> **روی گوشی آزموده نشده.** شاخه `hark-2.30`، PR به main باز است — **هرگز merge نکن.**

## 2.31.0 in one table
| what | where |
|---|---|
| Root causes, fixes, deferred, device checklist | `docs/specs/audit-2.31.0.md` |
| ICU-safe regexes (fix + guard) | `SpeechClean.kt` (`StageDirections`, `SafeSpeechText`); tests `RegexInventoryTest`, `V2302AuditTest`; real-ICU check `skills/tools/icu_regex_check.py all .` |
| Accessibility status (one source) | `A11yCheck.kt` |
| Crash reports | `CrashLog.kt`, `DastyarApp.safeHandler/recordRecovered`, «عیب‌یابی صدا» |
| 429 chain | `ModelQuota.minuteCooldownMs/usable/allOut`, `GeminiClient` |
| Tests | 786 JVM tests / 87 classes, all green (local `testDebugUnitTest`, aarch64 sandbox) |

### Device check for 2.31.0
See `docs/specs/audit-2.31.0.md` §5 (no crash, banner state, chat + voice, error count 0, 429 switching, strict lock say/music,
audio focus after another app, notification «پایان گفت‌وگو»).

### Current state (2.31.0)
- Branch **`hark-2.30`** (based on 306502b = 2.30.1), pre-release **v2.31.0**, PR hark-2.30 → main **open, never merge without the user**.
- Push without git: `skills/tools/push_gitdata.py "<msg>"` (branch from `VELORA_BRANCH`, default `hark-2.30`).
- Signed by CI with the existing key (cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`).

---

## (previous) after 2.30.1

> **۲.۳۰.۱ (versionCode 88), باگ گوشی:** ولورا یادداشت پنهان لحن را بلند می‌خواند («با لحن گرم و صمیمی گفته شود»).
> علت: `Expressive.LIVE` در ۲.۳۰.۰ جلوی هر جمله‌ی غیرخنثی `⟦یادداشت لحن⟧` می‌گذاشت و همان به‌عنوان متن نوبت کاربر به Gemini Live می‌رفت.
> حالا: هیچ یادداشتی در نوبت‌ها نیست (`LivePayload.turn` فقط متن)، لحن یک بار در دستورالعمل سیستم (Live خودش از معنی انتخاب می‌کند)،
> پاک‌کن `StageDirections` روی همه‌ی متن‌های گفتاری و نمایشی، رونوشت صدای خروجی Live بررسی و هر نشت در «عیب‌یابی صدا» ثبت می‌شود
> (`⚠ Live spoke a stage direction aloud`)، صدای گوشی فقط زیر و بمی/سرعت. به درخواست کاربر کل مسیر تلفظ هم بازبینی شد
> (`docs/specs/pronunciation-audit-2.30.1.md`): اِعراب برای Live می‌ماند و برای صدای گوشی برداشته می‌شود، اضافه‌ی گفتاری، هم‌نگاره‌های بیشتر.
> ظاهر دست نخورده. **روی گوشی آزموده نشده.** PR #17 همچنان باز؛ بدون تأیید کاربر merge نکن.

## 2.30.1 in one table
| what | where |
|---|---|
| Live payloads (setup with tone rule + `outputAudioTranscription`, turn = sentence only) | `LiveTts.kt` → `LivePayload`; tests `LivePayloadTest` |
| Stage-direction sanitizer (display + speech + Live transcript leak check) | `SpeechClean.kt` → `StageDirections`; `Speaker.speakImpl`, `AgentService.onReply`, `ChatStore.add`; tests `StageDirectionsTest` |
| Diacritics per engine (KEEP Live / STRIP phone), repair, ezafe | `SpeechClean.kt` → `Diacritics`, `Ezafe`; `Natural.kt` → `SpeechPrep.ezafe` + homographs; tests `PronunciationAuditTest` (also scans every diacritised literal in `src/main`) |
| Audit report | `docs/specs/pronunciation-audit-2.30.1.md` |

### Device check for 2.30.1
Say something sad, a joke, good news → Velora must **not** say «لحن…»/«گفته شود»/«با خنده». Then «کپی گزارش صدا» and search for
`stage direction` (`removed before speech` = model wrote one and it was stripped; `⚠ Live spoke…` = Live still voiced one → report).
If the log shows `live … error: …transcription…` once, that model rejected output transcription and was reconnected without it (fine).
Listen to the phone voice (turn internet off): «حتماً» should sound "hatman", «صفحه‌ی اول» "safhe-ye avval".

---

## (previous) after 2.30.0

> **خلاصه‌ی فارسی:** نسخه‌ی **۲.۳۰.۰ (versionCode 87)** ساخته شد (کاربر گفت اگر دامنه بزرگ است ۲.۳۰.۰؛ با پیاده‌سازی حافظه و صدای احساسی همین شد).
> در آن: ۱) با «قفل سخت» هم آهنگ و کنترل پخش روی صفحه‌ی قفل آزاد است (تأیید کاربر)، ۲) تنظیمات و منوی ≡ طبق پیش‌نمایش تأییدشده‌ی v2
> با وضعیت واقعی گوشی و جستجوی واقعی، ۳) متن زنده‌ی کلمه‌به‌کلمه زیر اُرب (Gemini Live transcribe؛ فقط نمایش)، ۴) حافظه‌ی ساختاری،
> گفت‌وگوی طبیعی، تلفظ فارسی و لحن احساسی با یک صدای ثابت (پشت کلید «گفت‌وگوی طبیعی»، پیش‌فرض روشن)، ۵) آیکون دوم «صحبت با ولورا»
> از لانچر برداشته شد. **هیچ‌کدام روی گوشی آزموده نشده.** PR #17 باز است؛ **بدون تأیید صریح کاربر merge نکن.**

## Where things are
| what | where |
|---|---|
| Agent guide, user's UI rules, workflow, tools, pitfalls | `skills/README.md` |
| What 2.29.3 changed, untested items, provider seams | `docs/HANDOFF-2.29.3.md` |
| Read-only audit before 2.29.3 (causes per button, orb, mic, settings inventory, voice) | `docs/reports/audit-2.29.3.md` |
| Harsh market/critic review + 3-phase release plan | `docs/reports/critic-review-release.md` |
| **Approved** settings + ≡ drawer design (v2, 10 pages) | `design/settings-preview/*.png`, generator `settings_preview.py`, before/after `compare_main.png` |
| Next-version spec from the user (memory, natural Persian, pronunciation) | `docs/specs/memory-conversation-persian-speech.md` |
| User spec: natural laughter / emotion / timing, ONE voice | `docs/specs/expressive-voice.md` |
| Plan + what 2.30 implemented for both specs (Persian + English) | `docs/specs/plan-2.30.md` |
| Settings/drawer implementation | `SettingsModel.kt` (catalog, real states, search), `VeloraSettings.kt` (drawn pages + drawer), `SettingsActivity.kt`, `SettingsDialogs.kt` |
| Natural talk / memory kinds / speech text / tone | `Natural.kt`, `Memory.kt` (`FactKind`), `Speaker.speak(text, tone)`, `LiveTts` (`Expressive.LIVE_RULE`) |
| Live transcript under the orb | `LiveTranscript.kt` (`LiveTranscriber`, `GeminiLiveTranscriber`), `AudioCapture.frameTap`, `AgentService.liveTranscriptBegin/End` |

## Current state
- Branch `hark-2.29`, PR #17 **open — never merge without the user's explicit approval.**
- **2.30.0 / versionCode 87** (see the final commit on the branch and the report). Signed by CI with the existing key (CN=Dastyar,
  cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`) → installs over 2.29.3.
- Unit tests: all green (747 JVM tests, 80 classes) locally on the aarch64 sandbox and in CI (`testReleaseUnitTest`).
- CI renders: the 7 approved main/chat/personalise renders are **pixel-identical** to 2.29.3 (MAE 0.00). New settings/drawer renders vs the
  approved PNGs (`compare_render.py`, round 2): main 3.2, voice 3.2, look 2.3, perm 2.5, call 1.5, bell 1.3, lock 2.8, info 1.7, drawer 2.1;
  **AI 12.4** because of the extra row «گفت‌وگوی طبیعی» (rows shrink 64→~58 dp). Round 1 had two real bugs (see skills/README §5).
- Delivered to the user 2026-12-20 overnight. **No device test yet.**

### Known differences from the approved settings design (honest list)
1. **56 items, not 55:** «گفت‌وگوی طبیعی» (AI › رفتار دستیار) is new and *not in the approved preview* — it is the kill switch for the 2.30 natural-talk layer the user asked to ship "behind a toggle, default on".
2. «قفل سخت صفحه» description changed to «روی قفل فقط آهنگ و کنترل پخش» (user-approved behaviour change).
3. States are real: the preview's sample showed the wake row as «نیاز به دسترسی» while mic+notifications were granted; the app shows the real switch (4 attention items in the sample instead of 5).
4. Value editors (model, proxy, speed, voice, wake phrase, sliders, SIM…) open small standard Android dialogs — the preview did not specify editors.
5. Footer under each page shows «N مورد، M مورد نیاز به دسترسی» (the preview's «وضعیت‌ها نمونه‌اند» only in the CI render). Main page footer = version.
6. Pages that do not fit (very small screens, rows would be < 48 dp) scroll instead of shrinking further; on 411×891 dp (SM-A266B) everything fits by computation, not yet seen on the device.

## Decisions the user made (2026-12-20) — treat as rules
1. **Market:** this build is the user's personal sideload build (for his own website). If they decide to publish, build a *separate* store build that complies with Cafe Bazaar and Myket rules (see critic review: no self-ADB/WRITE_SECURE_SETTINGS, no VPN/proxy text, privacy policy + consent, fewer permissions, target SDK). Google Play later, if ever.
2. **AI engine:** Gemini is for testing only. For a public release the user wants OpenAI (ChatGPT). Keep new AI logic behind provider-neutral interfaces (`SttContext` / `ContextTranscriber` pattern). Note: Iran is not on OpenAI's API supported-countries list (checked 2026-12-20) — legal review needed before a public release.
3. **Shortcut buttons** (call/music/alarm/message): tap = start listening with a short question. **Chat gear** = «شخصی‌سازی».
4. **Orb:** gold Velora emblem is the default and one option; its colour follows the app accent; other orbs keep their tint.
5. **Settings:** 8 sections incl. «تماس و پیام». Design = approved v2 previews: grouped inset lists, real controls (gold switches, value + chevron, sliders, swatches), status summary card with «بررسی», search, count/attention badges **hollow** (thin amber ring, dark centre, Persian digit in amber, 24 dp), «نیاز به دسترسی» chip hollow with «فعال‌سازی ›».
7. **Strict lock + music (2.29.4/2.30, user-approved):** with «قفل سخت» on, play_media (audio kinds) and media_control are allowed on the lock screen; everything else needs unlock.
8. **One launcher icon:** VoiceLaunchActivity has no MAIN/LAUNCHER (only ASSIST + VOICE_COMMAND). The side key reaches Velora through «دستیار دیجیتال پیش‌فرض».
9. **Natural talk ships default-on behind a switch** (user, 2026-12-20: implement the plan in the same build; never merge before review).
6. **Parked (user said «فعلاً نه»):** background SMS via `SmsManager` without opening the SMS app; Telegram via TDLib login; WhatsApp only via notification direct-reply. Do not build unless the user asks.

## Next tasks (in order)
### A. Device feedback on 2.30.0 (SM-A266B, Android 17)
Ask for the «عیب‌یابی صدا» / «کپی گزارش صدا» log after: lock-screen music with «قفل سخت» on; a few voice turns (does the live transcript
appear word by word? `live transcript ready in …ms`); a joke and a sad sentence (does Live **read** the ⟦…⟧ note aloud or ignore it? real
laughter? `tone <id>` lines); «ولورا رو وِلورا بخون» then a reply containing «ولورا»; the new settings pages + search + drawer; the
launcher should show **one** Velora icon (re-check «دستیار دیجیتال پیش‌فرض» → Velora for the side key).
~~If Live reads the note aloud…~~ It did (user, 2026-12-20 morning) → fixed in 2.30.1 (no per-turn note at all).

### B. Still open
- A/B mic test on the device (which physical mic, levels at 0.3/1/2 m, false wakes from TV).
- Optional notification listener for exact "who is playing" on the music card.
- Use the live transcript's final text to skip the post-turn STT round-trip if its Persian quality is good (plan-2.30 §6).
- OpenAI implementations of the seams (`ToneRenderer`, `LiveTranscriber`, `ContextTranscriber`) when the user decides (legal check first).
  Any new speech engine must never receive tone as text: map tone to real engine parameters or to a once-per-session instruction.

## Rules recap
Investigate → report → visual preview → user approval → implement → CI render compare ≥ 2 rounds → all tests → version bump → APK signed CN=Dastyar → commit/push → update `skills/README.md` + handoff. Be honest about what is untested or differs. Stuck > 2 times on one problem → stop and report.
