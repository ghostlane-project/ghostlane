"""Sizes of a built iOS app, for the iOS benchmark.

  sizes.py <label> <Name.app> <out.json> [<dir to search for xcframeworks>...]

Bytes (the sum of the files' sizes, not disk blocks) of: the whole .app, the
PlugIns/*.appex directories, each extension's main executable, the app's main
executable, every embedded framework (its directory and its executable) and,
from each directory named, the device slice of every *.xcframework that the
build left there: the core library as it is before linking. Also the size of
a zip of the .app in a Payload folder, made as the release makes its IPA
(zip -qry), an approximation of the download.
"""

import json
import os
import plistlib
import subprocess
import sys
import tempfile


def tree_bytes(path):
    if os.path.isfile(path):
        return os.path.getsize(path)
    total = 0
    for root, dirs, files in os.walk(path):
        for name in files + [d for d in dirs if os.path.islink(os.path.join(root, d))]:
            p = os.path.join(root, name)
            if os.path.islink(p):
                continue
            total += os.path.getsize(p)
    return total


def executable(bundle):
    with open(os.path.join(bundle, "Info.plist"), "rb") as f:
        info = plistlib.load(f)
    return os.path.join(bundle, info["CFBundleExecutable"]), info


def xcframework_slices(directory):
    found = []
    for root, dirs, _ in os.walk(directory):
        for d in list(dirs):
            if not d.endswith(".xcframework"):
                continue
            dirs.remove(d)
            xc = os.path.join(root, d)
            for slice_name in sorted(os.listdir(xc)):
                if not slice_name.startswith("ios-arm64") or "simulator" in slice_name:
                    continue
                s = os.path.join(xc, slice_name)
                for item in sorted(os.listdir(s)):
                    p = os.path.join(s, item)
                    if item.endswith(".framework"):
                        base = item[: -len(".framework")]
                        binary = os.path.join(p, base)
                        found.append({"xcframework": d, "slice": slice_name, "kind": "framework",
                                      "path": os.path.relpath(p, directory), "binary_bytes": os.path.getsize(binary) if os.path.isfile(binary) else None,
                                      "bytes": tree_bytes(p)})
                    elif item.endswith((".a", ".dylib")):
                        found.append({"xcframework": d, "slice": slice_name, "kind": "library",
                                      "path": os.path.relpath(p, directory), "binary_bytes": os.path.getsize(p), "bytes": os.path.getsize(p)})
    return found


def main(args):
    if len(args) < 3:
        raise SystemExit(__doc__)
    label, app, out = args[0], args[1], args[2]
    result = {"label": label, "app": os.path.basename(app), "app_bytes": tree_bytes(app)}
    exe, info = executable(app)
    result["app_executable_bytes"] = os.path.getsize(exe)
    result["version"] = info.get("CFBundleShortVersionString")
    result["build"] = info.get("CFBundleVersion")
    plugins = os.path.join(app, "PlugIns")
    result["appex"] = []
    if os.path.isdir(plugins):
        for name in sorted(os.listdir(plugins)):
            if name.endswith(".appex"):
                path = os.path.join(plugins, name)
                e, _ = executable(path)
                result["appex"].append({"name": name, "bytes": tree_bytes(path), "executable_bytes": os.path.getsize(e)})
    result["plugins_bytes"] = tree_bytes(plugins) if os.path.isdir(plugins) else 0
    frameworks = os.path.join(app, "Frameworks")
    result["frameworks"] = []
    if os.path.isdir(frameworks):
        for name in sorted(os.listdir(frameworks)):
            path = os.path.join(frameworks, name)
            entry = {"name": name, "bytes": tree_bytes(path)}
            if name.endswith(".framework"):
                try:
                    e, _ = executable(path)
                    entry["executable_bytes"] = os.path.getsize(e)
                except (OSError, KeyError):
                    pass
            result["frameworks"].append(entry)
    result["libraries_before_linking"] = []
    for directory in args[3:]:
        result["libraries_before_linking"] += xcframework_slices(directory)
    with tempfile.TemporaryDirectory() as tmp:
        os.makedirs(os.path.join(tmp, "Payload"))
        subprocess.run(["ditto", app, os.path.join(tmp, "Payload", os.path.basename(app))], check=True)
        archive = os.path.join(tmp, "app.zip")
        subprocess.run(["/usr/bin/zip", "-qry", archive, "Payload"], cwd=tmp, check=True)
        result["zip_bytes"] = os.path.getsize(archive)
    with open(out, "w", encoding="utf-8") as f:
        json.dump(result, f, indent=1)
    print(json.dumps({k: v for k, v in result.items() if not isinstance(v, list)}))
    for e in result["appex"]:
        print("  appex", e)
    for e in result["frameworks"]:
        print("  framework", e)
    for e in result["libraries_before_linking"]:
        print("  library", e)


if __name__ == "__main__":
    main(sys.argv[1:])
