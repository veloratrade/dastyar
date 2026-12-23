# 2.32.15 phone test → 2.32.16 fixes (§77–§89)

Evidence: `evidence/device-2.32.15-full-diag.txt` (header «Velora 2.32.15 (105)», "diag N") and `evidence/device-2.32.15-app-log.txt` ("line N").
Phone SM-A266B, 2026-12-21 13:10–13:38 Tehran. Nothing below is device-tested yet.

## 1. Findings — proven (log + code) vs hypothesis

| Finding | Proven / hypothesis | Lines | Fix |
|---|---|---|---|
| Captures of 7.7 s / 8.2 s were background music (lyrics «می‌زنه خبردار راهی شده علمدار», «عباس، یاسر کرار…»); noise floor 1000 / 233 vs 60 in the quiet room; §76's lowered hold (noise × 1.6) and no end condition for continuous audio kept them open; owner-lock correctly found no owner voice → IGNORE then REPEAT | **proven** (diag + code `VadGate`/`CaptureHold`) | diag 65–97, 351 | §77, §83 |
| «frames=0» in the log although audio was long: the log printed 0 whenever no x-vector was built | **proven** (code `SpeakerId.compute`) | diag 72, 89 | §78 (log only) |
| `voicedMs` counted hold-level frames as speech (6900 ms of music) | **proven** (code) | diag 70 | §78 |
| First turn 3.5 s score 0.34 → REPEAT: wake clip had 0 ms voiced after the name and STT «آزادی»; Vosk heard sentences of other speech/music from 13:10:50 on | **hypothesis**: background audio mixed into the wake clip lowered the score | diag 13–44 | none (A1 covers the later loop) |
| hit→listening 6746 ms = 3.6 s «repeat» line + capture start; correct | proven | diag 44–46 | — |
| «hit→greeting audio 12946 ms» measured from the old wake for a mid-conversation name; greeting «سلام، بفرمایید.» mid-conversation contradicted the 2.32.1 comment | **proven** (code `FastWake`, `WakeGreeting.pick`) | diag 59–62 | §79, §80 |
| Beep path 535 ms vs 52 ms: with the owner lock on, beep + orb wait for the CAM++ wake-voice check on its own thread | **proven** (code `WakeWordService` lock path) | diag 27–32 | §82 (label) |
| Last session «dropped silently»: not silent — capture 1.9 s, voiced 520 ms, score 0.11; STT started 3.5 s after capture end; owner long-pressed at 13:36:01.7 while «thinking» | proven (diag); cause of the 3.5 s: **hypothesis** = STT vocabulary (contacts/apps query, cache expired after 24 min idle) — it is the only work between capture end and the STT request in `sttInContext` | diag 353–363 | §84; §81 for windows that truly hear nothing |
| Wake «playback started/stopped» 13:31–13:35 = another app's media on the phone; unrelated | proven | line 43–64 | — |

| (round 2) «دوباره بگو» said twice in one conversation: REPEAT 13:11:24 → IGNORE 13:11:45 → REPEAT 13:11:56; cause `repeatAsked` cleared after each gate decision | **proven** (log + code `AgentService.secDropped`) | diag 59, 74, 88–96 | §87 |
| (round 2) Reopened chat continued without its context | **proven** (code `AgentRunner` recent turns) | — | §88 |

## 2. Phone test (2.32.16)
1. Loud music/TV in the room → name + command ⇒ within ~3 s «صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو.» (no lyrics executed, no «دوباره بگو» loop). Second time ⇒ conversation closes.
2. Quiet room, soft voice: name + short command ⇒ runs.
3. Name, then silence 8 s ⇒ «چیزی نشنیدم.»
4. Mid-conversation say only the name ⇒ «جانم؟»/«بله؟».
5. After 10+ min idle: name + command ⇒ look at `turn stages:` end→stt; it should not include a multi-second gap before STT.
6. Unsure voice twice in one conversation ⇒ only ONE «دوباره بگو» (§87).
6b. ≡ → «گفت‌وگوهای قبلی»: list, open an old chat and continue (follow-up uses its context, §88), long-press rename/delete; ⌕ search «علی» (also typed with ي) ⇒ grouped results with highlights; tap a message ⇒ chat opens with ↑ ↓ «۱ از N».
7. Send the FULL diag («کپی گزارش صدا»).
