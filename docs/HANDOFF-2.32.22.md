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

## Results
See the run table appended below (and `docs/NEXT-STEPS.md`).
