#!/usr/bin/env python3
"""A check for a real Linux desktop: reads Ghostlane's tray item over the session
bus with gdbus, then clicks it (Activate). Run with the app running:

    python3 -I tray-probe.py          # read and activate
    python3 -I tray-probe.py --read   # read only
"""
import re
import subprocess
import sys

WATCHER = "org.kde.StatusNotifierWatcher"
ITEM = "org.kde.StatusNotifierItem"


def call(dest, path, method, *args):
    run = subprocess.run(
        ["gdbus", "call", "--session", "--timeout", "5", "--dest", dest,
         "--object-path", path, "--method", method, *args],
        capture_output=True, text=True)
    return run.returncode, (run.stdout or run.stderr).strip()


def get(dest, path, interface, name):
    return call(dest, path, "org.freedesktop.DBus.Properties.Get", interface, name)


def main():
    for name in ("IsStatusNotifierHostRegistered", "RegisteredStatusNotifierItems"):
        code, out = get(WATCHER, "/StatusNotifierWatcher", WATCHER, name)
        print(f"{name}: {out}")
        if code:
            sys.exit("no watcher: this desktop shows no tray of this kind")
    found = None
    for entry in re.findall(r"'([^']+)'", out):
        dest, slash, path = entry.partition("/")
        path = slash + path if slash else "/StatusNotifierItem"
        if "'ghostlane'" in get(dest, path, ITEM, "Id")[1]:
            found = dest, path
    if not found:
        sys.exit("Ghostlane has no item in the watcher")
    dest, path = found
    print(f"item: {dest}{path}")
    for name in ("Category", "Title", "Status", "ItemIsMenu", "Menu", "ToolTip"):
        print(f"{name}: {get(dest, path, ITEM, name)[1]}")
    pixmaps = get(dest, path, ITEM, "IconPixmap")[1]
    print("icon sizes:", re.findall(r"\((\d+), (\d+), \[", pixmaps))
    print("menu:", call(dest, "/MenuBar", "com.canonical.dbusmenu.GetLayout",
                        "0", "int32 -1", "@as []")[1])
    if "--read" not in sys.argv:
        print("Activate:", call(dest, path, ITEM + ".Activate", "0", "0")[1])
        print("The window should be open now.")


if __name__ == "__main__":
    main()
