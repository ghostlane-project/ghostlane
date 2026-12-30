#!/usr/bin/env python3
"""lab.json for a subscription on ProofKit's working network, for LivePanelsTest and judge.py.

  LIST=<address> proofkit.py <lab.json>

ProofKit is a service, so there is no image to start: the list is a test
subscription's, with a traffic limit, an end date and room for one device, and
that device is DEVICE. What the app has to read is what the answer's own headers
say. The address, the servers and their names are the subscription: none of
them is printed, and nothing of this job is kept.
"""
import base64
import json
import os
import re
import sys
import urllib.request

DEVICE = "ghostlane-release-check"


def words(value):
    """A header's text: plain, or base64 behind `base64:`."""
    return base64.b64decode(value[7:]).decode() if value.startswith("base64:") else value


def main():
    address = os.environ["LIST"].strip()
    # The whole address is masked as a secret already; its key alone is not.
    for part in re.split(r"[/?&=]+", address):
        if len(part) > 12:
            print(f"::add-mask::{part}")
    request = urllib.request.Request(address, headers={
        "User-Agent": "Ghostlane/1.0.0 (olcbox)", "x-hwid": DEVICE, "x-device-os": "Linux", "x-ver-os": "24.04", "x-device-model": "check"})
    try:
        with urllib.request.urlopen(request, timeout=30) as r:
            headers = r.headers
    except OSError as e:
        sys.exit(f"the test subscription did not answer: {getattr(e, 'code', type(e).__name__)}")
    told = dict(re.findall(r"(\w+)=(\d+)", headers["subscription-userinfo"]))
    expect = {"total": int(told["total"]), "expires": int(told["expire"])}
    for key, header in (("name", "profile-title"), ("support", "support-url"), ("page", "profile-web-page-url"), ("announce", "announce")):
        if headers[header]:
            expect[key] = words(headers[header])
    expect["interval"] = int(headers["profile-update-interval"])
    entry = {"panel": "proofkit", "title": "ProofKit", "version": "the working network", "quiet": True, "dial": r"\bDirect\b", "lists": [
        {"id": "customer", "add": address, "device": DEVICE, "expect": expect},
        {"id": "second device", "add": address, "device": DEVICE + "-2", "expect": {"refused": "LimitReached"}},
    ]}
    with open(sys.argv[1], "w") as f:
        json.dump({"panels": [entry]}, f)
    print("the test subscription answers, and says:", ", ".join(sorted(expect)))


if __name__ == "__main__":
    main()
