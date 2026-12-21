# Velora 2.32.13 (vc103) — owner decisions 2026-12-21 + the 2.32.12 device app log (01:38–01:47)

Branch `fix/v2.32.13` from `fix/v2.32.12` (b4d1f33, PR #23). **Not merged; merge only with the owner's explicit approval.** **Not tested on the phone.**
Rules: `docs/specs/policy-rules.md` §28 (rewritten) and §36–§44 (code `Policy23212.kt`, `Policy23213.kt`), tests `Policy23213Test`.
Evidence: `docs/specs/evidence/device-2.32.12-app-log.txt` (161 lines, the short «app log», no transcripts; line numbers below).

## 0. Which version produced the log
Not printed in the app log. **Inferred 2.32.12**: line 34 labels the first reply after a wake session «turn→first audio»; in 2.32.11 the same situation was labelled
«wake→first audio» (2.32.11 diag line 63) — the 2.32.12 `LatencyMark` change. Not proven.

## 1. 2.32.12 test steps against the log
| step | result | lines |
|---|---|---|
| 1 install over 2.32.11 | not visible in the log | — |
| 2 «به سمانه زنگ بزن» ⇒ call with no question (SIM known) | **PASS (partly)**: local route, no model (29), sensitive ALLOW 0.69 ≥ 0.61 (30), **no «زنگ بزنم؟»**, the only question was the SIM question (31: 17 characters = «با سیمِ یک یا دو؟», the SIM was not yet known for this contact), call placed (47 slot2, 49 OFFHOOK). **FAIL part:** the SIM was asked twice — first answer (39, 9 chars) unclear ⇒ «سیمِ یِک یا دو؟» (40, 15 chars) ⇒ slot2 (47). Latency: end-of-speech→first audio 6.9 s (35): STT 2.5 s for 1.9 s audio (26–27), **2 s between the transcript and the route (28→29)**, ~1 s resolve (29→31). | 23–49 |
| 3 Telegram message with no «بفرستم؟» | not exercised | — |
| 4 orb short tap / long press / backdrop | not provable from this log (orb touches are written only to the full diag «کپی گزارش صدا») | — |
| 5 «ادامه بدم؟» answered with a new command | not exercised (no offer line; the 21-char line at 61 is not the 41-char offer) | — |
| — session 01:45:40–01:47:30 (button session) | two model actions blocked by §8 «does not match the transcript; asked once» (72, 138), a vague model question (95), a REPEAT on a 1.1 s answer (155). **Cannot be judged without transcripts** (full diag needed). STT 6.2 s / 7.5 s / 5.0 s (67, 82, 153), end-of-speech→first audio 11–12.5 s (77, 93, 144); heavy model 429/day (86, 102, 136), 3.5-flash-lite 503 (116). | 60–162 |
| STT hedge (owner note) | 01:38:38 no answer after 2.36 s ⇒ second request (4); total 3.6 s (5); end-of-speech→first audio 5.3 s (12). Also 81–82 (hedge at 3.6 s, second request took 3.9 s more) and 152–153 (3.3 s + 1.7 s). | 4–12, 81–82, 152–153 |

## 2. Changes
| § | rule | proven by | code |
|---|---|---|---|
| 28 | `ALWAYS_ASK` removed; **at most one question per action** (a yes is remembered for the task, no second question); payment/delete/install/security ask only «[X]، همینه؟»; certain target ⇒ no question | owner decisions | `ConfirmPolicy.decide/ask/identityQuestion`, `ConfirmScope.markAnswered/answered`, `ActionExecutor.confirm/approveFromQuestion`, `RiskTarget`, `Tools.kt` |
| 36 | card-to-card: only question = spoken holder-name check after the bank shows it; no/unclear/30 s ⇒ not transferred and said; final transfer tap with no name seen ⇒ refused | owner decision | `CardTransfer`, `ActionExecutor.transferStep/confirm`, `Overlay.askConfirmation(failSpoken)` |
| 37 | yes/no gate: owner evidence from this conversation counts as «started by a verified owner» | 2.32.11 diag 354, 365, 391 | `ConfirmEvidence`, `VoiceSecurityHub.sessionOwnerEvidence`, `AgentService.confirmSessionVerified` |
| 38 | local contact-not-found question | 2.32.11 diag 118–126 | `MissingContact`, `AgentRunner` (`localMissing`) |
| 39 | Vosk n-best as third source for the contact name | proposal (owner-approved) | `VoskNbest`, `TurnNames.pick(vosk)`, `WakeWordService` (alternatives), `AgentService.turnVoskAlts` |
| 40 | one-time orb hint | proposal (owner-approved) | `OrbHint`, `Prefs.orbHintSaid`, `MainActivity.orbTouched`, `AgentService` loop |
| 41 | answer read from every transcript of the same audio (SIM) | 2.32.12 app log 31, 39, 40, 47 | `OneAnswer`, `AgentService.askOnceAll`, `CommActions.askSim` |
| 42 | call command routed before the plain re-transcription (parallel) | 2.32.12 app log 28→29 (cause = hypothesis) | `CallVerify`, `AgentService` (ActionSafety block), `AgentRunner` local call |
| 43 | hedge pool kept warm (5 min, prewarm every turn) | 2.32.12 app log 81–82 (cause = hypothesis) | `HedgePool`, `GeminiClient.FRESH_HTTP`, `AgentService` loop |
| — | «ادامه بدم؟» + orb hint prerendered | 2.32.11 diag 451 | `Continuity.offerSpoken`, `AgentService.prefetchGreetings` |
| — | verbatim check: joined/split words | 2.32.12 app log 95 | `VerbatimCheck.joinAware` |
| — | «صدات رو مطمئن نشناختم؛ دکمه رو بزن» ⇒ «… انجامش ندادم» (no buttons since §29) | code audit | `ConfirmGate.GIVE_UP_*` |

## 3. Proven vs hypothesis
- Proven (log): no «زنگ بزنم؟» on a certain call (29–31, 47–49); two SIM questions (31, 40 by character counts of the exact strings); hedges and their times (4–5, 81–82, 152–153); §8 blocks (72, 138); verbatim false alarm (95); yes/no gate rejecting a 0.42 answer after a 0.73 ALLOW in the same conversation (2.32.11 diag 354, 365).
- Hypothesis: why the first SIM answer was unclear (no transcript in the app log); the 2 s gap 28→29 = plain re-transcription; the 3.9 s second request = cold connection after the 30 s pool keep-alive; the version of the log (§0).

## 4. Untested on the device
Everything in 2.32.13: card-to-card name check on a real bank app (holder-name label variants), refusal path, identity question for uninstall/install/payment, «no second question» after a yes,
§37 gate, local not-found question and its answer, Vosk n-best pick, orb hint, SIM answer from other readings, parallel plain transcript on calls, warm hedge pool, prerendered offer audio.

## 5. Phone test steps
1. Install over 2.32.12 (same cert, vc103).
2. «<wake> به سمانه زنگ بزن» twice: first time at most the SIM question once (answer «دو»); second time no question at all (SIM remembered).
3. «<wake> به [name that is not in contacts] زنگ بزن» ⇒ «… رو توی مخاطب‌ها پیدا نکردم؛ به چه اسمی سیو شده؟» quickly; answer the saved name ⇒ call.
4. «<wake> تلگرام رو حذف کن» ⇒ uninstall with no question if the app page shows «تلگرام»; otherwise one «Telegram، همینه؟» ⇒ «آره» ⇒ done with no second question.
5. Card-to-card (small amount, own second card): «<wake> به [name] صد تومن کارت به کارت کن» ⇒ no question until the bank shows the holder name ⇒ «[اسم]، همینه؟ برای ایشون کارت به کارت کنم؟» ⇒ say «نه» first time (nothing sent, «باشه، کارت به کارت نکردم.»), then repeat and say «آره». Velora never types the card PIN/OTP.
6. During a reply short-tap the orb once ⇒ after the reply «لمس طولانی یعنی توقف.» once; never again later.
7. Leave a task unfinished, wake ⇒ «کار قبلی نیمه‌کاره موند؛ ادامه بدم؟» should start almost at once.
8. Send «کپی گزارش صدا» (full): look for `[confirm] policy … ask=`, `transfer(name=…)`, `yes/no: owner evidence`, `route: local contact-not-found`, `turn names: … vosk=`, `answer readings`, `parallel plain transcript`, `hedge after`, `orb hint said once`.
