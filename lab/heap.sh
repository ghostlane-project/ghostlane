#!/usr/bin/env bash
# What heap this emulator's Android runs with, and whether the script sees and cures a small one.
set -uo pipefail
look() {
  echo "== $1"
  adb shell getprop | grep -i "heapsize" | tr -d '\r'
  echo "zygote: $(adb shell pidof zygote64 | tr -d '\r'), system_server: $(adb shell pidof system_server | tr -d '\r')"
  adb shell 'su 0 cat /proc/$(pidof system_server)/maps' | tr -d '\r' | grep "dalvik-main space" | awk '{print $1, $2, $6, $7, $8, $9}' | head -5
  adb logcat -d 2> /dev/null | grep -i "clamp target\|growth limit\|OutOfMemory" | cut -c1-200 | tail -2
}
timed() { local start; start=$(date +%s); "$@"; echo "rc=$?, $(($(date +%s) - start)) s"; }
adb unroot > /dev/null 2>&1; sleep 5; adb wait-for-device
echo "id: $(adb shell id | tr -d '\r')"
look "as it booted"
timed bash scripts/android-emulator-heap.sh
echo "== made small, as an unlucky boot has it"
adb shell 'su 0 setprop dalvik.vm.heapsize 16m; su 0 setprop sys.boot_completed 0; su 0 stop; sleep 2; su 0 start'
timeout 300 adb shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done'; echo "booted rc=$?"
look "small"
timed bash scripts/android-emulator-heap.sh
sleep 20
look "after the script"
echo "id: $(adb shell id | tr -d '\r')"
echo "animations: $(adb shell settings get global window_animation_scale | tr -d '\r'), packages: $(adb shell pm list packages 2> /dev/null | wc -l)"
timed bash scripts/android-emulator-heap.sh
