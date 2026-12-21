#!/usr/bin/env python3
"""stock.py fetch <dir>: downloads the pinned engine releases in stock.env, checks each download against the checksum the
project publishes (a .dgst file next to the asset) or, where there is none, against the sha256 digest GitHub shows for the
release asset, unpacks the engine binary to <dir>/<name>/engine and writes <dir>/stock-info.json."""
import gzip
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tarfile
import urllib.request
import zipfile

NAMES = (("singbox", "SINGBOX"), ("xraycore", "XRAYCORE"), ("mihomo", "MIHOMO"))


def get(url, token=""):
    req = urllib.request.Request(url, headers={"User-Agent": "bench", "Accept": "application/octet-stream, application/vnd.github+json"})
    if token and "api.github.com" in url:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=300) as r:
        return r.read()


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    out = sys.argv[2]
    env = dict(l.strip().split("=", 1) for l in open(os.path.join(here, "stock.env")) if "=" in l and not l.startswith("#"))
    token = os.environ.get("GH_TOKEN", "")
    info = {}
    for name, key in NAMES:
        repo, tag, asset = env[key + "_REPO"], env[key + "_TAG"], env[key + "_ASSET"]
        d = os.path.join(out, name)
        shutil.rmtree(d, ignore_errors=True)
        os.makedirs(d)
        blob = get("https://github.com/%s/releases/download/%s/%s" % (repo, tag, asset))
        sha = hashlib.sha256(blob).hexdigest()
        rel = json.loads(get("https://api.github.com/repos/%s/releases/tags/%s" % (repo, tag), token))
        digest = next((a.get("digest") for a in rel["assets"] if a["name"] == asset), None)
        checked = []
        dg = next((a for a in rel["assets"] if a["name"] == asset + ".dgst"), None)
        if dg:
            txt = get(dg["browser_download_url"]).decode("utf-8", "replace")
            pub = [w.strip().lower() for l in txt.splitlines() if l.lower().startswith(("sha2-256", "sha256")) for w in l.split("=", 1)[1:]]
            if not pub or pub[0] != sha:
                raise SystemExit("%s: the published checksum (%s) does not match the download (%s)" % (name, pub, sha))
            checked.append("the project's published .dgst file")
        if digest:
            if digest.split(":", 1)[-1].lower() != sha:
                raise SystemExit("%s: the release's sha256 digest %s does not match the download %s" % (name, digest, sha))
            checked.append("the sha256 digest of the GitHub release asset")
        if not checked:
            raise SystemExit("%s: no published checksum or digest to check against" % name)
        p = os.path.join(d, "download")
        open(p, "wb").write(blob)
        eng = os.path.join(d, "engine")
        if asset.endswith(".tar.gz"):
            with tarfile.open(p) as t:
                m = next(m for m in t.getmembers() if m.isfile() and os.path.basename(m.name) == "sing-box")
                open(eng, "wb").write(t.extractfile(m).read())
        elif asset.endswith(".zip"):
            with zipfile.ZipFile(p) as z:
                open(eng, "wb").write(z.read("xray"))
        else:
            open(eng, "wb").write(gzip.decompress(blob))
        os.chmod(eng, 0o755)
        info[name] = {"version": tag, "asset": asset, "repo": repo, "download_bytes": len(blob), "sha256": sha, "checked_against": "; ".join(checked),
                      "unpacked_bytes": os.path.getsize(eng)}
        os.remove(p)
        print("%s: %s downloaded and checked" % (name, tag))
    json.dump(info, open(os.path.join(out, "stock-info.json"), "w"), indent=1)


if __name__ == "__main__":
    main()
