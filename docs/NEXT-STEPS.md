# Velora — next steps (handoff, 2026-12-21)

State: main = merge 503a1f1 (PR #22, versions 2.32.9–2.32.11, vc101), merged on owner's explicit approval. NOT device-tested.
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
- Calls/messages: direct when contact certain + SIM known + voice ≥ sensitive bar; else ONE combined question (owner-approved).
- No audio stored (embeddings only). No separate companion app. Music: device player unless user names YouTube/Spotify.
- Each report ends with «پیشنهادها» (3–5, why/effort/risk); implement only after owner picks.

## Device test checklist for 2.32.11 (owner to run, send «کپی گزارش صدا»)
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
- Latency: wake→first audio up to 10 s; end-of-speech→audio 3–10 s.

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
- Should Velora's own player controls («بعدی», «قطع کن») skip voice verification?
- Next latency step: streaming STT, or a gate before STT?
- If the speaker model is missing on device: lock open or closed?
- Calls test info: phone model / Android / carrier / Wi-Fi calling.

## Roadmap after device test passes
- v2.18-style Live native-audio (ChatGPT-voice-like) path, then offline mode.
