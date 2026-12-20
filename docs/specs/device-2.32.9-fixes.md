# Velora 2.32.10 (vc100) — fixes from the owner's 2.32.9 device logs (22:12–22:19)

Branch `hark-2.32.9`, PR #22 (same PR as 2.32.9). **Not merged; merge only with the owner's explicit approval.** UI unchanged.
**Not tested on the phone.** Rules: `docs/specs/policy-rules.md` §12–§17. Table tests: `Policy23210Test`.
Evidence: `docs/specs/evidence/device-2.32.9-*.txt`, `docs/specs/evidence/sim-2.32.10-sensitive-tier.{py,txt}`.

## خلاصه‌ی فارسی
- §12 گوش دادن روی آهنگ خود ولورا: صدای کاربر روی خروجی AEC دیده می‌شود ⇒ همان لحظه آهنگ ۱۵ dB آرام (مرجع AEC با همان بهره)؛ میکروفون
  بیدارباش فقط وقتی منبع واقعاً عوض می‌شود دوباره باز می‌شود؛ شکل‌های اول‌پوشیده‌ی اسم («لورا»، «ولی را») روی آهنگ = بیدارباش ضعیف که **همیشه**
  به سنجش ابری اسم می‌رسد (نه پیش از آن رد، نه «وسط موزیک نادیده»).
- §13 سیم تماس: یک قانون (گفته‌شده > سیم آخر همین مخاطب > پیش‌فرض گوشی > یادگرفته > یک بار پرسیدن) و `placeCall` با `EXTRA_PHONE_ACCOUNT_HANDLE`؛
  صفحه‌ی انتخاب سیم شکست نیست.
- §14 صفحه‌ی قفل: یک بار «اول قفل گوشی رو باز کن».
- §15 هیچ کاری بی‌صدا تمام نمی‌شود؛ گیرنده/متن پیام پیش از باز کردن اپ پرسیده می‌شود؛ «بله» فقط با «تو/در/با بله» اسم اپ است.
- §16 کار حساس (تماس، پیام، خواندن صفحه، حافظه…) مرز بالاتر فقط برای CAM++؛ اگر نرسید یک «یه بار دیگه بگو» و تصمیم با **شواهد ترکیبی**
  (میانگین بردار دو صدا). ردِ کاذب صاحب گوشی ≈ ۲۱٪ تک‌نوبت → ≈ ۶٪ بعد از نوبت دوم (≈ ۴٫۴٪ با پیوستگی گفت‌وگو) — **تخمین شبیه‌سازی، نه اندازه‌گیری گوشی**.
- §17 یادگیری صدا فقط برای CAM++، نمایه فقط وقتی واقعاً عوض شد نوشته می‌شود.

## 1. What the 2.32.9 logs showed → rule (proven = visible in the log; owner = from the owner's report, not visible in these logs)
| log | observation | rule |
|---|---|---|
| soft-wake-music 22:14:13–22:15:15 (proven) | own-player echo after AEC (ERLE 3.5–10 dB) as loud as normal speech (−22…−28 dBFS) ⇒ Vosk "no result"; only a −21 dBFS shout woke it; the wake mic was reopened on the same VOICE_RECOGNITION source (~1 s deaf) | §12 `OwnPlaybackListen`, `WakeReopen`, `WakeMatcher.spotPlayback` + `VariantWake` |
| full-22-19 22:17:54, 22:18:34 (proven) | `sims=2 default=ask-every-time chosen=none` ⇒ dialer's SIM chooser, 9 s with no call evidence ⇒ NOT_CONFIRMED and «خودت انتخاب کن» | §13 `SimRule`, `SimPhrase`, `SimChooser` |
| screen-locked (owner's file name) | owner: a screen task with the phone locked went nowhere; the log has no unlock request line (not proven which step) | §14 `LockedPath` |
| owner | a task can end with no spoken line; message requests open the app before recipient/text are known (not visible in these logs) | §15 `TaskEnd`, `MessageSlots` |
| full-22-19 22:13:17 (proven) | «این چتو بخون» (read_page) on the owner's verified voice, no risk tiering | §16 `RiskTier`, `SensitiveBar`, `OwnerGate.forAction` |
| full-22-19 22:13:17, 22:13:52 (proven) | «voiceprint adapted … (12 adaptive samples)» every turn at accept + 0.03 | §17 `AdaptRule` |

## 2. Review fixes in 2.32.10 (after the previous agent's draft)
| # | problem in the draft | fix | test |
|---|---|---|---|
| a | `MessageSlots` matched «بله» anywhere ⇒ «بله، به علی پیام بده…» (= "yes") read as the Bale app | app names that are everyday words (`EVERYDAY_WORD_APPS`) count only after «تو/توی/در/با» | `messageSlotsTable` (+5 rows) |
| b | `AdaptRule.apply/prune` always return a new list ⇒ `next !== p.adapted` ⇒ the voiceprint setting was re-encoded and rewritten on **every** accepted turn | `AdaptRule.changed(d, pruned)`; written only on add/replace/prune; log «(profile saved)» | `adaptWritesOnlyOnChange` |
| c | `AdaptRule` and the sensitive bar ran for the Vosk x-vector engine too (all numbers are CAM++ numbers) | `SensitiveBar.applies(engine)` = CAM++ only; Vosk keeps the 2.32.9 rules (old `shouldAdapt`, no tiering); `tierLine` says «tiers: off» | `tiersOnlyForCamPlusPlus` |
| d | second utterance for «این چتو بخون» (read_page inside a task on another app): `askOnce` had no recovery when the background mic is silenced and recorded over Velora's own music | `askOnce` re-holds the mic once (like `listenYesNo`) and pauses the own player for that one answer; logs captured length/voiced/ownAudio | (device only) |
| e | a weak **variant** wake over own playback set `wakeMusic=true`, and the stage-2 rule «over music the cloud check is skipped» (`WakeVerify.decide(music)`=ACCEPT) applied to it ⇒ the cloud name check never decided | `VariantWake.musicRule(music, variant)` = music && !variant; variant flag carried `WakeWordService → startVoiceSession(wakeVariant)`; `VariantWake.decide`: name in transcript ⇒ run; transcript starts with a variant + words ⇒ run the rest; else the normal stage-2 failure path (short ⇒ greeting + listen, long ⇒ close). Checked: variant is never `strongHit`, never the bare fast path, and the wake-moment voice check never ignores playback audio | `variantWakeDecision` |

## 3. Sensitive tier tuning (§16) — honest numbers
The draft's flow (second turn: both ≥ accept + 0.05, mean ≥ bar − 0.03) and its single-turn bar gave, in the simulation below:

| rule (bar 0.55 = this owner's) | owner asked again | owner false reject | generic voice FAR | similar voice FAR |
|---|---|---|---|---|
| single turn only (≥ bar) | — | 21.3 % (empirical 7/26 = 27 %) | 0 | 2.43 % |
| draft: + pair rule | 17 % | 11.6 % | 0 | 3.2 % |
| **2.32.10: + «یه بار دیگه بگو», combined vectors ≥ bar + 0.08** | 17.1 % | **6.0 %** | 0 | **2.45 %** |
| **2.32.10 with continuity** (previous verified clip of this conversation) | **1.8 %** | **4.4 %** | 0 | 2.47 % |
| 2.32.10 fallback, no vectors (second alone ≥ bar) | 17.1 % | 7.8 % | 0 | 3.2 % |

- Combining vectors also raises a similar voice's score (averaging removes noise for everyone), so the combined bar is **bar + 0.08**; with a
  plain `combined ≥ bar` the similar-voice FAR was 10 % (rejected).
- **Hypothesis, not measured:** owner scores are the 26 real verified scores (2.32.7–2.32.9 logs); the clip-noise model, the "similar voice"
  (single-clip mean 0.40) and independence of clips are assumptions. Real clips of one session are correlated, so the combined gain is
  probably overstated. The generic-voice number rests on CAM++ other-voice scores 0.14–0.30 seen in the logs.
- The bar is per owner (mean − 1 σ of their own clean scores, clamped 0.55…0.65), so by construction ≈ 16–21 % of single turns fall below
  it for any owner; the second utterance is what brings it down.

## 4. Untested on the device
Everything in this version. In particular: the −15 dB own-music duck and its release, mic-kept-open on player start/stop, variant wakes,
SIM selection with `placeCall` on the SM-A266B dialer and the accessibility pick on its chooser, the second utterance inside a task on
another app (background mic), the real owner false-reject rate of §16, adaptation pool pruning on a 2.32.9 profile.

## 5. Phone test steps (short)
1. Play a song with Velora, speak normally (not loud): «ولورا آهنگ بعدی». Expect the song to drop at once, then the next track. Log:
   `own music ducked −15dB`, no `reopening mic`. Try «لورا…» softly: log `second-stage for a playback-variant hit`.
2. «به مامان زنگ بزن» on a two-SIM phone set to "ask every time": Velora asks once «با کدوم سیم‌کارت؟», then calls with that SIM; next
   call to the same contact uses it without asking. Log `call: sim slotN by …`.
3. Locked screen: «تو تلگرام به علی پیام بده»: once «اول قفل گوشی رو باز کن»; then «به علی چی بنویسم؟» before Telegram opens.
4. «بله، به علی پیام بده که میام» ⇒ no Bale app; «تو بله به علی پیام بده» ⇒ Bale.
5. Sensitive: in Telegram «این چتو بخون» from ~1 m away. If asked «یه بار دیگه بگو», repeat; it should read. Log line
   `owner-lock: tier=sensitive … ALLOW (… combined …)`. Send the logs (`عیب‌یابی صدا`) either way.
