#!/usr/bin/env bash
# What heap this emulator's Android runs with, before and after the script.
set -uo pipefail
look() {
  echo "== $1"
  adb shell getprop | grep -i "heap" | tr -d '\r'
  echo "zygote: $(adb shell pidof zygote64 | tr -d '\r'), system_server: $(adb shell pidof system_server | tr -d '\r')"
  adb logcat -d 2> /dev/null | grep -i "clamp target\|growth limit\|OutOfMemory" | cut -c1-200 | tail -4
}
echo "id: $(adb shell id | tr -d '\r')"
sleep 20
look "as it booted"
adb unroot > /dev/null 2>&1; sleep 5; adb wait-for-device
echo "id: $(adb shell id | tr -d '\r')"
start=$(date +%s)
bash scripts/android-emulator-heap.sh; echo "rc=$?, $(($(date +%s) - start)) s"
echo "id: $(adb shell id | tr -d '\r')"
sleep 40
look "after the script"
adb shell settings get global window_animation_scale
adb shell am get-current-user
adb shell pm list packages 2> /dev/null | wc -l
