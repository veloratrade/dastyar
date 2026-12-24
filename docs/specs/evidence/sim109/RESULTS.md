# §140 evidence (2.32.42) — offline reproduction of the API 30 §109 flake

Inputs: CI artifacts of API 30 runs 51375181717, 51400856659, 51438520436 (green) and 51465736903, 51476800255 (red); clips `_*.wav` from
the artifacts (identical md5 in all 5 runs); CAM++ `3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx` (SHA-256 53cab20b…574b),
sherpa-onnx 2.0.4 (python), app's SpeechSpan.voiced / fused score / calibration re-implemented in `sim.py`.

| measure | result |
|---|---|
| zero runs in every API 30 wake dump (`zr.py`) | 63–64 runs, 13.7–14.9 ms, every ≈ 61 ms, 23–24 % — same in green and red runs |
| content between runs (`align.py`, `strip_test.py`) | the clip itself, corr 0.95–0.999, constant offset (delayed, not lost) |
| owner's best mixed §109 window, 60 seeds (`sim.py`) | clean min 0.66 · API 30 gaps min 0.50 / median 0.63 · gaps removed min 0.65 / median 0.71 (accept 0.45) |
| other-voice windows max (`fa.py`) | 0.30 clean · 0.41 gaps · 0.33 removed |
| stranger turn max | 0.14 · 0.25 · 0.08 |
| مداحی windows max | 0.21 · 0.34 · 0.21 |
| whole 16 s capture (`whole.py`) | sim 0.26–0.28, halves 0.36–0.46 / 0.21–0.23 vs CI 51476800255: 0.32, 0.36 / 0.26 |
| offline ASR (`asr.py`, faster-whisper small) | clean «لطفاً سات رو بهن بگو» · gaps «دوز فن ساد / لفن ساد / لوز هم ساد» · removed «لطفاً سات رو به هم بگو» |
| CI owner-only long speech | 0.87 (CI) vs 0.87–0.89 (sim) — owner-only barely touched |

## CI check of the prediction (run 51531892552, e2d8d60 with §140) — REFUTED for §109
Prediction: owner's best mixed window ≥ 0.65 on API 30 once the runs are removed. CI API 30: 1500:0.48O, then 0.34/0.17/0.24/0.10/0.24/0.38/0.44
while the owner spoke; turn check 0.31; cloud STT wrote the other voice. The zero runs were removed (log «transport gaps removed (§140):
5500ms → 4175ms», wake STT dump 63 → 0 runs). So the measured damage model does not explain CI's low mixture scores; an unknown part of
the API 30 path remains. Owner-only: long speech 0.78 (0.87 before), wake 0.80 (0.81). مداحی windows 0.05–0.15 (0.11–0.27 before).
