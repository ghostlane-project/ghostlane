#!/usr/bin/env python3
"""Fills the version that the App Store gets next: its texts, its iPhone pictures and its build.

    scripts/app-store-listing.py --key-id K --issuer-id I --key-path AuthKey.p8 --version 1.0.569 \
        [--pictures FOLDER] [--fill]

Without --fill nothing is written: it says what the store holds and what would be sent. The texts are what stands
below the line in docs/release-notes/app-store-description.md and app-store-whats-new.md, so that the documents and the
store agree. The pictures are FOLDER's appstore-1320x2868-*-en.png, as tools/store-pictures names them: they take the
place of the ones for that screen, in the order of their names. The build is the newest of that version which Apple has
processed.

What stays a person's, in App Store Connect: the rest of the listing, and the press that submits the version for review.

The key is the release's own (Admin or App Manager). Needs PyJWT and cryptography, as scripts/asc-profiles.py does.
"""
import argparse
import glob
import hashlib
import importlib.util
import os
import re
import sys
import time
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NOTES = os.path.join(ROOT, "docs/release-notes")
LANGUAGE = "en-US"  # the listing's one
# Apple's word for the largest iPhone's screen; the smaller ones are shown the same pictures.
SCREEN, PICTURES, MOST = "APP_IPHONE_67", "appstore-1320x2868-*-en.png", 10
CHANGEABLE = {"PREPARE_FOR_SUBMISSION", "DEVELOPER_REJECTED", "REJECTED", "METADATA_REJECTED", "INVALID_BINARY"}


def below_the_line(name, most=4000):
    """The store's text in a document, whose own words stand above the line."""
    with open(os.path.join(NOTES, name), encoding="utf-8") as document:
        _, line, text = document.read().partition("\n---\n")
    text = text.strip("\n")
    if not line or not text or len(text) > most:
        raise SystemExit("%s: %d characters below the line; the store takes 1 to %d" % (name, len(text), most))
    return text


def resource(kind, its=None, attributes=None, **related):
    """The body of a write: [related] are (type, id) by the name of the relationship."""
    data = {"type": kind}
    if its:
        data["id"] = its
    if attributes:
        data["attributes"] = attributes
    if related:
        data["relationships"] = {name: {"data": {"type": to[0], "id": to[1]}} for name, to in related.items()}
    return {"data": data}


def put(operation, data):
    """One part of a picture, to where the store asked for it."""
    part = data[operation["offset"]:operation["offset"] + operation["length"]]
    request = urllib.request.Request(operation["url"], data=part, method=operation["method"])
    for header in operation["requestHeaders"]:
        request.add_header(header["name"], header["value"])
    with urllib.request.urlopen(request, timeout=120) as answer:
        answer.read()


class Listing:
    def __init__(self, client, fill, say=print, send=put, wait=time.sleep):
        self.client, self.fill, self.say, self.send, self.wait = client, fill, say, send, wait

    def write(self, method, path, body=None):
        return self.client.request(method, path, body).get("data")

    def version(self, bundle, name):
        """The version that can still be changed, called [name]; None where there is none yet and nothing is written."""
        apps = [a for a in self.client.get_all("/apps?filter[bundleId]=%s" % bundle) if a["attributes"]["bundleId"] == bundle]
        if len(apps) != 1:
            raise SystemExit("the key sees %d apps %s" % (len(apps), bundle))
        self.app = apps[0]["id"]
        found = [v for v in self.client.get_all("/apps/%s/appStoreVersions?filter[platform]=IOS" % self.app)
                 if (v["attributes"].get("appVersionState") or v["attributes"].get("appStoreState")) in CHANGEABLE]
        if not found:
            self.say("no version is being prepared: %s is added" % name)
            return self.fill and self.write("POST", "/appStoreVersions", resource(
                "appStoreVersions", None, {"platform": "IOS", "versionString": name}, app=("apps", self.app)))["id"]
        its, was = found[0]["id"], found[0]["attributes"]["versionString"]
        self.say("version %s is being prepared%s" % (was, "" if was == name else ": it becomes %s" % name))
        if self.fill and was != name:
            self.write("PATCH", "/appStoreVersions/%s" % its, resource("appStoreVersions", its, {"versionString": name}))
        return its

    def texts(self, version, texts):
        """Writes [texts] by their names in the store, and returns the language they are in."""
        for its in self.client.get_all("/appStoreVersions/%s/appStoreVersionLocalizations" % version):
            if its["attributes"]["locale"] == LANGUAGE:
                break
        else:
            raise SystemExit("the listing has no %s" % LANGUAGE)
        for name, text in texts.items():
            was = its["attributes"].get(name) or ""
            self.say("%s: %s" % (name, "the same" if was == text else "%d characters in place of %d" % (len(text), len(was))))
        if self.fill:
            kind = "appStoreVersionLocalizations"
            self.write("PATCH", "/%s/%s" % (kind, its["id"]), resource(kind, its["id"], texts))
        return its["id"]

    def pictures(self, language, files):
        sets = self.client.get_all("/appStoreVersionLocalizations/%s/appScreenshotSets" % language)
        its = next((s["id"] for s in sets if s["attributes"]["screenshotDisplayType"] == SCREEN), None)
        old = self.client.get_all("/appScreenshotSets/%s/appScreenshots" % its) if its else []
        self.say("pictures: %d in place of %d" % (len(files), len(old)))
        if not self.fill:
            return
        if its is None:
            its = self.write("POST", "/appScreenshotSets", resource(
                "appScreenshotSets", None, {"screenshotDisplayType": SCREEN},
                appStoreVersionLocalization=("appStoreVersionLocalizations", language)))["id"]
        for picture in old:  # a set holds ten
            self.write("DELETE", "/appScreenshots/%s" % picture["id"])
        made = []
        for path in files:
            with open(path, "rb") as f:
                data = f.read()
            picture = self.write("POST", "/appScreenshots", resource(
                "appScreenshots", None, {"fileName": os.path.basename(path), "fileSize": len(data)},
                appScreenshotSet=("appScreenshotSets", its)))
            for operation in picture["attributes"]["uploadOperations"]:
                self.send(operation, data)
            self.write("PATCH", "/appScreenshots/%s" % picture["id"], resource(
                "appScreenshots", picture["id"], {"uploaded": True, "sourceFileChecksum": hashlib.md5(data).hexdigest()}))
            made.append(picture["id"])
        self.write("PATCH", "/appScreenshotSets/%s/relationships/appScreenshots" % its,
                   {"data": [{"type": "appScreenshots", "id": each} for each in made]})
        self.taken(its, made)

    def taken(self, its, made, tries=60):
        """Waits until the store has read every picture: it refuses one only then."""
        for _ in range(tries):
            states = {p["id"]: p["attributes"]["assetDeliveryState"] for p in self.client.get_all("/appScreenshotSets/%s/appScreenshots" % its)}
            bad = [states[each] for each in made if states.get(each, {}).get("state") == "FAILED"]
            if bad:
                raise SystemExit("the store refuses a picture: %s" % [e.get("description") for each in bad for e in each.get("errors") or []])
            if all(states.get(each, {}).get("state") == "COMPLETE" for each in made):
                return self.say("the store has read all %d pictures" % len(made))
            self.wait(5)
        raise SystemExit("the store has not read the pictures yet; look at them in App Store Connect")

    def build(self, version, name):
        found = [b for b in self.client.get_all(
            "/builds?filter[app]=%s&filter[preReleaseVersion.version]=%s&sort=-uploadedDate" % (self.app, name))
            if b["attributes"]["processingState"] == "VALID" and not b["attributes"].get("expired")]
        if not found:
            return self.say("no build of %s is there yet: run this again once TestFlight has it" % name)
        self.say("build %s" % found[0]["attributes"]["version"])
        if self.fill:
            self.write("PATCH", "/appStoreVersions/%s/relationships/build" % version, {"data": {"type": "builds", "id": found[0]["id"]}})


def main(argv=None, client=None, **how):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--key-id")
    parser.add_argument("--issuer-id")
    parser.add_argument("--key-path", help="the .p8 private key")
    parser.add_argument("--bundle", default="org.proofkit.app")
    parser.add_argument("--version", required=True)
    parser.add_argument("--pictures", help="a folder of tools/store-pictures; the store's pictures stay without it")
    parser.add_argument("--fill", action="store_true", help="write it; only read and say it without")
    args = parser.parse_args(argv)
    if not re.fullmatch(r"\d+\.\d+\.\d+", args.version):
        raise SystemExit("%s is no version" % args.version)
    texts = {"description": below_the_line("app-store-description.md"), "whatsNew": below_the_line("app-store-whats-new.md")}
    files = sorted(glob.glob(os.path.join(args.pictures, PICTURES))) if args.pictures else []
    if args.pictures and not 1 <= len(files) <= MOST:
        raise SystemExit("%d pictures %s in %s: the store takes 1 to %d" % (len(files), PICTURES, args.pictures, MOST))
    if client is None:
        spec = importlib.util.spec_from_file_location("asc_profiles", os.path.join(ROOT, "scripts/asc-profiles.py"))
        asc = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(asc)
        with open(args.key_path) as f:
            client = asc.Client(args.key_id, args.issuer_id, f.read())

    listing = Listing(client, args.fill, **how)
    version = listing.version(args.bundle, args.version)
    if version:
        language = listing.texts(version, texts)
        if files:
            listing.pictures(language, files)
        listing.build(version, args.version)
    listing.say("written: what is left is to look at it and submit it" if args.fill else "nothing was written")
    return 0


if __name__ == "__main__":
    sys.exit(main())
