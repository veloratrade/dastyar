# Velora — next steps (handoff, 2026-12-21)

State: main = 2.32.11 (vc101). **2.32.12 (vc102)** on branch `fix/v2.32.12` (PR, not merged): fixes from the 2.32.11 device logs + owner-approved
§28 one confirmation policy for every tool, §29 voice-only confirmation (manual confirm UI removed), §30 orb touch. See `docs/specs/device-2.32.11-fixes.md`. NOT device-tested.
Read first: docs/HANDOFF-NEXT.md, docs/specs/policy-rules.md (§1–§27), skills/README.md, docs/specs/device-2.32.10-fixes.md, docs/specs/evidence/.

## Owner standing rules
- General rules with ONE decision point; table-driven tests; regexes pass icu_regex_check; no UI/layout change unless asked.
- Self-driven audit: review→fix passes until a pass finds nothing new, then deliver APK. Don't make the owner report bugs one by one.
- Honest reports: proven (with log lines) vs hypothesis; list what is untested on device.
- Every build installs over the last: same keystore (CN=Dastyar, 6d59360321e62ec3…), bump versionCode/versionName.
- Never merge without the owner's explicit approval for that version.
- Speak only result / necessary question / honest failure. No thinking filler (text or speech). Second person, verbatim.
- Never say «انجام شد» unless the tool really succeeded (§18).
- No hardcoded assistant name: identity = each user's configured wake word; owner name from that user's memory (§27).
- Every tool (calls, SMS, messengers, share…): direct when intent/target/params certain + voice ≥ tier bar; else ONE spoken combined question (§28, owner-approved 2026-12-21). Confirmation is voice only — no buttons/cards/notification confirms (§29).
- Orb: short tap = dock (work continues); long press 550 ms = stop (§30).
- No audio stored (embeddings only). No separate companion app. Music: device player unless user names YouTube/Spotify.
- Each report ends with «پیشنهادها» (3–5, why/effort/risk); implement only after owner picks.

## Device test checklist for 2.32.12 (owner to run, send «کپی گزارش صدا»)
2.32.11 results (log 00:41–00:52): items 3 and 6 FAIL (fixed in 2.32.12: §28, §30–§35), items 1, 2, 4, 5, 7, 8, 9 not exercised — repeat them.
Extra for 2.32.12: orb short tap / long press / palm; Telegram message with no «بفرستم؟»; answer «ادامه بدم؟» with a new command.
1. Other app's music, talk 2 min without the name → no beep/greeting (§26).
2. Name only over music → short delay then greeting; «آهنگ بعدی».
3. «به [contact] زنگ بزن» → no «زنگ بزنم؟»; at most one SIM question; «دو»/mangled «سیستم کارت دو» works.
4. «نه، به [contact] زنگ بزن» → call, not alarm.
5. «اسمت چیه؟» / «اسم من چیه؟», then change wake name and ask again.
6. «به [contact] پیام بده سلام» → sent without «بفرستم؟», text on screen.
7. Velora's own music + talking → duck once, no pumping (§24).
8. Locked screen: «این صفحه رو بخون» → «اول قفل گوشی رو باز کن» once.
9. Soft voice over own music → wake works (sim 33%→75% at −28 dBFS).

## Open bugs / unproven
- Locked-screen STT took 8.5 s (cause unproven; need diag at that moment).
- Telegram silent stop: never seen in logs; §15 rule added from code review only.
- Weak real wake may stay silent 1–4 s until cloud name check.
- Sensitive-tier FRR/FAR are simulation estimates (owner FRR ~6%, similar-voice FAR ~2.5%).
- Latency: end-of-speech→audio 6–10 s in 2.32.11 (contacts resolve 2.7–4.6 s, heavy model for a quick question's answer, cold STT after idle — addressed in 2.32.12, unmeasured). «wake→first audio» now excludes the user's own silence.
- Confirm voice gate «task not started by a verified owner turn» refused real owner answers (log 2.32.11 lines 365, 391); §28 avoids the question when certain, the gate itself is unchanged.
- Missed wake at 2.32.11 line 436: not proven (no name-like guess).

## Proposals (not implemented; owner chooses)
1. Spoken weather answer instead of opening a page — low effort/risk.
2. Streaming STT while speaking (near-instant replies) — high effort, medium risk.
3. Hear «آره» during the question (barge-in confirm) — medium effort, echo risk.
4. Second voice enrollment (4 short phrases at usual distance/tone) — low effort, small enrollment-screen change.
5. «چی گفتی؟ / تکرار کن» replays last answer without a model call — low.
6. Two-channel AEC for dual-speaker phones — high effort, best ERLE gain.
7. Optional call-log permission to learn per-contact SIM — low effort, privacy risk.
8. Soft confirmation tone when music ducks — low.
9. Real similar-voice calibration with several Persian voices — medium, safe.
10. Streaming STT on lock screen — high.
11. Log the source of every music start (Velora / notification / other app) — low.
12. Per-contact default SIM shown in settings — low.
13. Separate wake threshold over other apps' playback — medium; may lower real wakes.
14. «Message sent» card with a short undo (delay send) — medium.

## Pending decisions with owner
- §28 kept exceptions: should payment / delete / install / security-setting actions also run with no question when certain? (now: one spoken question)
- Owner lock off: no voice is measured, so §28 still asks one question for calls/messages. Keep?
- Should Velora's own player controls («بعدی», «قطع کن») skip voice verification?
- Next latency step: streaming STT, or a gate before STT?
- If the speaker model is missing on device: lock open or closed?
- Calls test info: phone model / Android / carrier / Wi-Fi calling.

## Roadmap after device test passes
- v2.18-style Live native-audio (ChatGPT-voice-like) path, then offline mode.
