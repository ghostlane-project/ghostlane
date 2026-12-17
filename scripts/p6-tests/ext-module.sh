#!/usr/bin/env bash
# The external module slot (iosApp/PacketTunnel/ExtModule.swift, ExtEngine.swift):
#   - the test double module (iosApp/Tests/ExtModule/ext-double.c) keeps the slot
#     (glext.h): built with its own check (ext-double-check.c) by the C compiler
#     and run, a SOCKS5 pass-through on loopback included;
#   - it accepts the made-up provider `example` and nothing else;
#   - the loader looks up every function of glext.h but the protect callback,
#     and the app's probe (OlcboxIosApp.swift) names the same framework and the
#     same version of the slot;
#   - the Android loader (ExtModuleEngine.kt) declares every function of glext.h,
#     the protect callback included, loads the library `glext` (libglext.so),
#     speaks the same version of the slot, and the protect answer, the events,
#     the timeouts and the optional `dns` of the start config are the contract's;
#   - the extension's refusal of a line no module takes is the shared Kotlin's
#     sentence for a provider the app does not carry, word for word.
# The Swift half, the loader against the double, is scripts/test-ios-ext-module.sh
# (the iPhone tunnel extension job of pr-checks.yml).
#
#   scripts/p6-tests/ext-module.sh [root]     root defaults to the repository
# Needs bash, python3 and a C compiler (cc, or CC=...).
#
# ai-generated: the whole file.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fail=0
bad() { echo "FAIL $*"; fail=1; }

dir="$root/iosApp/Tests/ExtModule"
cc="${CC:-cc}"
if $cc -Wall -Wextra -Werror -O2 -U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=2 -pthread -o "$tmp/check" "$dir/ext-double.c" "$dir/ext-double-check.c"; then
  if out="$(timeout 120 "$tmp/check" 2>&1)"; then
    echo "ok   the double keeps the slot ($(grep -c '^ok' <<< "$out") checks)"
  else
    echo "$out" | sed 's/^/       /'
    bad "the double's own check"
  fi
else
  bad "the double does not build"
fi

python3 -I - "$root" <<'PY' || fail=1
import re, sys
root = sys.argv[1]
bad = []
def read(rel):
    return open(f"{root}/{rel}", encoding="utf-8").read()

header = read("iosApp/Tests/ExtModule/glext.h")
declared = set(re.findall(r"\b(glext_[a-z_]+)\s*\(", header))
loader = read("iosApp/PacketTunnel/ExtModule.swift")
m = re.search(r"static let symbols = \[(.*?)\]", loader, re.S)
looked_up = set(re.findall(r'"(glext_[a-z_]+)"', m.group(1))) if m else set()
want = declared - {"glext_set_protect"}
if looked_up != want:
    bad.append(f"ExtModule.symbols {sorted(looked_up)} is not glext.h's functions but the protect callback {sorted(want)}")
for name in want:
    if f'find("{name}"' not in loader:
        bad.append(f"ExtModule.swift does not look up {name}")

double = read("iosApp/Tests/ExtModule/ext-double.c")
accepted = re.findall(r'strcasecmp\(provider, "([^"]*)"\)', double)
if accepted != ["example"]:
    bad.append(f"the double accepts {accepted}, not example alone")

app = read("iosApp/iosApp/OlcboxIosApp.swift")
for what, pattern in (("framework", r'frameworkName = "([^"]+)"'), ("slot version", r"abiVersion: UInt32 = (\d+)")):
    a = re.findall(pattern, app)
    b = re.findall(pattern, loader)
    if not a or a != b:
        bad.append(f"the app's probe and the extension's loader name another {what}: {a} {b}")

kotlin = read("sharedUI/src/commonMain/kotlin/org/olcbox/app/vpn/olc/RustCarriers.kt")
k = re.search(r'"(This version of the app does not carry \\")\$carrier(\\" rooms\. Update the app\.)"', kotlin)
s = re.search(r'"(This version of the app does not carry \\")\\\(provider[^)]*\)\.lowercased\(\)\)(\\" rooms\. Update the app\.)"', loader)
if not k or not s or k.groups() != s.groups():
    bad.append("ExtModule.notCarried is not RustCarriers.unknownRefusal's sentence")

android = read("androidApp/src/rustcore/kotlin/org/olcbox/app/rustcore/ExtModuleEngine.kt")
declared_kt = set(re.findall(r"fun (glext_[a-z_]+)\(", android))
if declared_kt != declared:
    bad.append(f"ExtModuleEngine declares {sorted(declared_kt)}, not glext.h's {sorted(declared)}")
if 'LIBRARY = "glext"' not in android:
    bad.append("ExtModuleEngine does not load the library named glext")
av = re.findall(r"ABI_VERSION = (\d+)", android)
iv = re.findall(r"abiVersion: UInt32 = (\d+)", loader)
if not av or av != iv:
    bad.append(f"the Android loader speaks another version of the slot: {av} {iv}")
if "glext_abi_version() == ABI_VERSION" not in android:
    bad.append("ExtModuleEngine does not check the slot's version before it takes the library")
line = read("sharedUI/src/commonMain/kotlin/org/olcbox/app/vpn/olc/ExternalLine.kt")
for what, pattern in (("ready", r"EVENT_READY = (\d+)"), ("refused", r"EVENT_REFUSED = (\d+)"), ("ended", r"EVENT_ENDED = (\d+)")):
    a = re.findall(pattern, line)
    ev = re.search(r"enum Event \{(.*?)\}", loader, re.S)
    b = re.findall(rf"static let {what}: Int32 = (\d+)", ev.group(1) if ev else "")
    if not a or a != b:
        bad.append(f"the {what} event is not the iPhone loader's: {a} {b}")
for what, pattern, swift in (("ready", r"READY_TIMEOUT_MS = ([\d_]+)L", r"readyTimeoutMillis: Int64 = ([\d_]+)"), ("stop", r"STOP_TIMEOUT_MS = ([\d_]+)L", r"stopTimeoutMillis: Int64 = ([\d_]+)")):
    a = re.findall(pattern, line)
    b = re.findall(swift, read("iosApp/PacketTunnel/ExtEngine.swift"))
    if not a or a != b:
        bad.append(f"the {what} timeout is not the iPhone engine's: {a} {b}")
if "protectAnswer(protected: Boolean): Int = if (protected) 0 else 1" not in line:
    bad.append("the protect answer is not 0 to use the socket and 1 to refuse it")
if '"dns"' not in line or "dns" not in header.split("config_json:")[1].split("*/")[0]:
    bad.append("the start config's dns is not in both the header and ExternalLine")

for b in bad:
    print("FAIL " + b)
if not bad:
    print("ok   the loader looks up glext.h's functions, the double accepts example alone, the app and the extension agree, the sentence is the app's, the Android loader keeps the same slot")
sys.exit(1 if bad else 0)
PY

exit "$fail"
