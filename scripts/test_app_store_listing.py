#!/usr/bin/env python3
"""scripts/app-store-listing.py against a stand-in for App Store Connect. Standard library only; python3 -I."""
import hashlib
import importlib.util
import os
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("listing", os.path.join(HERE, "app-store-listing.py"))
listing = importlib.util.module_from_spec(spec)
spec.loader.exec_module(listing)

APP = "org.proofkit.app"


class Store:
    """One app, as App Store Connect answers about it."""

    def __init__(self, state="PREPARE_FOR_SUBMISSION", builds=(("42", "VALID"),), fails=False):
        self.writes, self.fails, self.made = [], fails, {}
        self.there = {
            "/apps?filter[bundleId]=" + APP: [
                {"id": "app", "attributes": {"bundleId": APP}}, {"id": "ext", "attributes": {"bundleId": APP + ".PacketTunnel"}}],
            "/apps/app/appStoreVersions?filter[platform]=IOS": [
                {"id": "next", "attributes": {"versionString": "1.0.1", "appVersionState": state}},
                {"id": "live", "attributes": {"versionString": "1.0.0", "appVersionState": "READY_FOR_DISTRIBUTION"}}],
            "/appStoreVersionLocalizations/en/appScreenshotSets": [
                {"id": "pad", "attributes": {"screenshotDisplayType": "APP_IPAD_PRO_3GEN_129"}},
                {"id": "phone", "attributes": {"screenshotDisplayType": "APP_IPHONE_67"}}],
            "/appScreenshotSets/phone/appScreenshots": [{"id": "old", "attributes": {}}],
            "/builds?filter[app]=app&filter[preReleaseVersion.version]=1.0.2&sort=-uploadedDate": [
                {"id": "build" + number, "attributes": {"version": number, "processingState": its}} for number, its in builds],
        }
        for version in ("next", "new"):
            self.there["/appStoreVersions/%s/appStoreVersionLocalizations" % version] = [
                {"id": "ru", "attributes": {"locale": "ru"}}, {"id": "en", "attributes": {"locale": "en-US", "description": "was"}}]

    def get_all(self, path):
        if path == "/appScreenshotSets/phone/appScreenshots" and self.made:
            return [{"id": its, "attributes": {"assetDeliveryState": state}} for its, state in self.made.items()]
        return self.there[path]

    def request(self, method, path, body=None):
        self.writes.append((method, path, body and body["data"]))
        if (method, path) == ("POST", "/appStoreVersions"):
            return {"data": {"id": "new"}}
        if (method, path) == ("POST", "/appScreenshots"):
            its = "new%d" % len(self.made)
            self.made[its] = {"state": "UPLOAD_COMPLETE"}
            size = body["data"]["attributes"]["fileSize"]
            parts = [{"url": its, "method": "PUT", "offset": at, "length": min(4, size - at), "requestHeaders": []} for at in range(0, size, 4)]
            return {"data": {"id": its, "attributes": {"uploadOperations": parts}}}
        return {}

    def read(self, _):
        """What passes while the script waits."""
        for its in self.made:
            self.made[its] = {"state": "FAILED", "errors": [{"description": "a wrong size"}]} if self.fails else {"state": "COMPLETE"}


class Filling(unittest.TestCase):
    def run_on(self, store, *args, pictures=()):
        self.said, self.sent = [], {}

        def send(part, data):
            self.sent[part["url"]] = self.sent.get(part["url"], b"") + data[part["offset"]:part["offset"] + part["length"]]

        with tempfile.TemporaryDirectory() as folder:
            for name, data in pictures:
                with open(os.path.join(folder, name), "wb") as f:
                    f.write(data)
            more = ["--pictures", folder] if pictures else []
            listing.main(["--version", "1.0.2", *args, *more], client=store, say=self.said.append, send=send, wait=store.read)
        return [(method, path) for method, path, _ in store.writes]

    PICTURES = (("appstore-1320x2868-02-b-en.png", b"second"), ("appstore-1320x2868-01-a-en.png", b"the first"),
                ("appstore-1320x2868-01-a-ru.png", b"no"), ("appstore-1206x2622-01-a-en.png", b"no"))

    def test_it_only_reads_until_it_is_told_to_write(self):
        for store in (Store(), Store(state="WAITING_FOR_REVIEW")):
            self.assertEqual(self.run_on(store, pictures=self.PICTURES), [])
            self.assertEqual(self.said[-1], "nothing was written")

    def test_the_version_being_prepared_gets_its_texts_pictures_and_build(self):
        store = Store(builds=(("43", "PROCESSING"), ("42", "VALID"), ("41", "VALID")))
        self.run_on(store, "--fill", pictures=self.PICTURES)
        (rename, texts, *pictures, order, build) = store.writes
        self.assertEqual(rename[:2] + (rename[2]["attributes"],), ("PATCH", "/appStoreVersions/next", {"versionString": "1.0.2"}))
        self.assertEqual(texts[1], "/appStoreVersionLocalizations/en")
        for name, document in (("description", "app-store-description.md"), ("whatsNew", "app-store-whats-new.md")):
            text = texts[2]["attributes"][name]
            with open(os.path.join(listing.NOTES, document), encoding="utf-8") as whole:
                self.assertTrue(text and whole.read().endswith("\n---\n\n" + text + "\n"))
        self.assertEqual([each[:2] for each in pictures], [
            ("DELETE", "/appScreenshots/old"),
            ("POST", "/appScreenshots"), ("PATCH", "/appScreenshots/new0"), ("POST", "/appScreenshots"), ("PATCH", "/appScreenshots/new1")])
        self.assertEqual(self.sent, {"new0": b"the first", "new1": b"second"})
        self.assertEqual(pictures[2][2]["attributes"]["sourceFileChecksum"], hashlib.md5(b"the first").hexdigest())
        self.assertEqual([each["id"] for each in order[2]], ["new0", "new1"])
        self.assertEqual(build, ("PATCH", "/appStoreVersions/next/relationships/build", {"type": "builds", "id": "build42"}))

    def test_a_version_is_added_where_none_can_be_changed(self):
        store = Store(state="WAITING_FOR_REVIEW", builds=())
        self.assertEqual(self.run_on(store, "--fill"), [("POST", "/appStoreVersions"), ("PATCH", "/appStoreVersionLocalizations/en")])
        self.assertEqual(store.writes[0][2]["relationships"], {"app": {"data": {"type": "apps", "id": "app"}}})
        self.assertIn("no build of 1.0.2 is there yet", " ".join(self.said))

    def test_a_picture_that_the_store_refuses_is_said(self):
        with self.assertRaisesRegex(SystemExit, "a wrong size"):
            self.run_on(Store(fails=True), "--fill", pictures=self.PICTURES)

    def test_what_the_store_would_refuse_is_not_sent(self):
        store = Store()
        many = [("appstore-1320x2868-%02d-en.png" % n, b"x") for n in range(11)]
        for args, pictures in ((["--fill"], many), (["--fill"], [("another.png", b"x")]), (["--fill", "--version", "next"], ())):
            with self.assertRaises(SystemExit):
                self.run_on(store, *args, pictures=pictures)
        with self.assertRaises(SystemExit):
            listing.below_the_line("app-store-description.md", most=100)
        self.assertEqual(store.writes, [])


if __name__ == "__main__":
    unittest.main()
