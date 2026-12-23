#!/bin/bash
# Guest sound-card state (diagnostics only; nothing here changes the guest).
#   guest_audio.sh pre  <out>   before the tests: kernel, HAL buffer props, card list, driver parameters; starts a hw_params sampler
#   guest_audio.sh post <out>   after the tests: hw_params of the PCM streams that were open, kernel sound lines, parameters again
# 2.32.19 hypothesis «virtio_snd control-message timeout» was DISPROVEN (run 50900944673: msg_timeout_ms 10 s, EIO unchanged, no kernel
# timeout line) and its setting removed in 2.32.20. Root cause and its fix: ci/emulator/hal_buffer.sh.
set -u
MODE="$1"; OUT="$2"; mkdir -p "$OUT"; F="$OUT/guest-audio.txt"
root() { adb root >/dev/null 2>&1; adb wait-for-device; for i in $(seq 1 20); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ] && return 0; sleep 1; done; return 1; }
{
  echo "=== $MODE $(date -u +%FT%TZ)"
  if root; then echo "adb root: yes"; else echo "adb root: NO (user build?)"; fi
  echo "--- kernel: $(adb shell uname -r | tr -d '\r')"
  echo "--- HAL buffer props: $(adb shell getprop | grep -E 'tinyalsa' | tr -d '\r' | tr '\n' ' ')"
  echo "--- /proc/asound/cards"; adb shell cat /proc/asound/cards
  echo "--- /proc/asound/pcm"; adb shell cat /proc/asound/pcm
  echo "--- sound drivers"; adb shell 'ls -d /sys/module/virtio_snd /sys/module/snd_hda_intel /sys/module/snd_intel8x0 /sys/module/goldfish_audio 2>/dev/null'
  P=/sys/module/virtio_snd/parameters
  echo "--- $P"; adb shell "for f in $P/*; do echo \$f=\$(cat \$f); done 2>/dev/null"
  # 2.32.20: buffer/period sizes in effect while streams are open (sampler started in «pre», read in «post»)
  if [ "$MODE" = pre ]; then
    adb push ci/emulator/hwp.sh /data/local/tmp/hwp.sh >/dev/null 2>&1
    adb shell "setsid sh /data/local/tmp/hwp.sh > /data/local/tmp/hwp.txt 2>&1 < /dev/null &" && echo "hw_params sampler started"
  else
    echo "--- open PCM substreams (distinct hw_params, first seen)"
    adb shell cat /data/local/tmp/hwp.txt 2>/dev/null | tr -d '\r' | awk '{k=$0; sub(/^[0-9]+ /,"",k); if(!(k in s)){s[k]=1; print}}' | head -40
  fi
  echo "--- kernel: sound driver lines"
  adb shell dmesg 2>/dev/null | grep -i -E "virtio_snd|virtio-snd|snd|sound|alsa|pcm" | tail -200
  adb unroot >/dev/null 2>&1; adb wait-for-device
  for i in $(seq 1 20); do [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" != 0 ] && break; sleep 1; done
  echo "adb back to shell user: uid=$(adb shell id -u | tr -d '\r')"
} >> "$F" 2>&1
cat "$F" | sed -n "/=== $MODE/,\$p" | head -80
exit 0
