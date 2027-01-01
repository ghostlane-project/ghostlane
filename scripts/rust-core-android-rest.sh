#!/usr/bin/env bash
# rust-core-android-rest.sh <apk dir> <out dir>
#
# What sessions that have ended still cost, on the booted emulator (a leg of K3
# in rust-core-android.yml, after the kill). The app is open on the screen, and
# rust-core-android-session.sh's session is started and stopped four times, a GET
# of the shell through each; then nothing is asked of the app, and it has to do
# nothing:
#   - its process uses no more processor time than it did before the first
#     session: a thread that never rests would show as a whole core;
#   - no session after the first left a thread or a descriptor behind.
#
# The app stays on the screen because Android freezes the process of an app that
# is not, and a frozen process rests whatever its threads were at. It is looked at
# by root on the device, four times for 3 s, and the quietest look counts: the
# runtime's own compiler and collector work now and then, and end. The runtime is
# told to collect twice before each look (SIGUSR1): a file that Java holds and
# nobody uses any more is closed by the collector, which on a resting app may not
# run for minutes, and only one that is still open after it was left behind.
#
# Every step is a RESULT line in <out dir>/results.txt. Non-zero when a session did
# not come up, carried nothing or did not end, or when it left something behind.
# No carrier room, no secret.
set -uo pipefail

apks=${1:?usage: rust-core-android-rest.sh <apk dir> <out dir>}
# shellcheck source=scripts/rust-core-android-session.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/rust-core-android-session.sh"
session_open "$apks" "${2:?usage: rust-core-android-rest.sh <apk dir> <out dir>}" REST

sessions=4
# Of the 300 ticks (1/100 s) one core has in 3 s: 5 % of it.
busy=15

cat > "$out/pk-rest.sh" << 'EOS'
# pk-rest.sh <pid>: what a process does and holds, run as root on the device.
p=$1
used() { set -- $(sed 's/^.*) //' /proc/$p/stat); echo $((${12} + ${13})); }
least=
for look in 1 2 3 4; do
  before=$(used)
  sleep 3
  now=$(($(used) - before))
  if [ -z "$least" ] || [ "$now" -lt "$least" ]; then least=$now; fi
done
echo "ticks $least"
echo "files $(ls /proc/$p/fd | wc -l)"
for f in /proc/$p/fd/*; do echo "file $(readlink $f)"; done
for t in /proc/$p/task/*; do echo "thread $(cat $t/comm)"; done
EOS
adb push "$out/pk-rest.sh" /data/local/tmp/pk-rest.sh > /dev/null 2>&1 || fail "no script on the device"

# look <name>: the app's process as it is now, into <name>.txt.
look() {
  local pid
  pid=$(app_pid)
  [ -n "$pid" ] || fail "$1: no process for $pkg"
  for _ in 1 2; do dev su 0 kill -10 "$pid" > /dev/null; sleep 2; done
  dev su 0 sh /data/local/tmp/pk-rest.sh "$pid" > "$out/$1.txt"
  grep -q '^ticks [0-9]' "$out/$1.txt" || fail "$1: the process $pid could not be looked at: $(head -c 300 "$out/$1.txt")"
  echo "$pid" > "$out/$1.pid"
  say "$1: process $pid used $(ticks_of "$1") hundredths of a second in 3 s, $(grep -c '^thread ' "$out/$1.txt") threads, $(files_of "$1") files"
}
ticks_of() { sed -n 's/^ticks //p' "$out/$1.txt"; }
files_of() { sed -n 's/^files //p' "$out/$1.txt"; }

dev am start -W -n "$pkg/org.olcbox.app.AppActivity" > "$out/activity.txt"
grep -q '^Status: ok' "$out/activity.txt" || fail "the app did not open: $(tr '\n' ' ' < "$out/activity.txt")"
sleep 15
look before

for session in $(seq 1 "$sessions"); do
  session_start
  shell_fetch "session-$session" || fail "session $session carried nothing"
  session_stop
  [ "$session" -eq 1 ] && look first
done
look last

[ "$(cat "$out/first.pid")" = "$(cat "$out/last.pid")" ] || fail "the app's process was not the same through the sessions"
spent=$(($(ticks_of last) - $(ticks_of before)))
[ "$spent" -lt "$busy" ] ||
  fail "with every session ended the app still works: $(ticks_of last) hundredths of a second in 3 s, $(ticks_of before) before the first session"

# more <kind> <at least>: the threads or files, by name, that there are so many more of
# than after the first session; without the pools that grow and shrink by themselves, and
# up to its size without the one that is filled as it is used: the core asks the app on
# four threads, and one has the app's name for them from its first question on.
more() {
  python3 -I - "$out/first.txt" "$out/last.txt" "$1" "$2" << 'PY'
import collections, re, sys

POOLS = re.compile(r"^(binder:|Binder:|HwBinder:|DefaultDispatch)")
FILLED = {"ghostlane-admis": 4}


def named(path, kind):
    names = [l[len(kind) + 1:].strip() for l in open(path, errors="replace") if l.startswith(kind + " ")]
    return collections.Counter(re.sub(r"[0-9]+", "N", n) for n in names if not POOLS.match(n))


first, last = (named(p, sys.argv[3]) for p in sys.argv[1:3])
for name, size in FILLED.items():
    if name in last:
        first[name] = max(first[name], size)
print(", ".join("%s %d -> %d" % (n, first[n], c) for n, c in sorted(last.items()) if c - first[n] >= int(sys.argv[4])))
PY
}
left=$(more thread $((sessions - 1)))
[ -z "$left" ] || fail "every session left a thread behind: $left"
[ $(($(files_of last) - $(files_of first))) -lt $((sessions - 1)) ] ||
  fail "every session left a file open: $(files_of first), then $(files_of last): $(more file 1)"
say "at rest: ok, $sessions sessions left nothing behind"

finish 0
