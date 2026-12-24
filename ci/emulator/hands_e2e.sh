#!/usr/bin/env bash
# 2.32.41 §134: the universal hands act on a real screen (run by ci/emulator/run.sh after smoke.py, every API).
# Opens Velora's emulator-only test screen (HandsProbeActivity, enabled by `setprop debug.velora.hands 1` and only on an emulator), which
# drives the SAME model tools through ActionExecutor.execute (tap_xy / double tap / hold, long_press hold, swipe path + holds, pinch spread /
# close / rotate, set_value on a SeekBar and on an editor-like timeline, wait until_text, type_text), the find_beats decoder on a synthetic
# 120 BPM click track and the app-knowledge file. The app logs «HANDS_CHECK <name> PASS|FAIL …» to logcat tag VeloraHands.
# Never changes the emulator job's result (like ci/reports/app_e2e.sh): result in <out>/hands-e2e.txt, annotation + job summary.
# No CapCut/InShot on CI: what this proves is the gesture/scrub/wait machinery on a test screen, not a real editor.
# Usage: hands_e2e.sh <out dir> <api>
set -u
OUT=${1:?out}; API=${2:?api}
PKG=ir.dastyar.agent
LOG="$OUT/hands-e2e.txt"
SUMMARY=${GITHUB_STEP_SUMMARY:-/dev/null}
mkdir -p "$OUT"; : > "$LOG"
say() { echo "$*" | tee -a "$LOG"; }
finish() {
  say "hands e2e (API $API): $1"
  { echo "## Universal hands — emulator check (API $API)"; echo "- $1"; grep -h "HANDS_CHECK" "$LOG" | sed 's/^.*HANDS_CHECK /- /' ; } >> "$SUMMARY"
  case "$1" in PASS*) ;; *) echo "::warning title=hands e2e API $API::$1";; esac
  adb shell setprop debug.velora.hands 0 >/dev/null 2>&1
  adb shell am force-stop $PKG >/dev/null 2>&1
  exit 0
}
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.AgentService
adb shell settings put secure accessibility_enabled 1
adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1; adb shell wm dismiss-keyguard >/dev/null 2>&1
adb shell setprop debug.velora.hands 1
adb logcat -c
sleep 4
adb shell am start -n $PKG/.HandsProbeActivity >> "$LOG" 2>&1
say "probe started"
DONE=""
for i in $(seq 1 60); do
  sleep 3
  adb logcat -d -s VeloraHands:I > "$OUT/hands-logcat.txt" 2>/dev/null
  if grep -q "HANDS_CHECK DONE" "$OUT/hands-logcat.txt"; then DONE=1; break; fi
done
grep -E "HANDS_CHECK|HANDS_TRACE" "$OUT/hands-logcat.txt" >> "$LOG" 2>/dev/null  # 2.32.43: + timeline stroke traces
adb logcat -d -s VeloraDiag:* AndroidRuntime:E 2>/dev/null | grep -E "hands|FATAL|Exception" | tail -400 > "$OUT/hands-diag.txt"
adb exec-out screencap -p > "$OUT/hands-probe.png" 2>/dev/null
[ -n "$DONE" ] || finish "FAIL: the probe did not finish in 180 s (see hands-logcat.txt)"
LINE=$(grep "HANDS_CHECK DONE" "$OUT/hands-logcat.txt" | tail -1)
P=$(echo "$LINE" | grep -oP 'pass=\K[0-9]+'); F=$(echo "$LINE" | grep -oP 'fail=\K[0-9]+')
if [ "${F:-1}" = 0 ]; then finish "PASS: $P checks"; else finish "FAIL: $F of $((P + F)) checks failed: $(grep -oP 'HANDS_CHECK \K\S+(?= FAIL)' "$LOG" | tr '\n' ' ')"; fi
