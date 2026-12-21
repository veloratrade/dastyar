#!/bin/bash
# Runs inside reactivecircus/android-emulator-runner (emulator booted, adb ready). See ci/emulator/smoke.py.
set -u
API="$1"
APK=$(ls apk/Velora-*.apk | head -1)
OLD=$(ls apk/prev/*.apk 2>/dev/null | head -1)
VER=$(basename "$APK" .apk); VER=${VER#Velora-}
OUT="emu-out/api$API"
mkdir -p "$OUT"
adb shell getprop ro.product.cpu.abilist | tee "$OUT/abi.txt"
adb shell getprop ro.build.version.release
# the audio phase talks to the emulator's gRPC endpoint (ci/emulator/emu_audio.py); show where it is (never the token)
python3 -c "import sys; sys.path.insert(0,'ci/emulator'); import emu_audio as e; a,m,f=e.endpoint(); print('emulator gRPC', a, 'token' if m else 'no token', f)" || true
python3 ci/emulator/smoke.py --api "$API" --apk "$APK" --old-apk "$OLD" --adbkeyboard tools/ADBKeyboard.apk \
  --out "$OUT" --clips ci/emulator/clips --expect-version "$VER"
