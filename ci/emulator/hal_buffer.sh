#!/bin/bash
# 2.32.20 (API 35 only): give the emulator's audio HAL the PCM buffer the virtio-snd guest driver needs on the CI runner.
#   hal_buffer.sh <out> <multiplier>
# Root cause of API 35's «pcm_readi/pcm_writei failed … I/O error» (every ≈ 100 ms, until the HAL stream goes to standby), proven from
# sources, not from the app:
#   * 2.32.21 CORRECTION: the 2.32.20 claim «API 35's buffer is half of API 34's (multiplier 2 vs 4)» was FALSE. Both run with 2:
#     API 34 getprop shows period_size_multiplier=[2] (guest-audio.txt, run 51005222657), the API 35 image does not set the property
#     at all (hal-buffer.txt «before: …=» empty) and the HAL uses its default. The HAL's ALSA buffer is multiplier × frameCount
#     (talsa.cpp pcmOpen); since Android 15 the HAL also sets stop_threshold = buffer (an underrun stops the stream);
#   * the API 35 kernel is 6.6 (goldfish android15 board/kernel/x86_64.mk TARGET_KERNEL_USE ?= 6.6) whose ALSA core times a blocked
#     read/write out after max(100 ms, 1.1 × buffer) (commit 3ed2b549b39f «ALSA: pcm: fix wait_time calculations», Linux 6.4) and returns
#     EIO; API 34's 6.1 kernel waited 10 s, so the same late periods were only «late» there (HAL «inserting 16000 us of silence»);
#   * the guest virtio-snd driver reports periods from a work item; when the guest cannot run it for longer than the buffer, hw_ptr wraps
#     and the core sees no progress (fixed upstream only in 2026: «ALSA: virtio: report elapsed periods one at a time») → EIO repeats.
# A 4-vCPU runner with a software GPU stalls the guest for tens of ms (API 35 logcat: «Skipped … frames», «Slow dispatch»), longer than
# a 2× buffer. The vendor property is read-only, so it is changed in /vendor's build.prop (adb remount, -writable-system) and the guest
# is rebooted. Not an app change; a phone has a real sound card.
set -u
OUT="$1"; MUL="${2:-8}"; F="$OUT/hal-buffer.txt"; mkdir -p "$OUT"
P=ro.hardware.audio.tinyalsa.period_size_multiplier
boot() { adb wait-for-device; for i in $(seq 1 180); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return 0; sleep 2; done; return 1; }
root() { adb root >/dev/null 2>&1; adb wait-for-device; for i in $(seq 1 30); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ] && return 0; sleep 1; done; return 1; }
{
  echo "=== $(date -u +%FT%TZ) before: $P=$(adb shell getprop $P | tr -d '\r') period_count=$(adb shell getprop ro.hardware.audio.tinyalsa.period_count | tr -d '\r') host_latency_ms=$(adb shell getprop ro.hardware.audio.tinyalsa.host_latency_ms | tr -d '\r') kernel=$(adb shell uname -r | tr -d '\r')"
  root || echo "adb root failed"
  R=$(adb remount 2>&1); echo "remount #1: $R"
  if echo "$R" | grep -qi "reboot"; then
    adb reboot; boot && echo "rebooted (verity off)"; root; R=$(adb remount 2>&1); echo "remount #2: $R"
  fi
  FILES=$(adb shell "grep -l '^$P=' /vendor/build.prop /vendor/default.prop /vendor/etc/*.prop /odm/build.prop /system/build.prop /product/etc/build.prop 2>/dev/null" | tr -d '\r')
  echo "defined in: ${FILES:-nowhere}"
  for f in $FILES; do adb shell "sed -i 's/^$P=.*/$P=$MUL/' $f" && echo "$f: $(adb shell grep "^$P=" $f | tr -d '\r')"; done
  if [ -z "$FILES" ]; then adb shell "echo '$P=$MUL' >> /vendor/build.prop" && echo "appended to /vendor/build.prop"; fi
  adb reboot; boot && echo "rebooted"
  root >/dev/null
  echo "after: $P=$(adb shell getprop $P | tr -d '\r') (wanted $MUL)"
  adb unroot >/dev/null 2>&1; adb wait-for-device; boot
  # settings the runner action set before the first boot are stored in /data and survive; re-apply the volatile ones
  adb shell settings put global window_animation_scale 0.0; adb shell settings put global transition_animation_scale 0.0
  adb shell settings put global animator_duration_scale 0.0; adb shell svc power stayon true; adb shell input keyevent 82
} >> "$F" 2>&1
cat "$F"
# 2.32.22: read the property only once adbd answers again after «adb unroot» (run 51065926601 API 35: hal-buffer.txt «after: …=8 (wanted 8)»
# but this check read an empty value from the restarting adbd and warned «not applied» — a false warning)
V=""; for i in $(seq 1 20); do V=$(adb shell getprop $P 2>/dev/null | tr -d '\r'); [ -n "$V" ] && break; sleep 1; done
echo "final check: $P=${V:-<empty>}" | tee -a "$F"
[ "$V" = "$MUL" ] || { echo "::warning::HAL buffer multiplier not applied (see hal-buffer.txt)"; }
exit 0
