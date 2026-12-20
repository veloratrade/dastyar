# Velora 2.32.12 (vc102) — fixes from the owner's 2.32.11 device logs (2026-12-21 00:41–00:52, SM-A266B, Android 17)

Branch `fix/v2.32.12` from main 57461d6 (2.32.11). **Not merged; merge only with the owner's explicit approval.** **Not tested on the phone.**
Rules: `docs/specs/policy-rules.md` §28–§35 (code `Policy23212.kt`), tests `Policy23212Test`.
Evidence: `docs/specs/evidence/device-2.32.11-full-diag.txt` (515 lines; line numbers below) and `device-2.32.11-app-log.txt`.

## 1. Device checklist (NEXT-STEPS.md) against the log
| # | item | result | lines |
|---|---|---|---|
| 1 | other app's music, talk 2 min | not exercised (`playback=false` everywhere) | 16, 74, 200 |
| 2 | name only over music | not exercised | — |
| 3 | «به [contact] زنگ بزن» | **FAIL** — no call placed in 4 attempts. Good part: «زنگ بزنم؟» was never asked; voice passed the sensitive bar (116, 481). Failures: (a) STT «بسام همونه زنگ بزن», read back as «درست شنیدم؟ «بچه ها یه دونه زنگ بزن»» (49–58); (b) same STT, local NOT_FOUND, model asked «بسام توی گوشی به چه اسمی سیو شده؟» while the live transcript said «به سمانه زنگ بزن» (105–126); (c) «سعیدی گفتم» → heavy model 6.2 s → MULTIPLE question (169–193); (d) clean «به سمانه زنگ بزن» was taken as «yes» to «کار قبلی نیمه‌کاره موند؛ ادامه بدم؟» and ran «ادامه بده» (Telegram opened) (448, 468–483). SIM question: not reached | 49–58, 105–126, 169–193, 448–483 |
| 4 | «نه، به [contact] زنگ بزن» | not exercised | — |
| 5 | identity questions | not exercised | — |
| 6 | «به [contact] پیام بده سلام» (Telegram) | **FAIL** — slot question «به سمانه چی بنویسم؟» was right (text missing, 245–246); after the text (271–280) an accidental backdrop touch ended the session (282); continue offer (290) → «جوابش بده» → Telegram flow (307–349); then a spoken send confirmation was asked three times and refused by the confirm voice gate / unclear STT (358–392); never sent; owner stopped (428) | 237–392 |
| 7 | own music + talking, duck once | not exercised (`ownPlaying=false`) | — |
| 8 | locked screen read | not exercised | — |
| 9 | soft voice over own music | not exercised | — |

Missed wake at line 436 (`name not in 7 guesses … «آخه بورزید انجام نده»…`, 4 s after the long-press stop at 428): **not proven** to be a wake — no guess
contains a name-like word (closest distance 3) and the next wake (437) hit at once. No change made (hypothesis: a sentence without the name).

## 2. Changes (one decision point each)
| § | rule | proven by | code |
|---|---|---|---|
| 28 | One confirmation policy for every tool: certain target + params (+ channel) and voice ≥ tier bar ⇒ run, else ONE spoken question. Payment/delete/install/security settings keep one question (pending owner decision) | 350–392, owner report (Telegram) | `ConfirmPolicy`, `MessageCertainty`; `CallConfirm.decide`, `CommActions.sendMessage/smartCall`, `ActionExecutor.confirm/shareFile`, `VoiceSecurityHub.voiceOkFor/voiceOkNow`, `Tools.kt` prompts |
| 29 | Voice-only confirmation; every manual confirm path removed (floating chips, in-app sheet, surfaced card, confirm notification to the activity); ≤ 30 s wait | owner instruction | `VoiceConfirm`; `Overlay.askConfirmation`; `MainActivity` (`confirmSheet`, `surfaceConfirmation`, `onConfirm` removed) |
| 30 | Orb touch: short tap docks the orb (work continues), long press 550 ms stops (haptic), palm/multi-touch ignored; backdrop touch never ends the conversation | 69, 149, 197, 204, 282 | `OrbTouch`; `VeloraOrbLayer.onTouchEvent`, `VeloraMainScreen.Callbacks.orbGesture`, `MainActivity.orbTouched/orbDocked` |
| 31 | A full command is never a «yes» (continue offer, «درست شنیدم؟») | 448, 468–477 | `AnswerKind`; `AgentService` (offer answer, sttConfirmPending) |
| 32 | Voice evidence belongs to one conversation | 107 → 149–150 → 170, 183 | `SessionEvidence`; `VoiceSecurityHub.beginSession/sessionBestNow`; `AgentService.startVoiceSession` |
| 33 | Question asked by the light/quick model is answered on the light model | 126 → 176, 182 | `ContinueModel`; `AgentRunner` ask_user |
| 34 | Contact name from every transcript of the turn (uncertain ⇒ one question); call disagreeing only on the name not read back | 49–58, 105–126 | `TurnNames`; `AgentService.turnAlternates`, `CommActions.probe/nextUncertain`, `AgentRunner` local call |
| 35 | Contact index cached per change + prewarmed; no regex compile per contact | 115→118 (2.7 s), 183→186 (4.6 s) | `ContactCache`; `CommActions.contactsSnapshot/prewarmContacts`; `ContactMatch.base`, `FaText.norm` |
| — | An interrupted «ادامه بده» task keeps the original unfinished task text (the offer no longer loops on «ادامه بده») | 428 → 448, 477 | `PendingText.keep`; `MemoryStore.endTurn` |
| diag | reply latency from end of command; no stale end-of-speech; STT prewarm on every session | 39/63, 264/293, 206–218 | `LatencyMark`, `StageTiming.newSession`, `AgentService.startVoiceSession` |

## 3. Proven vs hypothesis
- Proven (log): failures and lines in the table above; the stale 0.68 sensitive ALLOW (183); the accidental backdrop session ends; «بزن» as yes; cold STT after idle.
- Hypothesis: the split of the 2.7/4.6 s resolve time between the contacts query and ranking (new log field `read=…ms rank=…ms` will show it);
  the confirm voice gate «task not started by a verified owner turn» (365, 391) — with §28 the question is no longer asked in that case, gate itself unchanged;
  latency gains (contacts ~2–4 s, light continuation ~4 s, STT prewarm ~3 s) are estimates.

## 4. Untested on the device
Everything in this version: direct Telegram/SMS send with no question, direct call after a mangled STT name (one «به سمانه؟» question), the voice-only
confirmation and that nothing waits for a tap, orb short tap / long press / palm, continue-offer answered with a new command, session-scoped voice
evidence, contacts cache, light continuation, latency lines.

## 5. Phone test steps
1. Install over 2.32.11 (same cert).
2. «<wake> به سمانه زنگ بزن» ⇒ call with no question (SIM known). Say it fast/mumbled ⇒ at most «به سمانه؟».
3. «<wake> تو تلگرام به سمانه پیام بده که سلام» ⇒ sent with no «بفرستم؟».
4. While Velora talks/works: short tap on the orb ⇒ orb goes up, speech continues; long press ⇒ stops with a light vibration; touch the background ⇒ nothing stops.
5. Leave a task unfinished, wake again, answer the «ادامه بدم؟» with «به علی زنگ بزن» ⇒ calls Ali (not "continue").
6. Send «کپی گزارش صدا»: look for `[confirm] policy`, `stage=plan`, `resolve … read= rank=`, `orb touch`, `session N: voice evidence … cleared`, `continue-offer answer kind=`.
