# Velora 2.32.18 (versionCode 108) — handoff

Branch `fix/v2.32.17`, **PR #48** (stacked on #27). **Never merge, tag or release without the owner's explicit approval for this version.**
Same keystore (CN=Dastyar, cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`).
App code = 2.32.18 (commit `ca25cac`). Everything after it is emulator CI (`.github/workflows/build.yml`, `ci/emulator/*`) plus one build-script switch
that is **off** for the delivered APK (`VELORA_EXTRA_ABIS`, see C2). No UI change, no new policy rule (§90–§97 unchanged; next free number §100).

Status legend: **proven** = a CI log line shows it · **hypothesis** = reasoned from logs, not shown. Nothing here is phone-tested.

## A. Emulator CI (what exists)
- Job `Emulator smoke (API 30/34/35)`: x86_64 `google_apis` images, 4 cores, the **signed release APK** from the `build` job, driven by
  `ci/emulator/smoke.py` (adb + uiautomator; no test APK). Phases: clean install → no-key → UI (chat, drawer, history, personalization, every
  settings row, version footer) → audio → upgrade from the previous public release with data kept. Output artifact `emulator-api<N>`
  (`summary.md`, `results.json`, `audio/*.diag.txt`, `logcat.txt`, shots).
- Audio = synthetic Persian clips only (`ci/emulator/clips`, piper voices; never a real recording) through the emulator's own gRPC audio forwarder
  (`ci/emulator/emu_audio.py`: `injectAudio` = mic, `streamAudio` = speaker). One injectAudio stream per capture, opened within ≈ 300 ms of
  «[turn] capture start» (the app treats > 1 s of digital zeros as a dead source and switches).
- The deliverable artifact `Velora-<ver>-apk` is created only by the `release` job, which needs all three emulator jobs green on the same commit.

## B. Run history (the failures this version had to clear)
| run | commit | result |
|---|---|---|
| 50817615628, 50823868427 | 1c58a78, 02aa3ff | PulseAudio never initialised («Could not init `pa'») → app heard digital silence → gRPC forwarder adopted |
| 50834188818, 50848120630 | 950f59c, ca25cac | one long injectAudio stream fed later captures garbage; arm64 Vosk SIGILL under the ARM→x86 translator |
| 50860978009 | b748015 | one stream per capture: API 30/34 eos + STT «ساعت چنده؟», music, §91 PASS. API 35 lost most of each clip; sherpa SIGSEGV under the translator; API 35 chat http 503 on every model |
| 50871764923 | e7d2f8f | **API 30 green** (wake/enroll/lock-ON SKIP: translator). **API 34**: only §91 FAIL (self barge-in). **API 35**: audio HAL EIO, all audio FAIL; chat now PASS |
| 50882550865 | fb309df | x86_64 emulator APK proven = delivered APK + `lib/x86_64` only (972 entries identical). **§91 PASS on 30 and 34** (loopback ≤ 150 ms). **API 35 green** (audio SKIP: HAL EIO 50× pcm_readi). Natively: no crash, CAM++ downloaded, «enroll sample #1: 280 speech frames». New: enrolment harness tapped the status text (C6); wake loop never got non-zero audio (C7); eos STT: API 30 live «تا چندی» (C8), API 34 clip dropped by the emulator (C9) |

## C. Root causes and fixes in this round
| # | Symptom | Root cause (evidence) | Fix | Status |
|---|---|---|---|---|
| C1 | §91 echo FAIL on API 34 (run 50871764923): «duplex: user speech confirmed → voice stopped at 55%», then her own reply transcribed as «ساعت هفت و نیم» | **Harness**: the speaker→mic loopback FIFO was capped at 2 s and `streamAudio` is continuous, so the FIFO was always full and her voice reached the mic ≈ 2 s late. The app's echo canceller searches 0–300 ms (`DelayEstimator maxLag 4800`); log: `aligned=false ERLE=0.0dB`. No phone has a 2 s echo path. API 30 passed only because its output level stayed under the onset bar (maxMic 386). | Loopback starts with an empty FIFO and never holds more than 150 ms (`emu_audio.LOOP_MAX_S`); results record `loopback_max_backlog_ms` and the app's `AEC delay locked at` lines. | fix = proven cause in harness; whether the app then passes on API 34 is shown by the next run |
| C2 | Wake word, voice enrolment, lock-ON §90/§83, stranger: SKIP on every API | The APK ships arm64/armv7 native libraries only; on x86_64 images Vosk (SIGILL in «vosk-load») and sherpa-onnx (SIGSEGV after «ro.hardware.chipname») run under `libndk_translation` and crash (runs 50834188818, 50848120630, 50860978009, 50871764923). | `build` job also builds `Velora-<ver>-emu-x86_64.apk` from the same commit with `VELORA_EXTRA_ABIS=x86_64` (Vosk/JNA x86_64 from their AARs; sherpa x86_64 from the official `sherpa-onnx-static-link-onnxruntime-2.0.4.aar`, sha256 pinned — its arm64 lib and classes.jar are byte-identical to `app/libs/…-arm64.aar`). `ci/emulator/apk_same.py` fails the build unless every entry of the delivered APK is identical in it and the only extra entries are `lib/x86_64/*`; same signer checked. smoke.py runs every other check on the delivered APK, then `install -r` the emulator APK only for enrolment, lock ON, wake and stranger. **Never delivered** (the release job picks `Velora-<ver>.apk` only). | build switch; result shown by the next run |
| C3 | API 35: no audio reaches the app (run 50871764923), most of the clip lost (run 50860978009) | **Emulator image**: the guest audio HAL `android.hardware.audio@7.1-impl.ranchu` fails `pcm_readi` (77×) and `pcm_writei` (260×) with «I/O error», already during the UI phase before any injection; 0 such lines on API 30/34 on the same runner, emulator 37.3.10 and harness. Injection mode (REAL_TIME, then UNSPECIFIED) was changed once and the same error came back → per owner rule no third blind attempt. | No fix attempted. The first audio check now SKIPs **only** when the capture failed **and** the HAL logged ≥ 3 `pcm_readi … I/O error` **and** the app logged «no microphone source delivered audio»; otherwise it FAILs as before. Dependent audio checks SKIP with that reason. | stopped by rule; untested on API 35: all audio |
| C4 | API 35 chat «الان سرور جواب نمی‌ده» (run 50860978009) | External: http 503 on gemini-4-helium / 3.5-flash-lite / 3.1-flash-lite in a row (all APIs saw helium 503 the same hour). Velora answered honestly (§18). | (e7d2f8f) one resend after the 5-min cooldown; a second all-5xx outage = INFO, not PASS. In run 50871764923 the chat passed on API 35. | proven |
| C5 | API 30 «recording source switches» | App rule (2.25): VOICE_COMMUNICATION that stays near-silent for 500 ms is left for the next source; in the emulator only the noise bed is there before the clip. With the stream opened inside ≈ 300 ms (e7d2f8f) the switch no longer loses the clip (run 50871764923 API 30: §90 transcript correct). Clip time-stretch in the guest («pcm_readi was late … inserting silence») makes `end_of_speech_ms` of long clips look 4–8 s late; the timing check uses the short eos clip (< 2500 ms). | none needed in the app | proven (API 30 green) |

| C6 | enrolment: 1 of 8 samples (run 50882550865 API 30/34) | **Harness**: sample #2 started the clip ≈ 4 s into the app's 5 s window (it waited for «enroll capture», which is logged when a capture *ends*) → `state=NO_SPEECH voiced=0ms`; then `find("ضبط","in")` matched the status line «صدایی شنیده نشد؛ دوباره «ضبط» را بزنید…» and tapped text instead of the button. | Buttons matched by prefix only; clip starts 0.6 s after the tap (model download awaited on the first sample). | next run |
| C7 | wake: «listener did not start within 240 s», no crash | **Harness/emulator**: the wake loop drops a source after 1 s of exact zeros («delivered only silence for 1s (peak rms 0.0) → next source», forever); with no injection stream the emulator mic is exact zeros, a phone mic never is. | Open the room-noise stream each time the loop logs «[wake] active mic»; play the wake clip on that same stream. | next run |
| C8 | eos STT FAIL API 30: «[stt] path=live … text=«تا چندی»» for «ساعت چنده؟» | **App behaviour (proven once of 5 runs)**: §95 LiveFirst took a wrong final from the live transcript (no number/name/latin ⇒ "final, safe") and cancelled the cloud STT. Same clip read correctly by live in 4 other runs. Audio was whole (voiced 1020 ms, 0 HAL inserts). | **Not changed** (owner decision on §95 latency vs accuracy) — see suggestions. The check stays strict. | open |
| C9 | eos STT FAIL API 34: `voiced=260ms` of 720 ms speech, cloud STT «» | **Emulator load**: 115 «pcm_readi was late … inserting 16000 us of silence» lines inside that capture (8–17 in captures that heard the clip whole). | A turn is repeated **once** only when the HAL inserted ≥ 50 silences AND the app heard < 50 % of the clip's speech; both attempts are in the result. | next run |

## D. Voice tests and where they run
| test | check in smoke.py | API 30 | API 34 | API 35 |
|---|---|---|---|---|
| end of speech + STT «ساعت چنده؟» (GEMINI_API_KEY) + reply | `eos` | PASS (50871764923), FAIL C8 (50882550865) | PASS, FAIL C9 | SKIP (C3) |
| §90 level-flat speech not closed, lock off (+ STT) | `cont(False)` | PASS | PASS | SKIP |
| §83/§90 music, lock off, never silent | `music(False)` | PASS | PASS | SKIP |
| §91 own voice echo | `echo` | PASS | FAIL → C1 → PASS (50882550865) | SKIP |
| §92 never silent | asserted in every turn (`never_silent`) | PASS | PASS | SKIP |
| name (wake word) + command | `wake` | needs C2 | needs C2 | SKIP |
| enrolment, §90 lock ON, music/مداحی background close, stranger | `enroll`, `cont(True)`, `music(True)`, `stranger` | needs C2 | needs C2 | SKIP |

## E. Not decided (owner) — not implemented
1. Beep before the voice check. 2. Closing a capture when the voice lock is off. 3. Live transcript right after the name.

## F. What is untested on a real phone
Everything in this version. The emulator does not test: arm64 native code (it runs x86_64 builds of the same libraries), a real microphone/speaker
echo path, Bluetooth/wired routes, locked screen, OEM audio effects, calls/SMS/messengers, API 35 audio at all.
