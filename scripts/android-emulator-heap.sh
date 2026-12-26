#!/usr/bin/env bash
# android-emulator-heap.sh
#
# Makes sure the booted emulator's Android runs with a phone's heap.
#
# The image of API 29 is told dalvik.vm.heapsize by a service that starts beside
# zygote. Some one boot in seven zygote is the faster of the two and starts with
# Android's fallback of 16 MiB, for every process and for the system's own: it
# then dies of an ordinary allocation in the middle of the tests (4 MiB, when
# Google's services wrote an update of theirs), and the tests with it.
#
# So the size is read from the system server that runs, not from the property:
# ART maps its heap at the full size at once. A small one is started again, with
# the property there by then. Needs an image with su (google_apis, not
# google_apis_playstore).
set -uo pipefail

enough=64 # MiB; the images are told 512 and 576
dev() { adb shell "$@" | tr -d '\r'; }

# MiB of address space the running system server's heap is mapped in: its size, or twice that.
mapped() {
  local range total=0
  while read -r range _; do
    total=$((total + 16#${range#*-} - 16#${range%-*}))
  done < <(dev 'su 0 cat /proc/$(pidof system_server)/maps' | grep 'dalvik-main space')
  echo $((total / 1048576))
}

heap=$(mapped)
[ "$heap" -gt 0 ] || { echo "cannot read the heap of the emulator's system server" >&2; exit 1; }
if [ "$heap" -ge $((2 * enough)) ]; then
  echo "the emulator's heap: $heap MiB mapped (told $(dev getprop dalvik.vm.heapsize))"
  exit 0
fi

told=$(dev getprop dalvik.vm.heapsize)
echo "the emulator's heap: $heap MiB mapped (told ${told:-nothing}): Android is started again"
[[ "$told" =~ ^[0-9]+m$ ]] && [ "${told%m}" -ge "$enough" ] || told=512m
dev "su 0 setprop dalvik.vm.heapsize $told; su 0 setprop sys.boot_completed 0; su 0 stop; sleep 2; su 0 start"
timeout 300 adb shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done' ||
  { echo "the emulator's Android did not come back" >&2; exit 1; }
heap=$(mapped)
echo "the emulator's heap: $heap MiB mapped (told $told)"
[ "$heap" -ge $((2 * enough)) ]
