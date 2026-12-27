#!/bin/bash
# run.sh <provider> <trial>...: one server and one client of this machine in the room, a trial after another.
# T today's release; B before the change; G the change; R<p> it with a margin of p percent of what the round trip varies by; N it without the window rule
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); provider=$1; shift; n=0
mkdir -p "$here/out"
curl -s -m 5 https://ipinfo.io/json | python3 -I -c 'import json,sys; d=json.load(sys.stdin); print("the machine is in", d.get("region"), d.get("country"))' || true
for x in "$@"; do
  n=$((n + 1)); b=$here/bin/olcrtc; e=(); f=60; c=
  case $x in
    O) s=$b-clock; c=$s; l="frames by the clock" ;;
    S) s=$b-still; c=$s; l="new" ;;
    M) s=$b-still; c=$b-clock; l="still, client as it was" ;;
    T) s=$b-today; c=$s; l="today"; f=0 ;;
    B) s=$b-before; l="before the change" ;;
    G) s=$b-now; l="the change" ;;
    R*) s=$b-now; l="margin of ${x#R} percent"; e=("OLC_LAB_RNG=${x#R}") ;;
    N) s=$b-still; c=$b-today; l="new server, client as today" ;;
    W) s=$b-still; c=$b-half; l="new, client's window 512" ;;
    K) s=$b-still; c=$b-tick; l="new, client's old clock" ;;
    [1-4]) s=$b-still; c=$b-c$x; l="new server, client step $x" ;;
    P) s=$b-still; c=$b-nack; l="new, asks as before" ;;
    X) s=$b-trace; c=$s; l="repaired, both ends" ;;
    Y) s=$b-trace; c=$b-c3; l="repaired, client before" ;;
  esac
  env "${e[@]}" "CLIENT_ENV=OLC_LAB_PHONE=1" KEEP="$here/keep/$n-$x" timeout 120 python3 -I "$here/roomlive.py" "$provider" "$s" "${c:-$s}" - "$l" "$f" 2>&1 | grep -v "^---" | tail -n 1 | cut -c1-420
  for t in srv cli; do
    [ ! -s "$here/keep/$n-$x/$t.wire" ] || gzip -c "$here/keep/$n-$x/$t.wire" > "$here/out/$n-$x-$t.wire.gz"
    for k in trace ear rtcp; do [ ! -s "$here/keep/$n-$x/$t.$k" ] || cp "$here/keep/$n-$x/$t.$k" "$here/out/$n-$x-$t.$k"; done
    # The lanes' own words, which name nobody.
    grep -a "vp8channel: " "$here/keep/$n-$x/$t.log" | grep -aE "answered|acknowledged|answers again|under way" | sed -E 's/(peer|lane) [0-9a-zA-Z:_-]{6,}/\1/g' > "$here/out/$n-$x-$t.lanes" || true
  done
  [ ! -s "$here/keep/$n-$x/marks.txt" ] || cp "$here/keep/$n-$x/marks.txt" "$here/out/$n-$x-marks.txt"
  rm -rf "$here/keep"
done
