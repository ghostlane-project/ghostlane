#!/usr/bin/env python3
"""The speed table without a measurement: what card.py and barometer.py make of numbers, and that every line has settings."""
import contextlib
import copy
import io
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from unittest import mock

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "speed")
sys.path.insert(0, HERE)
import barometer  # noqa: E402
import card  # noqa: E402
import hours  # noqa: E402
import hours_file  # noqa: E402
import lines  # noqa: E402
import speed  # noqa: E402

KEYS = dict(private="PRIVATE", public="PUBLIC", short_id="ab12cd34", uuid="b831381d-6324-4d53-ad4f-8cda48b30811", password="secret",
            ss_key="AAAAAAAAAAAAAAAAAAAAAA==", cert="/c", cert_key="/k", cert_sha256="ab" * 32, target="127.0.0.1:9", relay_port=3478,
            wg_client=["CLIENT+KEY=", "CLIENT/PUB="], wg_server=["SERVER+KEY=", "SERVER/PUB="], wg_header="HEADER+KEY=",
            room="https://room.example.com:4430/speed", room_key="cd" * 32)
ONE = dict(many_gbit=3.0, down_gbit=3.0, up_gbit=3.0, page_ms=50.0, down_cpu=2.0, up_cpu=2.0, many_cpu=2.0, rest_mib=5.0, peak_mib=10.0,
           open_mib=20.0, starting_mib=6.0, start_ms=20.0, call_ms=5.0, open_cpu=1.0, far_page_ms=300.0, far_mbit=250.0, far_cpu=2.0)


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
        self.assertIn("Ghostlane is 2.2 times as fast on VLESS + Reality as the next engine, and a gigabyte costs it 50 % of the processor time.", a_card(results()))
        self.assertNotIn("times as fast", a_card(results(xray=engine(many_gbit=6.5))))
        self.assertNotIn("times as fast", a_card(results(xray=engine(down_cpu=1.05))))

    def test_what_an_engine_does_not_have_is_a_dash(self):
        text = a_card(results(singbox={"tries": [], "failed": 2}))
        self.assertIn("| – |", self.row(text, "One download, Gbit/s"))

    def test_a_line_we_failed_on_stays_on_the_page_with_a_dash(self):
        found = results()
        found["trojan"] = dict(copy.deepcopy(found["reality"]), ghostlane={"tries": [], "failed": 2})
        self.assertIn("| Trojan + TLS | – | **3.0** |", a_card(found))

    def test_a_release_without_our_own_first_line_has_no_table(self):
        with tempfile.TemporaryDirectory() as folder:
            with open(folder + "/results.json", "w") as f:
                json.dump({"lines": results(ghostlane={"tries": [], "failed": 2})}, f)
            done = subprocess.run([sys.executable, "-I", os.path.join(HERE, "card.py"), "1.0.999", "https://example.com/run",
                                   folder + "/results.json"], capture_output=True, text=True)
        self.assertEqual((1, ""), (done.returncode, done.stdout))

    def test_a_run_of_some_lines_has_the_table_of_those(self):
        with tempfile.TemporaryDirectory() as folder:
            for lines, words in (({"trojan": results()["reality"]}, "| Trojan + TLS | "), ({"relay": {"ghostlane": engine()}}, "Ghostlane's own")):
                with open(folder + "/results.json", "w") as f:
                    json.dump({"lines": lines}, f)
                done = subprocess.run([sys.executable, "-I", os.path.join(HERE, "card.py"), "--some", "1.0.999", "https://example.com/run",
                                       folder + "/results.json"], capture_output=True, text=True)
                self.assertEqual((0, ""), (done.returncode, done.stderr))
                self.assertIn(words, done.stdout)

    def test_the_command_on_the_page_measures_the_release_of_the_page(self):
        text = a_card(results())
        self.assertIn("--branch v1.0.999 ", text)
        self.assertIn("speed.py run --version 1.0.999 --quick", text)
        self.assertNotIn("/blob/main/", text)

    def test_the_page_of_a_release_begins_with_its_picture(self):
        with tempfile.TemporaryDirectory() as folder:
            with open(folder + "/results.json", "w") as f:
                json.dump({"lines": dict(results(), lists={"ghostlane": engine(rest_mib=10.0)})}, f)
            run = [sys.executable, "-I", os.path.join(HERE, "card.py"), "1.0.999", "https://example.com/run", folder + "/results.json"]
            text = subprocess.run(run, capture_output=True, text=True, check=True).stdout
            some = subprocess.run(run[:3] + ["--some"] + run[3:], capture_output=True, text=True, check=True).stdout
        self.assertTrue(text.startswith('## How fast it is\n\n<a href="https://ghostlane-project.github.io/benchmarks/">\n<picture>\n'), text[:200])
        self.assertIn('srcset="https://ghostlane-project.github.io/benchmarks-card/1.0.999/card-en-dark.svg"', text)
        self.assertIn('<img alt="Ghostlane 1.0.999: memory with the large list 10.5 MB, memory with eight downloads 10.5 MB, '
                      'eight downloads 6.6 Gbit/s" src="https://ghostlane-project.github.io/benchmarks-card/1.0.999/card-en-light.svg">', text)
        self.assertNotIn("<picture>", some)
        self.assertNotIn("<picture>", a_card(results()))

    def test_what_the_load_itself_can_do_is_said_for_the_machine_of_the_first_table(self):
        with tempfile.TemporaryDirectory() as folder:
            files = []
            for line, speeds in (("trojan", (30.0, 31.0, 32.0)), ("reality", (140.0, 141.0, 150.0))):
                files.append("%s/%s.json" % (folder, line))
                with open(files[-1], "w") as f:
                    json.dump({"ceiling": dict(zip(("down_gbit", "up_gbit", "many_gbit"), speeds)), "lines": {line: results()["reality"]}}, f)
            self.assertIn("moved 140 Gbit/s down, 141 up and 150 in eight downloads", card.whole("1.0.999", None, files, speed.engines()))

    def test_words_of_a_result_never_reach_the_page(self):
        found = results()
        found["reality"]["xray"]["tries"][0]["note"] = "<script>"
        found["reality"]["xray"]["tries"][1]["many_gbit"] = "<script>"
        found["reality"]["xray"]["why"] = "<script>"
        self.assertNotIn("<script>", a_card(found))

    def test_our_own_transports_have_a_table_of_their_own(self):
        found = results()
        self.assertNotIn("Ghostlane's own", a_card(found))
        found["relay"] = {"ghostlane": engine(down_gbit=1.234, down_cpu=2.5), "previous": engine(down_gbit=1.0)}
        text = a_card(found)
        self.assertIn("| Hysteria 2 through a TURN relay | 1234 | 3000 | 3000 | 2.50 | 2.00 | 10.5 |", text)
        self.assertEqual(2, text.count("| Hysteria 2 through a TURN relay |"), "its table, and against the release before")
        self.assertIn("+23 %", text)

    def test_vpn_mode_stands_with_the_first_line_and_not_among_the_protocols(self):
        found = results()
        self.assertNotIn("| VPN mode", a_card(found))
        found["vpn"] = copy.deepcopy(found["reality"])
        text = a_card(found)
        self.assertIn("| **6.6** | 3.0 | 3.0 | 3.0 |", self.row(text, "VPN mode: eight downloads at once, Gbit/s"))
        page, by_protocol = text.split("Every number by protocol")
        self.assertNotIn("| VLESS + Reality, VPN mode |", page)
        self.assertIn("| VLESS + Reality, VPN mode |", by_protocol)

    def test_memory_is_told_in_megabytes(self):
        self.assertIn("| 5.2 |", self.row(a_card(results()), "Memory at rest, MB").replace("**", ""))


class Barometer(unittest.TestCase):
    SAME = dict(many_gbit=6.6, down_cpu=1.0)

    def test_the_same_twice_is_nothing(self):
        text, stop, worse = barometer.summary(results(previous=engine(**self.SAME)))
        self.assertIn("Nothing changed", text)
        self.assertFalse(stop or worse)

    def test_slower_than_the_release_before_holds_the_release(self):
        found = results(previous=engine(many_gbit=8.0, down_cpu=1.0, peak_mib=15.0))
        text, stop, worse = barometer.summary(found)
        self.assertIn("1 worse, 1 better.", text)
        self.assertIn("| VLESS + Reality | Eight downloads at once, Gbit/s | 8.0 | 6.6 | -18 % | **worse**, not measured again |", text)
        self.assertEqual((False, True), (stop, worse))
        self.assertEqual((False, True), barometer.summary(found, found)[1:])

    def test_what_is_worse_only_once_holds_nothing_and_is_told(self):
        found, again = results(previous=engine(many_gbit=8.0, down_cpu=1.0)), results(previous=engine(many_gbit=6.5, down_cpu=1.0))
        text, stop, worse = barometer.summary(found, again)
        self.assertIn("not the second time (+2 %)", text)
        self.assertIn("0 worse, 0 better.", text)
        self.assertFalse(stop or worse)

    def test_slower_than_another_engine_holds_the_release_too(self):
        found = results(previous=engine(**self.SAME), xray=engine(up_gbit=3.5), mihomo=engine(up_gbit=4.0))
        text, stop, worse = barometer.summary(found)
        self.assertIn("| VLESS + Reality | Upload, Gbit/s | mihomo | 4.0 | 3.0 | -25 % | **worse**, not measured again |", text)
        self.assertNotIn("| xray |", text, "the best of them is what it is held against")
        self.assertEqual((False, True), (stop, worse))
        self.assertFalse(barometer.summary(results(previous=engine(**self.SAME), xray=engine(up_gbit=3.05)))[2], "three per cent is level")

    def test_a_number_a_version_may_have_worse_is_let_through_with_its_reason(self):
        found = results(previous=engine(many_gbit=8.0, down_cpu=1.0))
        text, _, worse = barometer.summary(found, found, {"reality many_gbit": "a safer handshake"})
        self.assertIn("worse, accepted: a safer handshake", text)
        self.assertFalse(worse)
        with open(os.path.join(HERE, "accepted.json")) as f:
            for version, numbers in json.load(f).items():
                self.assertRegex(version, r"^1\.0\.[0-9]+$")
                for name, reason in numbers.items():
                    line, number = name.split(" ")
                    self.assertIn(line, [*lines.LINES, *lines.OWN, lines.VPN, lines.PLAIN, lines.LISTS])
                    self.assertIn(number, card.NUMBERS)
                    self.assertTrue(reason.strip())

    def test_one_slow_try_is_no_change(self):
        found = results(previous=engine(**self.SAME))
        found["reality"]["ghostlane"]["tries"][0]["many_gbit"] = 2.0
        self.assertIn("Nothing changed", barometer.summary(found)[0])

    def test_tries_on_both_sides_of_the_middle_are_no_change(self):
        found = results(previous=engine(**self.SAME))
        for number, speed_of_one in enumerate((3.0, 3.2, 6.7)):
            found["reality"]["ghostlane"]["tries"][number]["many_gbit"] = speed_of_one
        self.assertFalse(barometer.summary(found)[2])

    def test_a_line_only_we_fail_on_stops_the_release(self):
        text, stop, _ = barometer.summary(results(ghostlane={"tries": [], "failed": 2}))
        self.assertIn("**Broken: VLESS + Reality**", text)
        self.assertTrue(stop)

    def test_one_failed_try_is_told_and_holds_nothing(self):
        text, stop, _ = barometer.summary(results(ghostlane=engine(failed=1, tries=4)))
        self.assertIn("**Failed once: VLESS + Reality** (1 of its tries failed, 4 carried)", text)
        self.assertFalse(stop)

    def test_two_failed_tries_stop_the_release(self):
        self.assertTrue(barometer.summary(results(ghostlane=engine(failed=2, tries=3)))[1])

    def test_a_number_the_new_engine_has_no_more_holds_the_release(self):
        mute = engine(**self.SAME)
        for one in mute["tries"]:
            del one["call_ms"]
        text, stop, worse = barometer.summary(results(ghostlane=mute, previous=engine(**self.SAME)))
        self.assertIn("**No number: VLESS + Reality, A call's packet", text)
        self.assertEqual((True, False), (stop, worse))
        # It had one the second time, or nobody has one.
        self.assertFalse(barometer.summary(results(ghostlane=mute), results())[1])
        self.assertFalse(barometer.summary({"reality": {name: mute for name in ("ghostlane", "xray")}})[1])
        self.assertEqual([("reality", "call_ms", "singbox")], barometer.lacking(results(ghostlane=mute)))

    def test_our_own_line_that_the_release_before_carried_stops_the_release(self):
        self.assertTrue(barometer.summary({"relay": {"ghostlane": {"tries": [], "failed": 2}, "previous": engine()}})[1])

    def test_a_line_nobody_carries_says_nothing_of_us(self):
        nothing = {"tries": [], "failed": 2}
        self.assertFalse(barometer.summary({"reality": {e: copy.deepcopy(nothing) for e in ("ghostlane", "singbox", "xray", "mihomo")}})[1])

    def test_the_job_is_told_what_to_measure_again_and_what_holds(self):
        def told(*words, **outside):
            done = subprocess.run([sys.executable, "-I", os.path.join(HERE, "barometer.py"), *words], capture_output=True, text=True,
                                  env=dict(os.environ, **outside))
            self.assertEqual((0, ""), (done.returncode, done.stderr))
            return done.stdout

        with tempfile.TemporaryDirectory() as folder:
            good, bad = folder + "/good.json", folder + "/bad.json"
            for name, many in ((good, 6.6), (bad, 8.0)):
                with open(name, "w") as f:
                    json.dump({"lines": results(previous=engine(many_gbit=many, down_cpu=1.0), xray=engine(up_gbit=3.0 if many < 7 else 4.0))}, f)
            self.assertEqual("", told("--suspects", good))
            self.assertEqual("reality ghostlane,previous,xray\n", told("--suspects", bad))
            for again, said in (([], "true"), ([good], "false"), ([bad], "true")):
                with open(folder + "/said", "w"):
                    pass
                told("--version", "", bad, "--again", *again, GITHUB_OUTPUT=folder + "/said")
                with open(folder + "/said") as f:
                    self.assertEqual("broken=false\nworse=%s\n" % said, f.read())


class Carried(unittest.TestCase):
    """The load and what answers it, without an engine between them."""

    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory()
        cls.ip, speed.PAYLOAD_IP = speed.PAYLOAD_IP, "127.0.0.1"
        cls.port = speed.free_ports(1)[0]
        threading.Thread(target=speed.payload, args=(cls.port, cls.folder.name), daemon=True).start()
        for _ in range(200):
            if speed.answers(cls.port):
                return
            time.sleep(0.02)
        raise AssertionError("the payload does not answer")

    @classmethod
    def tearDownClass(cls):
        speed.PAYLOAD_IP = cls.ip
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

    def test_new_connections_are_counted(self):
        self.assertGreaterEqual(speed.opened(self.port, 0.3), speed.MANY_NEW)

    def called(self, socks=0):
        said = io.StringIO()
        with contextlib.redirect_stdout(said):
            try:
                speed.call(socks, self.port, 0.5)
            finally:
                speed.Way.socks = None
        return [float(word) for word in said.getvalue().split()]

    def test_the_programs_beside_the_downloads_are_there(self):
        for words in ("pages", "call"):
            said = subprocess.run([sys.executable, "-I", os.path.join(HERE, "speed.py"), words, "-h"], capture_output=True, text=True)
            self.assertEqual(0, said.returncode, said.stderr)

    def test_a_call_says_how_late_its_packets_are(self):
        late, lost = self.called()
        self.assertEqual(0, lost)
        self.assertTrue(0 < late < speed.LOST, late)

    def test_a_packet_that_is_lost_counts_as_late(self):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as relay, socket.create_server(("127.0.0.1", 0)) as port:
            relay.bind(("127.0.0.1", 0))

            def asked():
                conn = port.accept()[0]
                with conn:
                    conn.recv(3)
                    conn.sendall(b"\x05\x00")
                    conn.recv(10)
                    conn.sendall(b"\x05\x00\x00\x01" + bytes(4) + relay.getsockname()[1].to_bytes(2, "big"))
                    conn.recv(1)

            def carry():
                for number in range(1000):
                    try:
                        data, whose = relay.recvfrom(2048)
                    except OSError:
                        return
                    if number % 10 != 5:
                        relay.sendto(data, whose)

            for work in asked, carry:
                threading.Thread(target=work, daemon=True).start()
            late, lost = self.called(port.getsockname()[1])
        self.assertEqual(speed.LOST, late)
        self.assertEqual(0.1, lost)


def message(*parts):
    """A protobuf message of (number, value) pairs."""
    out = b""
    for number, value in parts:
        if isinstance(value, int):
            out += bytes([number << 3, value])
        else:
            out += bytes([number << 3 | 2, len(value)]) + value
    return out


class Lists(unittest.TestCase):
    def test_a_list_is_found_by_its_name_among_the_others(self):
        other = message((1, b"OTHER"), (2, message((1, 2), (2, b"no.example"))))
        ours = message((1, b"RU-Blocked"), (2, message((1, 2), (2, b"a.example"))), (2, message((1, 3), (2, b"b.example"))))
        with tempfile.TemporaryDirectory() as folder:
            with open(folder + "/geosite.dat", "wb") as f:
                f.write(message((1, other), (1, ours)))
            found = speed.entry(folder + "/geosite.dat", "ru-blocked")
        self.assertEqual([(2, b"a.example"), (3, b"b.example")], [(one[1], bytes(one[2])) for one in found])


class Releases(unittest.TestCase):
    def test_a_list_of_sums_that_is_not_signed_is_refused(self):
        with self.assertRaises(SystemExit):
            speed.signed(b"sums", b"\0" * 64)

    def test_the_one_before(self):
        known = ["1.0.557", "1.0.99", "1.0.555", "1.1.0"]
        self.assertEqual("1.0.557", speed.before("1.0.558", known))
        self.assertEqual("1.0.555", speed.before("1.0.557", known))
        self.assertIsNone(speed.before("1.0.99", known))


class Turns(unittest.TestCase):
    def test_every_engine_goes_once_in_a_try_and_first_in_its_turn(self):
        names = ["a", "b", "c", "d", "e"]
        turns = [speed.in_turn(names, number) for number in range(10)]
        for turn in turns:
            self.assertEqual(sorted(turn), names)
        self.assertEqual([turn[0] for turn in turns[:5]], names)
        self.assertEqual(speed.in_turn(["a"], 3), ["a"])

    def test_no_engine_always_follows_the_same_one(self):
        names = ["a", "b", "c", "d", "e"]
        for name in names:
            before = {turn[turn.index(name) - 1] for turn in (speed.in_turn(names, number) for number in range(5)) if turn[0] != name}
            self.assertEqual(len(before), 2, name)


class Workflow(unittest.TestCase):
    def test_every_line_has_a_job_of_its_own(self):
        with open(os.path.join(HERE, "..", "..", ".github", "workflows", "speed.yml"), encoding="utf-8") as f:
            jobs = json.loads(re.search(r"\|\| '(\[[^']*\])'\) \}\}", f.read())[1])
        every = [*lines.LINES, *lines.OWN, lines.VPN, lines.PLAIN, lines.LISTS]
        self.assertEqual(sorted(every), sorted([*jobs, "olcrtc"]), "the room has jobs that are made for it")


class Hours(unittest.TestCase):
    def test_every_minute_has_its_row_and_a_failed_page_is_counted(self):
        class Engine:
            held = 10.0

            def own_mib(self):
                return self.held

            def cpu_seconds(self):
                return 1.0

            def end(self):
                self.held = None

        group = Engine()
        times = iter([(20.0, 0), (None, 20), (22.0, 1)])

        def used(port, tls):
            group.held += 1
            return next(times)

        with mock.patch.multiple(hours, HOURS=3 * 1.02 / 3600, MINUTE=1.02, used=used), \
                mock.patch.object(speed, "started", lambda *_: (group, 0, 0)):
            found = hours.at_work([], [1, 2], "0", 4, "log", "1", "reality")
        self.assertEqual([[0, 10.0, None, None, 0], [1, 11.0, 11.0, 20.0, 0], [2, 12.0, 12.0, None, 20], [3, 13.0, 13.0, 22.0, 1]], found["hours"])
        self.assertIsNone(group.held, "the engine is ended")

    def test_the_file_and_its_table(self):
        with tempfile.TemporaryDirectory() as folder:
            files = []
            for name, held in (("ghostlane", 5), ("xray", 50)):
                measured = [[0, held, None, None, 0]] + [[m, held + m / 100, held * 2, 30.0, 0] for m in range(1, 121)]
                files.append("%s/%s.json" % (folder, name))
                with open(files[-1], "w") as f:
                    json.dump({"lines": {"reality": {name: {"tries": [{"hours": measured}]}}}}, f)
            said = io.StringIO()
            with contextlib.redirect_stdout(said):
                hours_file.main(["--version", "1.0.999", "--out", folder + "/out.json", *files])
            with open(folder + "/out.json") as f:
                out = json.load(f)
        self.assertEqual(["1.0.999", speed.engines()["xray"]["version"]], [out["engines"][e] for e in ("ghostlane", "xray")])
        self.assertEqual(121, len(out["hours"]["xray"]))
        self.assertEqual([120, 6.5, 10.49, 30.0, 0], out["hours"]["ghostlane"][-1], "in MB")
        self.assertIn("after 10 min | after 1 h | after 2 h", said.getvalue())
        self.assertIn("| ghostlane 1.0.999 | 5.3 MB | 5.8 MB | 6.5 MB | 10.5 MB | 0 |", said.getvalue())


class OtherComputer(unittest.TestCase):
    def test_processors_as_the_kernel_reads_them(self):
        for cpus, said in (("0", "1"), ("2,3", "c"), ("1,33", "2,00000002"), ("63", "80000000,00000000")):
            self.assertEqual(said, speed.mask(cpus))


class Settings(unittest.TestCase):
    def test_both_ends_of_a_room_are_told_the_same(self):
        server, client = lines.room_server(KEYS), lines.room_session(KEYS, 1080)["room"]
        self.assertEqual([server["room"]["id"]], client["rooms"])
        self.assertEqual((server["crypto"]["key"], server["auth"]["provider"], server["net"]["transport"]),
                         (client["key"], client["provider"], client["transport"]))
        self.assertEqual({"port": 1080}, client["socks"])

    def test_every_engine_has_settings_for_every_line(self):
        with tempfile.TemporaryDirectory() as folder:
            for line in [*lines.LINES, lines.PLAIN, lines.VPN, lines.LISTS, *lines.OWN]:
                for name in lines.carriers(line, speed.CLIENTS):
                    command = lines.command(name, "program", line, 4430, KEYS, 1080, folder, "/lists")
                    self.assertIn("program", command)
                    path = "%s/%s-%s.json" % (folder, line, name)
                    self.assertEqual(0o600, os.stat(path).st_mode & 0o777)
                    with open(path) as f:
                        text = json.dumps(json.load(f))
                    self.assertIn("4430", text)
                    self.assertEqual(line == lines.LISTS, "/lists" in text + " ".join(command), (name, line))
                    self.assertEqual(line != "olcrtc", lines.SERVER in text, (name, line))
                    self.assertEqual(line == lines.VPN, "1080" not in text, "a port in VPN mode, or none beside it: %s, %s" % (name, line))
                    self.assertEqual(line == lines.VPN, lines.TUN in text, (name, line))

    def test_a_line_is_asked_of_the_engines_that_have_it(self):
        self.assertEqual(["ghostlane", "previous", "singbox", "mihomo"], lines.carriers("tuic", speed.CLIENTS))
        self.assertEqual(["ghostlane", "previous", "xray"], lines.carriers("masque", speed.CLIENTS))
        self.assertEqual(list(speed.CLIENTS), lines.carriers("xhttp", speed.CLIENTS))
        self.assertEqual(["ghostlane", "previous"], lines.carriers("relay", speed.CLIENTS))

    def test_the_amneziawg_server_is_told_what_its_clients_are(self):
        keys = dict(KEYS, wg_client=["QQ==", "Qg=="], wg_server=["Qw==", "RA=="], wg_header="RQ==")
        told = dict(row.split("=", 1) for row in lines.amnezia_server(51820, keys).split("\n") if row)
        self.assertEqual(("43", "42", "45", "51820"), tuple(told[k] for k in ("private_key", "public_key", "header_protection_key", "listen_port")))
        self.assertEqual(("16-40", "true", "<r 128>"), tuple(told[k] for k in ("content_padding_addition", "random_trailers", "i1")))
        ours = lines.outbound("amneziawg", 51820, keys)[1]
        self.assertEqual(("QQ==", "RA==", "RQ=="), (ours["secretKey"], ours["peers"][0]["publicKey"], ours["amnezia"]["headerProtectionKey"]))
        theirs = lines.mihomo_config("amneziawg", 51820, keys, 1080)["proxies"][0]["amnezia-wg-option"]
        self.assertEqual({k: v for k, v in told.items() if k in ("jc", "s4", "h1", "rekey_after_time")},
                         {"jc": str(theirs["jc"]), "s4": str(theirs["s4"]), "h1": theirs["h1"], "rekey_after_time": theirs["rekey-after-time"]})

    def test_what_is_not_here_is_left_out(self):
        with mock.patch.object(speed.shutil, "which", return_value=None), mock.patch.dict(os.environ, clear=True):
            self.assertEqual({"relay", "olcrtc", "amneziawg"}, set(speed.lacking()))
        with mock.patch.object(speed.shutil, "which", return_value="/usr/bin/x"), mock.patch.dict(os.environ, {speed.ROOM_HOST: "x"}):
            self.assertEqual([], speed.lacking())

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
