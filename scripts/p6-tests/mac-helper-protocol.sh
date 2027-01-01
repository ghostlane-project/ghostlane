#!/usr/bin/env bash
# The checks that run on a Mac wait for the protocol the tunnel helper speaks.
#
# The helper says its number in every answer, and scripts/mac-checks/ and
# scripts/macos-helper-check/ hold the whole answer. A raised number that one of
# them does not know is found on a Mac an hour later; here it is found at once.
#
#   scripts/p6-tests/mac-helper-protocol.sh [root]     root defaults to the repository
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
speaks="$(sed -n 's/^ *static let protocolVersion = \([0-9][0-9]*\)$/\1/p' "$root/desktopApp/tunneldaemon/Daemon.swift")"
[ -n "$speaks" ] || { echo "FAIL the helper's protocolVersion could not be read"; exit 1; }
# An answer of the helper has `hold=` before the number; the engine's own version answers have not.
answer='(hold=(True|False) protocol=|\\"protocol\\":)'
waited="$(grep -rnE "$answer[0-9]+" "$root/scripts/mac-checks" "$root/scripts/macos-helper-check")"
other="$(grep -vE "$answer$speaks([^0-9]|\$)" <<< "$waited" || true)"
if [ -n "$other" ]; then
  echo "FAIL the helper speaks protocol $speaks, and these wait for another:"
  sed "s#^$root/##; s/^\([^:]*:[0-9]*\):.*protocol\(=\|\\\\\":\)\([0-9]*\).*/\1 waits for \3/" <<< "$other"
  exit 1
fi
echo "mac-helper-protocol: ok, $(wc -l <<< "$waited" | tr -d ' ') answers wait for protocol $speaks"
