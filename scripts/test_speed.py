#!/usr/bin/env python3
"""The speed table without a measurement: what card.py and barometer.py make of numbers, and that every line has settings."""
import copy
import json
import os
import re
import socket
import sys
import tempfile
import threading
import time
import unittest

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "speed")
sys.path.insert(0, HERE)
import barometer  # noqa: E402
import card  # noqa: E402
import lines  # noqa: E402
import speed  # noqa: E402

KEYS = dict(private="PRIVATE", public="PUBLIC", short_id="ab12cd34", uuid="b831381d-6324-4d53-ad4f-8cda48b30811", password="secret",
            ss_key="AAAAAAAAAAAAAAAAAAAAAA==", cert="/c", cert_key="/k", cert_sha256="ab" * 32, target="127.0.0.1:9")
ONE = dict(many_gbit=3.0, down_gbit=3.0, up_gbit=3.0, page_ms=50.0, down_cpu=2.0, up_cpu=2.0, many_cpu=2.0, rest_mib=5.0, peak_mib=10.0,
           open_mib=20.0, starting_mib=6.0, start_ms=20.0)


def engine(failed=0, tries=3, **changed):
    return {"tries": [dict(ONE, **changed) for _ in range(tries)], "failed": failed}


def results(**engines):
    table = {"ghostlane": engine(many_gbit=6.6, down_cpu=1.0), "singbox": engine(), "xray": engine(), "mihomo": engine()}
    table.update(engines)
    return {"reality": table}


def a_card(found, version="1.0.999"):
    return card.card(version, "https://example.com/run", found, speed.engines())


class Card(unittest.TestCase):
    def row(self, text, name):
        return next(line for line in text.splitlines() if line.startswith("| %s |" % name))

    def test_the_best_is_bold_whoever_it_belongs_to(self):
        text = a_card(results(xray=engine(up_gbit=4.0), mihomo=engine(up_gbit=3.95)))
        self.assertIn("| **6.6** | 3.0 | 3.0 | 3.0 |", self.row(text, "Eight downloads at once, Gbit/s"))
        # 3.95 is level with 4.0 and as bold; both read 4.0 (Python rounds the half to the even digit).
        self.assertRegex(self.row(text, "Upload, Gbit/s"), r"\| 3\.0 \| 3\.0 \| \*\*4\.0\*\* \| \*\*(3\.9|4\.0)\*\* \|")

    def test_the_sentence_is_there_only_when_it_is_true(self):
        self.assertIn("Ghostlane is 2.2 times as fast as the next engine, and a gigabyte costs it 50 % of the processor time.", a_card(results()))
        self.assertNotIn("as fast as the next", a_card(results(xray=engine(many_gbit=6.5))))
        self.assertNotIn("as fast as the next", a_card(results(xray=engine(down_cpu=1.05))))

    def test_what_an_engine_does_not_have_is_a_dash(self):
        text = a_card(results(singbox={"tries": [], "failed": 2}))
        self.assertIn("| – |", self.row(text, "One download, Gbit/s"))

    def test_without_our_own_first_line_there_is_no_table(self):
        self.assertIsNone(a_card(results(ghostlane={"tries": [], "failed": 2})))

    def test_words_of_a_result_never_reach_the_page(self):
        found = results()
        found["reality"]["xray"]["tries"][0]["note"] = "<script>"
        found["reality"]["xray"]["tries"][1]["many_gbit"] = "<script>"
        found["reality"]["xray"]["why"] = "<script>"
        self.assertNotIn("<script>", a_card(found))

    def test_memory_is_told_in_megabytes(self):
        self.assertIn("| 5.2 |", self.row(a_card(results()), "Memory at rest, MB").replace("**", ""))


class Barometer(unittest.TestCase):
    def test_the_same_twice_is_nothing(self):
        text, stop = barometer.summary(results(previous=engine(many_gbit=6.6, down_cpu=1.0)))
        self.assertIn("Nothing changed", text)
        self.assertFalse(stop)

    def test_slower_is_worse_and_less_memory_is_better(self):
        text, stop = barometer.summary(results(previous=engine(many_gbit=8.0, down_cpu=1.0, peak_mib=15.0)))
        self.assertIn("1 worse, 1 better.", text)
        self.assertFalse(stop, "a person looks at it, the release goes on")

    def test_one_slow_try_is_no_change(self):
        found = results(previous=engine(many_gbit=6.6, down_cpu=1.0))
        found["reality"]["ghostlane"]["tries"][0]["many_gbit"] = 2.0
        self.assertIn("Nothing changed", barometer.summary(found)[0])

    def test_a_line_only_we_fail_on_stops_the_release(self):
        text, stop = barometer.summary(results(ghostlane={"tries": [], "failed": 2}))
        self.assertIn("**Broken: VLESS + Reality**", text)
        self.assertTrue(stop)

    def test_a_line_nobody_carries_says_nothing_of_us(self):
        nothing = {"tries": [], "failed": 2}
        self.assertFalse(barometer.summary({"reality": {e: copy.deepcopy(nothing) for e in ("ghostlane", "singbox", "xray", "mihomo")}})[1])


class Carried(unittest.TestCase):
    """The load and what answers it, without an engine between them."""

    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory()
        cls.ip, speed.PAYLOAD_IP = speed.PAYLOAD_IP, "127.0.0.1"
        cls.socks, speed.socks = speed.socks, lambda port, timeout: socket.create_connection(("127.0.0.1", port), timeout=timeout)
        cls.port = speed.free_ports(1)[0]
        threading.Thread(target=speed.payload, args=(cls.port, cls.folder.name), daemon=True).start()
        for _ in range(200):
            if speed.answers(cls.port):
                return
            time.sleep(0.02)
        raise AssertionError("the payload does not answer")

    @classmethod
    def tearDownClass(cls):
        speed.PAYLOAD_IP, speed.socks = cls.ip, cls.socks
        cls.folder.cleanup()

    def test_what_follows_a_handshake_looks_like_tls_to_whoever_carries_it(self):
        with speed.through(self.port, 5, "D", tls=True) as conn:
            self.assertEqual("TLSv1.3", conn.version())
            stream = speed.read_exactly(speed.raw(conn), 5 * speed.RECORD)
        sizes = []
        while len(stream) > 5:  # the two session tickets, then full records
            self.assertEqual(b"\x17\x03\x03", stream[:3])
            sizes.append(5 + int.from_bytes(stream[3:5], "big"))
            stream = stream[sizes[-1]:]
        self.assertIn(speed.RECORD, sizes)

    def test_both_ways_move_and_stop(self):
        for order in "DU":
            for tls in (False, True):
                load = speed.Load(self.port, order, 2, tls)
                time.sleep(0.3)
                load.stop()
                self.assertEqual([], load.failed)
                self.assertTrue(all(moved > speed.RECORD for moved in load.moved), (order, tls, load.moved))

    def test_a_page_comes_whole(self):
        for tls in (False, True):
            with speed.through(self.port, 5, "P", tls) as conn:
                self.assertEqual(speed.PAGE, len(speed.read_exactly(speed.raw(conn), speed.PAGE)))


class Releases(unittest.TestCase):
    def test_the_one_before(self):
        known = ["1.0.557", "1.0.99", "1.0.555", "1.1.0"]
        self.assertEqual("1.0.557", speed.before("1.0.558", known))
        self.assertEqual("1.0.555", speed.before("1.0.557", known))
        self.assertIsNone(speed.before("1.0.99", known))


class Settings(unittest.TestCase):
    def test_every_engine_has_settings_for_every_line(self):
        with tempfile.TemporaryDirectory() as folder:
            for name in speed.CLIENTS:
                for line in [*lines.LINES, lines.PLAIN, lines.LISTS]:
                    command = lines.command(name, "program", line, 4430, KEYS, 1080, folder, "/lists")
                    self.assertIn("program", command)
                    path = "%s/%s.json" % (folder, name)
                    self.assertEqual(0o600, os.stat(path).st_mode & 0o777)
                    with open(path) as f:
                        text = json.dumps(json.load(f))
                    self.assertIn("4430", text)
                    self.assertEqual(line == lines.LISTS, "/lists" in text + " ".join(command), (name, line))

    def test_every_program_is_held_to_its_sum(self):
        for name, one in speed.engines().items():
            if name == "ghostlane":
                continue
            self.assertTrue(one["url"].startswith("https://github.com/%s/releases/download/" % one["repo"]), name)
            self.assertIn(one["version"], one["url"])
            for value in one.get("files", {"": one.get("sha256")}).values():
                self.assertRegex(value, re.compile(r"\A[0-9a-f]{64}\Z"))


if __name__ == "__main__":
    unittest.main()
