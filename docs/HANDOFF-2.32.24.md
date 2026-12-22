# HANDOFF 2.32.24 (vc114) — PR #48 `fix/v2.32.17` (stacked on #27; neither may merge)

Covers 2.32.23 (vc113: 7e0c906, f09db69, 58b9d46) and 2.32.24 (vc114). Rules unchanged: root cause only, one decision point per rule, table
tests, ICU-clean regexes, § from 113, no UI change, APK only from Actions with the Dastyar key and only when API 30/34/35 are green on one commit,
synthetic audio only, no hardcoded assistant name, never merge/tag/release.

## 1. 2.32.23 — phone test of 2.32.22 (Samsung SM-A266B, Android 17)
§109 OwnerTrack (capture ends on the owner's end, owner part only to STT), §110 SttAgree (Telegram≡تلگرام), §111 MixedOwner, §112 ShortClipStart.

## 2. CI history of §109
| run | commit | API 30 | API 34 | API 35 |
|---|---|---|---|---|
| 51118257801 | 7e0c906 | ❌ echo/wake only; §109 PASS | ✅ (§109 cut the owner mid-sentence → level gate) | ✅ SKIP |
| 51133203104 | f09db69 (−6 dB) | ❌ §109 held 7.2 s past the owner | ✅ §109 SKIP (HAL 48×) | ✅ SKIP |
| 51147826301 #1/#2 | 58b9d46 (−3 dB, «gone» rule) | ❌ §109 end PASS, text FAIL twice | ✅ §109 SKIP (HAL 302×) | ✅ SKIP |

## 3. Root cause of the text FAIL (both attempts) — §113
The other synthetic voice says the speech_flat text, which the app had transcribed in the two turns just before; the STT prompt carries the last
turns (`turns=6`), so the model wrote the room's sentence (conf 0.44/0.36; attempt 2 even the live text). 2.32.24: when §109 cut the capture
(other voices present), the STT context drops previous turns (`ActionSafety.contextFor`, one decision point). Same priming can happen on a phone
(TV or people repeating what was said). The second rerun rule was respected: same error twice ⇒ stopped, then this root-cause change.

## 4. Open
- If API 30 still fails on text WITH the §113 log line: the mixed clip is the limit — owner decision (judge §109 on the end + «never a wrong
  action», or start the other voice after the owner's command).
- Phone: «owner track windows» (score+seg/dBFS) and the quick line from «کپی گزارش صدا»; tune 0.45/0.33, −3 dB and the 1.5 s window after ≥ 3 samples.
- Owner decisions not implemented: beep before the voice check; closing the capture when the lock is off; live text after the name in a wake turn.
