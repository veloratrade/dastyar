# HANDOFF 2.32.22 (vc112) — PR #48 `fix/v2.32.17` (stacked on #27; neither may merge)

Owner tasks of 2026-12-22 (round after run 51045586795). Rules: root cause only, one decision point per rule, table tests, ICU-clean regexes,
§ from 106, no UI change, APK only from Actions with the Dastyar key, synthetic audio only, no hardcoded assistant name, never merge/tag/release.

## 1. Wake fixture rebuilt + cloud-STT pre-check (CI)
- `ci/emulator/wake_clip.py build`: name render (`clips/wake_owner.flac`) + 0.25 s + the command render read 30/30 (`clips/cmd_clock_owner.flac`),
  each trimmed to its speech (peak ≥ 0.02 FS, ±50 ms), layout 1.0 s + name + 0.25 s + command + 3.0 s. Name = `WakeMatcher.DEFAULT_PHRASE`
  (parsed from the app source), must equal `clips/manifest.json` `wake_owner.says` (else the fixture fails: re-render the name).
- `wake_clip.py check`: the app's wake prompt (built from the app source: `GeminiClient.transcribe`, `SttScript.PROMPT_RULE`) × the app's two quick
  models × 2, paced 3 s. Decision `verdict` (table self-test, 26 rows in the file). Job `wake_fixture` runs beside `build`, so its calls never overlap an
  app turn; red job = the clip, not the app. Emulator jobs still run (wake text then SKIP «fixture failed»); `release` needs `wake_fixture` green.
- `smoke.py` plays the pre-checked clip (`--wake-fixture`), never the old `clips/wake_cmd_owner.flac` (kept only for history).

## 2. stt_ab.py no longer competes with the app
Only API 30, only after a wake-text miss, only after the LAST app turn of the audio phase (`PENDING_AB`), 2 reps, 3 s pacing, one 20 s retry on 429.

## 3. App 2.32.22 (vc112): §106/§107 diagnostic logging only
See `docs/specs/policy-rules.md` §106–§107. No behaviour/UI change; `MicPolicy.forTurn` refactored to `ordered(baseForTurn)` (tested unchanged).

## 4. Further root cause found (harness)
Run 51045586795 API 30 wake: the app's §102 second opinion started 11 ms after the first cloud text (2nd «stt gain» line at .684) and the harness ended
the session 9.9 s later (`time.sleep(10)`), inside the app's own deadline `SttPolicy.deadlineMs(4000 ms)` = 11 s ⇒ «ended without any reply:
stage=after-stt» was produced by the harness. The wake check now waits for «[turn] reply «» / session end (≤ 30 s) + 6 s of reply audio.
Also proven from logs (no fix, owner decision): the turn source order flips to VOICE_COMMUNICATION first with otherAudible=false after earlier captures
got 1 s of digital zeros (no injection stream) and `MicPolicy.markDead` demoted VOICE_RECOGNITION/MIC for the process lifetime (§107 now logs it).

### Run 51065926601 (commit 8e1e10f) — fixture ✅, API 30 ✅, API 35 ✅, API 34 ❌ (wake HIT late)
| job | result | key evidence |
|---|---|---|
| wake_fixture | ✅ | new clip read right **4/4** (3.5-flash-lite «بلورا/ولورا ساعت چنده؟», 3.1-flash-lite «ولورا، ساعت چنده؟») — old clip 0/39 |
| API 30 | ✅ PASS 35, INFO 1 | wake PASS with the new clip; stranger INFO «did not wake» (same in 51021020729/51033414792: the other synthetic voice is not taken for the name); §107 shows the dead-source memory holding all three sources after zero-input captures |
| API 34 | ❌ 1 FAIL | wake: the app HIT 13.5 s after play and heard «ولورا ساعت چنده؟» right, but after the harness's 10 s HIT window. The listener's first finals were «یا حسین یا حسین» = the مداحی clip of the lock-ON check ~50 s earlier, while only the noise bed was injected (packet counts) |
| API 35 | ✅ (audio SKIP, kernel evidence) | `::warning::HAL buffer multiplier not applied` was false: hal-buffer.txt «after: …=8 (wanted 8)»; the final check read an empty value from adbd restarting after `adb unroot` |

Root cause (API 34 wake, harness): `audio_turn` called `play(clip)` blocking until the WHOLE clip was injected, even when the app had closed
the capture early (مداحی lock-ON: capture closed at 3.4 s of 18.6 s). On virtio-snd (one persistent stream) the emulator queued the un-read
remainder and delivered it to the NEXT AudioRecord (the wake listener). Same pattern in 51033414792 API 34. Fix: `play(block=False)`, wait for
«capture end», close/disarm at once (the remainder is dropped). Guard: the wake clip is played only when the listener's latest final is «no result».
Other log fixes: actions moved off Node 20 (checkout@v5, setup-java@v5, upload-artifact@v6, download-artifact@v7 — every job warned
«Node.js 20 is deprecated»); `hal_buffer.sh` waits for adbd before its final check. Kotlin warning introduced in 2.32.22 (`MediaFocus.kt:87`
redundant initializer of `last`) left for the next version bump (cosmetic; an app change needs a new version).

### Run 51079657034 (commit 9df42c2) — API 35 ✅ (audio SKIP), API 30 ❌ 2 FAIL, API 34 (see log below)
| check | evidence | root cause |
|---|---|---|
| API 30 speech_flat_lock0 «no [stt] path=… text= line» | capture end 726.316; 1st STT no answer in 3250 ms → 2nd request at 730.085 (+3.77 s); harness read the log at +9 s | harness: fixed 9 s window < app deadline `SttPolicy.deadlineMs(25620)` = 15 s (introduced by the non-blocking play of 9df42c2, which removed the clip-length wait) |
| API 30 wake «not detected» | listener «listening» 197.619; drain ended on the first «no result» final 232.923; clip ≈ 233.3; Vosk name start 48.99 s ⇒ name reached the listener at 246.6 (lag 12.3 s); HIT 249.430 (2.8 s after the name; cloud text «ولورا ساعت چنده؟», reply given) | harness delivery lag: run 51065926601 (PASS) lag 4.4 s with a 12 s-old stream, here 12.3 s with a 35.9 s-old stream (≈ 1/3 of the age both times). The app was right and fast once the name arrived. Mechanism of the lag inside the emulator/gRPC: hypothesis |

Fixes (commit after 9df42c2):
- `ci/emulator/turn_wait.py` (new, `--selftest` 22 rows, run in job wake_fixture): `reply_wait_cap_s` = 2 × deadline (read from `OnDeviceStt.kt`) + 4 s + 10 s;
  `TURN_DONE_RE`; `wake_delivery` (delivery lag vs app time). `audio_turn` waits for the turn's end line instead of 9 s; the wake check uses the same cap.
- Wake on API 30 (one stream per capture): fresh stream on the listener's AudioRecord after the drain; PASS rule unchanged (HIT ≤ 10 s after clip
  start), a later HIT is waited for ≤ 30 s only to report the split.
- App: `MediaFocus.kt:87` redundant initializer removed (`var last: Obs`); **§108 dead-source expiry** (owner-approved, see policy-rules.md).
- Workflow: emulator `-no-metrics` (the emulator printed «WARNING - ACTION REQUIRED … will turn into a one-time blocking prompt»).
- Version: stays **2.32.22 (vc112)** — no vc112 APK was ever distributed (only 1-day untested CI artifacts); the first tested vc112 APK will be the
  one from the commit where 30/34/35 are green.
- Not ours (left): «SDK XML version 4» (runner SDK tools), node «Buffer() is deprecated» (reactivecircus action), Java native-access (sdkmanager).

### Run 51079657034 API 34 (finished after the push of 796ff51) — ❌ echo, enroll 2/8, wake
- **Enroll (root cause, harness):** recording 1 ended NO_SPEECH (the clip started after the CAM++ download line, the 5 s window passed before it
  arrived). The harness then kept the persistent virtio-snd stream armed until a result line that a NO_SPEECH recording never logs (60 s timeout):
  3239 packets = 65 s fed into a closed recording; from there the pacer fell behind every recording (resets 1→11 = backpressure), 12 recordings
  NO_SPEECH, later turns flagged `replay=DUPLICATE 0.93–0.97` (the same stale audio again) and the wake drain ended on a stale «name in guess»
  final after 45 s. Fix: the enroll loop plays non-blocking and disarms at «enroll capture … state=» (any state), like audio_turn.
- **§91 echo (hypothesis, not fixed):** barge-in confirmed on the loopback with `aligned=false ERLE=0.0dB` (one HAL insert in the window, so not the
  inserts). The prior PASS (51065926601) also logged `aligned=false`; only the VAD outcome differed. Suspected: loopback lag = injection lag on the
  persistent stream. Watched in the next run; no SKIP rule added (that would be an owner decision).

### Run 51096775473 (commit 8a34edf) — ✅ API 30, ✅ API 34, ✅ API 35 (audio SKIP, kernel evidence), fixture ✅, release job ✅ (no publish: PR branch)
- API 30 speech_flat_lock0: turn finished 18.0 s after capture end (old 9 s window would have FAILed again) → PASS. Wake: delivery lag 0.93 s
  (was 12.3 s), HIT 4.75 s after clip start, app 2.81 s after the name. Enroll 8/8, echo PASS, stranger INFO «did not wake».
- API 34: wake lag 0.35 s, HIT 3.7 s; enroll 8/8; echo PASS (11 HAL inserts); eos SKIP A (129 inserts) gated by API 30 PASS.
- §108 seen: «dead-source mark expired (§108): VOICE_RECOGNITION after 1471s … MIC … VOICE_COMMUNICATION» (API 30).
- Tested APK (artifact Velora-2.32.22-apk, run 51096775473): versionCode 112 / 2.32.22, apksigner v2 CN=Dastyar, cert SHA-256
  6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4; file SHA-256 0838dd6dc0f850086ec6fe570557b89529978e295a380642120211909b3b8f53,
  61 301 671 bytes. Not merged, not tagged, not released.
- Left: API 35 `::warning::HAL buffer multiplier not applied` again — hal-buffer.txt «after: …=8 (wanted 8)», final getprop empty for 20 s
  after the reboot/unroot (cause unproven; API 35 audio is SKIPped anyway).
