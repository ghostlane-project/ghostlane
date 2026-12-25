#!/usr/bin/env python3
"""sizes.py <old-tag> <new-tag> <out.json>

Every release asset that exists in both releases (names with the version
normalised), with bytes and the change in percent, from the releases API.
"""
import json
import os
import sys
import urllib.request

REPO = "ghostlane-project/ghostlane"


def release(tag):
    req = urllib.request.Request("https://api.github.com/repos/%s/releases/tags/%s" % (REPO, tag),
                                headers={"Accept": "application/vnd.github+json"})
    tok = os.environ.get("GH_TOKEN")
    if tok:
        req.add_header("Authorization", "Bearer " + tok)
    return json.load(urllib.request.urlopen(req, timeout=60))


def assets(tag):
    ver = tag.lstrip("v")
    return {a["name"].replace(ver, "VERSION"): a["size"] for a in release(tag)["assets"]}


def main():
    old_tag, new_tag, out = sys.argv[1:4]
    old, new = assets(old_tag), assets(new_tag)
    rows = []
    for name in sorted(set(old) & set(new)):
        if old[name] == 0:
            continue
        rows.append({"asset": name, "old_bytes": old[name], "new_bytes": new[name],
                     "change_pct": round((new[name] - old[name]) * 100.0 / old[name], 1)})
    only_old = sorted(set(old) - set(new))
    only_new = sorted(set(new) - set(old))
    with open(out, "w") as f:
        json.dump({"old_tag": old_tag, "new_tag": new_tag, "rows": rows,
                   "only_in_old": only_old, "only_in_new": only_new}, f, indent=1)
    print("%d assets in both releases, %d only in %s, %d only in %s" % (len(rows), len(only_old), old_tag, len(only_new), new_tag))


main()
