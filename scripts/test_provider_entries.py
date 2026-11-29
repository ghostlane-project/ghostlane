#!/usr/bin/env python3
"""The entry a provider pastes into its Remnawave page's list of apps.

Remnawave's subscription page reads `frontend/public/assets/app-config.json`:
per platform, a list of apps, each with its texts in five languages and the
link scheme the page puts in front of the customer's list URL. A provider
edits that file on its own server, so the entry in
`docs/providers/remnawave-app-config.json` is what it copies from here.

These tests hold the entry to three things it cannot be allowed to drift
from: the keys the page reads, the links this repository's README carries,
and the import form the app's own reader takes. They read files only.
"""

import json
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
ENTRY = ROOT / "docs" / "providers" / "remnawave-app-config.json"
README = ROOT / "README.MD"
SERVER_LISTS = ROOT / "docs" / "server-lists.md"
LINK_VECTORS = ROOT / "sharedUI" / "src" / "commonTest" / "resources" / "vectors" / "links.json"
DESKTOP_MAIN = ROOT / "desktopApp" / "src" / "main" / "kotlin" / "main.kt"

# The page's own languages: `en` and its `additionalLocales`.
LOCALES = ["en", "fa", "fr", "ru", "zh"]

# Where a click on the page's button opens the app today. Windows registers no
# handler for the link (main.kt says so), and the Linux AppImage carries a
# desktop entry that nothing installs, so on those two the button would do
# nothing: they join when the app opens the link there.
PLATFORMS = ["android", "androidTV", "ios", "macos"]
WAITING = ["linux", "windows"]

# The keys Remnawave's page reads from an app, and the two it may carry.
REQUIRED = {"id", "name", "isFeatured", "urlScheme", "installationStep", "addSubscriptionStep", "connectAndUseStep"}
OPTIONAL = {"additionalBeforeAddSubscriptionStep", "additionalAfterAddSubscriptionStep"}

RELEASES = "https://github.com/ghostlane-project/ghostlane/releases"

# The app never says "subscription" (it says "server list"), and a page about
# the app names no price and no marketplace.
FORBIDDEN = re.compile(
    r"subscri|подписк|abonnement|订阅|اشتراک|proofkit|\bpay|\bprice|\bbuy\b|оплат|купи|\bцен",
    re.IGNORECASE,
)


def load():
    return json.loads(ENTRY.read_text(encoding="utf-8"))


def entries(doc):
    for platform, apps in doc["platforms"].items():
        for app in apps:
            yield platform, app


def texts(node, path=""):
    """Every localized text of the entry: a dict whose keys are the locales."""
    if isinstance(node, dict):
        if node and set(node) <= set(LOCALES) | {"de", "es"} and all(isinstance(v, str) for v in node.values()):
            yield path, node
            return
        for key, value in node.items():
            yield from texts(value, "%s.%s" % (path, key))
    elif isinstance(node, list):
        for i, value in enumerate(node):
            yield from texts(value, "%s[%d]" % (path, i))


def buttons(node):
    if isinstance(node, dict):
        if "buttonLink" in node:
            yield node
        for value in node.values():
            yield from buttons(value)
    elif isinstance(node, list):
        for value in node:
            yield from buttons(value)


class TheEntry(unittest.TestCase):
    def test_the_file_is_the_pages_platforms_with_one_ghostlane_app_each(self):
        doc = load()
        self.assertEqual(["platforms"], list(doc), "the file is what goes under the page's `platforms`")
        self.assertEqual(PLATFORMS, sorted(doc["platforms"]))
        for platform, apps in doc["platforms"].items():
            self.assertEqual(1, len(apps), platform)
            self.assertEqual(("ghostlane", "Ghostlane"), (apps[0]["id"], apps[0]["name"]), platform)

    def test_an_app_has_the_keys_the_page_reads_and_no_other(self):
        for platform, app in entries(load()):
            keys = set(app)
            self.assertEqual(set(), REQUIRED - keys, "%s lacks a key the page reads" % platform)
            self.assertEqual(set(), keys - REQUIRED - OPTIONAL, "%s has a key the page does not read" % platform)
            self.assertIsInstance(app["isFeatured"], bool, platform)
            self.assertTrue(app["installationStep"]["buttons"], "%s offers no way to install" % platform)
            for step in ("installationStep", "addSubscriptionStep", "connectAndUseStep"):
                self.assertIn("description", app[step], "%s.%s" % (platform, step))

    def test_every_text_is_in_the_pages_five_languages(self):
        seen = 0
        for platform, app in entries(load()):
            for path, text in texts(app):
                seen += 1
                self.assertEqual(LOCALES, sorted(text), "%s%s" % (platform, path))
                for locale, words in text.items():
                    self.assertTrue(words.strip(), "%s%s.%s is empty" % (platform, path, locale))
        self.assertGreater(seen, 4 * 4, "the walk found the texts")

    def test_the_link_is_the_form_the_apps_reader_takes(self):
        for platform, app in entries(load()):
            self.assertEqual("ghostlane://add/", app["urlScheme"], platform)
        # The page writes the scheme and then the list's URL as it is.
        self.assertIn("ghostlane://add/<server-list URL>", SERVER_LISTS.read_text(encoding="utf-8"))
        lines = [case.get("line", "") for case in walk_cases(json.loads(LINK_VECTORS.read_text(encoding="utf-8")))]
        self.assertTrue(
            any(line.startswith("ghostlane://add/https://") for line in lines),
            "no vector of the readers (Kotlin and Rust share links.json) covers the form the page writes",
        )

    def test_every_button_opens_a_link_the_readme_carries(self):
        readme = README.read_text(encoding="utf-8")
        for platform, app in entries(load()):
            for button in buttons(app):
                link = button["buttonLink"]
                self.assertTrue(
                    link in readme or link == RELEASES + "/latest",
                    "%s: %s is not a download the README names" % (platform, link),
                )

    def test_the_words_are_the_apps_own(self):
        for platform, app in entries(load()):
            for path, text in texts(app):
                for locale, words in text.items():
                    self.assertIsNone(
                        FORBIDDEN.search(words),
                        "%s%s.%s: %r" % (platform, path, locale, words),
                    )

    def test_a_platform_waits_only_while_its_button_would_do_nothing(self):
        doc = load()
        for platform in WAITING:
            self.assertNotIn(platform, doc["platforms"])
        main = DESKTOP_MAIN.read_text(encoding="utf-8")
        self.assertIn(
            "Windows has no handler registered",
            main,
            "Windows opens the link now: add its entry and take it off WAITING",
        )


PAGE = ROOT / "docs" / "providers.md"
READER = ROOT / "sharedUI" / "src" / "commonMain" / "kotlin" / "org" / "olcbox" / "app" / "data" / "datasource" / "LocationsDatasource.kt"

# A page a provider reads, one click from the README: it sells nothing and
# sends nobody anywhere to buy.
PAGE_FORBIDDEN = re.compile(r"proofkit|marketplace|\bpay|\bprice|\bbuy\b|\bsponsor", re.IGNORECASE)


class ThePage(unittest.TestCase):
    def test_the_page_names_every_header_the_reader_takes_and_sends(self):
        reader = READER.read_text(encoding="utf-8")
        taken = set(re.findall(r'headers\["([a-z-]+)"\]', reader)) | set(re.findall(r'flag\("([a-z-]+)"\)', reader))
        sent = set(re.findall(r'append(?:DeviceHeader)?\("(x-[a-z-]+)"', reader))
        self.assertGreaterEqual(len(taken), 11, "the reader's headers were found: %s" % sorted(taken))
        self.assertEqual({"x-hwid", "x-device-os", "x-ver-os", "x-device-model"}, sent)
        page = PAGE.read_text(encoding="utf-8")
        for name in sorted(taken | sent):
            self.assertIn("`%s`" % name, page, "the page does not name %s" % name)

    def test_the_page_gives_the_user_agent_the_app_sends(self):
        app_info = (ROOT / "sharedUI/src/commonMain/kotlin/org/olcbox/app/AppInfo.kt").read_text(encoding="utf-8")
        product = re.search(r'const val USER_AGENT_PRODUCT = "([^"]+)"', app_info).group(1)
        self.assertIn('"$USER_AGENT_PRODUCT/${version.trim()}"', app_info)
        self.assertIn('return "$product ($formerName)"', app_info)
        former = re.search(r'const val NAME: String = "([^"]+)"', (ROOT / "sharedUI/build.gradle.kts").read_text(encoding="utf-8")).group(1)
        page = PAGE.read_text(encoding="utf-8")
        self.assertIn("`%s/<version> (%s)`" % (product, former), page)
        cli = (ROOT / "cli/src/daemon/program.rs").read_text(encoding="utf-8")
        self.assertIn('format!("Ghostlane-cli/{} (linux)", settings.version)', cli)
        self.assertIn("`Ghostlane-cli/<version> (linux)`", page)

    def test_the_page_sells_nothing(self):
        page = PAGE.read_text(encoding="utf-8")
        self.assertIsNone(PAGE_FORBIDDEN.search(page), PAGE_FORBIDDEN.search(page))

    def test_the_page_points_at_the_entry_and_is_reached_from_the_server_lists_page(self):
        page = PAGE.read_text(encoding="utf-8")
        self.assertIn("providers/remnawave-app-config.json", page)
        self.assertIn("ghostlane://add/", page)
        self.assertIn("(providers.md)", SERVER_LISTS.read_text(encoding="utf-8"))

    def test_the_page_says_where_the_link_does_not_open_the_app(self):
        page = PAGE.read_text(encoding="utf-8")
        for platform in WAITING:
            self.assertRegex(page, r"(?i)\b%s\b" % platform, "the page is silent about %s" % platform)


def walk_cases(node):
    if isinstance(node, dict):
        if "line" in node:
            yield node
        for value in node.values():
            yield from walk_cases(value)
    elif isinstance(node, list):
        for value in node:
            yield from walk_cases(value)


if __name__ == "__main__":
    unittest.main()
