# Velora 2.32.19 (vc109) → 2.32.20 (vc110) — handoff

> **2.32.21 correction:** B1's «API 35 buffer is half of API 34 (multiplier 2 vs 4)» is false — both are 2. See `docs/HANDOFF-2.32.21.md`.

Branch `fix/v2.32.17`, **PR #48**. **Never merge, tag or release without the owner's explicit approval for this version.**
Same keystore (CN=Dastyar, cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`). No UI change.
Legend: **proven** = a log line / source line shows it · **hypothesis** = reasoned, not shown. Nothing here is phone-tested.

## A. App changes
| ver | rule | what | evidence |
|---|---|---|---|
| 2.32.19 | §100 `CloudWins` | cloud transcript is the turn's text; live/on-device only when the cloud fails (≥ 3 words) | run 50882550865 API 30 «تا چندی» |
| 2.32.19 | §101 `BackgroundRecheck` | unsure background voice check measured again (≤ 5×), never «owner» | run 50896822417 مداحی borderline |
| 2.32.19 | §102 `SttSecondOpinion` | cloud text no independent text agrees with ⇒ second model (bar 0.8) | run 50896822417 «صبح‌بخیر» vs «ساعت چنده» |
| 2.32.20 | §103 `SttScriptFirst` | stray-Latin script rule runs **before** §102 (2.32.19 had broken the order) | run 50910691295 API 30 wake |
| 2.32.20 | §104 `WakeMatcher.lastNameEnd` | one name locator for «words after the name» (split name «و لورا») | run 50911991676 API 30 wake |

## B. Emulator root causes (2.32.20 investigation)
| # | symptom | root cause | evidence | fix |
|---|---|---|---|---|
| B1 | API 35: HAL `pcm_readi/pcm_writei … I/O error` every ≈ 100 ms per stream, from the UI phase on (before any injection) | **Emulator image**, not the app. (1) API 35's kernel 6.6 has ALSA commit 3ed2b549b39f: a blocked read/write times out after max(100 ms, 1.1 × buffer) → EIO (API 34's 6.1 waited 10 s → only «late»). (2) ~~The API 35 goldfish build sets `period_size_multiplier=2` (API 34: 4) → the HAL's ALSA buffer is half as long~~ **FALSE (corrected in 2.32.21): both run with multiplier 2** — API 34 getprop `[ro.hardware.audio.tinyalsa.period_size_multiplier]: [2]` (guest-audio.txt, run 51005222657); the API 35 image does not set the property (hal-buffer.txt «before: …=» empty, HAL default). Since Android 15 the HAL sets stop_threshold = buffer. (3) virtio-snd reports periods from a work item; a guest stall longer than the buffer makes hw_ptr wrap → no progress → EIO repeats until standby (upstream fix «ALSA: virtio: report elapsed periods one at a time», 2026) | proven: 383 W/88 R EIO lines in run 50911991676 API 35 logcat, only in short-lived sink/source threads while the primary write thread keeps running; `board/kernel/x86_64.mk` `TARGET_KERNEL_USE ?= 6.6`; stable `sound/core/pcm_lib.c` v6.1 vs v6.6 `wait_for_avail`. **Hypothesis**: the stall source is host CPU load (4 vCPU + software GPU) | `ci/emulator/hal_buffer.sh` (API 35): `-writable-system`, multiplier 8 in /vendor build.prop, reboot; `guest_audio.sh` samples hw_params to show the buffer in effect |
| B2 | API 34: emulator process died during lock-ON (runs 50882550865, 50900944673); captures of exact zeros («no microphone source delivered audio»); «loud non-speech» | **Emulator forwarder × virtio-snd**: `injectAudio` swaps the guest's *current* capture voice (`audio_forwarder_enable` saves `g_prev_sw`) and on close restores it (`audio_forwarder_disable`). virtio-snd opens/closes a host voice per guest PCM prepare/release, so a stream closed after the AudioRecord ended re-activates a voice of a released stream; a stream spanning a reopen closes the guest's live voice; opening with no capture dereferences a NULL voice | proven: «fwd: Warning! Unexpected active device!» (the disable path for a swapped voice) 3–4× in every API 34 job log (50896822417, 50900944673, 50910691295, 50911991676), **never on API 30 (Intel HDA)**; count = failing audio checks in 50910691295/50911991676; source `external/qemu` emu-master-dev `audio/audio_forwarder.c`, `hw/audio/virtio-snd.c` L705–800 | API ≥ 33: ONE injectAudio stream for the whole run, armed/disarmed per capture (`emu_audio.Mic.arm/disarm`, `smoke.py PERSIST`); disarmed = no packets, so no stale backlog. API 30 keeps one stream per capture (green). Differs from the failed 2.32.18 long stream: that one used MODE_REAL_TIME (overwrites the queue at arbitrary byte offsets → loud garbage on API 30 too) |
| B3 | API 34: STT lost the first word («چنده؟», «ساعت ده», wake «بلورا») | the HAL padded the capture with zeros (`hal_late_inserts` 59–557 per capture on API 34, 0 on API 30) — damaged input, not the app | `audio_results.json` per run | B2 (no underfed fresh streams) — to be measured |
| B4 | API 30 wake FAIL | app — §103/§104 above | diag lines in A | app fix |
| B5 | §91 echo: AEC never aligns in CI (`aligned=false ERLE≈0` in every echo run) | harness loopback delay not physical (FIFO + queue); hypothesis | `30/34_echo_cmd.diag.txt` | open |

Dead ends (do not repeat): PulseAudio host backend (3 runs, «Could not init `pa'»); virtio_snd `msg_timeout_ms` 10 s (no change, removed);
Intel HDA on API 34/35 (`-feature -VirtioSndCard`): the android15-6.6 x86_64 GKI has no `CONFIG_SND_HDA_INTEL`, so no sound card at all.

## C. CI state
See the PR #48 conversation / `docs/NEXT-STEPS.md` for the latest run ids. The deliverable artifact exists only when API 30/34/35 are green on the
same commit; verify `apksigner.txt` SHA-256 = the key above.

## D. Phone test (owner)
1. Install over 2.32.18/19 (same key). 2. Wake: «<name>، ساعت چنده؟» in one breath ×5 — answer is the time, never only «بیدارم».
3. Say the name, a short pause, then the command ×3. 4. A command with an English brand («یوتیوب رو باز کن») ×2. 5. Send «کپی گزارش صدا» (full diag).
Watch for `script fix:` before `second opinion (§102)`, and `vosk after name: «…»` non-empty when you said a command.
