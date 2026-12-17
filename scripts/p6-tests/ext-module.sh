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
#   - the desktop apps and the CLI run the module's program, `ghostlane-ext`, with
#     the same words (run/check-config, --session, --state-dir), refuse an absent
#     one with the same sentence, and the release workflow fetches it only in a
#     signed run (shape of the pin, the checks of packages and jars).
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

python3 -I - "$root" <<'PY' || fail=1
import re, sys
root = sys.argv[1]
bad = []
def read(rel):
    return open(f"{root}/{rel}", encoding="utf-8").read()

host = "sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/engine/host"
ext = read(f"{host}/HostExternal.kt")
for word in ('"ghostlane-ext"', '"check-config"', '"--state-dir"', '"--session"', 'ExternalLine.STATE_DIRECTORY'):
    if word not in ext:
        bad.append(f"HostExternal.kt does not say {word}")
room = read(f"{host}/HostRoom.kt")
if "OlcSession.unknownRefusal" not in room:
    bad.append("the desktop room does not refuse a missing module with OlcSession.unknownRefusal")

mgr = read("sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt")
if "it.withModuleLogin()" not in mgr:
    bad.append("the desktop manager does not give a line of the module a login on its port")
if "needs a login" not in room:
    bad.append("the desktop room does not refuse a module line with no login")

if "HostExternal.proxyRefusal(" not in mgr or "HostExternal.rulesApply(" not in mgr:
    bad.append("the desktop manager does not refuse the module's line in system proxy mode or set its rules aside")
android_src = read("sharedUI/src/androidMain/kotlin/org/olcbox/app/vpn/service/engine/RustEngineSession.kt")
if "EXTERNAL_PROXY_REFUSAL = ExternalModule.PROXY_REFUSAL" not in android_src:
    bad.append("Android's proxy refusal is not the shared constant")
if 'PROXY_REFUSAL = "this line runs in VPN mode only: use VPN mode"' not in read("sharedUI/src/commonMain/kotlin/org/olcbox/app/vpn/olc/ExternalModule.kt"):
    bad.append("the shared proxy refusal is not the sentence")

# the CLI runs the same program with the same words
cli = read("cli/src/engine.rs")
for word in ('"ghostlane-ext"', '"check-config"', '"--state-dir"', "ext-module"):
    if word not in cli:
        bad.append(f"cli/src/engine.rs does not say {word}")
if "ExternalLine.STATE_DIRECTORY" in ext:
    kt = re.search(r'STATE_DIRECTORY = "([^"]+)"', read("sharedUI/src/commonMain/kotlin/org/olcbox/app/vpn/olc/ExternalLine.kt"))
    rs = re.search(r'MODULE_STATE_DIR: &str = "([^"]+)"', cli)
    if not kt or not rs or kt.group(1) != rs.group(1):
        bad.append("the state directory's name is not the same in the app and the CLI")

# the release workflow fetches only in a signed run, per target, and checks the packages
wf = read(".github/workflows/release.yml")
if wf.count("scripts/ext-module.sh fetch --platform desktop") < 4:
    bad.append("release.yml: the windows, macos, linux, cli and router jobs do not all fetch the desktop program")
gate = "EXT_MODULE_DEPLOY_KEY: ${{ needs.plan.outputs.signed == 'true' && secrets.EXT_MODULE_DEPLOY_KEY || '' }}"
fetches = len(re.findall(r"--platform desktop", wf))
if wf.count(gate) < fetches:
    bad.append("release.yml: a desktop fetch is not gated on a signed run")
if wf.count("ext-module.sh check-files") < 2 or wf.count("ext-module.sh check-jars") < 2:
    bad.append("release.yml: the packages and jars are not checked for the program")

# the pin: a reference and one hash per target, all empty or all set
pin = read("scripts/ext-module-pin.sh")
ref = re.findall(r'^EXT_MODULE_DESKTOP_REF="?([^"\n]*)"?$', pin, re.M)
hashes = re.findall(r'^EXT_MODULE_DESKTOP_SHA256_([A-Z0-9_]+)="?([0-9a-f]*)"?$', pin, re.M)
want = {"X86_64_PC_WINDOWS_MSVC", "AARCH64_APPLE_DARWIN", "X86_64_APPLE_DARWIN", "X86_64_UNKNOWN_LINUX_MUSL", "AARCH64_UNKNOWN_LINUX_MUSL", "ARMV7_UNKNOWN_LINUX_MUSLEABIHF", "MIPSEL_UNKNOWN_LINUX_MUSL"}
if len(ref) != 1 or {h[0] for h in hashes} != want:
    bad.append("the pin has no desktop reference and one hash per target")
elif any(h[1] and not re.fullmatch(r"[0-9a-f]{64}", h[1]) for h in hashes):
    bad.append("a desktop hash in the pin is not 64 hex digits")

# an absent module changes nothing: the resource lists record it as optional only
for os_ in ("linux", "macos", "windows"):
    lines = [l for l in read(f"desktopApp/gradle/native-{os_}.resources.txt").splitlines() if "ghostlane-ext" in l]
    if not lines or any(" optional " not in l for l in lines):
        bad.append(f"native-{os_}.resources.txt does not record ghostlane-ext as optional")

for b in bad:
    print("FAIL " + b)
if not bad:
    print("ok   the desktop and CLI slot: one program, the same words, a signed-run fetch per target, optional in the lists, the pin's shape")
sys.exit(1 if bad else 0)
PY

exit "$fail"
