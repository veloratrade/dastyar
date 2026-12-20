# Velora 2.32.3 (versionCode 93): static audit of 2.32.0–2.32.2

> **خلاصه‌ی فارسی:** بازبینی کد ۲.۳۲.۰ تا ۲.۳۲.۲ (بیدار شدن فوری، قفل صدا، مهمان). سه باگ واقعی رفع شد: ۱) دستورِ اول بعد از «اسم تنها»
> اگر وسط سلام/جواب ولورا یا روی پخش‌کننده‌ی ولورا گفته می‌شد، با صدای اسم چسبانده و «تمیز» سنجیده می‌شد (صدای خود ولورا می‌توانست
> «صدای دیگر» شود و صاحب گوشی بی‌صدا نادیده بماند)؛ ۲) «به این صدا جواب بده» با صدای آلوده (حرف وسط جواب ولورا) مهمان را بی‌بردار
> می‌گرفت و پنج دقیقه هدر می‌رفت؛ ۳) اگر سنجش صدای لحظه‌ی بیدارباش بیش از ۲ ثانیه طول می‌کشید، گفت‌وگو بی بوق/گوی/مکث آهنگ شروع
> و بعد بوقِ دیررس وسط گفت‌وگو زده می‌شد. ظاهر دست نخورده. روی گوشی آزموده نشده.

## Bugs fixed
| # | file | cause | fix | test |
|---|---|---|---|---|
| 1 | `AgentService.kt` (first command after a bare-name wake), `FastWake.kt` → `ClipAudit.joinName(nameClean, command)` | When the name clip was clean, name + command were joined and the joined clip was always audited as `ClipAudit.CLEAN`, even if the command itself was a barge-in over the greeting/reply or started while Velora's player was audible. Velora's own voice could then be scored on ≥ 2 s of "clean" speech → `REJECTED` → "other voice" → owner silently ignored on a new session. | The command's own `ClipAudit.forTurn` is computed first; the name is joined only if both are clean, otherwise the command alone is checked with its own clip audit. | `Audit2323Test.nameJoinedOnlyWhenCommandIsClean` |
| 2 | `OwnerLock.kt` → `OwnerGate.decide` | `CAPTURE_GUEST` fired on contaminated audio (barge-in clip → no vector, or Velora/music vector). The guest pass then ran 5 min with no usable voice, so the real guest was never recognised. | Capture only on clean audio (`!contaminated`); a contaminated turn is handled like any other owner-session turn and the next clean different voice is captured. | `Audit2323Test.guestNotCapturedOnContaminatedAudio` |
| 3 | `WakeWordService.kt`, `FastWake.kt` → `HitCheckToken` | The wake-hit voice check runs on its own thread; the capture loop waited at most 2 s for it. If it was slower (first CAM++ load, 1.4 s+ in 2.32.1 logs, contended with the warm thread), the session started without `onWakeStart` (no beep/orb, music not held), and the late check then posted `onWakeStart` mid-session (beep + "listening" orb) or left a stale `hitIgnored=true`. | One decision per hit (`AtomicBoolean` claim): whoever finishes first decides. After the 2 s timeout the loop claims it, treats the check as unsure (not ignored), gives the wake feedback itself; a late result is logged and dropped. | `Audit2323Test.hitCheckDecidedOnce` |

## Reviewed, not changed (honest list)
- **Lock fails open for short/contaminated turns** (2.32.2 design): a stranger's short command when the owner has not spoken is answered (`pending-verify`). On an unlocked phone that includes sensitive tools; on a locked phone they still need unlock. Unchanged — a policy decision for the user.
- **Guest capture can take the owner's own voice**: after «به این صدا جواب بده», the owner's next short/unsure clean turn is "a different voice" (not VERIFIED) and becomes the guest. Pre-existing 2.32.0 behaviour; needs a device decision (e.g. require REJECTED or ≥ 1 s speech for capture).
- `VoiceSecurityHub.confirmAccepted` does not pass clip contamination (yes/no is short; only "clearly other" on ≥ 2 s rejects, so low impact).
- `wakeHitIgnored` still computes a vector under playback although the result can never ignore (wasted CPU only).
