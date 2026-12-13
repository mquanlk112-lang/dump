#!/system/bin/sh
# CoolTune probe: in thong so CPU/GPU/Hz/man hinh/nhiet do. Moi dong 1 record, ngan cach bang |
#   CPU|policy|cur|min|max|hwmax|governor|freqs|governors   (kHz)
#   GPU|path|cur|min|max|freqs|governor                     (thuong la Hz)
#   HZ|peak_refresh_rate|min_refresh_rate
#   HZREAL|dong dumpsys display|dong SurfaceFlinger activeMode|dong SurfaceFlinger refresh-rate
#   WM|ket qua wm size|ket qua wm density
#   TEMP|nhiet do pin (thuong la don vi 0.1 do C)

rd() {
  [ -r "$1" ] || return 0
  tr '\n' ' ' < "$1" 2>/dev/null | sed 's/ *$//'
}

for p in /sys/devices/system/cpu/cpufreq/policy*; do
  [ -d "$p" ] || continue
  n=${p##*/}
  echo "CPU|$n|$(rd $p/scaling_cur_freq)|$(rd $p/scaling_min_freq)|$(rd $p/scaling_max_freq)|$(rd $p/cpuinfo_max_freq)|$(rd $p/scaling_governor)|$(rd $p/scaling_available_frequencies)|$(rd $p/scaling_available_governors)"
done

kg=/sys/class/kgsl/kgsl-3d0/devfreq
seen_kgsl=0
if [ -d "$kg" ]; then
  seen_kgsl=1
  echo "GPU|$kg|$(rd $kg/cur_freq)|$(rd $kg/min_freq)|$(rd $kg/max_freq)|$(rd $kg/available_frequencies)|$(rd $kg/governor)"
fi

for d in /sys/class/devfreq/*; do
  [ -d "$d" ] || continue
  b=${d##*/}
  case "$b" in
    *kgsl*) [ "$seen_kgsl" = 1 ] && continue ;;
    *mali*|*gpu*|*g3d*) ;;
    *) continue ;;
  esac
  [ -r "$d/max_freq" ] || continue
  echo "GPU|$d|$(rd $d/cur_freq)|$(rd $d/min_freq)|$(rd $d/max_freq)|$(rd $d/available_frequencies)|$(rd $d/governor)"
done

if command -v settings >/dev/null 2>&1; then
  echo "HZ|$(settings get system peak_refresh_rate 2>/dev/null)|$(settings get system min_refresh_rate 2>/dev/null)"
fi

if command -v dumpsys >/dev/null 2>&1; then
  hd=$(dumpsys display 2>/dev/null | grep -E "mActiveSfDisplayMode|mActiveModeId" | head -3 | tr '\n|' ' /')
  hs=$(dumpsys SurfaceFlinger 2>/dev/null | grep -E "activeMode" | head -3 | tr '\n|' ' /')
  hr=$(dumpsys SurfaceFlinger 2>/dev/null | grep -iE "refresh-rate" | head -3 | tr '\n|' ' /')
  echo "HZREAL|$hd|$hs|$hr"
fi

if command -v wm >/dev/null 2>&1; then
  echo "WM|$(wm size 2>/dev/null | tr '\n' ' ')|$(wm density 2>/dev/null | tr '\n' ' ')"
fi

t=$(rd /sys/class/power_supply/battery/temp)
if [ -n "$t" ]; then
  echo "TEMP|$t"
fi
