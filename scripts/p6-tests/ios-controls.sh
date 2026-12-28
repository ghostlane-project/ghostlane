#!/usr/bin/env bash
# The VPN switch in the iPhone's Control Centre (iosApp/Controls):
#   - project.pbxproj reads as a property list and every id it names is in it;
#     Controls is a target of its own for iOS 18, embedded in the app beside
#     PacketTunnel, linking none of the app's or the core's libraries; the app
#     itself stays at iOS 15;
#   - its entitlement is the packet tunnel one and nothing else;
#   - its texts are in the app's four languages, the same keys in each;
#   - what the app and the extension must agree on is the same in both;
#   - release.yml registers and signs the third bundle, and PR Checks build it;
#   - set-ios-version.sh stamps all three targets.
#
#   scripts/p6-tests/ios-controls.sh [root]     root defaults to the repository
# Needs bash and python3.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"

python3 -I - "$root" <<'PY'
import os, plistlib, re, shutil, subprocess, sys, tempfile

root = sys.argv[1]
bad = []


def read(rel):
    with open(os.path.join(root, rel), encoding="utf-8") as f:
        return f.read()


def check(ok, what):
    if not ok:
        bad.append(what)


def openstep(text):
    """The old property list format of a pbxproj, as plutil reads it."""
    token = re.compile(r'(\s+|//[^\n]*|/\*.*?\*/)|("(?:\\.|[^"\\])*"|[{}()=;,]|[^\s{}()=;,"]+)', re.S)
    tokens, at = [], 0
    while at < len(text):
        m = token.match(text, at)
        if not m:
            raise ValueError(f"unreadable at {at}: {text[at:at + 40]!r}")
        at = m.end()
        if m.group(2):
            tokens.append(m.group(2))
    tokens.reverse()

    def expect(want):
        got = tokens.pop()
        if got != want:
            raise ValueError(f"expected {want}, got {got} ({len(tokens)} tokens left)")

    def value():
        t = tokens.pop()
        if t == "{":
            d = {}
            while tokens[-1] != "}":
                key = value()
                expect("=")
                if key in d:
                    raise ValueError(f"{key} twice")
                d[key] = value()
                expect(";")
            tokens.pop()
            return d
        if t == "(":
            a = []
            while tokens[-1] != ")":
                a.append(value())
                if tokens[-1] != ")":
                    expect(",")
            tokens.pop()
            return a
        if t in ("}", ")", "=", ";", ","):
            raise ValueError(f"unexpected {t}")
        return t[1:-1] if t.startswith('"') else t

    result = value()
    if tokens:
        raise ValueError("text after the closing brace")
    return result


project = openstep(read("iosApp/iosApp.xcodeproj/project.pbxproj"))
objects = project["objects"]


def ids(node):
    if isinstance(node, dict):
        for v in node.values():
            yield from ids(v)
    elif isinstance(node, list):
        for v in node:
            yield from ids(v)
    elif re.fullmatch(r"[0-9A-F]{24}", node):
        yield node


dangling = sorted(set(i for i in ids(project) if i not in objects))
check(not dangling, f"ids named and not defined: {dangling}")
targets = {o["name"]: (i, o) for i, o in objects.items() if o.get("isa") == "PBXNativeTarget"}
if "Controls" not in targets:
    print("FAIL there is no Controls target")
    sys.exit(1)
tid, controls = targets["Controls"]
_, app = targets["iosApp"]
root_object = objects[project["rootObject"]]
check(tid in root_object["targets"], "Controls is not among the project's targets")
check(controls["productType"] == "com.apple.product-type.app-extension", "Controls is not an app extension")
check(tid in [objects[d]["target"] for d in app["dependencies"]], "the app does not depend on Controls")
embedded = [
    objects[objects[f]["fileRef"]]["path"]
    for p in app["buildPhases"]
    if objects[p]["isa"] == "PBXCopyFilesBuildPhase" and objects[p]["dstSubfolderSpec"] == "13"
    for f in objects[p]["files"]
]
check(sorted(embedded) == ["Controls.appex", "PacketTunnel.appex"], f"embedded extensions: {embedded}")
groups = [objects[g] for g in controls.get("fileSystemSynchronizedGroups", [])]
check([g["path"] for g in groups] == ["Controls"], "Controls does not take its files from iosApp/Controls")
left_out = [n for g in groups for e in g.get("exceptions", []) for n in objects[e]["membershipExceptions"]]
check(left_out == ["Info.plist"], "the Info.plist of Controls is not left out of its files")


def settings(target):
    configs = objects[target["buildConfigurationList"]]["buildConfigurations"]
    return {objects[c]["name"]: objects[c]["buildSettings"] for c in configs}


app_settings, mine = settings(app), settings(controls)
check(sorted(mine) == ["Debug", "Release"], f"configurations of Controls: {sorted(mine)}")
for name, s in mine.items():
    for key, want in {
        "PRODUCT_BUNDLE_IDENTIFIER": "org.proofkit.app.Controls",
        "IPHONEOS_DEPLOYMENT_TARGET": "18.0",
        "CODE_SIGN_ENTITLEMENTS": "Controls/Controls.entitlements",
        "INFOPLIST_FILE": "Controls/Info.plist",
        "SKIP_INSTALL": "YES",
        "CURRENT_PROJECT_VERSION": app_settings[name]["CURRENT_PROJECT_VERSION"],
        "MARKETING_VERSION": app_settings[name]["MARKETING_VERSION"],
    }.items():
        check(s.get(key) == want, f"Controls {name}: {key} is {s.get(key)!r}, expected {want!r}")
    linked = [k for k in s if re.match(r"(OTHER_LDFLAGS|LIBRARY_SEARCH|FRAMEWORK_SEARCH|SWIFT_INCLUDE)", k)]
    check(not linked, f"Controls {name} links or searches for something: {linked}")
    check("IPHONEOS_DEPLOYMENT_TARGET" not in app_settings[name], "the app target overrides the project's iOS 15")
for c in objects[root_object["buildConfigurationList"]]["buildConfigurations"]:
    check(objects[c]["buildSettings"]["IPHONEOS_DEPLOYMENT_TARGET"] == "15.0", "the project is no longer iOS 15")
check(not [p for p in controls["buildPhases"] if objects[p]["isa"] == "PBXShellScriptBuildPhase"],
      "Controls has a script phase")


def plist(rel):
    with open(os.path.join(root, rel), "rb") as f:
        return plistlib.load(f)


check(plist("iosApp/Controls/Info.plist")["NSExtension"]
      == {"NSExtensionPointIdentifier": "com.apple.widgetkit-extension"}, "Controls is not a WidgetKit extension")
check(plist("iosApp/Controls/Controls.entitlements")
      == {"com.apple.developer.networking.networkextension": ["packet-tunnel-provider"]},
      "the entitlements of Controls are not the packet tunnel one alone")

entry = re.compile(r'^"((?:\\.|[^"\\])*)" = "((?:\\.|[^"\\])*)";$')
tables = {}
for lang in ("en", "ru", "fa", "zh-Hans"):
    text = re.sub(r"/\*.*?\*/", "", read(f"iosApp/Controls/{lang}.lproj/Localizable.strings"), flags=re.S)
    lines = [l.strip() for l in text.splitlines() if l.strip()]
    check(all(entry.match(l) for l in lines), f'{lang}: a line that is not "key" = "value";')
    tables[lang] = dict(entry.match(l).groups() for l in lines if entry.match(l))
for lang, table in tables.items():
    check(sorted(table) == sorted(tables["en"]), f"{lang}: its keys are not the English ones")
    check(all(table.values()), f"{lang}: an empty text")

folder = os.path.join(root, "iosApp/Controls")
swift = "".join(read(f"iosApp/Controls/{n}") for n in sorted(os.listdir(folder)) if n.endswith(".swift"))
app_swift = read("iosApp/iosApp/OlcboxIosApp.swift")
for key in tables["en"]:
    check(f'"{key}"' in swift, f"the text {key!r} is translated and never said")
for key in ("On", "Off", "Connecting", "Turns the VPN on and off.", "Open Ghostlane and connect once first."):
    check(key in tables["en"], f"the text {key!r} has no translation")
imports = set(re.findall(r"^import (\w+)", swift, re.M))
check(imports <= {"AppIntents", "NetworkExtension", "SwiftUI", "WidgetKit"}, f"Controls imports {sorted(imports)}")
check(len(swift.splitlines()) <= 250, f"Controls is {len(swift.splitlines())} lines of Swift, more than 250")
for what, value in (("the control's kind", "org.proofkit.app.control.vpn"),
                    ("the tunnel's bundle id", "org.proofkit.app.PacketTunnel"),
                    ("the mark of a stop made by the control", "stoppedByControl")):
    check(f'"{value}"' in swift and f'"{value}"' in app_swift,
          f"{what} ({value}) is not the same in the app and Controls")

release = read(".github/workflows/release.yml")
for line in ('--register "org.proofkit.app.Controls=ProofKit Controls"',
             '--capability "org.proofkit.app.Controls=NETWORK_EXTENSIONS"',
             '--profile "ProofKit Controls App Store=org.proofkit.app.Controls"',
             '"PROFILE_Controls=ProofKit Controls App Store"',
             "<key>org.proofkit.app.Controls</key>"):
    check(line in release, f"release.yml does not say {line}")
checks = read(".github/workflows/pr-checks.yml")
check("-target Controls" in checks, "PR Checks do not build Controls")
check("(PacketTunnel|Controls|Tests)" in checks, "a change to Controls alone does not build it")

with tempfile.TemporaryDirectory() as copy:
    for rel in ("scripts/set-ios-version.sh", "iosApp/iosApp.xcodeproj/project.pbxproj"):
        os.makedirs(os.path.dirname(os.path.join(copy, rel)), exist_ok=True)
        shutil.copy(os.path.join(root, rel), os.path.join(copy, rel))
    done = subprocess.run(["bash", os.path.join(copy, "scripts/set-ios-version.sh"), "1.0.9999"],
                          capture_output=True, text=True)
    check(done.returncode == 0, f"set-ios-version.sh fails: {done.stderr.strip()}")

for b in bad:
    print("FAIL " + b)
if not bad:
    print("ok   the Control Centre switch: target, entitlement, texts, shared names, release and checks")
sys.exit(1 if bad else 0)
PY
