#!/usr/bin/env python3
"""The config a provider brings into its Remnawave panel.

Since Remnawave 2.4.0 the subscription page takes its apps from a config kept
in the panel: per platform a list of apps, each with its blocks, their texts
in the page's languages and their buttons. A provider imports a file into the
panel's editor, so `docs/providers/remnawave-subpage-config.json` is what it
takes from here: Remnawave's default config with one app, Ghostlane.

These tests hold the file to four things it cannot be allowed to drift from:
the rules the panel's own schema checks a config by, the links this
repository's README carries and the files its releases carry under a name with
no version, the import form the app's own reader takes, and
the app's own words. They read files only.
"""

import json
import pathlib
import re
import unittest
import xml.dom.minidom

ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = ROOT / "docs" / "providers" / "remnawave-subpage-config.json"
READMES = [ROOT / "README.ru.md", ROOT / "README.MD"]
SERVER_LISTS = ROOT / "docs" / "site" / "en" / "guide" / "add-servers.md"
LINK_VECTORS = ROOT / "sharedUI" / "src" / "commonTest" / "resources" / "vectors" / "links.json"
DESKTOP_DIR = ROOT / "sharedUI" / "src" / "jvmMain" / "kotlin" / "org" / "olcbox" / "app" / "desktop"
DESKTOP_MAIN = ROOT / "desktopApp" / "src" / "main" / "kotlin" / "main.kt"
LINUX_GRADLE = ROOT / "desktopApp" / "gradle" / "native-linux.gradle.kts"

# The default config's languages. The panel refuses a config in which any text
# lacks one of the languages the config itself lists.
LOCALES = ["en", "fa", "fr", "ru", "zh"]

# Where a click on the page's button opens the app: the phones and macOS by
# the system, Windows and Linux by what the app registers itself at start
# (a test below reads the code for it). A platform joins this list only when
# the app opens the link there. The panel also knows `appleTV`, where there is
# no Ghostlane.
PLATFORMS = ["android", "androidTV", "ios", "linux", "macos", "windows"]

# What `SubscriptionPageRawConfigSchema` of @remnawave/subscription-page-types
# 0.7.0 takes: the parts of a config, the keys of an app, a block and a button,
# the kinds of button and the named colours of a block's icon.
PARTS = {"version", "locales", "brandingSettings", "baseSettings", "uiConfig", "baseTranslations", "svgLibrary", "platforms"}
APP_KEYS = {"name", "svgIconKey", "featured", "blocks"}
BLOCK_KEYS = {"svgIconKey", "svgIconColor", "title", "description", "buttons"}
BUTTON_KEYS = {"link", "type", "text", "svgIconKey"}
BUTTON_TYPES = {"external", "subscriptionLink", "copyButton"}
COLOURS = {"blue", "cyan", "dark", "grape", "gray", "green", "indigo", "lime", "orange", "pink", "red", "teal", "violet", "yellow"}
PAGE_WORDS = {
    "installationGuideHeader", "connectionKeysHeader", "linkCopied", "linkCopiedToClipboard", "getLink", "scanQrCode",
    "scanQrCodeDescription", "copyLink", "name", "status", "active", "inactive", "expires", "bandwidth", "scanToImport",
    "expiresIn", "expired", "unknown", "indefinitely",
}

RELEASES = "https://github.com/ghostlane-project/ghostlane/releases"
STABLE_NAMES = ROOT / "scripts" / "release-stable-names.sh"
# Where a button downloads the installer itself: the platforms with no store
# build, and the APK beside Google Play. `ios` has both its buttons in stores.
DOWNLOADS = {
    "android": ["Ghostlane-universal.apk"],
    "androidTV": ["Ghostlane-universal.apk"],
    "macos": ["Ghostlane-mac-arm64.dmg", "Ghostlane-mac-x64.dmg"],
    "windows": ["Ghostlane-win-x64.exe"],
    "linux": ["Ghostlane-linux-x64.AppImage"],
}
ADD_LINK = "ghostlane://add/{{SUBSCRIPTION_LINK}}"

# The app never says "subscription" (it says "server list"), and a page about
# the app names no price and no marketplace. This holds the app's own blocks;
# the page's own words outside them are Remnawave's and are not ours to word.
FORBIDDEN = re.compile(
    r"subscri|подписк|abonnement|订阅|اشتراک|proofkit|\bpay|\bprice|\bbuy\b|оплат|купи|\bцен",
    re.IGNORECASE,
)


def load():
    return json.loads(CONFIG.read_text(encoding="utf-8"))


def apps(doc):
    for platform, entry in doc["platforms"].items():
        for app in entry["apps"]:
            yield platform, app


def is_text(node):
    """A localized text: a dict of two-letter language codes to strings."""
    return (
        isinstance(node, dict)
        and bool(node)
        and all(re.fullmatch(r"[a-z]{2}", key) for key in node)
        and all(isinstance(value, str) for value in node.values())
    )


def texts(node, path=""):
    if is_text(node):
        yield path, node
    elif isinstance(node, dict):
        for key, value in node.items():
            yield from texts(value, "%s.%s" % (path, key))
    elif isinstance(node, list):
        for i, value in enumerate(node):
            yield from texts(value, "%s[%d]" % (path, i))


def icon_keys(node, path=""):
    if isinstance(node, dict):
        for key, value in node.items():
            if key == "svgIconKey" and isinstance(value, str):
                yield "%s.%s" % (path, key), value
            else:
                yield from icon_keys(value, "%s.%s" % (path, key))
    elif isinstance(node, list):
        for i, value in enumerate(node):
            yield from icon_keys(value, "%s[%d]" % (path, i))


def buttons(app):
    for block in app["blocks"]:
        yield from block["buttons"]


class TheConfig(unittest.TestCase):
    def test_the_file_is_a_whole_config_with_one_ghostlane_app_on_each_platform(self):
        doc = load()
        self.assertEqual(PARTS, set(doc), "the file is a whole config: the editor imports nothing less")
        self.assertEqual("1", doc["version"])
        self.assertEqual(LOCALES, sorted(doc["locales"]))
        self.assertEqual(PLATFORMS, sorted(doc["platforms"]))
        for platform, entry in doc["platforms"].items():
            self.assertEqual({"displayName", "svgIconKey", "apps"}, set(entry), platform)
            self.assertEqual(1, len(entry["apps"]), platform)
            app = entry["apps"][0]
            self.assertEqual(("Ghostlane", "Ghostlane"), (app["name"], app["svgIconKey"]), platform)

    def test_an_app_has_the_keys_the_panel_takes_and_no_other(self):
        for platform, app in apps(load()):
            self.assertEqual(APP_KEYS, set(app), platform)
            self.assertIsInstance(app["featured"], bool, platform)
            self.assertEqual(3, len(app["blocks"]), "%s: install, add, connect" % platform)
            for i, block in enumerate(app["blocks"]):
                where = "%s.blocks[%d]" % (platform, i)
                self.assertEqual(BLOCK_KEYS, set(block), where)
                colour = block["svgIconColor"]
                self.assertTrue(colour in COLOURS or re.fullmatch(r"#[0-9a-fA-F]{3,8}", colour), "%s: %s" % (where, colour))
                for button in block["buttons"]:
                    self.assertEqual(BUTTON_KEYS, set(button), where)
                    self.assertIn(button["type"], BUTTON_TYPES, where)
            self.assertTrue(app["blocks"][0]["buttons"], "%s offers no way to install" % platform)

    def test_every_text_is_in_each_of_the_configs_languages(self):
        doc = load()
        # Remnawave's default carries one more (`at`), which the panel lets through.
        self.assertEqual(set(), PAGE_WORDS - set(doc["baseTranslations"]), "the panel asks for each of the page's own words")
        seen = 0
        for part in ("platforms", "baseTranslations"):
            for path, text in texts(doc[part], part):
                seen += 1
                self.assertEqual(LOCALES, sorted(text), path)
                for locale, words in text.items():
                    self.assertTrue(words.strip(), "%s.%s is empty" % (path, locale))
        self.assertGreater(seen, len(PAGE_WORDS) + 6 * 8, "the walk found the texts")

    def test_every_icon_named_is_in_the_configs_library(self):
        doc = load()
        library = doc["svgLibrary"]
        for key in library:
            self.assertRegex(key, r"^[A-Za-z]+$", "the panel takes latin letters only in an icon's name")
        named = list(icon_keys(doc["platforms"], "platforms"))
        self.assertGreater(len(named), 6 * 5, "the walk found the icons")
        for path, key in named:
            self.assertIn(key, library, path)
        self.assertEqual(set(library), {key for _, key in named}, "the library carries an icon nothing names")

    def test_the_apps_icon_is_a_drawing_and_nothing_else(self):
        icon = load()["svgLibrary"]["Ghostlane"]
        root = xml.dom.minidom.parseString(icon).documentElement
        self.assertEqual("svg", root.tagName)
        # The mark: the lane's two edges and the three dots between them.
        self.assertEqual(2, len(root.getElementsByTagName("path")))
        self.assertEqual(3, len(root.getElementsByTagName("circle")))
        for word in ("<script", "href", "url(", "<image", "<foreignObject", "<style", " on"):
            self.assertNotIn(word, icon, "the icon is drawn into the provider's page as it is")

    def test_the_rest_of_the_settings_are_ones_the_panel_takes(self):
        doc = load()
        self.assertRegex(doc["brandingSettings"]["supportUrl"], r"^https://[^/\s]+", "the panel refuses a config without a support address")
        self.assertEqual({"title", "logoUrl", "supportUrl"}, set(doc["brandingSettings"]))
        self.assertEqual({"subscriptionInfoBlockType", "installationGuidesBlockType"}, set(doc["uiConfig"]))

    def test_the_link_is_the_form_the_apps_reader_takes(self):
        for platform, app in apps(load()):
            links = [button["link"] for button in buttons(app) if button["type"] == "subscriptionLink"]
            self.assertEqual([ADD_LINK], links, platform)
            self.assertEqual(links, [button["link"] for button in app["blocks"][1]["buttons"]], "%s: the add block holds it" % platform)
        # The page puts the customer's own address where the template stands,
        # as it is: the scheme and then the list's URL.
        self.assertIn("ghostlane://add/<server-list URL>", SERVER_LISTS.read_text(encoding="utf-8"))
        lines = [case.get("line", "") for case in walk_cases(json.loads(LINK_VECTORS.read_text(encoding="utf-8")))]
        self.assertTrue(
            any(line.startswith("ghostlane://add/https://") for line in lines),
            "no vector of the readers (Kotlin and Rust share links.json) covers the form the page writes",
        )

    def test_every_install_button_opens_a_store_the_readme_carries_or_downloads_a_file_the_release_makes(self):
        readmes = {path.name: path.read_text(encoding="utf-8") for path in READMES}
        # The names without a version that every release carries: the second
        # word of each pair in the script that copies them.
        made = set(re.findall(r'^  "Ghostlane-\$\{version\}-\S+ (Ghostlane-\S+)"$', STABLE_NAMES.read_text(encoding="utf-8"), re.MULTILINE))
        self.assertEqual(6, len(made), "the script's pairs were found: %s" % sorted(made))
        download = RELEASES + "/latest/download/"
        for platform, app in apps(load()):
            downloaded = []
            for button in buttons(app):
                if button["type"] != "external":
                    continue
                link = button["link"]
                if link.startswith(download):
                    name = link[len(download):]
                    self.assertIn(name, made, "%s: no release carries a file named %s, the button would open nothing" % (platform, name))
                    downloaded.append(name)
                else:
                    for name, readme in readmes.items():
                        self.assertTrue(link in readme, "%s: %s is not a store %s names" % (platform, link, name))
            # A page of sixty files is no place to send a provider's customer:
            # the button gives the one file that fits.
            self.assertEqual(DOWNLOADS.get(platform, []), downloaded, platform)

    def test_the_words_are_the_apps_own(self):
        for platform, app in apps(load()):
            for path, text in texts(app):
                for locale, words in text.items():
                    self.assertIsNone(
                        FORBIDDEN.search(words),
                        "%s%s.%s: %r" % (platform, path, locale, words),
                    )

    def test_the_desktop_entries_stand_on_what_the_code_registers(self):
        windows = (DESKTOP_DIR / "WindowsLinkRegistration.kt").read_text(encoding="utf-8")
        linux = (DESKTOP_DIR / "LinuxLinkRegistration.kt").read_text(encoding="utf-8")
        handoff = (DESKTOP_DIR / "LinkHandoff.kt").read_text(encoding="utf-8")
        main = DESKTOP_MAIN.read_text(encoding="utf-8")
        scheme_names = (ROOT / "sharedUI/src/commonMain/kotlin/org/olcbox/app/net/ImportLink.kt").read_text(encoding="utf-8")
        # The two schemes the entry writes are the ones the parser knows, and
        # the registry code writes the keys of each under the user's own hive.
        self.assertIn('const val GHOSTLANE_SCHEME = "ghostlane"', scheme_names)
        self.assertIn('const val SCHEME = "proofkit"', scheme_names)
        self.assertIn("ImportLink.GHOSTLANE_SCHEME, ImportLink.SCHEME", windows)
        self.assertIn('"Software\\\\Classes\\\\$scheme"', windows)
        self.assertIn("\\\\shell\\\\open\\\\command", windows)
        self.assertIn('"URL Protocol"', windows)
        self.assertIn("HKEY_CURRENT_USER", windows)
        self.assertNotIn("HKEY_LOCAL_MACHINE", windows)
        self.assertNotIn("reg.exe", windows.replace("never reg.exe", ""))
        # The Linux entry carries both schemes, here and in the AppImage's own entry.
        mime = "MimeType=x-scheme-handler/ghostlane;x-scheme-handler/proofkit;"
        self.assertIn('"x-scheme-handler/ghostlane", "x-scheme-handler/proofkit"', linux)
        self.assertIn(mime, LINUX_GRADLE.read_text(encoding="utf-8"))
        self.assertIn('"APPIMAGE"', linux)
        desktop_file = re.search(r'DESKTOP_FILE = "([^"]+)"', linux).group(1)
        self.assertIn(desktop_file, LINUX_GRADLE.read_text(encoding="utf-8"))
        # A running app takes a second start's link, and the entry point starts it.
        self.assertIn("DesktopLinkRegistration.registerInBackground()", main)
        self.assertIn("handoff.enter(start.link, start.isLinkStart", main)
        self.assertIn("links.lastOrNull()?.let { pendingImportLink.value = it }", main)
        self.assertIn("MAX_BYTES = 8192", handoff)
        self.assertNotIn("has no handler registered", main)
        self.assertEqual(PLATFORMS, sorted(load()["platforms"]))

# The provider guide: every page of its section of the site.
SECTION = ROOT / "docs" / "site" / "en" / "providers"


class Section:
    def read_text(self, encoding="utf-8"):
        return "\n\n".join(p.read_text(encoding=encoding) for p in sorted(SECTION.glob("*.md")))


PAGE = Section()
DATASOURCE = ROOT / "sharedUI" / "src" / "commonMain" / "kotlin" / "org" / "olcbox" / "app" / "data" / "datasource"
READER = DATASOURCE / "LocationsDatasource.kt"
# What an answer says beside its body is read in these: a header, or the list's own line of that name.
READERS = [READER, DATASOURCE / "SellerControls.kt", DATASOURCE / "ListFragment.kt"]

# A page a provider reads, one click from the README, and the app opens the same
# site: it sells nothing and sends nobody anywhere to buy. A service stands among
# the panels by its name, with no link to it.
PAGE_FORBIDDEN = re.compile(r"proofkit\.org|marketplace|\bpay|\bprice|\bbuy\b|\bsponsor", re.IGNORECASE)


class ThePage(unittest.TestCase):
    def test_the_page_names_every_header_the_reader_takes_and_sends(self):
        reader = READER.read_text(encoding="utf-8")
        readers = "\n".join(p.read_text(encoding="utf-8") for p in READERS)
        taken = set(re.findall(r'\b(?:header|value|flag|truth)\("([a-z-]+)"\)', readers))
        taken |= {"fragmentation-" + name for name in re.findall(r'\bsaid\("([a-z]+)"\)', readers)}
        lines = (DATASOURCE / "ListLines.kt").read_text(encoding="utf-8")
        named = re.search(r"LIST_LINE_NAMES = setOf\((.*?)\)", lines, re.S).group(1)
        taken |= set(re.findall(r'"([a-z-]+)"', named))
        sent = set(re.findall(r'append(?:DeviceHeader)?\("(x-[a-z-]+)"', reader))
        self.assertGreaterEqual(len(taken), 26, "the reader's headers were found: %s" % sorted(taken))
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

    def test_the_page_points_at_the_config_and_is_reached_from_the_server_lists_page(self):
        page = PAGE.read_text(encoding="utf-8")
        self.assertIn("providers/remnawave-subpage-config.json", page)
        self.assertIn("ghostlane://add/", page)
        self.assertIn("`ghostlane://add/{{SUBSCRIPTION_LINK}}`", page)
        section = (SECTION / "panels.md").read_text(encoding="utf-8").split("## A Remnawave page")[1]
        for platform in PLATFORMS:
            self.assertIn("`%s`" % platform, section, "the page does not say the config has %s" % platform)
        self.assertIn("(../providers/button.md)", SERVER_LISTS.read_text(encoding="utf-8"))

    def test_the_page_says_where_the_link_opens_the_app_and_when(self):
        page = (SECTION / "button.md").read_text(encoding="utf-8")
        for platform in ("iPhone", "Android", "macOS", "Windows", "Linux"):
            self.assertIn(platform, page.split("The other forms of the link")[0], platform)
        self.assertNotIn("registers no handler", page)
        # Linux works once the AppImage has been started; the page and the
        # entry's own step for Linux say so.
        self.assertIn("after the app has been started once", page)
        linux = load()["platforms"]["linux"]["apps"][0]["blocks"][1]["description"]["en"]
        self.assertIn("started once", linux)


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
