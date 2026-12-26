**Latest: 2.32.48 (vc138) on `feat/execution-core` — §147 making a video goes through the edit director; every media «done» needs a new file
(ARTIFACT_NEW)** (`docs/HANDOFF-2.32.24.md` §22, `docs/specs/policy-rules.md` §147). Code a52f018 + a7e07bf. Gate run 51939940458 (a7e07bf): API 35 ✅,
API 30 ✅ + API 34 ✅ on the one rerun of failed jobs (attempt 1 = emulator audio flakes §109 / §91 + wake lag, infra) + release ✅ ⇒ tested APK
Velora-2.32.48 (sha256 0bf5fc08…07e3). 2.32.47 (§146, run 51836064078) is in HANDOFF §21. Next rule number §148.
Next (phone):
1. «یک ویدیو تبلیغاتی بساز» with fresh clips: one plan sentence + only the brand/product question («باشه» = generic text), CapCut/InShot
   driven with cuts, music, Text headline and end card; Export refused until Split/Music/Text were used; the saved file differs from the
   clips. Without a real edit: «ویدیو رو نساختم؛ …؟» and a hamzad-reports `claim_blocked` report.
2. «این عکس رو تو گالری ذخیره کن» / «این ویدیو رو ذخیره کن» from a chat or browser: «ذخیره شد» only when a new file appears; Instagram's own
   «Save» (bookmark) must not be blocked when the phone is not named.
3. Check that ordinary turns (music, calls, screenshots) are unchanged; any `claim_blocked` report on them is a false positive to fix.

**Latest: 2.32.47 (vc137) on `feat/execution-core` — §146 video edit done only when the edit exists, bystanders get silence, microphone mute
mode** (`docs/HANDOFF-2.32.24.md` §21, `docs/specs/policy-rules.md` §146). Code f49575b + 91d10e5. Gate run 51836064078 (91d10e5): API 30 ✅ 35 ✅,
API 34 ✅ on the one rerun of failed jobs (attempt 1 = emulator mic gave only digital zeros, infra) + release ✅ ⇒ tested APK Velora-2.32.47
(sha256 407bc5f2…74db).
2.32.46 (§144/§145, run 51767519351, all green) is in HANDOFF §20. Next rule number §147.
Next (phone):
1. «این ویدیو رو با CapCut ادیت کن» without picking a file: Velora finds the newest video itself and imports it (share / EDIT intent or the
   editor's New project); Export must be refused until a Split/Music step was used; the saved file must differ from the source, else the
   honest «ویدیو رو ویرایش نکردم…» line and a hamzad-reports `edit` problem report.
2. Bystanders: leave a conversation / TV running 10 min near the phone — no «صداتو نشناختم» unless the name was said (≤ 1 per 90 s).
3. Mute: quick-settings tile «میکروفون ولورا», notification button, Settings › حریم خصوصی و امنیت › «میکروفون خاموش», voice «میکروفون رو
   خاموش کن»; while muted no mic indicator, typing still works; restart clears it unless «خاموش ماندن پس از راه‌اندازی» is on.

**Latest: 2.32.46 (vc136) on `feat/execution-core` — §144 edit director + §145 tutorial → learned workflow** (`docs/HANDOFF-2.32.24.md` §20,
`docs/specs/policy-rules.md` §143–§145). Gate run 51767519351 (e3e30bc): API 30 ✅ 34 ✅ 35 ✅ + release ✅ ⇒ tested APK Velora-2.32.46
(sha256 6dc2c432…6e9a). 2.32.45 (§143, run 51690176981, all green) is in HANDOFF §19. Next rule number §146.
Next (phone):
1. «یه ویدیوی خوب بساز» with 5–10 fresh clips and a song file: one plan sentence, ≤ 1 question, then CapCut/InShot driven to Export; check
   the cut times against the beats and that nothing it decided itself was asked.
2. Paste a YouTube CapCut tutorial link in the chat + «یاد بگیر»: steps stored (`app_memory op=show`), then «همونو انجام بده» replays it;
   note every NOT_ON_SCREEN question.
3. Open items: share-target into Velora for links/videos; Files API upload for recordings > 14 MB; speech detection in clips.

**Latest: 2.32.44 (vc134) on `feat/execution-core` — §141 false wakes, §142 owner-track window on 1.5 s of sound, §135 timeline end hold**
(`docs/HANDOFF-2.32.24.md` §18, `docs/specs/policy-rules.md` §140 correction, §141, §142, §135 addition; evidence `docs/specs/evidence/sim142/`,
`wake141/`). Gate run 51566923607 (22b23b4): build ✅ screens ✅ wake_fixture ✅ API 34 ✅ API 35 ✅, API 30 ❌ twice — attempt 1 §91 echo +
cloud STT 503 (§109 PASS), attempt 2 (rerun) §109 TEXT only (owner track and end right, VERIFIED 0.68; cloud STT wrote the other voice)
⇒ release skipped, **no tested APK**. Next rule number §143.
Next (owner decides):
1. §109 text on API 30 = the cloud STT on a two-voice mixture (a coin flip on every API; only API 30 judges it). Options: judge §109 on the
   capture end + kept range + owner track only and keep the text as informational, or send the STT only the owner's sound (kept range
   cut tighter / a per-window owner mask). No blind reruns.
2. Hands probe `drag-path-holds` holdEnd 4–36 ms since the §135 end wiggle (API 35, API 30 attempt 2): check the probe's > 1.5 px «moved»
   test against a 1 px wiggle (likely a probe artifact; the timeline checks pass on 30/34/35).
3. 2.32.43 (1dcaa7b) has a green run (51549762376) and a tested artifact, without §141/§142 — deliver it or wait for a green 2.32.44+.
Phone: after installing, leave TV / a song on 10 min and count wakes (each has its «WAKE …» line).

**Latest: 2.32.42 (vc132) on `feat/execution-core` — §140 DigitalGap (transport dropouts removed before voiceprints and cloud STT)**
(`docs/HANDOFF-2.32.24.md` §17, `docs/specs/policy-rules.md` §140, evidence `docs/specs/evidence/sim109/`). Built as the root cause of the
API 30 §109 flake; CI run 51531892552 (e2d8d60): API 34 ✅ (§109 PASS) 35 ✅, API 30 ❌ §109 again (end right, owner windows on the bar,
STT wrote the other voice) ⇒ hypothesis refuted as the §109 fix, no APK. Next: debug-only dump of the owner_bg capture on API 30 (SttDump)
to see the app's real input; owner decides keep/revert §140. Next rule number §141.

# Velora — next steps (handoff, 2026-12-24)

**Latest: 2.32.41 (vc131) on `feat/execution-core` — §134–§139 universal hands + self-learning app knowledge** (`docs/HANDOFF-2.32.24.md`
§16, `docs/specs/policy-rules.md` §134–§139). One gesture planner/dispatcher for every app (tap/double/hold, drag along a path with speed and
holds, pinch/rotate), set_value (exact slider/timeline value, read back), wait until text/settled, find_beats, multi-file share, app_memory
(per package + version, learn / wrong / outcome / evict, privacy filter). CI: run 51476800255 (d5c21fe) API 34 ✅ 35 ✅, API 30 ❌ §109 (second time in a row, emulator audio) ⇒ no tested APK yet; hands probe 17/17 on
API 34/35, 15/17 on API 30 (timeline set_value) — HANDOFF §16. Next rule number §140.
Phone check (owner): «با CapCut از این ۵ کلیپ یک ویدیوی ۱۵ ثانیه‌ای روی ضرب آهنگ بساز» and the other steps in HANDOFF §16; then
«چی درباره‌ی CapCut یاد گرفتی؟». Open: real editors' timelines may draw the clock only as pixels (then set_value says UNREADABLE and the
model scrubs from the screenshot); CapCut's import via share intent is unverified (the in-app Import path is the default in the prompt).

**Latest: 2.32.40 (vc130) on `feat/execution-core` — §131–§133 automatic problem reports** (`docs/crash-reports.md`, `docs/HANDOFF-2.32.24.md`
§15). Run 51438520436 (21206af): API 30 ✅ 34 ✅ 35 ✅ + release ✅, CI self-test PASS and app e2e PASS on API 34 ⇒ tested APK Velora-2.32.40.
Next rule number §134. Phone check: after a day of use look in veloratrade/hamzad-reports `reports/dastyar/`; to force one, the owner can
kill the app from «Developer options» while it speaks (killed) — normal swipe-away/force-stop must NOT appear. Rotate DASTYAR_REPORTS_TOKEN per version.

**Latest: 2.32.39 (vc129) on branch `feat/execution-core` — start with `docs/HANDOFF-2.32.24.md` §11–§14** (execution core §118–§120; Phase 2
§121–§123; §124 STT main speaker; 2.32.39 phone fixes: §126 no own-music duck on the wake listener, §127 browser download found and verified,
§128 screen shows the user's live words not the AI rewrite, §129 live subtitle only the owner's speech, §130 5xx backoff). `fix/v2.32.17` is
still at 2.32.28 (vc118). §125 stays reserved for chain postconditions.
CI run 51400856659 (3433529): API 30 ✅ 34 ✅ 35 ✅ + release ✅ ⇒ tested APK Velora-2.32.39 (CN=Dastyar, cert 6d5936…2cb4). One green run only.

## Next (2.32.40+, vc130+)
- Phone test of 2.32.39: own music with nobody speaking (no dips), «یه آهنگ از … دانلود کن» via a site button (await_download / GoalGate find the
  file), subtitle in a room with TV/people (only the owner's words), wake over loud own music (§126 trade-off), «کپی گزارش صدا».
- Latency (policy-rules «Latency breakdown»): per-step screen read + screenshot ≈ 1 s and 1–2 s settle after gestures; 0.4–1.2 s between STT
  and routing (§95 live-final wait, first-turn checks); greeting playback blocks listening (touches open owner decisions).
- §125 chain postconditions (DOWNLOAD → verified FileRef → PLAY → verified playback), final report from verified state.

## Earlier (2.32.39 plan)
- Phone test of 2.32.38 (§122 download, §123 play_file, §117, §114, §124 in a room with other people); ask for «کپی گزارش صدا».
- API 30 emulator audio damage is OPEN (≈ 24 % zero runs, ≈ 1.35× stretch; cushion refuted): try 3 emulator cores on API 30 like API 34, and
  compare the wake STT dump zero runs. Until then API 30 audio checks stay intermittent.
- §109 scene: the §102 second opinion still mixes the voices ⇒ ask_again; owner decision whether that is acceptable (the check passes).
- §125 chain postconditions (DOWNLOAD → verified FileRef → PLAY → verified playback), final report from verified state (planned as «§124»
  before; §124 is now the STT main-speaker rule).
- pick_file: persistable URI permission so a picked FileRef opens after a restart.
- Owner decision: should plain tasks (no enforced goal) honour a step setting > 15 (§120)?

**Latest: 2.32.24 (vc114) on PR #48 — start with `docs/HANDOFF-2.32.24.md`** (2.32.23 §109–§112 from the phone test, §109 «gone» = not OWNER
and ≤ −3 dB; 2.32.24 §113: no previous turns in the STT prompt when other voices are in the capture).

## Next (2.32.28, vc118: §117 no music pumping; earlier §114 screenshot punctuation, §115 «دانلود» = open, §116 a request is a goal — download end-to-end)
- CI: API 30/34/35 green on one commit → apksigner check of the CI APK (CN=Dastyar, cert SHA-256 6d5936…2cb4), report path/size/SHA-256.
- API 30 §109 text: look for «§113» in the diag; if it still fails, owner decision on the check (see HANDOFF-2.32.24 §4).

Before: **2.32.22 (vc112) on PR #48 — start with `docs/HANDOFF-2.32.22.md`** (wake fixture rebuilt + cloud-STT pre-check, stt_ab on API 30 only,
§106/§107 diagnostic logs, §108 dead-source expiry). Earlier: **2.32.21 (vc111) — `docs/HANDOFF-2.32.21.md`.** (2.32.19/2.32.20: `docs/HANDOFF-2.32.19.md`, with the
2.32.21 correction: API 34 and 35 both run HAL multiplier 2; the «half buffer» claim was false.)

## Next (2.32.22)
- §108 (owner-approved 2026-12-22): dead-source marks expire after 5 min (`DeadSourceExpiry`). Check the `[mic] dead-source mark expired (§108)`
  lines and that §107 returns to «as chosen» in later checks. Device test: after another app held the mic, Velora's normal source returns within 5 min.
- Harness: `turn_wait.py` (reply wait capped above SttPolicy.deadlineMs, wake delivery-lag evidence); API 30 wake clip on a fresh stream.
- Read the §106/§107 lines of the next API 30 echo / lock-ON FAIL: which playback config tripped «other playback».
- Wake fixture: `wake_fixture` job must be green before the wake text counts. APK only when 30/34/35 green on one commit.

## Next (2.32.21, round 2 — owner decisions A/B/C)
- A/B (`stt_ab.py`, run 51033414792): the name prompt is NOT the cause — the clean synthetic wake clip is misheard 0/12 with it and 0/8 without;
  the command alone 11/11. No app change, no §106; wake TEXT judged only on API 30 (HIT still required on 34/35).
- End-of-speech/lock-ON on API 34: SKIP when ended «silence» with ≥ 10 HAL inserts, only if API 30 PASSed the same check (`api30_gate.py`, release job).
- Run 51045586795 (9c03d8f): API 34 ✅ 35 ✅, API 30 ❌ only wake text — the clean synthetic wake clip is read 0/39 by the cloud STT (command alone
  30/30) ⇒ the fixture cannot judge wake text; owner decision on the fixture (see HANDOFF-2.32.21 last section). No deliverable APK yet.
- Open: API 30 intermittent §91 self-interrupt before AEC lock and §90 12 s cap after a false «other playback» (same app code was green). Next:
  diagnostic logging of playback configs / capture-source ranking (owner decision). APK only when 30/34/35 green on one commit.

## Next (2.32.21)
- App: §105 `LiveEvidence` (long non-final live text = §102 evidence); `SttDump` (emulator-only wake STT WAV). NOT device-tested.
- Proven: WakeLead pre-roll is NOT truncated (API 34 dump bit-exact, API 30 dump complete); the wake FAIL is the cloud STT mis-hearing intact
  audio (safe: §102 asks again). `stt_ab.py` results (prompt / name / voice) decide whether an app change is needed — owner decision.
- API 34: cores 3 halved «late» (2438 → 1230) but did not remove it; text and end-of-speech checks judged on API 30 when their capture had ≥ 10
  inserts (end-of-speech part = judgement, owner to confirm).
- API 35: audio SKIPped with kernel evidence (multiplier 8 → read EIO; pcm_buffer_ms 1000 + rebind → EIO 0 but zero input). Stopped.
- Pending decisions unchanged: beep before the voice check; closing a capture when the lock is off; live transcript right after the name.


## Next (2.32.20)
- App: §103 script rule before §102, §104 one name locator (wake «و لورا …»). §100–§102 from 2.32.19. NOT device-tested.
- CI: API 35 EIO root cause = kernel 6.6 ALSA 100 ms timeout + halved HAL buffer (multiplier 2) + virtio-snd period wrap → `hal_buffer.sh`;
  API 34 death/zeros = emulator injectAudio forwarder × virtio-snd voice reopen → one armed stream per run on API ≥ 33.
- Deliverable APK only when API 30/34/35 green on one commit. Pending decisions unchanged: beep before the voice check; closing a capture when
  the lock is off; live transcript right after the name.


State: main = 2.32.11 (vc101). **2.32.15 (vc105)** = PR #26 (`fix/v2.32.15`). **2.32.12 (vc102)** = PR #23, **2.32.13 (vc103)** = PR #24, **2.32.14 (vc104)** = PR #25 (`fix/v2.32.14`, includes #24 and #23). None merged.
2.32.14 = fixes from the first device test of 2.32.13 + owner requests: §45–§61 (`Policy23214.kt`, `Policy23214Test`), see `docs/specs/device-2.32.13-fixes.md`
(evidence `docs/specs/evidence/device-2.32.13-full-diag.txt`, `device-2.32.13-app-log.txt`). NOT device-tested.
Read first: docs/HANDOFF-NEXT.md, docs/specs/policy-rules.md (§1–§61), skills/README.md, docs/specs/device-2.32.13-fixes.md, docs/specs/evidence/.

## Next (2.32.18 — emulator CI)
- **2.32.18 (vc108)** on PR #48 `fix/v2.32.17`: app code = `ca25cac`; later commits are emulator CI only. Task list and run history: `docs/HANDOFF-2.32.18.md`.
- Rule (owner): the deliverable APK artifact exists only when Emulator smoke API 30/34/35 are green on the same commit; SKIP only with a log line as evidence.
- Open: API 35 emulator audio HAL fails with EIO (no fix attempted after two failures; SKIP with evidence), real-phone test of 2.32.16–2.32.18.
- Pending decisions unchanged: beep before the voice check; closing a capture when the lock is off; live transcript right after the name.

## Next (2.32.17)
- **2.32.17 (vc107)** = PR #48 `fix/v2.32.17` (stacked on #27): §90–§97 — fixes from the 2.32.16 phone log (`docs/specs/evidence/device-2.32.16-log.txt`) and the settings
  version-footer overlap. Task list `docs/HANDOFF-2.32.17.md`, details/phone test `docs/specs/device-2.32.16-fixes.md`. NOT device-tested.
- Owner runs `device-2.32.16-fixes.md` §3 and sends the FULL diag. Pending decisions: fast beep before the wake owner check; §90 with the lock off; live-first on the wake turn.

## (previous) Next (2.32.16)
- main = 29e3365 (2.32.15 merged). **2.32.16 (vc106)** = PR #27 `fix/v2.32.16`: §77–§89 (CI green, signed APK artifact `Velora-2.32.16-apk`), task list `docs/HANDOFF-2.32.16.md` (issues #28–#47, label v2.32.16), details `docs/specs/device-2.32.15-fixes.md`. NOT device-tested.
- Owner runs `device-2.32.15-fixes.md` §2 and sends the FULL diag. Open: in-chat ⌕ icon in the chat header (C4, owner decision), early voice check for non-owner speech (A12, proposal).

## (previous) Next (2.32.15)
- 2.32.15 (vc105) = PR #26 `fix/v2.32.15` (includes #25, #24, #23): §62–§76, see `docs/specs/device-2.32.14-fixes.md`. NOT device-tested.
- Owner runs `device-2.32.14-fixes.md` §3 and sends the FULL diag + short app log. Watch: `turn stages:` lines, `(§65)`, `(§66)`, `(§76)` lines.
- The four pending decisions of 2.32.14 are settled (§71–§74).

## (previous) Next (2.32.14)
- Owner runs the phone test in `device-2.32.13-fixes.md` §5 and sends the FULL diag + short app log.
- (settled in 2.32.15 §71–§74) short-voice timer runs; no offer after long-press; diacritics toggle removed; shortcut while listening docks.
- Known leftovers from the 2.32.14 review: see `device-2.32.13-fixes.md` §3 and the PR body.

## Owner standing rules
- General rules with ONE decision point; table-driven tests; regexes pass icu_regex_check; no UI/layout change unless asked.
- Self-driven audit: review→fix passes until a pass finds nothing new, then deliver APK. Don't make the owner report bugs one by one.
- Honest reports: proven (with log lines) vs hypothesis; list what is untested on device.
- Every build installs over the last: same keystore (CN=Dastyar, 6d59360321e62ec3…), bump versionCode/versionName.
- Never merge without the owner's explicit approval for that version.
- Speak only result / necessary question / honest failure. No thinking filler (text or speech). Second person, verbatim.
- Never say «انجام شد» unless the tool really succeeded (§18).
- No hardcoded assistant name: identity = each user's configured wake word; owner name from that user's memory (§27).
- Every tool (calls, SMS, messengers, share, payment, delete, install, security settings): direct when intent/target/params certain + voice ≥ tier bar; else ONE spoken question (§28). At most one question per action, never a chain; for payment/delete/install/security the question is identity-only «[X]، همینه؟» and a yes runs it at once (owner, 2026-12-21). Card-to-card: the only question is the spoken holder-name check (§36). Confirmation is voice only — no buttons/cards/notification confirms (§29).
- Orb: short tap = dock (work continues); long press 550 ms = stop (§30).
- No audio stored (embeddings only). No separate companion app. Music: device player unless user names YouTube/Spotify.
- Each report ends with «پیشنهادها» (3–5, why/effort/risk); implement only after owner picks.

## Device test checklist for 2.32.13 (owner to run, send «کپی گزارش صدا» — the FULL diag, the short app log has no transcripts)
2.32.12 results (app log 01:38–01:47): call with no «زنگ بزنم؟» PASS (lines 29–49) but the SIM was asked twice (31, 40) — fixed (§41); Telegram, orb, continue-offer not exercised/visible.
See `docs/specs/device-2.32.12-fixes.md` §5 for the steps (repeat call twice, not-found contact, uninstall identity question, card-to-card name check, orb hint, offer speed).
Still to repeat from earlier lists: other app's music + talk (no wake), name only over music, «نه، به X زنگ بزن», identity questions, Velora's own music duck, locked screen read, soft voice over own music.

## Open bugs / unproven
- Locked-screen STT took 8.5 s (cause unproven; need diag at that moment).
- Telegram silent stop: never seen in logs; §15 rule added from code review only.
- Weak real wake may stay silent 1–4 s until cloud name check.
- Sensitive-tier FRR/FAR are simulation estimates (owner FRR ~6%, similar-voice FAR ~2.5%).
- Latency: end-of-speech→audio 6–10 s in 2.32.11 (contacts resolve 2.7–4.6 s, heavy model for a quick question's answer, cold STT after idle — addressed in 2.32.12, unmeasured). «wake→first audio» now excludes the user's own silence.
- Confirm voice gate «task not started by a verified owner turn» (2.32.11 lines 365, 391): 2.32.13 §37 uses this conversation's owner evidence — unmeasured on device.
- 2.32.12 app log: STT 5–7.5 s on several turns (67, 82, 153) and end-of-speech→first audio 11–12.5 s; hedge second request 1.2–3.9 s (cold pool hypothesis, §43). Heavy model 429/day.
- 2.32.12 app log 72/138: two model actions blocked by §8 (no transcripts in the app log — cause unknown).
- Missed wake at 2.32.11 line 436: not proven (no name-like guess).

## Proposals (not implemented; owner chooses)
Implemented in 2.32.13 (owner-approved): yes/no gate evidence (§37), local not-found question (§38), prerendered offer audio, Vosk n-best contact (§39), one-time orb hint (§40).
Open: 1 spoken weather answer · 2 streaming STT · 3 barge-in «آره» · 4 second voice enrollment · 5 «چی گفتی؟» replay · 6 two-channel AEC · 7 call-log SIM learning ·
8 soft duck tone · 9 similar-voice calibration · 10 lock-screen streaming STT · 11 music-start source log · 12 per-contact SIM in settings · 13 separate wake threshold over playback ·
14 «message sent» undo card · new in the 2.32.13 report (see PR #24).

## Pending decisions with owner
- Owner lock off: no voice is measured, so §28 still asks one question for calls/messages. Keep?
- Should Velora's own player controls («بعدی», «قطع کن») skip voice verification?
- Next latency step: streaming STT, or a gate before STT?
- If the speaker model is missing on device: lock open or closed?
- Calls test info: phone model / Android / carrier / Wi-Fi calling.

## Roadmap after device test passes
- v2.18-style Live native-audio (ChatGPT-voice-like) path, then offline mode.
