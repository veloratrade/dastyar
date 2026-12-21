# 2.32.14 (vc104) — fixes from the first device test of 2.32.13 + owner requests

Branch `fix/v2.32.14` (PR #25, includes #24 = 2.32.13 and #23 = 2.32.12). **Merge only with the owner's explicit approval. Not tested on a phone.**

Evidence (verbatim copies of what the owner pasted, SM-A266B, 2026-12-21 11:29–11:32):
- `docs/specs/evidence/device-2.32.13-full-diag.txt` — "diag N" = line N
- `docs/specs/evidence/device-2.32.13-app-log.txt` — "app N" = line N

Rules: `docs/specs/policy-rules.md` §45–§61, code `Policy23214.kt`, tests `Policy23214Test` (12 table tests).

## 1. Logged bugs → rule

| # | What the log shows | Lines | Rule | Proven / hypothesis |
|---|---|---|---|---|
| 1 | «چیکار می‌تونی انجام بدی؟» answered with «زمان‌بندی نشد؛ متوجه نشدم دقیقاً کِی…» — ClaimGuard read the capability list as an unbacked schedule claim | diag 66–79 | §45 `ClaimScope` | proven (log + code path) |
| 2 | short tap on the backdrop docked the orb **and** reached the «زنگ» shortcut under it ⇒ session ended, new «برای چه ساعتی زنگ بذارم؟» | diag 93–110 (105 tap, 110 29-char question) | §46 `ScreenTap` | proven (timestamps + 29 chars = shortcut question) |
| 3 | «ساعت تایمر بذار» on a short first turn ⇒ owner-lock REPEAT (no voiceprint, 1.5 s audio) | diag 128–133, app 50 | — not changed | **pending owner decision** (see §5) |
| 4 | «به سمانه پیام بده» swallowed as the answer to the stale ALARM shortcut question | diag 192 | §47 `ShortcutAnswer` | proven |
| 4b | body asked twice («به سمانه چی بنویسم؟»), «سلام خوبی» lost, message never sent | diag 210, 235, 275 | §48 `MessageBody` | proven (log); why the model lost it = hypothesis (flash-lite after 503s) |
| 5 | 503 cascade: helium, 3.5-flash-lite, 3.1-flash-lite, helium again ⇒ turn→first audio 32.7 s | diag 203–281; app 82–116 | §49 `ModelRace` | proven (log); 4 s stagger / 15 s cap = design choice |
| 6 | prerendered «کار قبلی نیمه‌کاره موند؛ ادامه بدم؟» «only 50% read» and «not cached (incomplete audio)» though 152 162 bytes ≈ 3.2 s | diag 302–306; app 125–126 | §51 `LiveEnd` (+ §50) | symptom proven; cause (generationComplete closes before turnComplete/transcript) = strong hypothesis from code |
| 7 | latency: turn→first audio 9.1 s / 7.7 s / 11.3 s / 32.7 s | app 31, 56, 91, 116 | §49, §52, §61 | report only; the 32.7 s case is §49 |
| 8 | passes: hint shown (diag 134), long-press stop (diag 293), open_app ALLOW (diag 246) | — | — | passed |
| 10 | TTS reads marks (owner 11:33); expected text carried harakat | diag 304 | §50 `SpokenText` | proven for the prerendered line; other paths by code reading |
| 11 | wake: hit→greeting audio 591 ms, cached «جانم؟» played 2.3 s (another cached quick line: 1.2 s, diag 51), hit→listening 3051 ms | diag 22, 30–31, 33, 51 | §52 `PcmTrim`, `WakeEarly` | silence in cached audio = hypothesis by duration; prewarm gain unmeasured |

## 2. Owner requests (2026-12-21 11:33–11:46)

| Request | Rule / place |
|---|---|
| orb centre while the owner speaks, back to its place when silent, centre again on wake/speech | §54 `OrbPlace` (MainActivity) |
| top bar: no «ولورا» text; settings absolute left, chat absolute right, on the emblem line | §57 `VeloraSpec.RECTS`, `VeloraMain` |
| duplicated status («دارم گوش می‌دم» + «گوش می‌دم»), no «دارم فکر می‌کنم» | §55 `StatusText` |
| new chat must not wipe memory; recall earlier chats | §56 `ChatArchive`, `ChatStore.newThread`, `MemoryStore.startThread` |
| chat screen: remove gear (settings via ≡) | §57 `VeloraChat` |
| orb gallery: one circle size | §53 `skills/tools/orb_normalize` |
| approved 2.32.13 proposals (1)–(5) | (1) §49; (2) §58 `TurnLog`; (3) §59 name on screen; (4) §60 `BankLabels`; (5) §61 `ShortVerify` |
| irregularities (approved 11:46): right subtitle rule mirrored, shortcuts equal margins | §57 |

## 3. Fixed while finishing (beyond §45–§61)

- Compile: `Overlay.showQuestion` was defined twice with the same signature (§59 added a second one) ⇒ one definition (also hides hint/confirm row).
- Compile: `CardTransfer.holderName` used `if` without `else` as an expression in the §60 branch ⇒ statement form.
- §60 regression: «انتقال به نام زهرا محمدی» returned «نام زهرا محمدی» (prefix «انتقال به» matched first) ⇒ «نام/به نام» right after a label is stripped (`BankLabels.nameLead`, word-bounded so «نامدار» is kept). Caught by `Policy23213Test.holderNameTable`.
- Tests that encoded the old behaviour: `ClickTargetsTest.orbOut_tapOnControl…` (now: backdrop tap only docks, §46) and `chatScreen_everyTarget` (no gear).
- `GeminiClient.race`: when the next model was cooling and a fresh one still running, the loop polled every 50 ms until the cap ⇒ now waits for a result.

## 4. Not tested on a phone

Everything above. In particular: §46 (touch consumption), §48 end-to-end send, §49 timings under real 503s, §50 whether Live still mispronounces without harakat,
§51 Live event order, §52 trimmed audio and prewarm, §54 orb movement feel, §56 archive recall, §60 real bank-app labels, §61 extra latency/questions.

## 5. Phone test (short)

1. «ولورا» → «چیکار می‌تونی انجام بدی؟» ⇒ a real list, no «زمان‌بندی نشد» (§45).
2. During a conversation tap anywhere outside the orb, then tap a shortcut while Velora speaks ⇒ orb docks, conversation continues (§46).
3. Tap «زنگ» shortcut, then say «به سمانه پیام بده» ⇒ asks «به سمانه چی بنویسم؟» before opening any app; say «سلام خوبی» ⇒ message sent once, no second question (§47, §48).
4. Listen: no read-out punctuation/diacritics; «جانم؟» short; «ادامه بدم؟» complete (§50–§52).
5. Watch the orb: centre while you talk, header when you stop; one status text at a time (§54, §55).
6. New chat (≡) ⇒ ask «یادته قبلاً چی گفتم درباره‌ی …؟» ⇒ recalls (§56).
7. Home: settings left, chat right, no «ولورا» text; chat screen has no gear (§57).
8. Settings › info «متن نوبت‌ها در گزارش» on ⇒ short log shows `turn user: «…»` (§58).
9. Send the full diag + app log afterwards; look for `(§45)`…`(§61)` tags.

## 6. Pending owner decisions (carried over)

- Short first turn ⇒ owner-lock REPEAT («ساعت تایمر بذار», diag 128–133): run low-tier tasks (timer) without a voiceprint, or keep asking to repeat?
- Offer «ادامه بدم؟» after a long-press stop (diag 293–306): keep or drop?
- Remove the «اعراب‌گذاری کامل» toggle (no effect since §50 strips harakat for every engine)?
- Shortcut tap while Velora only listens (no task, not speaking): today = new question (§46 `NEW_ASK`); should it only dock?
