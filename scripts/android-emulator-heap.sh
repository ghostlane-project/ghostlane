#!/usr/bin/env bash
# android-emulator-heap.sh [size]
#
# Gives the booted emulator's Android the heap of a phone (512m, or [size]).
#
# An image that is not told dalvik.vm.heapsize falls back on 16 MiB, for every
# process it starts, its own system server included. Today's emulator tells it
# under another name, which only newer images read; the image of API 29 has the
# fallback, and its system server died in the middle of the tests of an
# allocation of 4 MiB, when Google's services wrote an update of theirs.
#
# An image that was told is left alone. The others are told and started again:
# the size is read when zygote starts. Needs an image adb can be root on
# (google_apis, not google_apis_playstore); leaves adbd as it found it.
set -uo pipefail

size=${1:-512m}
prop() { adb shell getprop "$1" | tr -d '\r'; }

told=$(prop dalvik.vm.heapsize)
if [ -n "$told" ]; then
  echo "the emulator's heap: $told, as the image was told"
  exit 0
fi

was=$(adb shell id -u | tr -d '\r')
adb root > /dev/null
adb wait-for-device
adb shell "setprop dalvik.vm.heapsize $size; setprop sys.boot_completed 0; stop; sleep 2; start"
timeout 300 adb shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 1; done' ||
  { echo "the emulator's Android did not come back with a heap of $size" >&2; exit 1; }
if [ "$was" != 0 ]; then
  adb unroot > /dev/null
  sleep 5
  adb wait-for-device
fi
echo "the emulator's heap: $(prop dalvik.vm.heapsize), the image was not told one"
