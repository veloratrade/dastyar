#!/system/bin/sh
# 2.32.20: runs in the guest as root (guest_audio.sh): every 3 s, the ALSA hw_params of each OPEN PCM substream (buffer/period sizes in effect)
while true; do
  for f in /proc/asound/card*/pcm*/sub*/hw_params; do
    v=$(tr '\n' ' ' < "$f" 2>/dev/null)
    case "$v" in closed*|"") ;; *) echo "$(date +%s) $f $v" ;; esac
  done
  sleep 3
done
