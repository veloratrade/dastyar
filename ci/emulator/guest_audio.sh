#!/bin/bash
# 2.32.19: guest sound-card state and the virtio-snd message timeout.
#   guest_audio.sh pre  <out>   before the tests: card list, driver parameters, raise virtio_snd.msg_timeout_ms (if the driver has it)
#   guest_audio.sh post <out>   after the tests: kernel lines of the sound driver (timeouts / I/O errors), parameters again
# Why: on API 35 the guest HAL logs bursts of «pcm_readi/pcm_writei failed … I/O error» (runs 50871764923, 50882550865), already
# during the UI phase, while API 30/34 on the same runner/emulator/harness log none. The kernel virtio-snd driver fails a PCM
# control request (set params / prepare) that the host device does not answer within msg_timeout_ms (default 1000 ms); the guest
# then sees EIO. API 35 is the heaviest image on the 4-core runner («Skipped 125 frames», «Davey! duration=2012ms» right before
# the first EIO). Hypothesis until the «post» dmesg shows it. The parameter is writable at runtime (0644); the app is not changed.
set -u
MODE="$1"; OUT="$2"; mkdir -p "$OUT"; F="$OUT/guest-audio.txt"
root() { adb root >/dev/null 2>&1; adb wait-for-device; for i in $(seq 1 20); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ] && return 0; sleep 1; done; return 1; }
{
  echo "=== $MODE $(date -u +%FT%TZ)"
  if root; then echo "adb root: yes"; else echo "adb root: NO (user build?)"; fi
  echo "--- /proc/asound/cards"; adb shell cat /proc/asound/cards
  echo "--- /proc/asound/pcm"; adb shell cat /proc/asound/pcm
  echo "--- sound drivers"; adb shell 'ls -d /sys/module/virtio_snd /sys/module/snd_hda_intel /sys/module/snd_intel8x0 /sys/module/goldfish_audio 2>/dev/null'
  P=/sys/module/virtio_snd/parameters
  echo "--- $P"; adb shell "for f in $P/*; do echo \$f=\$(cat \$f); done 2>/dev/null"
  if [ "$MODE" = pre ]; then
    if adb shell "[ -w $P/msg_timeout_ms ]" 2>/dev/null; then
      adb shell "echo 10000 > $P/msg_timeout_ms"
      echo "virtio_snd.msg_timeout_ms set to: $(adb shell cat $P/msg_timeout_ms | tr -d '\r')"
    else
      echo "virtio_snd.msg_timeout_ms: not present/writable on this image (no change)"
    fi
  fi
  echo "--- kernel: sound driver lines"
  adb shell dmesg 2>/dev/null | grep -i -E "virtio_snd|virtio-snd|snd|sound|alsa|pcm" | tail -200
  adb unroot >/dev/null 2>&1; adb wait-for-device
  for i in $(seq 1 20); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" != 0 ] && break; sleep 1; done
  echo "adb back to shell user: uid=$(adb shell id -u | tr -d '\r')"
} >> "$F" 2>&1
cat "$F" | sed -n "/=== $MODE/,\$p" | head -80
exit 0
