# 2.32.15 (vc105) — fixes from the first device test of 2.32.14 + owner decisions

Device: SM-A266B, Android 17. Logs: `evidence/device-2.32.14-full-diag.txt` (diag N, 12:32–12:38), `evidence/device-2.32.14-app-log.txt`,
`evidence/device-2.32.14-app-log-2.txt` (app2 N, 12:37–12:43), screenshot `evidence/orb-picker-2.32.14.jpg`. Rules: `policy-rules.md` §62–§76.

## 1. Findings → rule

| # | Finding | Evidence | Rule | Status |
|---|---|---|---|---|
| 1 | «بَله، بِفَرمایید.», «صِدات…؛ یه», «بِه سمانه؟» with marks | diag 28, 46, 55, 179 | §62 | **Proven from log + code: a log artifact** — the text sent to Live was already clean (diag 26 expected «بله، بفرمایید.»); logs printed the raw source. Fixed anyway at the source (sanitizer inside each engine, logs show spoken form) and the model prompt no longer asks for harakat (§73). Whether the owner still *hears* marks: untested |
| 2a | Live improvised «من حرفی برای گفتن ندارم…» for «بله، بفرمایید.» | diag 26 | (unchanged) strict retry | Proven; the strict retry worked (diag 31 cached) |
| 2b | 38–50 % then «not cached» | diag 43–60 | §63 | **Proven**: audio length (161 760 / 186 240 bytes = 3.4–3.9 s) is the full line (same line cached at 3.5 s, diag 50); only the transcript was truncated. Same pattern live at diag 143 |
| 2c | 8 Live calls at startup | diag 17–64 | §68 | Cause: 2.32.14 renamed cache files (`v14_`); 2.32.15 keeps names ⇒ 0 calls after install; failed lines get a 2-round budget |
| 3 | «به سمانه؟» although exact:1.00 | diag 159–179 | §65 | Proven (log + code `CallVerify.uncertain`) |
| 3b | «شکارم نیان زنگ بزن» while live + plain both «چیکار می‌تونی انجام بدی؟» | diag 303–324 | §65 USE_PLAIN | Proven (log). Root of the wrong primary = contextual STT bias (hypothesis) |
| 4 | Question chain: «به سمانه؟» → «صدات واضح نبود؛ آره یا نه؟» → … rejected | diag 179–229 | §66 | Proven. «آهنگ بذار» (diag 213) being a misheard «آره، بزن»: **hypothesis** (same vowel pattern; no second reading of that audio exists). «بزن» is already a yes word; «آهنگ بذار» is a full music command (§31) and stays not-a-yes |
| 5 | First command after bare-name wake REJECTED −0.03 while the name verified 0.49 | diag 85–101 | none (security kept) | Proven numbers: voiced −35.2 dBFS (+15.2 dB gain, diag 91), snr 5.5, lowBand −16.8 dB, STT «پوران» conf 0.53 ⇒ the 2.86 s audio was mostly room noise and a far/soft voice; the embedding of noise-dominated audio is not the owner. REPEAT was the right outcome. §76 (hold threshold / hangover) should give more voiced frames; no security change |
| 6 | STT 6–7.9 s | diag 92–96, 110–115; app2 96–97 | none | Proven: the cloud model itself answered late (7.0 s primary, hedge 2.1 s); hedge cap 4.2 s is adaptive p75 × 1.4. Not a bug. app2 137 «13 761 ms» was a **timer bug** (interrupt path kept the previous turn's end) — fixed |
| 7 | hit→listening 2204 ms (2.32.13: 3051) | diag 81 | §52 | Improvement recorded. 3035 ms at diag 288: same hit→greeting audio (631 ms) but «جانم؟» file played 2.38 s vs «در خدمتم.» 1.66 s ⇒ the cached «جانم؟» audio is longer (hypothesis: rendered with a long tail/breath above the −45 dBFS trim) |
| 8 | Live spoke the previous sentence | diag 357–362 | §64 | Proven (log: same «prewarmed» connection reused after a clean turn; code: `spare = conn`) |
| 9 | Empty STT | diag 351, 376 | §76 | Not AEC: own playback had ended (ownPlaying=false, capture started 0.7 s after Velora stopped). Captures were 240/360 ms voiced at −44 dBFS (diag 345) |
| 10 | «پیامِ «ارسال پیامک» رو بِفرِستَم؟» | diag 434–495 | §67 | Proven (code): unreadable field ⇒ draft:"" ≠ approved draft ⇒ question built from the button label |
| 10b | 13.8 s to first audio | diag 436–460 | §67 (question gone), §70 | step 1 1.1 s + send_message 2 s + 503 on helium at 3.2 s + flash-lite 4.4 s. 503 cost unchanged |
| 11 | Hearing weak (owner 12:44) | diag 343–351, 367–376; app2 19, 98 | §76 | Cause from code: one threshold (noise × 2.6) for onset AND «still speaking» ⇒ soft syllables counted as silence. NS-off-in-quiet-room = hypothesis |

Owner decisions implemented: §71 (low-tier short voice), §72 (no offer after long-press), §73 (diacritics setting removed), §74 (shortcut while listening docks).
Approved proposals: (1) §75 `OrbArt.CIRCLE_FRAC` read by norm.py; (2) §69 turn stages; (3) §70; (4) bank labels — hook kept (`BankLabels`), still needs the owner's bank screenshots; (5) `OrbPickerLayoutTest`.
UI: §75 «گوی ولورا» redesign (CI: `orb_picker_before.png`, `orb_picker_after.png`, `orb_picker_after_bottom.png`).

## 2. Untested on a device
Everything. In particular: §62 audible marks, §63 caching, §64 extra setup latency (~0.9 s connection per line is prewarmed in the background; a
back-to-back line may wait for it), §65 both branches, §66 30 s silent window, §67 SMS send without a question, §69 line, §70, §71–§74, §75 look on the
phone, §76 capture behaviour (longer waits for short answers: +0.3 s; one extra 1.5 s window for tiny captures).

## 3. Phone test (short)
1. «ولورا» (name only) → «به سمانه زنگ بزن» ⇒ calls with no question (§65).
2. Say something not a call quietly ⇒ no «… رو توی مخاطب‌ها پیدا نکردم» (§65 USE_PLAIN).
3. «به [contact with similar names] زنگ بزن» ⇒ one question only; answer late/softly ⇒ no second spoken question (§66).
4. «به سمانه پیام بده» → body ⇒ sent without «بفرستم؟» (§67).
5. Talk softly / short answers ⇒ fewer «نفهمیدم» (§76); look for `quiet room … NS off`, `listening 1500ms more` in diag.
6. Long-press stop, wake again ⇒ no «ادامه بدم؟» (§72). «ساعت تایمر بذار» short ⇒ timer set (§71).
7. Settings › گوی ولورا ⇒ new sheet (§75). Settings › voice ⇒ no «اعراب‌گذاری کامل» (§73).
8. Send the FULL diag + short app log; look for `(§6x)`/`(§7x)` tags and `turn stages:` lines.
