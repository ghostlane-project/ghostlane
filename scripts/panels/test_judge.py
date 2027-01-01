#!/usr/bin/env python3
"""judge.py's own tests: what it has to call wrong, and that its control reaches no server.

  python3 -I scripts/panels/test_judge.py
"""
import copy
import glob
import importlib.util
import json
import pathlib
import os
import tempfile
import types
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

    def test_the_new_kinds_are_held_to_the_panels_names_like_the_others(self):
        tags = ["tuic", "anytls", "wireguard", "amneziawg", "masque"]
        entry = {"panel": "lab", "version": "1", "servers": tags, "leftOut": []}

        def seen(names):
            return lambda s: s.update(leftOut={"notSupported": 0, "damaged": 0, "thisDevice": 0},
                                      servers=[{"name": n, "scheme": "x"} for n in names])
        self.assertEqual([], self.wrong(seen([f"{t}-lab" for t in tags]), entry=entry))
        self.assertEqual(["masque: open on the panel, and no such servers in the app"], self.wrong(seen(tags[:-1]), entry=entry))

    def test_a_list_beside_the_customers_has_its_own_servers(self):
        item = {"id": "wireguard file", "expect": {}, "servers": ["x.panel.test"]}

        def file(*names):
            return lambda s: s.update(leftOut={"notSupported": 0, "damaged": 0, "thisDevice": 0},
                                      servers=[{"name": n, "scheme": "wireguard"} for n in names])
        self.assertEqual([], self.wrong(file("x.panel.test"), item=item))
        for names in ((), ("x.panel.test", "x.panel.test"), ("other",)):
            with self.subTest(names=names):
                self.assertEqual(1, len(self.wrong(file(*names), item=item)))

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


class Groups(unittest.TestCase):
    ITEM = {"id": "clash", "servers": ["ss", "vless-ws"], "whole": True, "sets": 1,
            "groups": [{"name": "Lab", "kind": "SELECT", "members": ["Fast", "DIRECT"]},
                       {"name": "Fast", "kind": "FASTEST", "members": ["*"]}]}

    def seen(self):
        def to(kind, name):
            return {"to": kind, "name": name}
        return {
            "servers": [{"name": "ss-lab"}, {"name": "vless-ws-lab"}], "groupsLeftOut": {},
            "session": {"config": "g0/3.core.json", "port": 1, "converter": True, "leftOut": {}},
            "groups": [{"name": "Lab", "kind": "SELECT", "members": [to("group", "Fast"), to("direct", "DIRECT")]},
                       {"name": "Fast", "kind": "FASTEST", "members": [to("server", "vless-ws-lab"), to("server", "ss-lab")]}],
        }

    def wrong(self, change=None, item=None):
        seen = self.seen()
        if change:
            change(seen)
        return judge.compare_groups(item or self.ITEM, seen)

    def test_what_the_lab_wrote_is_not_wrong(self):
        self.assertEqual([], self.wrong())

    def test_a_member_short_or_a_kind_changed_is_wrong(self):
        self.assertEqual(1, len(self.wrong(lambda s: s["groups"][1]["members"].pop())))
        self.assertEqual(1, len(self.wrong(lambda s: s["groups"][1].update(kind="FIRST_ALIVE"))))
        self.assertEqual(1, len(self.wrong(lambda s: s["groups"].pop())))

    def test_what_is_left_out_is_wrong(self):
        self.assertEqual(1, len(self.wrong(lambda s: s.update(groupsLeftOut={"rule": 1}))))
        self.assertEqual(1, len(self.wrong(lambda s: s["session"].update(leftOut={"server": 1}))))

    def test_the_members_of_kinds_the_app_does_not_carry_may_be_left_out_and_no_more(self):
        item = {**self.ITEM, "others": ["hysteria"],
                "groups": [{"name": "Lab", "kind": "SELECT", "members": ["Fast", "*"]}, self.ITEM["groups"][1]]}

        def left(out):
            def change(seen):
                seen["groups"][0]["members"] = [seen["groups"][0]["members"][0], *seen["groups"][1]["members"]]
                seen["groupsLeftOut"] = out
            return change

        self.assertEqual([], self.wrong(left({"member": 2}), item=item))
        for out in ({"member": 3}, {"member": 1}, {"member": 2, "rule": 1}, {}):
            self.assertEqual(1, len(self.wrong(left(out), item=item)), out)

    def test_without_a_converter_the_sets_rule_is_the_one_thing_missing(self):
        def without(left):
            return lambda s: s["session"].update(converter=False, leftOut=left)
        self.assertEqual([], self.wrong(without({"RULE-SET": 1})))
        self.assertEqual(1, len(self.wrong(without({}))))

    def test_a_list_that_has_to_go_by_rules_and_does_not(self):
        self.assertEqual(["the app does not go by the list's rules"], self.wrong(lambda s: s.pop("groups")))
        self.assertEqual(["the app writes no session: why"], self.wrong(lambda s: s.update(session={"refusal": "why"})))

    def test_a_list_with_nothing_to_go_by_must_not_go_by_rules(self):
        item = {"id": "clash", "servers": ["ss"], "groups": None}
        self.assertEqual(1, len(self.wrong(item=item)))
        self.assertEqual([], self.wrong(lambda s: s.pop("groups"), item=item))

    def test_a_template_that_is_not_ours_is_only_held_to_going_by_rules(self):
        item = {"id": "clash", "servers": ["ss"], "groups": "any"}
        self.assertEqual([], self.wrong(lambda s: s["session"].update(leftOut={"rule": 3}), item=item))
        self.assertEqual(1, len(self.wrong(lambda s: s.update(groups=[]), item=item)))


class Kept(unittest.TestCase):
    def test_nothing_of_a_working_subscription_is_kept(self):
        with tempfile.TemporaryDirectory() as folder:
            args = types.SimpleNamespace(keep=folder, client="false")
            judge.keep(args, {"panel": "proofkit", "quiet": True}, "1", {})
            self.assertEqual([], os.listdir(folder))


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
                if config["outbounds"][0]["protocol"] == "wireguard":
                    for peer in settings["peers"]:
                        self.assertNotIn(f'"{peer["endpoint"]}"', line)
                    continue
                servers = [settings, *settings.get("vnext", []), *settings.get("servers", [])]
                for address in {p["address"] for p in servers if "address" in p}:
                    self.assertNotIn(f'"address": "{address}"', line)

    def test_a_wireguard_server_moves_by_its_endpoint_and_keeps_the_tunnels_addresses(self):
        for endpoint in ("server.example:51820", "203.0.113.9:51820", "[2001:db8::1]:51820"):
            with self.subTest(endpoint):
                settings = {"address": ["10.0.0.2/32"], "peers": [{"publicKey": "k", "endpoint": endpoint}]}
                config = {"outbounds": [{"protocol": "wireguard", "settings": settings}]}
                changed = judge.nowhere(config)["outbounds"][0]["settings"]
                self.assertEqual(f"{judge.NOBODY}:51820", changed["peers"][0]["endpoint"])
                self.assertEqual(["10.0.0.2/32"], changed["address"])
                self.assertEqual(endpoint, settings["peers"][0]["endpoint"])

    def test_every_server_of_a_session_is_moved_and_nothing_else(self):
        config = {"outbounds": [{"protocol": "vless", "settings": {"address": "a.example", "port": 1}},
                                {"protocol": "trojan", "settings": {"servers": [{"address": "b.example"}]}},
                                {"protocol": "freedom"}, {"protocol": "blackhole"},
                                {"protocol": "dns", "settings": {"rewriteAddress": "1.1.1.1"}}]}
        line = json.dumps(judge.nowhere_all(config))
        self.assertNotIn(".example", line)
        self.assertIn('"rewriteAddress": "1.1.1.1"', line)
        self.assertEqual("a.example", config["outbounds"][0]["settings"]["address"])
        with self.assertRaises(ValueError):
            judge.nowhere_all({"outbounds": [{"protocol": "freedom"}]})

    def test_a_config_with_no_server_or_two_is_no_control(self):
        for peers in ([], [{"endpoint": "a.example:1"}, {"endpoint": "b.example:1"}]):
            with self.subTest(len(peers)), self.assertRaises(ValueError):
                judge.nowhere({"outbounds": [{"protocol": "wireguard", "settings": {"peers": peers}}]})


if __name__ == "__main__":
    unittest.main()
