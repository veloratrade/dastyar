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
