#!/system/bin/sh
# 2.32.20: runs in the guest as root (guest_audio.sh): every 3 s, the ALSA hw_params of each OPEN PCM substream (buffer/period sizes in effect)
# 2.32.21: explicit paths — the glob «/proc/asound/card*/pcm*/sub*» did not expand in run 51005222657 («can't open …card*…»).
while true; do
  for c in 0 1; do for d in 0 1 2 3; do for k in p c; do for u in 0 1 2 3; do
    f=/proc/asound/card$c/pcm$d$k/sub$u/hw_params
    [ -e "$f" ] || continue
    v=$(tr '\n' ' ' < "$f" 2>/dev/null)
    case "$v" in closed*|"") ;; *) echo "$(date +%s) $f $v" ;; esac
  done; done; done; done
  sleep 3
done
