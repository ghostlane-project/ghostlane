#!/usr/bin/env python3
"""The documents, held to the tree.

    scripts/check-docs.py [root]     root defaults to the repository

Fails, naming the file, when
  - a relative link, picture or anchor in a document leads nowhere;
  - an address of the documentation site, in a document or in the app, is not a page of it;
  - a guide, or the README, and its Russian page differ in the number or the levels of their headings,
    or a page of the site's Users section and its Persian page do;
  - a response header the app reads from a server list is missing from a provider guide
    (the names are read from the app's own code);
  - a support page lacks the title of a settings row, as that language's strings.xml words it;
  - a message the app leads to the guide from has no anchor there, or the anchor stands above another message;
  - a file outside docs/dev and .github names a folder of working papers;
  - a text for a store is longer than that store takes.

Needs python 3 and nothing else. scripts/test_check_docs.py makes each rule fail.
"""
import glob
import json
import os
import re
import subprocess
import sys
import urllib.parse
import xml.etree.ElementTree

# Documents whose links are followed. Not the vendored READMEs under androidApp.
DOCUMENTS = ("*.md", "*.MD", "docs/**/*.md", "cli/*.md", "cli/packaging/**/*.md", ".github/**/*.md")

PAIRS = (("README.MD", "README.ru.md"), ("docs/support.md", "docs/support.ru.md"), ("docs/providers.md", "docs/providers.ru.md"),
         ("docs/routers.md", "docs/routers.ru.md"), ("docs/cli.md", "docs/cli.ru.md"))
# The documentation site's pages for people and for providers: one of each in every language.
SITE_PAIRED = ("guide", "providers")
# The Users section is in Persian too; the other sections are shown in English there.
SITE_PERSIAN = ("guide",)

# The texts someone pastes into a store's own form, and the most characters it takes there.
STORE_TEXTS = (("docs/release-notes/app-store-whats-new.md", 4000), ("docs/release-notes/app-store-description.md", 4000),
               ("docs/release-notes/play-whats-new.txt", 500))

# The code that reads a server list's answer, and how it names a header there.
HEADER_SOURCES = (
    "sharedUI/src/commonMain/kotlin/org/olcbox/app/data/datasource/*.kt",
    "sharedUI/src/commonMain/kotlin/org/olcbox/app/vpn/rooms/RoomListRefusal.kt",
)
HEADER_READS = (
    r'\bheaders\["([a-z][a-z0-9-]*)"\]',
    r'\b(?:header|flag|truth)\("([a-z][a-z0-9-]*)"\)',
)
# A provider guide is every page of its folder together.
PROVIDER_GUIDES = ("docs/site/en/providers", "docs/site/ru/providers")

# The settings rows both support pages name, by their keys in strings.xml.
SETTINGS_ROWS = (
    "sub_connect_on_launch", "sub_ping_on_launch", "sub_smart_connect", "settings_app_updates",
    "settings_hide_dock", "settings_theme", "connection_mode", "settings_routing",
    "split_tunneling_title", "outside_apps_title", "connection_settings_title", "always_on_vpn",
    "socks_proxy", "automation_control", "connection_system_tunnel", "socks_lan_sharing", "kill_switch",
    "server_lists_sharing_title", "settings_server_list_updates", "sub_auto_update",
    "sub_update_interval", "sub_notify", "sub_update_on_open", "sub_prevent_duplicates",
    "sub_collapsible", "guide", "settings_app_log", "logs_debug", "olcrtc_chrome_dtls", "help_feedback",
    "privacy_policy", "source_code", "settings_replay_first_run",
)
RESOURCES = "sharedUI/src/commonMain/composeResources"
SUPPORT_PAGES = (("docs/site/en/guide/settings.md", "values"), ("docs/site/ru/guide/settings.md", "values-ru"),
                 ("docs/site/fa/guide/settings.md", "values-fa"))

# The app's messages, and the page that explains each under its own words. A message leads to the anchor named after its
# string, so an anchor stays for as long as an app that knows it is in use.
NOTICES = "sharedUI/src/commonMain/kotlin/org/olcbox/app/ui/features/home/Notices.kt"
NOTICE_PAGES = (("docs/site/en/guide/troubleshooting.md", "values"), ("docs/site/ru/guide/troubleshooting.md", "values-ru"),
                ("docs/site/fa/guide/troubleshooting.md", "values-fa"))

# The documentation site. An app that was installed long ago still opens the
# pages it was built with, so a page that moves breaks more than a document.
SITE = re.compile(r"https://ghostlane-project\.github\.io/([^\s<>()\"'`]*)")
# Pages the site makes from a file that is not under docs/site.
SITE_MADE = {"guide/privacy": "docs/privacy.md"}
# The page behind a provider's button in a messenger. What stands after its `#` is the list's address, not a heading.
SITE_ADD = ("add", "site/src/pages/add.js")
# Pages that are a program, with the parts of them a document may point at.
SITE_PROGRAMS = {"benchmarks": ("site/src/pages/benchmarks.js", ("repeat", "others", "charts"))}
# Served at the same host and not by the documentation: the package repositories, the site map, the pictures of the
# newest release's measurements, which site/scripts/speed.mjs draws.
SITE_BESIDE = re.compile(r"ghostlane(/|$)|sitemap\.xml$|benchmarks-card/latest/card-(en|ru)-(dark|light)\.svg$")

WORKING_PAPERS = re.compile(r"docs/(superpowers|spikes)\b")
MAY_NAME_THEM = ("docs/dev/", ".github/", "scripts/check-docs.py", "scripts/test_check_docs.py")
SKIPPED_DIRS = {".git", ".gradle", "build", "out", "target", "node_modules"}


def read(root, rel):
    with open(os.path.join(root, rel), encoding="utf-8") as f:
        return f.read()


def documents(root):
    found = set()
    for pattern in DOCUMENTS:
        for path in glob.glob(os.path.join(glob.escape(root), pattern), recursive=True):
            found.add(os.path.relpath(path, root).replace(os.sep, "/"))
    return sorted(found)


def prose(text):
    """The text without its fenced blocks."""
    kept, fence = [], None
    for line in text.split("\n"):
        mark = re.match(r"\s*(```+|~~~+)", line)
        if fence:
            if mark and mark.group(1).startswith(fence):
                fence = None
            continue
        if mark:
            fence = mark.group(1)
            continue
        kept.append(line)
    return "\n".join(kept)


def headings(text):
    """(level, words) of every heading."""
    return [(len(m.group(1)), m.group(2)) for m in re.finditer(r"^(#{1,6})[ \t]+(.*?)[ \t#]*$", prose(text), re.M)]


def anchors(text):
    """The anchors GitHub gives the headings, and those the page writes itself."""
    found, seen = set(), {}
    for _, words in headings(text):
        words = re.sub(r"!?\[([^\]]*)\]\([^)]*\)", r"\1", words)
        words = re.sub(r"<[^>]+>", "", words).replace("`", "").replace("*", "")
        slug = re.sub(r"[^\w\- ]", "", words.lower()).replace(" ", "-")
        count = seen.get(slug, 0)
        seen[slug] = count + 1
        found.add(slug if count == 0 else "%s-%d" % (slug, count))
    found.update(re.findall(r'<a\s+(?:name|id)="([^"]+)"', text))
    return found


def targets(text):
    text = re.sub(r"<!--.*?-->", "", prose(text), flags=re.S)
    text = re.sub(r"`[^`\n]*`", "", text)
    found = re.findall(r"\]\(\s*<?([^)\s>]+)>?(?:\s+\"[^\"]*\")?\s*\)", text)
    found += re.findall(r"\b(?:href|src|srcset)=\"([^\"\s]+)", text)
    found += re.findall(r"^\s*\[[^\]^]+\]:\s*(\S+)", text, re.M)
    return found


def check_links(root):
    problems = []
    for doc in documents(root):
        for target in targets(read(root, doc)):
            if re.match(r"[a-z][a-z0-9+.-]*:", target, re.I) or target.startswith("//"):
                continue
            path, _, anchor = target.partition("#")
            path = urllib.parse.unquote(path.partition("?")[0])
            rel = os.path.normpath(os.path.join(os.path.dirname(doc), path)) if path else doc
            if path.startswith("/") or rel.startswith("..") or not os.path.exists(os.path.join(root, rel)):
                problems.append("%s: the link %s leads to no file" % (doc, target))
            elif anchor and rel.lower().endswith(".md"):
                if urllib.parse.unquote(anchor) not in anchors(read(root, rel)):
                    problems.append("%s: the link %s leads to no heading of %s" % (doc, target, rel))
    return problems


def cut(root, entry, lang):
    """One page's parts of a document that is shipped with the program as well (site/scripts/collect.mjs, `Cuts`)."""
    english = read(root, entry["from"])
    twin = re.sub(r"\.md$", ".%s.md" % lang, entry["from"])
    shown = read(root, twin) if lang != "en" and os.path.exists(os.path.join(root, twin)) else english
    names = [""] + [words for level, words in headings(english) if level == 2]
    parts = re.split(r"^(?=## )", prose(shown), flags=re.M)
    return "\n".join(parts[names.index(name)] for name in entry["parts"])


def site_text(root, page):
    """What a page of the site shows: in the language asked for, else the English one shown there. None: no such page."""
    lang, _, rest = page.partition("/")
    if lang not in ("ru", "fa"):
        lang, rest = "en", page
    rest = rest.strip("/")
    if not rest:
        return ""
    # The list of versions is made by site/scripts/collect.mjs, out of the pages of them.
    if rest == "whats-new" and glob.glob(os.path.join(glob.escape(root), "docs", "site", "en", rest, "*.md")):
        return ""
    section, _, name = rest.partition("/")
    listed = "docs/site/en/%s/_pages.json" % section
    if os.path.exists(os.path.join(root, listed)):
        for entry in json.loads(read(root, listed)):
            if entry["page"] == name:
                return cut(root, entry, lang)
    for rel in (SITE_MADE.get(rest), "docs/site/%s/%s.md" % (lang, rest), "docs/site/en/%s.md" % rest):
        if rel and os.path.exists(os.path.join(root, rel)):
            return read(root, rel)
    return None


def check_site_addresses(root):
    problems = []
    words = glob.glob(os.path.join(glob.escape(root), RESOURCES, "values*", "strings.xml"))
    for rel in documents(root) + sorted(os.path.relpath(w, root).replace(os.sep, "/") for w in words):
        for address in SITE.findall(read(root, rel)):
            page, _, anchor = address.rstrip(".,;:*").partition("#")
            if SITE_BESIDE.match(page):
                continue
            if re.sub(r"^(ru|fa)/", "", page).strip("/") == SITE_ADD[0] and os.path.exists(os.path.join(root, SITE_ADD[1])):
                continue
            program, parts = SITE_PROGRAMS.get(re.sub(r"^(ru|fa)/", "", page).strip("/"), (None, ()))
            if program and os.path.exists(os.path.join(root, program)):
                if anchor and anchor not in parts:
                    problems.append("%s: %s has no part #%s" % (rel, page, anchor))
                continue
            text = site_text(root, page)
            if text is None:
                problems.append("%s: the site has no page %s" % (rel, page))
            elif anchor and urllib.parse.unquote(anchor) not in anchors(text):
                problems.append("%s: the site's page %s has no heading #%s" % (rel, page, anchor))
    return problems


def site_pairs(root):
    pairs = set()
    for section in SITE_PAIRED:
        for lang in ("en", "ru"):
            for path in glob.glob(os.path.join(glob.escape(root), "docs", "site", lang, section, "*.md")):
                name = os.path.basename(path)
                pairs.add(tuple("docs/site/%s/%s/%s" % (other, section, name) for other in ("en", "ru")))
    for section in SITE_PERSIAN:
        for lang in ("en", "fa"):
            for path in glob.glob(os.path.join(glob.escape(root), "docs", "site", lang, section, "*.md")):
                name = os.path.basename(path)
                pairs.add(tuple("docs/site/%s/%s/%s" % (other, section, name) for other in ("en", "fa")))
    # docs/privacy.md is taken into the site as it is, in English only.
    return sorted(pairs)


def check_pairs(root):
    problems = []
    for first, second in PAIRS + tuple(site_pairs(root)):
        missing = [rel for rel in (first, second) if not os.path.exists(os.path.join(root, rel))]
        if missing:
            problems.append("%s is missing: the documents have this page in each of its languages" % ", ".join(missing))
            continue
        a = [level for level, _ in headings(read(root, first))]
        b = [level for level, _ in headings(read(root, second))]
        if a != b:
            at = next((i for i, (x, y) in enumerate(zip(a, b)) if x != y), min(len(a), len(b)))
            problems.append("%s and %s differ in their headings: %d and %d, first at heading %d"
                            % (first, second, len(a), len(b), at + 1))
    return problems


def app_headers(root):
    names = set()
    for pattern in HEADER_SOURCES:
        for path in glob.glob(os.path.join(glob.escape(root), pattern)):
            with open(path, encoding="utf-8") as f:
                code = re.sub(r"^\s*(//|\*|/\*).*$", "", f.read(), flags=re.M)
            for read_as in HEADER_READS:
                names.update(re.findall(read_as, code))
    return sorted(names)


def check_headers(root):
    names = app_headers(root)
    if not names:
        return ["no response header could be read from the app's code: HEADER_SOURCES or HEADER_READS is stale"]
    problems = []
    for guide in PROVIDER_GUIDES:
        pages = sorted(glob.glob(os.path.join(glob.escape(root), guide, "*.md")))
        text = "\n\n".join(read(root, os.path.relpath(page, root)) for page in pages)
        # Only what is set as code counts: "routing" in a sentence names no header.
        code = "\n".join(re.findall(r"```.*?```", text, re.S))
        code += "\n" + "\n".join(re.findall(r"`[^`\n]+`", prose(text)))
        for name in names:
            if not re.search(r"(?<![a-z0-9-])%s(?![a-z0-9-])" % re.escape(name), code, re.I):
                problems.append("%s: the app reads the header %s, and the guide does not name it" % (guide, name))
    return problems


def strings(root, values):
    tree = xml.etree.ElementTree.parse(os.path.join(root, RESOURCES, values, "strings.xml"))
    return {e.get("name"): re.sub(r"\\(.)", r"\1", "".join(e.itertext())).strip() for e in tree.getroot()}


def check_settings(root):
    problems = []
    for page, values in SUPPORT_PAGES:
        words, text = strings(root, values), read(root, page)
        for key in SETTINGS_ROWS:
            if key not in words:
                problems.append("%s/strings.xml has no %s: correct SETTINGS_ROWS" % (values, key))
            elif "**%s**" % words[key] not in text:
                problems.append("%s: no settings row **%s** (%s)" % (page, words[key], key))
    return problems


def notice_strings(root):
    """The strings of the messages that lead to the guide."""
    code = read(root, NOTICES)
    without = re.search(r"WITHOUT_GUIDE = setOf\((.*?)\)", code, re.S)
    if not without:
        return []
    kept_back = set(re.findall(r"[\w.]+", without.group(1)))
    return [name for message, name in re.findall(r"^\s+([\w.]+) to Res\.string\.(\w+)", code, re.M) if message not in kept_back]


def check_notices(root):
    names = notice_strings(root)
    if not names:
        return ["%s: the messages that lead to the guide could not be read" % NOTICES]
    problems = []
    for page, values in NOTICE_PAGES:
        words, text = strings(root, values), prose(read(root, page))
        for name in names:
            anchor = name.replace("_", "-")
            below = re.findall(r'^<a id="%s"></a>\s*\n#+[ \t]+(.*?)[ \t]*$' % re.escape(anchor), text, re.M)
            if [re.sub(r"\\(.)", r"\1", heading) for heading in below] != [words.get(name)]:
                problems.append("%s: <a id=\"%s\"></a> does not stand once, right above the heading \"%s\"" % (page, anchor, words.get(name)))
    return problems


def tree_files(root):
    if os.path.exists(os.path.join(root, ".git")):
        listed = subprocess.run(["git", "-C", root, "ls-files", "-z"], capture_output=True, check=True)
        return [p for p in listed.stdout.decode().split("\0") if p]
    found = []
    for folder, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in SKIPPED_DIRS]
        found += [os.path.relpath(os.path.join(folder, f), root).replace(os.sep, "/") for f in files]
    return found


def check_working_papers(root):
    problems = []
    for rel in tree_files(root):
        if rel.startswith(MAY_NAME_THEM):
            continue
        try:
            text = read(root, rel)
        except (UnicodeDecodeError, OSError):
            continue
        for number, line in enumerate(text.split("\n"), 1):
            if WORKING_PAPERS.search(line):
                problems.append("%s:%d names a folder of working papers" % (rel, number))
    return problems


def check_store_texts(root):
    """What is pasted into a store: the whole file, or what stands below its line of three dashes."""
    problems = []
    for rel, most in STORE_TEXTS:
        size = len(read(root, rel).split("\n---\n", 1)[-1].strip())
        # The notes are emptied after a release; the release itself asks for them.
        if size > most:
            problems.append("%s: the text for the store has %d characters, and the store takes %d" % (rel, size, most))
    return problems


CHECKS = (check_links, check_site_addresses, check_pairs, check_headers, check_settings, check_notices, check_working_papers,
          check_store_texts)


def main(argv):
    root = os.path.abspath(argv[1] if len(argv) > 1 else os.path.join(os.path.dirname(__file__), ".."))
    problems = [p for check in CHECKS for p in check(root)]
    for problem in problems:
        print(problem)
    print("the documents hold" if not problems else "%d problem(s) in the documents" % len(problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
