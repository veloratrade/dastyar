# Velora 2.32.16 (versionCode 106) — handoff / task list

Branch `fix/v2.32.16` (based on main `29e3365` = 2.32.15 merged), PR #27. **Never merge without the owner's explicit approval for this version.**
Same keystore (CN=Dastyar, cert 6d59360321e62ec3…). Rules §77–§84, §87–§88 in `app/src/main/java/ir/dastyar/agent/Policy23216.kt` (§85–§86, §89 in `ChatHistory.kt` / `ChatArchive`), table tests `Policy23216Test`.

Evidence (owner's phone SM-A266B, 2026-12-21 13:10–13:38 Tehran, app 2.32.15 (105)):
- `docs/specs/evidence/device-2.32.15-full-diag.txt` («diag N», 491 lines, header «Velora 2.32.15 (105)»)
- `docs/specs/evidence/device-2.32.15-app-log.txt` («line N», short app log; header has no version)

Status legend: **done** = code + table test pushed (CI status in the PR) · **in progress** · **not started**. Nothing here is device-tested.

## A. Audio / turn fixes (priority 1)

| # | Task | Status | Acceptance criteria | Evidence |
|---|---|---|---|---|
| A1 | Background music / other audio kept the turn capture open (§76 lower hold threshold) → song lyrics transcribed, owner-lock IGNORE/REPEAT loop | **done** (§77 HoldBridge + quiet-floor, §83 BackgroundAudio + BackgroundLine) | Capture with sustained background audio (≥80 % of a 3 s window above floor×1.6 and p90/p10 level depth < 3×) ends after ~3 s; no STT, no voice check, no REPEAT; «صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو.» said once per conversation, then listening; second time → close (logged). §76 lowered hold only when noise floor ≤ 200 rms; hold frames only within 600 ms of a real (onset-level) frame. Owner speech with pauses never classified as background (table test). Security unchanged/stricter (lyrics never become a command, even with the lock off). | diag 65–97 (noise 1000/233, voiced 6900 ms, «می‌زنه خبردار راهی شده علمدار», «عباس، یاسر کرار…»), app-log 21–36 |
| A2 | `voicedMs` counted hold-level noise as speech; turn-check log printed frames=0 when no vector | **done** (§78) | voicedMs = onset-level frames only; turn-check log shows the real speech-frame count the check saw. Voice check itself (SpeechSpan, thresholds, MIN_FRAMES) unchanged. | diag 70/72 |
| A3 | First turn 13:11:22, 3.5 s, score 0.34 → REPEAT | **analysed, no code change** | Wake clip had voiced=0 ms after the name (diag 31) and STT «آزادی» (diag 40) — no command; background speech/music was already present before the wake (diag 13–25 Vosk guesses of sentences). Hypothesis: mixed background audio lowered the score. | diag 13–44 |
| A4 | hit→listening 6746 ms; «hit→greeting audio 12946 ms» for a mid-conversation name | **done** (§79 MidName, §80 GreetTiming) | Name again mid-conversation → only «جانم؟»/«بله؟» (never «سلام…»); greeting timing after a turn capture is «end-of-speech→greeting audio». hit→listening 6746 ms is real (includes the 3.6 s repeat line, diag 44–46). | diag 45–64 |
| A5 | «Silent» dropped turn (13:35:51–13:36:02) | **done** (§81, §84) | Full diag shows it was NOT a silent drop: capture 1.9 s, voiced 520 ms, score 0.11, then STT started 3.5 s after capture end and the owner long-pressed (stop) while «thinking». Fixes: any listening window Velora opened (greeting / repeat) that hears nothing ends with «چیزی نشنیدم.»; session end without a reply / cancelled is written to the short app log; STT vocabulary (contacts/apps, 5-min cache) is warmed at capture start (§84). | diag 341–363 |
| A6 | hit→feedback 535 ms (beep path) vs 52 ms | **done (label only)** (§82) | Cause in code: with the owner lock on, beep+orb wait for the CAM++ wake-voice check (diag 30: 220 ms compute + thread). Behaviour kept (security); log now says «beep + orb, after the owner voice check». Faster option = proposal. | diag 27–32, 341–347 |
| A7 | External playback toggling 13:31–13:35 | noted | Wake «playback started/stopped» = other app's media on the phone; not related to A1 (otherAudible=false there). | app-log 43–64 |
| A8 | Regression table test: long noise capture with little speech | **done** | `Policy23216Test.longNoiseCaptureWithLittleSpeechEnds`, `backgroundAudioDetected`. | — |
| A9 | «دوباره بگو» loop: REPEAT (13:11:24) → IGNORE → REPEAT again (13:11:56) in ONE conversation | **done** (§87 `RepeatOnce`, review round 2) | Root cause (code): `repeatAsked` was cleared after every gate decision, so after an IGNORE the next unsure turn was «first» again. Now at most one REPEAT per conversation; later unsure turns are IGNORE (never executed). | diag 74, 88–96 |
| A10 | Vocabulary warm-up (§84) and STT could query contacts/apps twice in parallel | **done** (one lock; the second waits and reads the cache) | — | diag 355–361 |
| A11 | voicedMs vs voice-check count in different units | **done** (log prints `checkSpeech=…ms` next to `voicedMs=…`; both ms). They are still two measures (capture frames above onset vs SpeechSpan frames of the check) — not forced equal | | diag 70/72 |
| A12 | Non-owner SPEECH (TV dialogue, other people) still keeps a capture open until silence (max 30 s); only continuous audio (music) ends early | **not done** — proposal «early voice check at 3 s» | | — |

## B. Chat history like ChatGPT (priority 2) — owner 13:45–13:46

| # | Task | Status | Acceptance criteria |
|---|---|---|---|
| B1 | «گفت‌وگوی جدید» opens an EMPTY thread on screen | done (§56; meta reset in §85) | New chat → screen empty; previous messages archived (text only). |
| B2 | Chat-history list in the ≡ drawer | **done (code, untested on device)** — drawer row «گفت‌وگوهای قبلی» opens `ChatHistoryActivity` | Newest first; auto title = first user line trimmed (≤ 40 chars); date (Persian digits); reuse drawer styling; only UI change allowed = this drawer addition. |
| B3 | Open an old chat to read and continue | **done** (`ChatStore.openThread`) | Tap → that thread becomes current (current one archived first); continuing appends to it. |
| B4 | Long-press → rename / delete | **done** | Rename stores a custom title; delete asks ONE confirmation; deleting never touches memory. |
| B5 | Memory/recall spans all chats | already true (§56 `ChatArchive.search` + note) — keep | Model recall uses all archived threads. |
| B5b | Continuing a reopened chat had NO context (memory turns since reopen / 20-min window) | **done** (§88 `ReopenedContext`, review round 2) | Reopened chat ⇒ model gets that chat's last pairs (any age) until «گفت‌وگوی جدید». |
| B6 | Storage local, bounded, no audio | **done** (§89: 100 chats × 200 msgs; current chat same cap; encrypted prefs, text only) | Chat date = last message (reopen-and-leave keeps order); «دیروز» safe across new year; older Persian year shows the year. |
| B7 | Unit tests | **done** (`ChatHistoryTest`) | Table tests for archive / list order / title / open / rename / delete. |

## C. Search like Telegram (priority 3) — owner 13:47–13:48

| # | Task | Status | Acceptance criteria |
|---|---|---|---|
| C1 | Search icon in chat-history header → full search bar (back arrow, clear ×) | **done** | Expands in place; back closes. |
| C2 | Instant results while typing, grouped «گفت‌وگوها» (title matches) then «پیام‌ها» (message matches) | **done** | Each message result: sender (شما/ولورا), date, snippet with matched words highlighted; tap opens that chat scrolled to the message. |
| C3 | Persian-aware normalization | **done** (`FaSearch.norm`; round 2: space = ZWNJ = none) | ی/ي، ک/ك، ZWNJ/space, harakat/tatweel removed, Persian/Arabic digits → one form; matching on normalized text, highlight mapped back to original offsets. |
| C4 | In-chat search with ↑↓ and «۳ از ۱۲», match highlighted in the bubble | **done via search**: a message result (also of the current chat) opens the chat with the ↑↓ bar; scroll waits for layout (round 2). A ⌕ icon in the open chat's header is NOT added (header locked to the §57 mockup) — **owner decision pending** | |
| C5 | Recent searches remembered (clearable) | **done** | Local, bounded (e.g. 10). |
| C6 | Unit tests for normalization, matching, grouping, snippet/highlight ranges, match navigation | **done** (`ChatHistoryTest`) | |

## Review round 2 (2026-12-21 ~14:10–15:10, fresh review of PR #27 + diag)
- CI: **af24dc6 green** — run https://github.com/veloratrade/dastyar/actions/runs/50785562279 , artifact `Velora-2.32.16-apk` (vc106, signer CN=Dastyar SHA-256 6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4, verified with apksigner in CI and independently). The three earlier failures were compile clashes (ChatHistory/Jalali redeclared, fixed in 87ca8b8) and one transient Gradle plugin-resolution error; **e81e915 green** (unit tests + signed APK + renders).
- New fixes: §87 (A9), §88 (B5b), §89 (B6 bounds/dates), search space=ZWNJ (C3), highlight after layout (C4), vocab lock (A10), log units (A11). Tests: `Policy23216Test.repeatOncePerConversation`, `reopenedChatContext`; `ChatHistoryTest.spaceZwnjNoneMatchAndMapBack`, `dateLabels`, `archiveDateIsLastActivity`.
- Still hypothesis: A3 (score 0.34 — 3 s pre-roll with background speech in the wake clip), the 3.5 s pre-STT gap (vocabulary query), §83 thresholds (simulated, not measured on the phone).
- Owner decisions pending: ⌕ icon in the open chat header (C4); the history list lives on its own page opened from the ≡ row, not inline in the drawer (drawer is a fixed canvas); A12 early voice check.

## D. Carried over (from NEXT-STEPS.md, unchanged)
Locked-screen STT 8.5 s; Telegram silent stop unproven; weak real wake may stay silent 1–4 s; sensitive-tier FRR/FAR simulated only; latency end-of-speech→audio; heavy model 429/day;
pending owner decisions: lock-off calls/messages question, player controls without voice check, next latency step (streaming STT?), speaker model missing ⇒ lock open/closed.

## Phone test for 2.32.16 (after install)
1. Play music/TV loudly in the room, say the name and a command → expect «صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو.» within ~3 s (not lyrics, not «دوباره بگو» loops).
2. Quiet room, soft voice: name + short command → runs (no «صدات رو…» loop).
3. Name, then stay silent 8 s → «چیزی نشنیدم.»
4. Mid-conversation say only the name → «جانم؟»/«بله؟» (never «سلام…»).
5. Unsure voice twice in one conversation (whisper from 2 m) → at most ONE «صدات رو…، دوباره بگو», never a second one.
6. ≡ → «گفت‌وگوهای قبلی»: open yesterday's chat, ask a follow-up («و یورو؟») → answer uses that chat's context; long-press rename/delete.
7. Search «می زنم» (with a space) finds «می‌زنم»; tap a message → ↑ ↓ «۱ از N».
8. Send «کپی گزارش صدا» (FULL diag) after the test.
