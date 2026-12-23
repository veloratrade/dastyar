#!/bin/bash
# Runs inside reactivecircus/android-emulator-runner (emulator booted, adb ready). See ci/emulator/smoke.py.
set -u
API="$1"
APK=$(ls apk/Velora-*.apk | grep -v -- '-emu-' | head -1)
# 2.32.18: same APK + lib/x86_64 (build.yml «Emulator-only APK»), used only for the native-library checks (wake word, voice enrolment, lock ON)
NATIVE=$(ls apk/Velora-*-emu-x86_64.apk 2>/dev/null | head -1)
OLD=$(ls apk/prev/*.apk 2>/dev/null | head -1)
VER=$(basename "$APK" .apk); VER=${VER#Velora-}
OUT="emu-out/api$API"
mkdir -p "$OUT"
adb shell getprop ro.product.cpu.abilist | tee "$OUT/abi.txt"
adb shell getprop ro.build.version.release
# the audio phase talks to the emulator's gRPC endpoint (ci/emulator/emu_audio.py); show where it is (never the token)
python3 -c "import sys; sys.path.insert(0,'ci/emulator'); import emu_audio as e; a,m,f=e.endpoint(); print('emulator gRPC', a, 'token' if m else 'no token', f)" || true
# 2.32.20: API 35 only — the HAL's ALSA buffer the virtio-snd guest driver needs on this runner (root cause: ci/emulator/hal_buffer.sh)
if [ "$API" -ge 35 ]; then bash ci/emulator/hal_buffer.sh "$OUT" 8; fi
# 2.32.21: vsnd_buffer.sh (virtio_snd pcm_buffer_ms 1000 + rebind) was the one new approach for API 35: EIO 0 but digital-zero input
# (run 51021020729) → not run any more; API 35 audio checks are SKIPped with the kernel evidence (smoke.py phase_audio).
# sound card, kernel, HAL buffer props before the tests; hw_params of the streams that were open + kernel sound lines after
bash ci/emulator/guest_audio.sh pre "$OUT"
python3 ci/emulator/smoke.py --api "$API" --apk "$APK" --old-apk "$OLD" --adbkeyboard tools/ADBKeyboard.apk \
  --native-apk "$NATIVE" --out "$OUT" --clips ci/emulator/clips --expect-version "$VER" --wake-fixture wake-fixture
RC=$?
bash ci/emulator/guest_audio.sh post "$OUT"
# 2.32.40 §131: the app's own problem-report path end to end (one emulator, after every check; never changes RC)
if [ "$API" = 34 ]; then bash ci/reports/app_e2e.sh "$OUT" "$VER" || true; fi
# 2.32.41 §134: universal hands on Velora's emulator-only test screen (every API, after every check; never changes RC)
bash ci/emulator/hands_e2e.sh "$OUT" "$API" || true
# 2.32.18: an emulator that dies leaves no guest log (run 50834188818 API 34) → keep the host side: OOM killer, emulator crash reports
{
  echo "smoke exit code: $RC"; free -m; echo
  echo "--- kernel (OOM / killed processes)"; sudo dmesg -T 2>/dev/null | grep -i -E "oom|killed process|qemu|emulator" | tail -40
  echo "--- emulator processes"; ps -eo pid,rss,etime,args | grep -E "qemu|emulator" | grep -v grep | cut -c1-200
  echo "--- emulator crash reports"; ls -la /tmp/android-runner/ 2>/dev/null; ls -la /tmp/android-*/emu-crash* 2>/dev/null
} > "$OUT/host-diag.txt" 2>&1
cp -r /tmp/android-runner/emu-crash* "$OUT/" 2>/dev/null || true
exit $RC
