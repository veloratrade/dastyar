#!/bin/bash
# 2.32.21 (API 35 only) — the ONE new approach for API 35's HAL EIO after multiplier 8 did not remove it (owner rule: one attempt, then SKIP).
#   vsnd_buffer.sh <out> <buffer_ms>
# Evidence for why multiplier 8 was not enough (run 51005222657 API 35): the property really was 8 (hal-buffer.txt «after: …=8»), the
# pcm_writei EIO disappeared (0, was 383 in 50911991676), but pcm_readi EIO stayed (150 lines, one every ≈ 145 ms per stream).
# The guest driver caps every PCM buffer when it probes the card: sound/virtio/virtio_pcm.c (v6.6) virtsnd_pcm_build_hw():
#   hw.buffer_bytes_max = PAGE_ALIGN(sample_max × channels_max × pcm_buffer_ms × rate_max/1000), pcm_buffer_ms = 160 (module parameter,
#   /sys/module/virtio_snd/parameters/pcm_buffer_ms=160 in guest-audio.txt). So whatever the HAL asks for, the ALSA buffer is ≤ 160 ms at
#   the device's max rate/channels and the 6.6 timeout max(100 ms, 1.1 × buffer) stays ≤ 176 ms (hypothesis until hwp.sh shows the
#   buffer in effect). The parameter is 0644 but read only at probe → set it, rebind the virtio device, restart the audio HAL/audioserver.
# Not an app change; a phone has a real sound card. If EIO persists after this, API 35 audio checks are SKIPped with the kernel evidence.
set -u
OUT="$1"; MS="${2:-1000}"; F="$OUT/vsnd-buffer.txt"; mkdir -p "$OUT"
P=/sys/module/virtio_snd/parameters
root() { adb root >/dev/null 2>&1; adb wait-for-device; for i in $(seq 1 30); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ] && return 0; sleep 1; done; return 1; }
{
  echo "=== $(date -u +%FT%TZ) virtio_snd pcm_buffer_ms → $MS"
  root || echo "adb root failed"
  echo "before: $(adb shell "for f in $P/*; do echo \$(basename \$f)=\$(cat \$f); done" | tr -d '\r' | tr '\n' ' ')"
  DEV=$(adb shell "ls /sys/bus/virtio/drivers/virtio_snd/ 2>/dev/null" | tr -d '\r' | tr ' ' '\n' | grep -m1 '^virtio')
  echo "device: ${DEV:-none}"
  SVCS=$(adb shell getprop | tr -d '\r' | grep -E '^\[init\.svc\.[^]]*audio[^]]*\]: \[running\]' | sed -E 's/^\[init\.svc\.([^]]*)\].*/\1/' | tr '\n' ' ')
  echo "audio services: $SVCS"
  if [ -n "$DEV" ]; then
    adb shell "echo $MS > $P/pcm_buffer_ms" && echo "pcm_buffer_ms now $(adb shell cat $P/pcm_buffer_ms | tr -d '\r')"
    for s in $SVCS; do adb shell stop "$s"; done
    sleep 1
    adb shell "echo $DEV > /sys/bus/virtio/drivers/virtio_snd/unbind" && echo "unbound $DEV"
    sleep 1
    adb shell "echo $DEV > /sys/bus/virtio/drivers/virtio_snd/bind" && echo "bound $DEV"
    sleep 1
    for s in $SVCS; do adb shell start "$s"; done
    sleep 3
  fi
  echo "after: $(adb shell "for f in $P/*; do echo \$(basename \$f)=\$(cat \$f); done" | tr -d '\r' | tr '\n' ' ')"
  echo "--- /proc/asound/cards"; adb shell cat /proc/asound/cards
  echo "--- /proc/asound/pcm"; adb shell cat /proc/asound/pcm
  echo "--- audio services now: $(adb shell getprop | tr -d '\r' | grep -E '^\[init\.svc\.[^]]*audio' | tr '\n' ' ')"
  echo "--- kernel lines"; adb shell dmesg 2>/dev/null | grep -i -E "virtio_snd|virtsnd|snd" | tail -20
  adb unroot >/dev/null 2>&1; adb wait-for-device
  for i in $(seq 1 20); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" != 0 ] && break; sleep 1; done
} >> "$F" 2>&1
cat "$F"
exit 0
