"""scripts/services/services.py: what comes of v2fly's lists, the marks and the names of countries, and what is refused.

    python3 -I scripts/services/test_services.py

Needs no network: the sources are made up here. The files in the tree are held to the lock too.
"""
import contextlib
import importlib.util
import io
import json
import os
import re
import tempfile
import unittest
from types import SimpleNamespace

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, f"{name}.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


tool, catalogue = load("services"), load("catalogue")
MARK = '<svg role="img" viewBox="0 0 24 24" xmlns="http://www.w3.org/2000/svg"><title>A</title><path d="M0 0h24v24z"/></svg>'


class Made(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.copies = folder.name
        self.lock = tool.Lock({source: "1" for source in tool.ADDRESSES}, {}, [], {})
        self.icons = []

    def write(self, name, text):
        path = os.path.join(self.copies, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)

    def lists(self, **lists):
        for name, text in lists.items():
            self.write(f"{tool.DLC}/data/{name}", text)

    def sources(self, moved=()):
        return tool.Sources(self.lock, self.copies, moved)

    def sites(self, *services):
        """Each service's words as the Kotlin has them, by its id."""
        names = [name for service in services for name in (*service.lists, *service.pick)]
        self.settled = tool.settle(list(services), tool.Lists(self.sources(), names))
        return {name: " ".join(sites.words()) for name, sites in self.settled.items()}

    def refused(self, words, *services):
        with self.assertRaisesRegex(tool.Wrong, words):
            self.sites(*services)


def service(id, **more):
    return catalogue.Service(id=id, part="World", name=id.capitalize(), **{"lists": (id,), "site": None, **more})


class Sites(Made):
    def test_a_list_is_read_as_its_own_tool_reads_it(self):
        self.lists(
            a="# A\nA.example  # the page\nfull:x.b.example\ndomain:c.example @cn\n\ninclude:more @cn\ninclude:all @-cn\nregexp:^q\\.\nkeyword:aa",
            more="one.example @cn\ntwo.example", all="three.example @cn\nfour.example", other="given.example &a @!cn\nkept.example",
            another="# not &a")
        self.assertEqual(self.sites(service("a"))["a"], "a.example c.example four.example given.example one.example =x.b.example")
        self.assertEqual(self.settled["a"].left_out, ["regexp:^q\\.", "keyword:aa"])

    def test_a_name_is_there_once(self):
        self.lists(a="example\nwww.example\nfull:example\nfull:b.test\nb.test\nfull:c.b.test\nfull:d.test")
        self.assertEqual(self.sites(service("a"))["a"], "b.test example =d.test")

    def test_advertising_is_left_out_with_what_is_under_it(self):
        self.lists(a="a.example\nads.example @ads\nfull:ads.example @cn\nx.ads.example")
        self.assertEqual(self.sites(service("a"))["a"], "a.example")

    def test_another_service_is_not_taken_along(self):
        self.lists(wide="wide.example\ninclude:narrow\ninclude:third\nfull:in.narrow.example", narrow="narrow.example", third="third.example")
        sites = self.sites(service("narrow"), service("wide", without=("narrow", "third")))
        self.assertEqual(sites, {"narrow": "narrow.example", "wide": "wide.example"})

    def test_what_the_table_says_of_a_list_has_to_be_so(self):
        self.lists(a="a.example", b="b.example\nc.example\nd.example @ads")
        self.assertEqual(self.sites(service("a", pick={"b": "b.example"}, own="e.example"))["a"], "a.example b.example e.example")
        self.refused("z.example is to be left out and is not there", service("a", drop="z.example"))
        self.refused("v2fly's b no longer has z.example", service("a", pick={"b": "z.example"}))
        self.refused("v2fly's b no longer has d.example", service("a", pick={"b": "d.example"}))
        self.refused("x.a.example is written by hand and v2fly has it", service("a", own="x.a.example"))
        self.refused("v2fly has no list c", service("a", lists=("c",)))
        self.refused("is no name of a site", service("a", own="A_b.example"))
        self.refused("a has no site", service("a", drop="a.example"))
        self.refused("b.example is not in a", service("a", site="b.example"))
        self.assertEqual(self.sites(service("a", site="www.a.example"))["a"], "a.example")

    def test_two_services_share_a_name_only_as_part_and_whole(self):
        self.lists(a="one.example\ntwo.example", b="two.example")
        self.refused("two.example is in a and in b", service("a"), service("b"))
        services = [service("a", drop="two.example", holds=("b",)), service("b")]
        self.assertEqual(self.sites(*services), {"a": "one.example two.example", "b": "two.example"})
        self.assertEqual(tool.wider(services, self.settled), {"a": [], "b": ["a"]})

    def test_what_is_under_another_service_is_told_and_a_ring_refused(self):
        self.lists(a="example", b="full:b.example\nc.test", c="full:x.c.test")
        services = [service("a"), service("b"), service("c", patterns=(r"^c[0-9]+\.example$".replace("example", r"b\.example"),))]
        self.sites(*services)
        self.assertEqual(tool.wider(services, self.settled), {"a": [], "b": ["a"], "c": ["a", "b"]})
        self.assertEqual(tool.depths({"a": [], "b": ["a"], "c": ["a", "b"]}), {"a": 0, "b": 1, "c": 2})
        self.lists(a="a.example\nfull:x.b.example", b="b.example\nfull:x.a.example")
        services = [service("a"), service("b")]
        self.sites(*services)
        with self.assertRaisesRegex(tool.Wrong, "a > b > a"):
            tool.wider(services, self.settled)

    def test_a_pattern_ends_with_a_whole_name(self):
        self.lists(a="a.example")
        self.assertEqual(self.sites(service("a", patterns=(r"^a[0-9]+\.cdn\.test$",)))["a"], r"a.example ~^a[0-9]+\.cdn\.test$")
        self.assertEqual(tool.tail(r"^a[0-9]+\.cdn\.test$"), "cdn.test")
        for pattern in (r"a\.cdn\.test$", r"^a\.cdn\.test", r"^a.cdn.test$", r"^a\.cdn\.(test|example)$"):
            self.refused("has to begin with", service("a", patterns=(pattern,)))

    def test_one_name_is_not_said_of_two_services(self):
        with self.assertRaisesRegex(tool.Wrong, "T Bank is what a and b are called"):
            tool.said_once([service("a", said="One, T-Bank"), service("b", said="T Bank")])
        tool.said_once([service("a", said="One, T-Bank"), service("b", said="Two", ru="Три")])


class Sources(Made):
    def test_a_file_is_the_one_the_lock_pins(self):
        self.lists(a="a.example")
        self.sites(service("a"))
        sources = self.sources()
        sources.read(tool.DLC, "data/a")
        self.lock.files = sources.taken
        self.lists(a="a.example\nevil.example")
        self.refused("data/a is not the file services.lock pins", service("a"))
        self.assertIn("evil", self.sources(moved=[tool.DLC]).read(tool.DLC, "data/a"))

    def test_the_lock_comes_back_as_it_was_written(self):
        lock = tool.Lock({tool.DLC: "a" * 40, tool.ICONS: "1.2.3", tool.CLDR: "4.5.6"}, {"x/data/a": "1" * 64},
                         ["192.0.2.0/24", "2001:db8::/32"], {tool.SITES_FILE: "2" * 64})
        self.write("services.lock", lock.text())
        self.assertEqual(tool.Lock.read(os.path.join(self.copies, "services.lock")), lock)

    def test_telegrams_page_is_the_list_of_networks_and_no_other(self):
        self.assertEqual(tool.ranges_of("91.108.4.0/22\n149.154.160.0/20\n2001:b28:f23d::/48\n"),
                         ["91.108.4.0/22", "149.154.160.0/20", "2001:b28:f23d::/48"])
        # A machine or a part beside the range it is in.
        for page in ("149.154.167.99/32\n149.154.160.0/20", "2001:b28:f23d::/48\n2001:b28:f23d:f001::a/128", ""):
            with self.assertRaises(tool.Wrong):
                tool.ranges_of(page)


class Marks(Made):
    def marks(self, licence=None, svg=MARK):
        icon = {"title": "A", "slug": "a", "hex": "000000", **({"license": {"type": licence}} if licence else {})}
        self.write(f"{tool.ICONS}/data/simple-icons.json", json.dumps([icon]))
        self.write(f"{tool.ICONS}/icons/a.svg", svg)
        return tool.marks_kotlin(["a"], self.sources())

    def test_a_mark_is_its_one_path(self):
        self.assertIn('const val A =\n        "M0 0h24v24z"\n', self.marks())
        for svg in (MARK.replace("24 24", "32 32"), MARK.replace("</svg>", '<path d="M1 1"/></svg>'), MARK.replace("M0", "$x")):
            with self.assertRaisesRegex(tool.Wrong, "a is not one path of 24 by 24"):
                self.marks(svg=svg)
        with self.assertRaisesRegex(tool.Wrong, "no b"):
            tool.marks_kotlin(["b"], self.sources())

    def test_the_numbers_of_a_path_can_be_read_one_way_only(self):
        def path(d):
            return tool.mark_path(MARK.replace("M0 0h24v24z", d), "a")
        self.assertEqual(path("M20.3 4.4a19.79 19.79 0 00-4.9-1.5.07.07 0 01.08.04,2 2 0 1 0 3 3z"),
                         "M20.3 4.4a19.79 19.79 0 0 0-4.9-1.5.07.07 0 0 1 .08.04 2 2 0 1 0 3 3z")
        self.assertEqual(path("M1,2 L 3 4 5-6zm1 1"), "M1 2L3 4 5-6zm1 1")
        for d in ("M0 0a1 1 0 20 1 1z", "M0 0l1z", "M0 0h1e3", "M0 0z1", "M0", "M0 0h", "L1 1", "M0 0b1"):
            with self.assertRaises(tool.Wrong, msg=d):
                path(d)

    def test_a_drawing_that_was_not_given_away_is_not_taken(self):
        self.marks("CC0-1.0")
        with self.assertRaisesRegex(tool.Wrong, "licence of its own"):
            self.marks("custom")


class CountryNames(Made):
    def table(self, **more):
        names = {"en": {"DE": "Germany", "GE": "Georgia", "GE-alt-variant": "Sakartvelo", "EU": "Union", "HK": "HK SAR", "HK-alt-short": "Hong Kong"},
                 "ru": {"DE": "Германия", "GE": "Грузия", "EU": "Союз", "HK": "Гонконг"},
                 "fa": {"DE": "آلمان", "GE": "گرجستان", "EU": "اتحادیه", "HK": "هنگ کنگ"},
                 "zh": {"DE": "德国", "GE": "格鲁吉亚", "EU": "欧盟", "HK": "香港"}}
        for language, countries in names.items():
            self.write(f"{tool.CLDR}/main/{language}/territories.json",
                       json.dumps({"main": {language: {"localeDisplayNames": {"territories": countries}}}}))
        table = {"codes": "DE GE EU HK", "short": {("HK", "en")}, "shown": {}, "said": {}, "unsaid": set(), "no_country": {"EU"}, "nowhere": "", **more}
        return tool.countries_kotlin(SimpleNamespace(**table), self.sources()).split('"""')[1].strip("\n").split("\n")

    def test_a_country_has_four_names_and_what_else_it_is_called(self):
        self.assertEqual(self.table(said={"DE": "Deutschland, Germany"}, nowhere="South America, 印度洋"), [
            "DE|Germany|Германия|آلمان|德国|Deutschland", "GE|Georgia|Грузия|گرجستان|格鲁吉亚|Sakartvelo",
            "EU|-Union|-Союз|-اتحادیه|-欧盟", "HK|Hong Kong|Гонконг|هنگ کنگ|香港|HK SAR", "|South America|印度洋"])
        self.assertEqual(self.table(shown={("DE", "en"): "FRG"}, unsaid={"Грузия"})[:2],
                         ["DE|FRG|Германия|آلمان|德国|Germany", "GE|Georgia|-Грузия|گرجستان|格鲁吉亚|Sakartvelo"])

    def test_what_would_not_be_read_back_is_refused(self):
        for more, words in (({"said": {"GE": "germany"}}, "germany is DE and GE"), ({"said": {"FR": "France"}}, "no country"),
                            ({"said": {"DE": "a|b"}}, None), ({"said": {"DE": '"$x"'}}, "cannot stand"),
                            ({"short": {("DE", "en")}}, "no short name of DE in en")):
            if words:
                with self.assertRaisesRegex(tool.Wrong, words):
                    self.table(**more)


class Kotlin(unittest.TestCase):
    def test_a_string_is_what_it_was(self):
        self.assertEqual(tool.quoted('a"b$c\\'), r'"a\"b\$c\\"')
        self.assertEqual(tool.raw_string(r"~^a\.b$"), '"""\n~^a\\.b$\n"""')
        for text in ("a $b", '"""', "${x}"):
            with self.assertRaises(tool.Wrong):
                tool.raw_string(text)
        lines = tool.wrapped(["word"] * 100).split("\n")
        self.assertTrue(len(lines) > 1 and all(len(line) <= tool.WIDTH for line in lines))
        self.assertEqual(" ".join(lines).split(), ["word"] * 100)


class Tree(unittest.TestCase):
    """The files in the tree, the lock and the table beside them."""

    def setUp(self):
        self.lock = tool.Lock.read(tool.LOCK)

    def test_the_files_are_what_was_made(self):
        self.assertEqual(tool.check(self.lock), [], "change catalogue.py and run `services.py make`, not the Kotlin")

    def test_an_edited_file_is_found_and_windows_line_ends_are_not_an_edit(self):
        with tempfile.TemporaryDirectory() as root:
            for name in self.lock.made:
                with open(os.path.join(tool.KOTLIN, name), "rb") as f:
                    text = f.read()
                os.makedirs(os.path.dirname(os.path.join(root, name)), exist_ok=True)
                with open(os.path.join(root, name), "wb") as f:
                    f.write(text.replace(b"\n", b"\r\n"))
            self.assertEqual(tool.check(self.lock, root), [])
            with open(os.path.join(root, tool.SITES_FILE), "ab") as f:
                f.write(b"// one more line\n")
            self.assertEqual(tool.check(self.lock, root), [tool.SITES_FILE])

    def test_the_lock_pins_all_that_the_table_names(self):
        self.assertRegex(self.lock.pins[tool.DLC], r"^[0-9a-f]{40}$")
        for source in (tool.ICONS, tool.CLDR):
            self.assertRegex(self.lock.pins[source], r"^\d+\.\d+\.\d+$")
        named = {f"{tool.DLC}/data/{name}" for one in catalogue.SERVICES for name in (*one.lists, *one.pick)}
        named |= {f"{tool.ICONS}/icons/{slug}.svg" for slug in catalogue.MARKS.split()}
        named |= {f"{tool.CLDR}/main/{language}/territories.json" for language in tool.LANGUAGES}
        self.assertEqual(named - set(self.lock.files), set())
        self.assertEqual(set(self.lock.made), {tool.SITES_FILE, tool.MARKS_FILE, tool.COUNTRIES_FILE})
        self.assertEqual(tool.ranges_of("\n".join(self.lock.ranges)), self.lock.ranges)

    def test_the_table_has_every_service_in_the_kotlin_and_no_other(self):
        with open(os.path.join(tool.KOTLIN, tool.SITES_FILE), encoding="utf-8") as f:
            there = re.findall(r'^        "([a-z0-9-]+)", (World|Russia|Iran|China), ', f.read(), re.M)
        self.assertEqual(there, [(one.id, one.part) for one in catalogue.SERVICES])
        self.assertEqual(len({one.id for one in catalogue.SERVICES}), len(catalogue.SERVICES))

    def test_check_says_it_by_its_answer(self):
        said = io.StringIO()
        with contextlib.redirect_stdout(said):
            sys_argv, tool.sys.argv = tool.sys.argv, ["services.py", "check"]
            try:
                tool.main()
            finally:
                tool.sys.argv = sys_argv
        self.assertIn("is what was made", said.getvalue())


if __name__ == "__main__":
    unittest.main()
