#!/usr/bin/env python3
"""Each rule of scripts/check-docs.py, seen to hold and seen to fail, on a small tree of its own."""
import importlib.util
import pathlib
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location("check_docs", HERE / "check-docs.py")
docs = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(docs)

DATASOURCE = "sharedUI/src/commonMain/kotlin/org/olcbox/app/data/datasource/Read.kt"
KOTLIN = '''
// headers["only-in-a-comment"]
val a = headers["profile-title"]
val b = header("sub-info-text")
val c = flag("x-hwid-blocked")
val d = truth("hide-settings")
'''
NOTICES = '''
private val WITHOUT_GUIDE = setOf(
    Failure.NO_NETWORK,
    PASSWORD_AHEAD
)
internal val NOTICES: Map<String, StringResource> = mapOf(
    Failure.TOO_SLOW to Res.string.failure_too_slow,
    // A comment.
    Failure.NO_NETWORK to Res.string.failure_no_network,
    PASSWORD_AHEAD to Res.string.password_ahead
)
'''
MESSAGES = '<a id="failure-too-slow"></a>\n\n### Too slow, in C:\\\\X.\n\nWait.\n\n### No network.\n\nNone.\n'
GUIDE = "# For providers\n\n## Headers\n\n`profile-title`, `sub-info-text`, `x-hwid-blocked`\n\n```\nhide-settings: 1\n```\n"


class Tree(unittest.TestCase):
    def setUp(self):
        held = tempfile.TemporaryDirectory()
        self.addCleanup(held.cleanup)
        self.root = pathlib.Path(held.name)
        words = "".join('<string name="%s">Row %s\\\'s</string>' % (k, k) for k in docs.SETTINGS_ROWS)
        words += '<string name="failure_too_slow">Too slow, in C:\\\\X.</string><string name="failure_no_network">No network.</string>'
        self.write(docs.NOTICES, NOTICES)
        for rel, _ in docs.NOTICE_PAGES:
            self.write(rel, "# Not working\n\n" + MESSAGES)
        page = "# Use\n\n" + "".join("**Row %s's**\n" % k for k in docs.SETTINGS_ROWS)
        for values, rel in (("values", "docs/site/en/guide/settings.md"), ("values-ru", "docs/site/ru/guide/settings.md"),
                            ("values-fa", "docs/site/fa/guide/settings.md")):
            self.write("%s/%s/strings.xml" % (docs.RESOURCES, values), "<resources>%s</resources>" % words)
            self.write(rel, page)
        self.write("docs/support.md", "# Use\n")
        self.write("docs/support.ru.md", "# Use\n")
        self.write(DATASOURCE, KOTLIN)
        self.write("docs/providers.md", GUIDE)
        self.write("docs/providers.ru.md", GUIDE)
        self.write("docs/site/en/providers/headers.md", GUIDE)
        self.write("docs/site/ru/providers/headers.md", GUIDE)
        for rel in ("docs/routers.md", "docs/routers.ru.md", "docs/cli.md", "docs/cli.ru.md"):
            self.write(rel, "# Shipped\n")
        for rel, _ in docs.STORE_TEXTS:
            self.write(rel, "# How it is written\n\n---\n\nNews.\n")
        self.write("docs/a.md", "# A\n\n## Two words, `code`\n\n## Twice\n\n## Twice\n\n## Где что\n")
        self.write("docs/pic.png", "x")
        self.write("docs/site/en/whats-new/1.0.2.md", "# 1.0.2\n")
        self.write("README.MD", "[a](docs/a.md)\n")
        self.write("README.ru.md", "[a](docs/a.md#two-words-code) [b](docs/a.md#twice-1) [c](docs/a.md#где-что)\n"
                                '<img src="docs/pic.png"> ![p](docs/pic.png) [w](https://example.com/x) [s](ghostlane://add)\n'
                                "```\n[not](read.md)\n```\n`[nor](this.md)`\n")

    def write(self, rel, text):
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def problems(self, check):
        return check(str(self.root))

    def one(self, check, words):
        found = self.problems(check)
        self.assertEqual(1, len(found), found)
        self.assertIn(words, found[0])

    def test_the_tree_holds(self):
        for check in docs.CHECKS:
            self.assertEqual([], self.problems(check), check.__name__)

    def test_a_link_to_no_file_fails(self):
        self.write("docs/b.md", "[gone](gone.md)\n")
        self.one(docs.check_links, "gone.md leads to no file")

    def test_a_missing_picture_fails(self):
        self.write("docs/b.md", '<img src="none.png">\n')
        self.one(docs.check_links, "none.png")

    def test_a_link_out_of_the_tree_fails(self):
        self.write("docs/b.md", "[up](../../x.md)\n")
        self.one(docs.check_links, "leads to no file")

    def test_an_anchor_to_no_heading_fails(self):
        self.write("docs/b.md", "[x](a.md#three)\n")
        self.one(docs.check_links, "leads to no heading of docs/a.md")

    def test_an_own_anchor_to_no_heading_fails(self):
        self.write("docs/b.md", "# B\n[x](#c)\n")
        self.one(docs.check_links, "no heading")

    def test_the_sites_own_pages_are_found(self):
        self.write("docs/site/en/dev/build.md", "# Build\n\n## On Linux\n")
        self.write("docs/privacy.md", "# Privacy\n")
        site = "https://ghostlane-project.github.io/"
        self.write("docs/b.md", " ".join((
            "<%s>" % site, "[r](%sru/)" % site, "%sguide/settings/." % site, "[f](%sfa/guide/settings/)" % site,
            "[e](%sru/dev/build/#on-linux)" % site, "[p](%sru/guide/privacy/)" % site, "[n](%sru/whats-new/)" % site,
            "%sghostlane/apt" % site, "[m](%ssitemap.xml)" % site)))
        self.assertEqual([], self.problems(docs.check_site_addresses))

    def cut(self):
        """Two pages of the site made out of one shipped document, as docs/site/en/routers/_pages.json names them."""
        self.write("docs/routers.md", "# Router\n\n```sh\n## no heading\n```\n\n## One\n\n### In one\n\n## Two\n\n### In two\n")
        self.write("docs/routers.ru.md", "# Роутер\n\n## Раз\n\n### В первом\n\n## Два\n\n### Во втором\n")
        self.write("docs/site/en/routers/_pages.json",
                   '[{"page": "start", "from": "docs/routers.md", "parts": ["", "Two"]}, {"page": "one", "from": "docs/routers.md", "parts": ["One"]}]')
        return "https://ghostlane-project.github.io/"

    def test_a_page_cut_out_of_a_shipped_document_is_found(self):
        site = self.cut()
        self.write("docs/b.md", " ".join((
            "[a](%srouters/start/)" % site, "[b](%srouters/start/#in-two)" % site, "[c](%srouters/one/#in-one)" % site,
            "[d](%sru/routers/one/#в-первом)" % site, "[e](%sfa/routers/one/#in-one)" % site)))
        self.assertEqual([], self.problems(docs.check_site_addresses))

    def test_a_heading_on_another_page_of_the_same_document_fails(self):
        site = self.cut()
        self.write("docs/b.md", "[x](%srouters/start/#in-one)\n" % site)
        self.one(docs.check_site_addresses, "the site's page routers/start/ has no heading #in-one")

    def test_a_page_the_section_does_not_name_fails(self):
        site = self.cut()
        self.write("docs/b.md", "[x](%srouters/asus/)\n" % site)
        self.one(docs.check_site_addresses, "the site has no page routers/asus/")

    def test_the_page_behind_a_messengers_button_takes_any_words_after_the_mark(self):
        site = "https://ghostlane-project.github.io/"
        self.write("docs/b.md", "`%sadd/#<server-list URL>` `%sru/add/#https%%3A%%2F%%2Fsub.example.com%%2Fabc` `%sfa/add/`" % (site, site, site))
        self.assertEqual(3, len(self.problems(docs.check_site_addresses)))
        self.write("site/src/pages/add.js", "export default () => null;\n")
        self.assertEqual([], self.problems(docs.check_site_addresses))

    def test_the_page_of_the_measurements_and_its_pictures(self):
        site = "https://ghostlane-project.github.io/"
        self.write("docs/b.md", "%sbenchmarks/ %sfa/benchmarks/#repeat %sbenchmarks-card/latest/card-ru-dark.svg" % (site, site, site))
        self.assertEqual(2, len(self.problems(docs.check_site_addresses)))
        self.write("site/src/pages/benchmarks.js", "export default () => null;\n")
        self.assertEqual([], self.problems(docs.check_site_addresses))
        self.write("docs/b.md", "%sbenchmarks/#gone %sbenchmarks-card/latest/card-de-dark.svg" % (site, site))
        self.assertEqual(2, len(self.problems(docs.check_site_addresses)))

    def test_the_parts_of_that_page_are_there(self):
        text = (pathlib.Path(docs.__file__).parent.parent / "site/src/pages/benchmarks.js").read_text(encoding="utf-8")
        charts = (pathlib.Path(docs.__file__).parent.parent / "site/src/components/SpeedCharts.js").read_text(encoding="utf-8")
        for part in docs.SITE_PROGRAMS["benchmarks"][1]:
            self.assertIn('id="%s"' % part, text + charts)

    def test_an_address_of_no_page_fails_in_a_document(self):
        self.write("docs/b.md", "[x](https://ghostlane-project.github.io/ru/guide/gone/)\n")
        self.one(docs.check_site_addresses, "docs/b.md: the site has no page ru/guide/gone/")

    def test_the_list_of_versions_is_no_page_without_a_version(self):
        (self.root / "docs/site/en/whats-new/1.0.2.md").unlink()
        self.write("docs/b.md", "[x](https://ghostlane-project.github.io/whats-new/)\n")
        self.one(docs.check_site_addresses, "docs/b.md: the site has no page whats-new/")

    def test_a_heading_of_one_readme_only_fails(self):
        self.write("README.MD", "## Download\n")
        self.one(docs.check_pairs, "README.MD and README.ru.md differ in their headings")

    def test_an_address_of_no_heading_fails(self):
        self.write("docs/b.md", "[x](https://ghostlane-project.github.io/guide/settings/#gone)\n")
        self.one(docs.check_site_addresses, "has no heading #gone")

    def test_an_address_of_no_page_fails_in_the_app(self):
        rel = docs.RESOURCES + "/values-ru/strings.xml"
        self.write(rel, (self.root / rel).read_text().replace(
            "</resources>", '<string name="u">https://ghostlane-project.github.io/ru/guide/gone/</string></resources>'))
        self.one(docs.check_site_addresses, "values-ru/strings.xml: the site has no page")

    def test_a_heading_missing_from_the_russian_page_fails(self):
        self.write("docs/providers.ru.md", GUIDE.replace("## Headers", "Headers"))
        self.one(docs.check_pairs, "differ in their headings")

    def test_a_heading_of_another_level_fails(self):
        self.write("docs/support.ru.md", "## Use\n")
        self.one(docs.check_pairs, "docs/support.md and docs/support.ru.md")

    def test_a_site_page_without_its_russian_one_fails(self):
        self.write("docs/site/en/guide/only.md", "# Only\n")
        self.write("docs/site/fa/guide/only.md", "# Only\n")
        self.one(docs.check_pairs, "docs/site/ru/guide/only.md is missing")

    def test_a_site_page_with_another_outline_fails(self):
        self.write("docs/site/ru/providers/headers.md", GUIDE.replace("## Headers", "### Headers"))
        self.one(docs.check_pairs, "differ in their headings")

    def test_a_users_page_without_its_persian_one_fails(self):
        (self.root / "docs/site/fa/guide/settings.md").unlink()
        self.assertTrue(any("docs/site/fa/guide/settings.md is missing" in p
                            for p in docs.check_pairs(str(self.root))))

    def test_a_header_a_guide_does_not_name_fails(self):
        self.write("docs/site/ru/providers/headers.md", GUIDE.replace("`sub-info-text`", "sub-info-text"))
        self.one(docs.check_headers, "reads the header sub-info-text")

    def test_a_header_new_in_the_code_fails_both_guides(self):
        self.write(DATASOURCE, KOTLIN + 'val e = headers["brand-new"]\n')
        self.assertEqual(2, len(self.problems(docs.check_headers)))

    def test_code_that_names_no_header_fails(self):
        self.write(DATASOURCE, "val a = 1\n")
        self.one(docs.check_headers, "stale")

    def test_a_row_missing_from_a_support_page_fails(self):
        page = (self.root / "docs/site/ru/guide/settings.md").read_text()
        self.write("docs/site/ru/guide/settings.md", page.replace("**Row kill_switch's**", "Row kill_switch's"))
        self.one(docs.check_settings, "docs/site/ru/guide/settings.md: no settings row")

    def test_a_key_gone_from_the_strings_fails(self):
        rel = docs.RESOURCES + "/values/strings.xml"
        self.write(rel, (self.root / rel).read_text().replace('name="kill_switch"', 'name="other"'))
        self.one(docs.check_settings, "has no kill_switch")

    def test_a_message_with_no_anchor_fails(self):
        self.write("docs/site/ru/guide/troubleshooting.md", MESSAGES.replace('<a id="failure-too-slow"></a>', ""))
        self.one(docs.check_notices, 'docs/site/ru/guide/troubleshooting.md: <a id="failure-too-slow"></a> does not stand')

    def test_an_anchor_above_another_message_fails(self):
        anchor = '<a id="failure-too-slow"></a>\n\n'
        self.write("docs/site/fa/guide/troubleshooting.md",
                   MESSAGES.replace(anchor, "").replace("### No network.", anchor + "### No network."))
        self.one(docs.check_notices, "docs/site/fa/guide/troubleshooting.md")

    def test_a_message_worded_anew_fails(self):
        rel = docs.RESOURCES + "/values/strings.xml"
        self.write(rel, (self.root / rel).read_text().replace("Too slow, in", "Slower, in"))
        self.one(docs.check_notices, "docs/site/en/guide/troubleshooting.md")

    def test_messages_that_cannot_be_read_fail(self):
        self.write(docs.NOTICES, "val a = 1\n")
        self.one(docs.check_notices, "could not be read")

    def test_a_comment_naming_working_papers_fails(self):
        for folder in ("superpowers", "spikes"):
            self.write("src/a.kt", "// see docs/%s/x.md\n" % folder)
            self.one(docs.check_working_papers, "src/a.kt:1")

    def test_docs_dev_and_github_may_name_them(self):
        self.write("docs/dev/a.md", "docs/superpowers\n")
        self.write(".github/workflows/a.yml", "# docs/spikes\n")
        self.assertEqual([], self.problems(docs.check_working_papers))

    def test_a_store_text_over_its_limit_fails(self):
        for rel, most in docs.STORE_TEXTS:
            self.write(rel, "x" * 5000 + "\n---\n" + "й" * most + "\n")
            self.assertEqual([], self.problems(docs.check_store_texts), rel)
            self.write(rel, "How it is written\n---\n" + "й" * most + "!\n")
            self.one(docs.check_store_texts, "has %d characters" % (most + 1))
            self.write(rel, "News.\n")

    def test_notes_emptied_after_a_release_hold(self):
        self.write("docs/release-notes/play-whats-new.txt", "")
        self.assertEqual([], self.problems(docs.check_store_texts))


if __name__ == "__main__":
    unittest.main()
