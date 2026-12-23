# Velora 2.32.21 (vc111) — handoff

Branch `fix/v2.32.17`, **PR #48** (stacked on #27). **Never merge, tag or release without the owner's explicit approval for this version; #27 and #48 stay unmerged.**
Same keystore (CN=Dastyar, cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`). No UI change.
Legend: **proven** = a log line / source line shows it · **hypothesis** = reasoned, not shown. Nothing here is phone-tested.

## 0. Starting point (run 51005222657, commit 5a7594a, 2.32.20)
| API | result | evidence |
|---|---|---|
| 30 | FAIL only in wake | cloud «ولورا، چراغ‌چنده؟», Vosk «ساعت چنده», §102 second «پلورا تو چه جاندی؟» → ask_again; `hal_late_inserts=0` on every capture |
| 34 | FAIL speech_flat_lock1, مداحی, wake | HAL «late delivering» 2438 lines (4 cores); speech_flat_lock1 live text complete, cloud «مانیم و برمی‌گردیم.» (§102 not run: live not final) |
| 35 | FAIL audio | `period_size_multiplier=8` **was applied** (hal-buffer.txt «after: …=8»); `pcm_writei` EIO **0** (383 in 50911991676) but `pcm_readi` EIO **150** + 1667 «late»; enrolment 1/8; the wake capture contained enrolment sentence #1 (Vosk AND cloud «…امروز هوا چطوره…») = stale injected audio |

Correction (owner): 2.32.20's «API 35 buffer is half of API 34 (multiplier 2 vs 4)» was **false** — API 34 getprop `[2]` (guest-audio.txt, run
51005222657), API 35 does not set the property. Fixed in HANDOFF-2.32.19, skills/README, hal_buffer.sh.

## A. App changes (2.32.21)
| rule | what | evidence |
|---|---|---|
| §105 `LiveEvidence` | a live text that is not final but has ≥ 6 words after the name is independent evidence for §102 | run 51005222657 API 34 speech_flat_lock1 |
| `SttDump` (test hook) | emulator kernel AND `debug.velora.sttdump=1` ⇒ the wake turn's cloud-STT WAV + raw PCM saved in app storage; never on a phone | owner task 1 |

## B. Emulator CI changes
- `stt_dump_check.py`: compares the dumped WAV with the injected clip (cross-correlation, 200 ms blocks) → name cut / command cut / damaged inside / intact.
- Text-sensitive checks (transcript match) on API ≠ 30 → SKIP «judged on API 30» only when their own capture had ≥ 10 HAL silence inserts (count + first HAL line in the detail).
- API 34: `cores: 3` (was 4). Summary prints cores, whole-job «late delivering» lines and HAL EIO counts.
- End-of-speech checks (capture ended by «silence» before the speech ended / instead of «background») on API ≠ 30 → SKIP only when their own
  capture had ≥ 10 HAL silence inserts. **Judgement call (owner to confirm)**: the brief named text-sensitive checks; these depend on the same
  fidelity (inserted silence = the «silence» the app saw). Evidence: run 51021020729 API 34 lock ON, 36–78 inserts per capture, all ended «silence».
- `stt_ab.py` (diagnostic): the wake dump, the clean clip and the name-less clock clip through both quick models × wake/plain prompt, 3× each.
- API 35: the one new approach — `vsnd_buffer.sh`: virtio_snd `pcm_buffer_ms` 160 → 1000 + unbind/bind + audio services restart.
  Why: `sound/virtio/virtio_pcm.c` (v6.6) `virtsnd_pcm_build_hw` caps `buffer_bytes_max` at probe from `pcm_buffer_ms`, so the HAL multiplier
  cannot make the ALSA buffer longer than 160 ms (at the device's max rate/channels) → timeout ≤ 176 ms. Audio checks that FAIL while the HAL
  logged EIO in that step → SKIP with the kernel evidence (6.6, commit 3ed2b549b39f).
- `hwp.sh`: explicit `/proc/asound/cardC/pcmDk/subU/hw_params` paths (the glob did not expand in 51005222657).

## C. Results of this round

### Run 51021020729 (commit 2c03329, 2.32.21)
| API | result | key evidence |
|---|---|---|
| 30 | ✅ **all green** (24+ PASS, 1 INFO) | wake PASS: cloud «بالورا جوت‌ام‌دی» → §102 second «ولورا، ساعت چنده؟» agrees with Vosk → used; `hal_late_inserts=0` everywhere |
| 34 (cores=3) | ❌ 4 FAIL: lock-ON speech_flat / music / مداحی (capture ended «silence»), wake | «late delivering» 1230 lines (4 cores: 2438) — halved, not gone; lock-ON captures had 36–78 inserts each; wake capture 0 inserts, dump bit-exact, cloud «ولورا، صوت چنده؟», second «ولورا، چراغ چنده؟» → ask_again |
| 35 | ❌ audio (9 FAIL, UI/upgrade all PASS) | vsnd_buffer.sh applied (pcm_buffer_ms 1000, virtio0 rebound, audioserver + vendor.audio-hal restarted): **HAL EIO 0/0** (was 150/0), «late» 117 (was 1667), **but every source delivered exact digital zeros** («no microphone source delivered audio») while 1507 injectAudio packets were sent |

### Task 1 — pre-roll truncation hypothesis: **REFUTED**
- API 34 dump (`audio/stt-dump/*_wake_*`): 3400 ms, starts 391 ms before the name onset, every 200 ms speech block matches the injected clip
  at shift 0–2 ms with correlation 0.85–1.0 (`stt_dump_check.py` «intact»); envelope correlation 0.994, same segments as the clip. The cloud
  STT still wrote «ولورا، صوت چنده؟» and the second model «ولورا، چراغ چنده؟» on these exact bytes.
- API 30 dump: 4000 ms, starts ≈ 0.4–0.7 s before the speech, both segments (name, command) present, silence at both ends → nothing cut.
  Its waveform does not correlate with the clip (0.105) and the speech is ≈ 1.29× longer — the API 30 HDA capture path reshapes the audio
  (hypothesis: emulator resampling/jitter on that path; unproven). Nothing to fix in WakeLead.
- So the wake FAIL is the cloud models mis-hearing «ساعت» in this synthetic name+command clip, on intact audio; §102 then does the safe thing
  (asks again, runs nothing). `stt_ab.py` (next run) measures whether it is the prompt, the name in the clip or the voice.

### Task 3 — API 34 resources
cores 4 → 3: «late delivering» 2438 → 1230 lines in the whole job; the lock-ON captures still got 36–78 inserts (0.6–1.2 s of silence inside
4–7 s captures). Proven input corruption (the HAL log line says it inserts silence into the capture). Text-sensitive (and, judgement, end-of-speech)
checks are judged on API 30 when their own capture had ≥ 10 inserts.

### Task 4 — API 35: one new approach, failed ⇒ SKIP and stop
- multiplier 8 alone (run 51005222657): property applied, `pcm_writei` EIO gone, `pcm_readi` EIO 150. Reason (source, proven by the next run's
  count): `virtio_pcm.c virtsnd_pcm_build_hw` caps `buffer_bytes_max` from `pcm_buffer_ms=160` at probe.
- the one new approach (run 51021020729): `pcm_buffer_ms=1000` + rebind ⇒ EIO 0, but the injected audio never reached the guest again (exact zeros
  on all sources). Hypothesis (unproven): the host virtio-snd / injectAudio forwarder keeps state of the pre-reset device.
- Stop rule applied: `vsnd_buffer.sh` is no longer run; API 35 audio checks are SKIPped with the kernel evidence (smoke.py phase_audio).
  API 35 still runs clean install, onboarding, every button/settings row, upgrade with data kept.

### Run 51033414792 (commit 2bada43, 2.32.21, harness + docs only)
| API | result | key evidence |
|---|---|---|
| 30 | ❌ 2 FAIL (same app code was all green in 51021020729) | §91 echo: barge-in confirmed 151 ms after onset, **before** the AEC delay locked (locked 125 ms later), `coupling=0.00 warm=false aligned=false`, capture source order this run VOICE_COMMUNICATION first (`minAbs=250`; 51021020729: VOICE_RECOGNITION first, `minAbs=350`), loopback mic rms 409–432 · §90 lock ON speech_flat: «precapture: other playback detected → still audible after 700ms» ⇒ `max=12000ms` ⇒ «capture end: max 12000ms» 6.7 s before the speech ended; the only playback in logcat was the app's own (NuPlayer clientPid = app); which playback config tripped `OtherPlayback.detect` is **not logged** (unproven) · `hal_late_inserts=0` everywhere |
| 34 (cores 3) | ❌ 2 FAIL | eos: end-of-speech → capture end 3141 ms, ended «silence», 102 HAL inserts (the 2.32.21 SKIP did not cover the timing assertion) · wake: dump **bit-exact** (corr 1.0), cloud «ولورا، صبح چنده؟» |
| 35 | ✅ | audio SKIPped with kernel evidence (owner rule); UI, upgrade PASS |

### Owner decision B — `stt_ab.py` result: the name prompt is NOT the cause
Counts of transcripts containing «ساعت» (valid calls; 429/503 errors excluded), both quick models, 3× each:

| input | wake prompt (with name) | plain prompt |
|---|---|---|
| clean synthetic clip `_wake_cmd_owner.wav` (both runs) | **0/12** | **0/8** |
| API 34 dump (bit-exact = the clip) | 0/6 | 0/5 |
| API 30 dump (HDA-reshaped audio) | 5/6 | 0/6 |
| clean clock command without the name | 6/6 | 5/5 |

Proven: the cloud models mis-hear «ساعت» in this synthetic name+command clip with and without the name instruction (the instruction helps the
API 30 dump); the command alone is heard right. So the wake text failure is the synthetic fixture as heard by the cloud STT, not the emulator
input (API 34 bytes are intact) and not the prompt. ⇒ No app change (no §106, version stays 2.32.21 vc111). Per decision B the wake TEXT is judged
only on API 30; on API 34/35 the wake HIT is still required and the stranger/owner-lock check still runs after a text-only SKIP. Note: the
owner's handoff allowed this when the emulator input is proven corrupt — here the evidence is different (clean fixture misheard); recorded.

### Owner decision A — end-of-speech / lock-ON on API 34
SKIP when the capture ended «silence» and the HAL inserted ≥ 10 silences in it (count + first HAL line in the detail) — now also for the eos timing
assertion — **and only if the same check PASSed on API 30 in the same run**: `ci/emulator/api30_gate.py` (one decision point `verdict`, table
self-test) runs in the `release` job before the tested APK is uploaded; `results.json` rows carry `needs_api30_pass`.

### Open (not fixed, evidence above)
- API 30 §91 self-interrupt before AEC lock and §90 lock-ON 12 s cap after a false «other playback»: both intermittent on unchanged app code;
  both could matter on a phone. Next step proposed: log the playback configs (usage/contentType) at «precapture: other playback detected» and
  the capture-source ranking at capture start (diagnostic only, needs a version bump) — owner decision.

### Run 51045586795 (commit 9c03d8f, 2.32.21, harness + docs only) — gate C NOT reached
| API | result | key evidence |
|---|---|---|
| 30 | ❌ 1 FAIL: wake text (stranger SKIP follows) | cloud «ولورا، صبح‌بخیر.» on a complete dump; then **10 s with no app line** until the harness ended the session («ended without any reply: stage=after-stt»); §102 second-opinion never logged (51033414792: «second-stage ok» 2.2 s after). Echo and lock-ON PASS this time (the two FAILs of 51033414792 did not recur) |
| 34 | ✅ (2 SKIP, 1 INFO) | eos SKIP (decision A: 60 inserts, ended «silence»; API 30 eos PASS ⇒ gate OK); wake HIT, text SKIP (decision B ⇒ needs API 30 wake PASS ⇒ gate would stop) |
| 35 | ✅ | audio SKIP (kernel evidence), UI/upgrade PASS |

`stt_ab.py`, four jobs (51033414792 + 51045586795, API 30 + 34), valid calls only: clean synthetic wake clip **0/39** (with name prompt 0/21,
without 0/18); clean clock command without the name **30/30**; API 34 dump (bit-exact) 0/23; API 30 dump 5/23 (only with the name prompt).
Proven: this synthetic name+command fixture cannot be read by the reference cloud STT, so wake TEXT cannot be judged with it on any API
(API 30 passes only when its reshaped audio or §102 happens to rescue it). Hypothesis (unproven): API 30's stalled second opinion was quota/latency
— API 34's `stt_ab.py` (36 calls on the same key) ran in the same minutes; the app logged nothing in those 10 s.

**Owner decision needed** (not implemented): (1) the wake fixture — e.g. build it from the name + the clock-command render that is read 30/30,
and add a fixture pre-check (the clean clip must be read right by the reference STT before it may judge the app); (2) run `stt_ab.py` on one API
only (it shares the key's quota with the app under test).
