#!/usr/bin/env python3
"""judge.py's own tests: what it has to call wrong, and that its control reaches no server.

  python3 -I scripts/panels/test_judge.py
"""
import copy
import glob
import importlib.util
import json
import pathlib
import unittest

HERE = pathlib.Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location("judge", HERE / "judge.py")
judge = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(judge)

ENTRY = {"panel": "lab", "version": "1", "servers": ["ss", "vless-ws", "vless-reality"], "leftOut": ["tuic"]}
CUSTOMER = {"id": "customer", "expect": {"name": "Лаборатория", "support": "https://help.panel.test", "page": "https://www.panel.test",
                                         "announce": "Работы", "interval": 12, "total": 100 * 1024 ** 3, "expires": 1830297600}}
SEEN = {
    "imported": True, "failure": None, "refused": None, "leftOut": {"notSupported": 1, "damaged": 0, "thisDevice": 0},
    "says": {"name": "Лаборатория", "used": "0 B", "available": "100 GB", "expires": 1830297600, "interval": 12,
             "support": "https://help.panel.test", "page": "https://www.panel.test", "announce": "Работы"},
    "servers": [{"name": "vless-reality-lab|100.00GB", "scheme": "vless"}, {"name": "vless-ws", "scheme": "vless"}, {"name": "ss", "scheme": "ss"}],
}


class Compare(unittest.TestCase):
    def wrong(self, change=None, entry=ENTRY, item=CUSTOMER):
        seen = copy.deepcopy(SEEN)
        if change:
            change(seen)
        return judge.compare(entry, item, seen)

    def test_what_the_panel_was_told_is_not_wrong(self):
        self.assertEqual([], self.wrong())

    def test_each_word_of_the_list_counts(self):
        for key in ("name", "support", "page", "announce", "interval", "expires", "available"):
            with self.subTest(key):
                self.assertEqual(1, len(self.wrong(lambda s, k=key: s["says"].update({k: None}))))

    def test_a_missing_server_is_named(self):
        self.assertEqual(["vless-ws: open on the panel, and no such servers in the app"], self.wrong(lambda s: s["servers"].pop(1)))

    def test_a_server_shown_twice_is_wrong(self):
        self.assertEqual(["ss: open on the panel, and 2 such servers in the app"], self.wrong(lambda s: s["servers"].append(s["servers"][2])))

    def test_a_server_the_panel_does_not_have_is_wrong(self):
        self.assertEqual(["'other': a server the panel does not have"], self.wrong(lambda s: s["servers"].append({"name": "other", "scheme": "ss"})))

    def test_a_server_the_app_refuses_is_wrong(self):
        self.assertEqual(["ss: the app does not connect it: why"], self.wrong(lambda s: s["servers"][2].update(refusal="why")))

    def test_a_kind_the_app_has_learnt_has_to_leave_the_list_of_the_others(self):
        def learnt(seen):
            seen["servers"].append({"name": "tuic", "scheme": "tuic"})
            seen["leftOut"]["notSupported"] = 0
        self.assertEqual(2, len(self.wrong(learnt)))

    def test_a_line_left_out_without_a_word_is_wrong(self):
        self.assertEqual(1, len(self.wrong(lambda s: s["leftOut"].update(notSupported=0))))
        self.assertEqual(1, len(self.wrong(lambda s: s["leftOut"].update(damaged=1))))

    def test_a_server_written_in_several_forms_is_as_many_lines(self):
        three = {**ENTRY, "leftOutLines": 3}
        self.assertEqual([], self.wrong(lambda s: s["leftOut"].update(notSupported=3), entry=three))
        self.assertEqual(["1 lines left out as unknown, and the panel's list has 3 of such kinds"], self.wrong(entry=three))

    def test_a_list_that_was_not_added_is_wrong_once(self):
        self.assertEqual(["the app added nothing: Http 500"], self.wrong(lambda s: s.update(imported=False, failure="Http 500")))

    def test_a_list_of_an_ended_customer_may_have_to_fail(self):
        item = {"id": "ended", "expect": {"failure": "Rejected"}}
        self.assertEqual([], self.wrong(lambda s: s.update(failure="Rejected", imported=False, servers=[]), item=item))
        self.assertEqual(["this has to be a failure (Rejected), and the app says Empty"],
                         self.wrong(lambda s: s.update(failure="Empty", imported=False, servers=[]), item=item))

    def test_a_second_device_has_to_be_refused(self):
        item = {"id": "second device", "expect": {"refused": "LimitReached"}}

        def refused(seen):
            seen.update(refused="LimitReached", imported=False, servers=[])
        self.assertEqual([], self.wrong(refused, item=item))
        self.assertEqual(2, len(self.wrong(item=item)))

    def test_a_working_subscription_is_never_quoted(self):
        def change(seen):
            seen["says"]["page"] = "https://www.panel.test/secret"
            seen["servers"][0].update(refusal="no way to 203.0.113.9 for a.example", kind="reality", shape="raw")
        said = self.wrong(change, entry={"panel": "live", "version": "", "quiet": True})
        self.assertEqual(["the page: not what the panel says", "reality raw: the app does not connect it: no way to … for …"], said)


class Sizes(unittest.TestCase):
    def test_traffic_is_written_as_the_app_writes_it(self):
        for amount, text in ((512, "512 B"), (5 * 1024 ** 3, "5.0 GB"), (100 * 1024 ** 3, "100 GB"), (1536 * 1024 ** 2, "1.5 GB"), (3 * 1024 ** 5, "3072 TB")):
            self.assertEqual(text, judge.size(amount))


class Control(unittest.TestCase):
    def test_no_config_the_app_writes_keeps_its_servers_address(self):
        files = glob.glob(str(HERE.parents[1] / "sharedUI/src/jvmTest/resources/reference-configs/*core-*.json"))
        self.assertGreater(len(files), 30)
        for file in files:
            with self.subTest(pathlib.Path(file).name):
                # Some of the examples stand at the very address the control uses: each gets one of its own first.
                config = json.loads(pathlib.Path(file).read_text().replace(judge.NOBODY, "198.51.100.7"))
                line = json.dumps(judge.nowhere(config)["outbounds"][0])
                self.assertIn(judge.NOBODY, line)
                settings = config["outbounds"][0]["settings"]
                servers = [settings, *settings.get("vnext", []), *settings.get("servers", [])]
                for address in {p["address"] for p in servers if "address" in p}:
                    self.assertNotIn(f'"address": "{address}"', line)


if __name__ == "__main__":
    unittest.main()
