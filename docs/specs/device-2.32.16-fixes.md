# 2.32.17 (vc107) — fixes from the 2.32.16 phone log

Evidence: `docs/specs/evidence/device-2.32.16-log.txt` (owner's short app log, SM-A266B, 2026-12-21 14:44–14:47 Tehran, app 2.32.16 vc106;
the file has no version header and **no transcripts** — the short log never has them; the FULL diag «کپی گزارش صدا» does). "line N" = line in that file.
Rules: `docs/specs/policy-rules.md` §90–§97, code `Policy23217.kt`, tests `Policy23217Test`, `SettingsFooterTest`, renders in `ScreenRenderTest.settingsSmallScreens`.

## 1. Findings — proven vs hypothesis

| # | Finding | Status | Lines |
|---|---|---|---|
| a | §83 closed a capture on the owner's own continuous speech: 3300 ms, voiced 3100 ms, «صدای پس‌زمینه زیاده…»; the next turn (same command, 6680 ms) was OWNER 0.67 / 374 frames | **proven** that it fired on speech followed by an owner-verified turn; *hypothesis*: the same capture had platform NS on (line 30, `ns=true`), which flattens level dips and helped p90/p10 < 3 | 30–33, 41–45 |
| b | A capture that started during the task (14:45:58, user speech confirmed while Velora was silent) was still recording when Velora spoke its one question (14:45:59), was routed as the answer (14:46:00) and scored as **clean** → «other voice (below reject on 91 clean frames)» → IGNORE → session ended without a word | **proven** order of events and silent end (line 21 wake listening one second later); *hypothesis*: the low score came from Velora's own TTS in the clip (ownAec=false line 3; ClipAudit had no TTS-overlap case for a duplex capture that began while Velora was silent) | 14–21 |
| c | `play_media` blocked: «does not match the transcript (no matching intent)» for an 11-word play request | **proven** the guard fired (no intent found); the exact words are not in the short log. Code review: «مداحی/نوحه/روضه…» were not media nouns (so «یه مداحی بزن» had no PLAY), «می ذاری» with a space, «پلی‌کن» without a space, «گوش بدم/بشنوم» were not play forms | 9, 16 |
| d | quick model stall: hedge at 2804 ms to the **same** model, 503 at 14:45:57, step 7026/7083 ms | **proven** | 10–15 |
| e | separate STT 1.7–5.4 s after each turn while a live transcriber was connected 650–860 ms after capture start. Note: «live transcript ready in ~700ms» is the **connection** becoming ready, not the transcript — when its final text arrives is not in the log | **proven** STT times; *hypothesis*: the live final arrives well before cloud STT (to be measured — the new log lines say which one won) | 18, 31, 42–43, 58–59, 66–67 |
| f | capture config differs between turns (ns=true only on line 30); AGC off everywhere | **proven** | 3, 21, 30, 41, 57, 65, 77, 80 |
| g | settings: version line overlaps text | **proven by test**: `SettingsFooterTest` on the old code — settings home 411×780 dp footer 119 dp *inside* the last card, 360×640 dp 259 dp, drawer below the last row; even at the CI size a section footer was only 5 dp from the card. Root cause: footer drawn at a fixed bottom spot while the content overflowed/scrolled (drawer had no scroll at all; 2.32.16 added a drawer row) | owner 14:50 |

## 2. What changed (by rule)
- §90 `BackgroundClose` — level says "maybe background"; only a CAM++ score below reject on the whole 3 s window closes the capture. Unknown ⇒ keep listening.
- §91 `TtsOverlap` — duplex captures record when Velora spoke; voice check only after it; too little ⇒ contaminated ⇒ «صدات واضح نبود؛ آره یا نه؟» (ConfirmGate ASK_AGAIN).
- §92 `AnswerIgnored` — 1st ignored answer: keep the question, listen again; 2nd: «صدات رو مطمئن نشناختم؛ انجامش ندادم.». Never silent.
- §93 `TurnIntent` play vocabulary (20 positive + 10 negative table rows).
- §94 `QuickHedge` — different model at p75+200 ms (1.2–2.0 s) or at once on early failure.
- §95 `LiveFirst` — live final text wins the race when safe; cloud STT is the fallback (and vice versa on cloud failure).
- §96 `CaptureProfile` / `StreamGain` — AEC on, NS off, AGC off for all turn captures; soft gain only on the live-transcript copy.
- §97 `FooterPlace` — settings home / sections / drawer footer after the content when it would overlap; page scrolls.

Security: §90 can only keep a capture open longer (the turn is still gated); §91 can only turn "other voice" into "unsure" for clips that really contain
Velora's speech; §92 never runs anything; §95 excludes every command family that needs exact names/numbers.

## 3. Phone test for 2.32.17 (after install over 2.32.16)
1. Quiet room, talk continuously 4–5 s («ولورا، یه آهنگ آروم از محسن چاوشی برام بذار که باهاش استراحت کنم») → no «صدای پس‌زمینه زیاده»; it plays. If the line
   still comes, the log line now ends with `voice owner_like/other (score=…)` — send it.
2. Music from another speaker/TV, say the name + a command → «صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو.» only when the window scored below reject.
3. Ask something that makes Velora ask one question (e.g. an ambiguous play request), and answer «آره» right after the question → it runs, or «صدات واضح نبود؛ آره یا نه؟» once — never silence.
4. «یه مداحی از محمود کریمی برام بزن», «یه آهنگ برام می‌ذاری؟», «آهنگ شاد پلی کن» → plays (or asks YouTube/Spotify if not on the phone), never «منظورت…».
5. Follow-up turns («آهنگ بعدی»، «هوای فردا چطوره؟») → log `stt … path=live` and end-of-speech→stt well under 1 s; «به مریم زنگ بزن» still uses the cloud path.
6. Settings → scroll to the bottom; ≡ menu → scroll: the version line is below the last card, never on it (also with a large display/font size).
7. Send the FULL diag («کپی گزارش صدا») — it has the transcripts the short log lacks.
