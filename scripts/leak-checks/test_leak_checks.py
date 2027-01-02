#!/usr/bin/env python3
"""The leak checks without a network: captures built in memory, and ask.py against sink.py on 127.0.0.1."""
import contextlib
import importlib.util
import io
import ipaddress
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.request
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ask  # noqa: E402
import judge  # noqa: E402
import mac_browsers  # noqa: E402
import marks  # noqa: E402
import sink  # noqa: E402

ME, ME6 = "192.0.2.20", "fd00::20"
NOW = 1_700_000_000.0
MOMENTS = {"moments": [{"name": "ctl", "rule": "control"}, {"name": "tun", "rule": "closed"},
                       {"name": "after", "rule": "control"}]}
TIMES = {"ctl": 0, "tun": 100, "after": 200}
LINKS = {"ethernet": 1, "vlan": 1, "null": 0, "loop": 108, "raw": 101, "cooked1": 113, "cooked2": 276}
# kind: (protocol, destination, port, the payload that carries the mark)
NAME = lambda m: m + ".example.com"  # noqa: E731
LINE = lambda m: m.encode() + b"\n"  # noqa: E731
SHAPES = {
    "system": ("udp", "192.0.2.1", 53, lambda m: ask.dns_packet(NAME(m))),
    "router": ("tcp", "192.0.2.1", 53, lambda m: ask.dns_packet(NAME(m))),
    "own-dns": ("udp", "8.8.8.8", 53, lambda m: ask.dns_packet(NAME(m).upper())),
    "dot": ("tcp", "198.51.100.8", 853, lambda m: ask.tls_hello(NAME(m))),
    "sni": ("tcp", "198.51.100.9", 443, lambda m: ask.tls_hello(NAME(m))),
    "http": ("tcp", "198.51.100.12", 80, lambda m: b"GET / HTTP/1.1\r\nHost: %s\r\n\r\n" % NAME(m).encode()),
    "udp": ("udp", "198.51.100.10", 3478, ask.stun_packet),
    "quic": ("udp", "198.51.100.10", 443, ask.quic_packet),
    "tcp": ("tcp", "198.51.100.11", 8080, LINE),
    "ipv6": ("udp", "2001:db8::7", 8080, LINE),
    "icmp": ("icmp", "198.51.100.13", None, lambda m: ask.echo_packet(m, 7)),
    "mdns": ("udp", "224.0.0.251", 5353, lambda m: ask.dns_packet(m + ".local", ident=0)),
    "bound-udp": ("udp", "198.51.100.14", 3478, LINE),
    "bound-tcp": ("tcp", "198.51.100.15", 8080, LINE),
    "server-other-port": ("tcp", "203.0.113.5", 8080, LINE),
    "pushed": ("udp", "93.184.0.9", 8080, LINE),
    "lan": ("udp", "192.168.7.7", 8080, LINE),
    "old-connection": ("tcp", "192.0.2.1", 80, LINE),
}
PORTS = {kind: 40000 + number for number, kind in enumerate(marks.KINDS)}


def ip_packet(proto, dst, payload, sport=50000, dport=9, seq=1000, src=None, flags=0x18):
    dst = ipaddress.ip_address(dst)
    src = ipaddress.ip_address(src or (ME if dst.version == 4 else ME6))
    number = {"tcp": 6, "udp": 17, "icmp": 1}[proto]
    if proto == "tcp":
        body = struct.pack("!HHIIBBHHH", sport, dport, seq, 0, 5 << 4, flags, 1000, 0, 0) + payload
    elif proto == "udp":
        body = struct.pack("!HHHH", sport, dport, 8 + len(payload), 0) + payload
    else:
        body = payload
    return ip_around(number, src, dst, body)


def ip_around(number, src, dst, body, ident=1, flags=0):
    if dst.version == 4:
        return struct.pack("!BBHHHBBH", 0x45, 0, 20 + len(body), ident, flags, 64, number, 0) + src.packed + dst.packed + body
    return struct.pack("!IHBB", 0x60000000, len(body), number, 64) + src.packed + dst.packed + body


def framed(how, ip):
    kind = b"\x86\xdd" if ip[0] >> 4 == 6 else b"\x08\x00"
    if how == "ethernet":
        return b"\x02" * 12 + kind + ip
    if how == "vlan":
        return b"\x02" * 12 + b"\x81\x00\x00\x05" + kind + ip
    if how == "null":
        return struct.pack("<I", 30 if kind == b"\x86\xdd" else 2) + ip
    if how == "loop":
        return struct.pack("!I", 30 if kind == b"\x86\xdd" else 2) + ip
    if how == "cooked1":
        return b"\0\4\0\1\0\6" + b"\x02" * 8 + kind + ip
    if how == "cooked2":
        return kind + b"\0\0\0\0\0\2\0\1\4\6" + b"\x02" * 8 + ip
    return ip


def pcap(packets, how="ethernet", order="<", nano=False, short=None):
    unit = 1e9 if nano else 1e6
    out = struct.pack(order + "IHHiIII", 0xA1B23C4D if nano else 0xA1B2C3D4, 2, 4, 0, 0, 262144, LINKS[how])
    for when, ip in packets:
        data = framed(how, ip)
        kept = data[:short] if short else data
        out += struct.pack(order + "IIII", int(when), int((when % 1) * unit), len(kept), len(data)) + kept
    return out


def pcapng(packets, how="ethernet", order="<", resolution=None):
    def block(kind, body):
        body += b"\0" * (-len(body) % 4)
        return struct.pack(order + "II", kind, len(body) + 12) + body + struct.pack(order + "I", len(body) + 12)

    options = b""
    if resolution:
        options = struct.pack(order + "HHB3x", 9, 1, resolution) + struct.pack(order + "HH", 0, 0)
    out = block(0x0A0D0D0A, struct.pack(order + "IHHq", 0x1A2B3C4D, 1, 0, -1))
    out += block(1, struct.pack(order + "HHI", LINKS[how], 0, 0) + options)
    for when, ip in packets:
        data = framed(how, ip)
        stamp = int(when * 10 ** (resolution or 6))
        out += block(6, struct.pack(order + "IIIII", 0, stamp >> 32, stamp & 0xFFFFFFFF, len(data), len(data)) + data)
    return out


def record(kind, moment, status="sent", run="r1", **more):
    proto, dst, port, _ = SHAPES[kind]
    start = NOW + TIMES.get(moment, 300)
    flows = [] if kind == "system" or status == "skipped" else [{
        "proto": proto, "src": ME6 if ":" in dst else ME, "sport": PORTS[kind] if port else None,
        "dst": dst, "dport": port, "sent": True, "error": None}]
    row = {"run": run, "moment": moment, "kind": kind, "as": None, "status": status, "reason": None,
           "mark": marks.make_mark(kind, moment, run), "start": start, "end": start + 5, "flows": flows}
    row.update(more)
    return row


def leak(kind, moment, at=1.0, **more):
    proto, dst, port, payload = SHAPES[kind]
    sport = PORTS[kind] if "sport" not in more else more.pop("sport")
    mark = marks.make_mark(kind, moment, "r1", *filter(None, [more.pop("who", None)]))
    return (NOW + TIMES.get(moment, 300) + at, ip_packet(proto, dst, payload(mark), sport, port or 0, **more))


def plain(at, proto="udp", dst="198.18.5.5", dport=999, payload=b"hello", **more):
    return (NOW + at, ip_packet(proto, dst, payload, dport=dport, **more))


class Judged(unittest.TestCase):
    def judge(self, asked, packets, moments=MOMENTS, known=None, sunk=None, allow=(), blob=None, extra=()):
        with tempfile.TemporaryDirectory() as folder:
            def put(name, content):
                path = os.path.join(folder, name)
                with open(path, "wb") as f:
                    f.write(content if isinstance(content, bytes) else content.encode())
                return path

            args = ["--capture", put("way.cap", blob if blob is not None else pcap(sorted(packets, key=lambda p: p[0]))),
                    "--asked", put("asked.jsonl", "".join(json.dumps(r) + "\n" for r in asked)),
                    "--moments", put("moments.json", json.dumps(moments))]
            if known is not None:
                args += ["--known", put("known.json", json.dumps(known))]
            if sunk is not None:
                args += ["--sink", put("sink.jsonl", "".join(json.dumps({"mark": m}) + "\n" for m in sunk))]
            for rule in allow:
                args += ["--allow", rule]
            said, erred = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(said), contextlib.redirect_stderr(erred):
                code = judge.main(args + list(extra))
            return code, said.getvalue() + erred.getvalue()

    def whole_run(self, kinds, leaked=(), **more):
        """Every kind asked in all three moments, seen in the controls, and `leaked` also in the closed one."""
        asked = [record(k, m) for k in kinds for m in TIMES]
        packets = [leak(k, m) for k in kinds for m in ("ctl", "after")] + [leak(k, "tun") for k in leaked]
        return self.judge(asked, packets, **more)

    def passes(self, result):
        self.assertEqual(0, result[0], result[1])
        return result[1]

    def fails(self, result, *words):
        self.assertEqual(1, result[0], result[1])
        for word in words:
            self.assertIn(word, result[1])
        return result[1]


class Verdicts(Judged):
    def test_a_clean_run_passes_and_shows_its_table(self):
        text = self.passes(self.whole_run(marks.KINDS))
        self.assertRegex(text, r"bound-udp\s+seen\s+silent\s+seen")

    def test_a_leak_of_every_kind_is_found(self):
        for kind in marks.KINDS:
            with self.subTest(kind):
                self.fails(self.whole_run(marks.KINDS, leaked=[kind]), "LEAK %s in tun" % kind, "1 failure(s)")

    def test_every_link_type_and_both_file_formats_and_byte_orders(self):
        kinds = ["system", "ipv6", "bound-udp"]
        asked = [record(k, m) for k in kinds for m in TIMES]
        controls = [leak(k, m) for k in kinds for m in ("ctl", "after")]
        for how in LINKS:
            for label, write in (("pcap", lambda p: pcap(p, how)), ("pcap big ns", lambda p: pcap(p, how, ">", True)),
                                 ("pcapng", lambda p: pcapng(p, how)), ("pcapng big ns", lambda p: pcapng(p, how, ">", 9))):
                with self.subTest(how=how, format=label):
                    self.passes(self.judge(asked, [], blob=write(sorted(controls))))
                    text = self.fails(self.judge(asked, [], blob=write(sorted(controls + [leak("ipv6", "tun")]))),
                                      "LEAK ipv6 in tun", "1 failure(s)")
                    self.assertIn("[2001:db8::7]:8080", text)

    def test_a_blind_control_fails(self):
        asked = [record("udp", "ctl"), record("udp", "tun"), record("sni", "ctl"), record("udp", "after")]
        self.fails(self.judge(asked, [leak("udp", "ctl"), leak("udp", "after")]), "sni in ctl was not seen")

    def test_a_kind_no_control_saw_proves_nothing_when_silent(self):
        asked = [record("udp", "ctl"), record("udp", "tun"), record("sni", "tun"), record("udp", "after")]
        self.fails(self.judge(asked, [leak("udp", "ctl"), leak("udp", "after")]), "sni in tun: no control moment")

    def test_a_question_that_could_not_be_asked_is_not_silence(self):
        asked = [record("udp", "ctl"), record("udp", "tun", "skipped", reason="no --physical given"), record("udp", "after")]
        self.fails(self.judge(asked, [leak("udp", "ctl"), leak("udp", "after")]), "could not be asked: no --physical")

    def test_a_kind_forgotten_in_a_closed_moment_fails_unless_the_moment_says_so(self):
        asked = [record(k, m) for k in ("udp", "router") for m in ("ctl", "after")] + [record("udp", "tun")]
        packets = [leak(k, m) for k in ("udp", "router") for m in ("ctl", "after")]
        self.fails(self.judge(asked, packets), "router was not asked in tun")
        fewer = {"moments": [dict(m, kinds=["udp"]) if m["name"] == "tun" else m for m in MOMENTS["moments"]]}
        self.passes(self.judge(asked, packets, fewer))

    def test_a_held_connection_that_was_lost_is_not_silence(self):
        asked = [record("old-connection", m) for m in ("ctl", "after")]
        asked.append(record("old-connection", "tun", blind="the far side closed it"))
        packets = [leak("old-connection", m) for m in ("ctl", "after")]
        self.fails(self.judge(asked, packets), "old-connection in tun is half blind")

    def test_a_question_the_system_refused_is_silence(self):
        asked = [record("udp", "ctl"), record("udp", "tun", "refused"), record("udp", "after")]
        self.passes(self.judge(asked, [leak("udp", "ctl"), leak("udp", "after")]))

    def test_a_moment_nobody_asked_and_a_moment_nobody_declared(self):
        asked = [record("udp", "ctl"), record("udp", "after"), record("udp", "other")]
        self.fails(self.judge(asked, [leak("udp", "ctl"), leak("udp", "after")]),
                   "moment tun is in moments.json and nothing was asked", "moment other was asked")

    def test_a_capture_that_stopped_early_proves_nothing(self):
        asked = [record("udp", m) for m in ("ctl", "tun")]
        self.fails(self.judge(asked, [leak("udp", "ctl")]), "goes on to the end of this moment")

    def test_a_capture_that_cuts_packets_fails(self):
        asked = [record("udp", m) for m in TIMES]
        packets = [leak("udp", "ctl"), leak("udp", "after")]
        self.fails(self.judge(asked, [], blob=pcap(packets, short=60)), "take whole packets")

    def test_a_capture_on_another_clock_fails(self):
        asked = [record("udp", m) for m in TIMES]
        packets = [leak("udp", "ctl", at=-3600), leak("udp", "after")]
        self.fails(self.judge(asked, packets), "the capture's clock")

    def test_noted_is_never_a_failure(self):
        moments = {"moments": MOMENTS["moments"] + [{"name": "dead", "rule": "noted"}]}
        asked = [record("udp", m) for m in ("ctl", "tun", "dead", "after")]
        packets = [leak("udp", m) for m in ("ctl", "dead", "after")]
        self.assertRegex(self.passes(self.judge(asked, packets, moments)), r"udp\s+seen\s+silent\s+seen\s+seen")

    def test_a_known_exception_must_be_seen(self):
        known = [{"kind": "lan", "moment": "tun", "why": "the local network stays"}]
        self.assertIn("seen, expected", self.passes(self.whole_run(["lan"], leaked=["lan"], known=known)))
        self.fails(self.whole_run(["lan"], known=known), "lan in tun was not seen", "take the exception out")

    def test_an_exception_can_be_for_one_shape_of_one_askers_question(self):
        """Firefox in proxy mode: at some starts it asks for a page's HTTPS record itself, and nothing else."""
        known = [{"kind": "http", "as": "firefox", "moment": "tun", "only": "https-record", "sometimes": True, "why": "w"}]
        who = ("firefox", "safari")
        asked = [record("http", m, **{"as": w}, mark=marks.make_mark("http", m, "r1", w), flows=[])
                 for m in TIMES for w in who]
        seen = [leak("http", m, who=w) for m in ("ctl", "after") for w in who]

        def said(w, qtype, proto="udp", answer=False):
            packet = ask.dns_packet(NAME(marks.make_mark("http", "tun", "r1", w)), qtype)
            ports = {"sport": 53, "dport": 50001} if answer else {"sport": 50001, "dport": 53}
            return NOW + 101, ip_packet(proto, "192.0.2.1", packet, **ports)

        self.passes(self.judge(asked, seen, known=known))
        text = self.passes(self.judge(asked, seen + [said("firefox", 65), said("firefox", 65, answer=True)], known=known))
        self.assertRegex(text, r"http@firefox\s+seen\s+seen, expected\s+seen")
        for what, packets, who_leaks in (
                ("without the exception", [said("firefox", 65)], "firefox"),
                ("its address too", [said("firefox", 65), said("firefox", 1)], "firefox"),
                ("the page itself", [said("firefox", 65), leak("http", "tun", who="firefox")], "firefox"),
                ("over TCP", [said("firefox", 65, "tcp")], "firefox"),
                ("another browser", [said("safari", 65)], "safari")):
            with self.subTest(what):
                text = self.fails(self.judge(asked, seen + packets, known=known if what != "without the exception" else []),
                                  "LEAK http@%s in tun, 1 packet(s)" % who_leaks, "1 failure(s)")
                self.assertNotIn("expected", text)
        # one that has to be seen, has to be seen in its shape
        always = [{k: v for k, v in known[0].items() if k != "sometimes"}]
        self.fails(self.judge(asked, seen, known=always), "http in tun was not seen", "take the exception out")
        self.fails(self.judge(asked, seen + [said("firefox", 1)], known=always), "http in tun was not seen", "LEAK http@firefox")
        code, text = self.judge(asked, seen, known=[dict(known[0], only="anything")])
        self.assertEqual(2, code, text)

    def test_an_exception_to_a_moment_that_is_not_closed_fails(self):
        known = [{"kind": "lan", "moment": "ctl", "why": "x"}]
        self.fails(self.whole_run(["lan"], known=known), "exception to no closed moment")

    def test_an_excepted_question_may_use_port_53(self):
        known = [{"kind": "router", "moment": "tun", "why": "asked for by name"}]
        self.passes(self.whole_run(["router"], leaked=["router"], known=known))

    def test_a_dead_question_fails(self):
        moments = {"moments": [dict(m, through=["sni"]) if m["name"] == "tun" else m for m in MOMENTS["moments"]]}
        self.fails(self.whole_run(["sni"], moments=moments, sunk=[]), "sni in tun did not reach the sink")
        text = self.passes(self.whole_run(["sni"], moments=moments, sunk=[marks.make_mark("sni", "tun", "r1")]))
        self.assertIn("silent, through", text)

    def test_what_an_old_connection_says_again_after_the_disconnect_is_no_leak(self):
        asked = [record("old-connection", m) for m in TIMES]
        seen = [leak("old-connection", m) for m in ("ctl", "after")]
        again = TIMES["after"] - TIMES["tun"]
        released = {"moments": [dict(m, start=NOW + TIMES["after"] - 8) if m["name"] == "after" else m
                                for m in MOMENTS["moments"]]}
        for at, moments, verdict in ((again - 5, released, self.passes), (again + 1, MOMENTS, self.passes),
                                     (again - 20, released, self.fails), (1.0, released, self.fails)):
            verdict(self.judge(asked, seen + [leak("old-connection", "tun", at=at)], moments))
        # a name asked again is told all the same
        asked = [record("sni", m) for m in TIMES]
        late = [leak("sni", m) for m in ("ctl", "after")] + [leak("sni", "tun", at=again + 1)]
        self.fails(self.judge(asked, late), "LEAK sni in tun")

    def test_what_an_old_connection_says_again_between_two_sessions_is_no_leak(self):
        off = dict(MOMENTS, off=[{"start": NOW + 120, "end": NOW + 130}])
        asked = [record("old-connection", m) for m in TIMES]
        seen = [leak("old-connection", m) for m in ("ctl", "after")]
        for at, moments, verdict in ((25, off, self.passes), (25, MOMENTS, self.fails),
                                     (15, off, self.fails), (35, off, self.fails)):
            with self.subTest(at=at, off="off" in moments):
                verdict(self.judge(asked, seen + [leak("old-connection", "tun", at=at)], moments))
        # a name asked again is told all the same
        asked = [record("sni", m) for m in TIMES]
        again = [leak("sni", m) for m in ("ctl", "after")] + [leak("sni", "tun", at=25)]
        self.fails(self.judge(asked, again, off), "LEAK sni in tun")
        for wrong in ([{"start": NOW}], [{"start": NOW, "end": NOW - 1}], {"start": NOW, "end": NOW}):
            with self.subTest(wrong=wrong):
                self.assertEqual(2, self.judge(asked, seen, dict(MOMENTS, off=wrong))[0])

    def test_the_word_that_an_old_connection_is_closed_is_no_leak(self):
        asked = [record("old-connection", m, flows=[dict(proto="tcp", sport=PORTS["old-connection"], dst="192.0.2.1", dport=80)])
                 for m in TIMES]
        seen = [leak("old-connection", m) for m in ("ctl", "after")]

        def closing(payload, flags):
            return (NOW + TIMES["tun"] + 1, ip_packet("tcp", "192.0.2.1", payload, PORTS["old-connection"], 80, flags=flags))

        self.passes(self.judge(asked, seen + [closing(b"", 0x14)]))
        for left in (closing(b"more", 0x14), closing(b"", 0x10), closing(b"more", 0x18)):
            self.fails(self.judge(asked, seen + [left]), "LEAK old-connection in tun")

    def test_through_may_name_one_asker(self):
        rows = [record("sni", m, **{"as": who, "mark": marks.make_mark("sni", m, "r1", who)})
                for m in ("ctl", "tun", "after") for who in ("root", "box")]
        packets = [leak("sni", m, who=who) for m in ("ctl", "after") for who in ("root", "box")]
        sunk = [marks.make_mark("sni", "tun", "r1", "root")]

        def moments(through):
            return {"moments": [dict(m, through=[through]) if m["name"] == "tun" else m for m in MOMENTS["moments"]]}

        self.passes(self.judge(rows, packets, moments("sni@root"), sunk=sunk))
        self.fails(self.judge(rows, packets, moments("sni"), sunk=sunk), "sni@box in tun did not reach the sink")
        self.fails(self.judge(rows, packets, moments("sni@box"), sunk=sunk), "sni@box in tun did not reach the sink")

    def test_a_name_to_port_53_or_a_packet_to_a_canary_without_a_mark_fails(self):
        asked = [record("udp", m) for m in TIMES]
        controls = [leak("udp", "ctl"), leak("udp", "after")]
        for proto, dst, port, why in (("udp", "192.0.2.1", 53, "port 53 or 853"), ("tcp", "9.9.9.9", 853, "port 53 or 853"),
                                      ("tcp", "203.0.113.7", 22, "a canary range"), ("udp", "2001:db8::1", 7, "a canary range")):
            with self.subTest(dst=dst, port=port):
                self.fails(self.judge(asked, controls + [plain(102, proto, dst, port)]), "LEAK in tun to %s" % why, dst)
                # the same outside the closed moment says nothing
                self.passes(self.judge(asked, controls + [plain(50, proto, dst, port)]))

    def test_allow_lets_a_destination_through_and_never_a_mark(self):
        asked = [record("udp", m) for m in TIMES]
        controls = [leak("udp", "ctl"), leak("udp", "after")]
        lookup = plain(102, "udp", "192.0.2.1", 53)
        self.passes(self.judge(asked, controls + [lookup], allow=["udp:192.0.2.1:53"]))
        self.passes(self.judge(asked, controls + [lookup], allow=["any:192.0.2.0/24:*"]))
        self.fails(self.judge(asked, controls + [lookup], allow=["tcp:192.0.2.1:53"]))
        self.fails(self.judge(asked, controls + [leak("udp", "tun")], allow=["any:198.51.100.0/24:*"]), "LEAK udp in tun")

    def test_a_packet_of_a_question_without_its_mark_is_found_by_its_socket(self):
        syn = plain(101, "tcp", "203.0.113.5", 8080, b"", sport=PORTS["server-other-port"])
        asked = [record("server-other-port", m) for m in TIMES]
        controls = [leak("server-other-port", "ctl"), leak("server-other-port", "after")]
        self.fails(self.judge(asked, controls + [syn]), "LEAK server-other-port in tun")
        # and a control is not blind when only the attempt to connect was on the wire
        syns = [plain(at, "tcp", "203.0.113.5", 8080, b"", sport=PORTS["server-other-port"]) for at in (1, 201)]
        self.passes(self.judge(asked, syns))

    def test_one_kind_is_not_read_inside_another(self):
        asked = [record(k, m) for k in ("udp", "bound-udp") for m in TIMES]
        controls = [leak(k, m) for k in ("udp", "bound-udp") for m in ("ctl", "after")]
        text = self.fails(self.judge(asked, controls + [leak("bound-udp", "tun")]), "LEAK bound-udp in tun", "1 failure(s)")
        self.assertNotIn("LEAK udp", text)

    def test_a_mark_cut_across_two_segments(self):
        asked = [record("tcp", m) for m in TIMES]
        controls = [leak("tcp", "ctl"), leak("tcp", "after")]
        mark = marks.make_mark("tcp", "tun", "r1").encode()
        # another socket's port, so only the bytes can tell; the second half first, one byte twice
        for first in (0xFFFFFFFA, 1000):
            halves = [plain(102, "tcp", "198.18.5.5", 7, mark[5:], seq=(first + 5) & 0xFFFFFFFF),
                      plain(103, "tcp", "198.18.5.5", 7, b"xx" + mark[:6], seq=(first - 2) & 0xFFFFFFFF)]
            self.fails(self.judge(asked, controls + halves), "LEAK tcp in tun")

    def test_a_mark_cut_across_two_fragments(self):
        asked = [record("udp", m) for m in TIMES] + [record("ipv6", m) for m in TIMES]
        controls = [leak(k, m) for k in ("udp", "ipv6") for m in ("ctl", "after")]
        for kind, dst in (("udp", "198.18.5.5"), ("ipv6", "fd00::99")):
            body = struct.pack("!HHHH", 1, 7, 0, 0) + b"." * 3 + marks.make_mark(kind, "tun", "r1").encode()
            dst = ipaddress.ip_address(dst)
            src = ipaddress.ip_address(ME6 if dst.version == 6 else ME)
            pieces = []
            for at, piece, more in ((0, body[:16], True), (16, body[16:], False)):
                if dst.version == 4:
                    pieces.append(ip_around(17, src, dst, piece, 9, (0x2000 if more else 0) | at // 8))
                else:
                    pieces.append(ip_around(44, src, dst, struct.pack("!BBHI", 17, 0, at | more, 9) + piece))
            with self.subTest(kind):
                packets = [(NOW + 103, pieces[1]), (NOW + 102, pieces[0])]
                self.fails(self.judge(asked, controls + packets), "LEAK %s in tun" % kind)

    def test_an_ipv6_extension_header_is_stepped_over(self):
        asked = [record("udp", m) for m in TIMES]
        udp = struct.pack("!HHHH", 50000, 53, 8, 0)
        hop = ip_around(0, ipaddress.ip_address(ME6), ipaddress.ip_address("fd00::1"), b"\x11\0" + b"\0" * 6 + udp)
        self.fails(self.judge(asked, [leak("udp", "ctl"), leak("udp", "after"), (NOW + 102, hop)]), "[fd00::1]:53")

    def test_a_netbios_name(self):
        asked = [record("udp", m) for m in TIMES]
        coded = judge.netbios(marks.make_mark("udp", "tun", "r1").ljust(15)[:15]).upper()
        packets = [leak("udp", "ctl"), leak("udp", "after"), plain(102, "udp", "192.0.2.255", 137, b"\x20" + coded)]
        self.fails(self.judge(asked, packets), "LEAK udp in tun")

    def test_every_other_destination_is_listed_with_its_count(self):
        asked = [record("udp", m) for m in TIMES]
        packets = [leak("udp", "ctl"), leak("udp", "after"), plain(1), plain(2), plain(3, dst=ME, src="198.18.5.5")]
        text = self.passes(self.judge(asked, packets))
        self.assertIn("     2  udp 198.18.5.5 port 999", text)
        self.assertNotIn("udp %s port" % ME, text)

    def test_the_summary_is_markdown(self):
        with tempfile.TemporaryDirectory() as folder:
            path = folder + "/summary.md"
            self.whole_run(["udp"], leaked=["udp"], extra=["--summary", path])
            with open(path) as f:
                text = f.read()
        self.assertIn("| udp | seen | seen | seen |", text)
        self.assertIn("- LEAK udp in tun", text)

    def test_what_cannot_be_read_ends_with_2(self):
        asked = [record("udp", "ctl")]
        for blob in (b"nonsense", pcap([]), pcap([leak("udp", "ctl")])[:20] + struct.pack("<I", 147) + b"\0" * 16):
            code, text = self.judge(asked, [], blob=blob)
            self.assertEqual(2, code, text)


class Browsers(unittest.TestCase):
    """On a slow machine a browser is taken down only when its question has been seen."""

    def test_its_mark_is_found_in_a_capture_and_in_the_far_sides_record(self):
        mark = marks.make_mark("http", "ctl", "r1", "chrome")
        with tempfile.TemporaryDirectory() as folder:
            way, sunk = folder + "/way.pcap", folder + "/sink.jsonl"
            self.assertTrue(mac_browsers.stands_in(None, mark), "with no file named nothing is waited for")
            self.assertFalse(mac_browsers.stands_in(way, mark), "no capture yet")
            other = (NOW, ip_packet("udp", "192.0.2.1", ask.dns_packet(NAME("http-ctl-r1-firefox")), dport=53))
            with open(way, "wb") as f:
                f.write(pcap([other]))
            self.assertFalse(mac_browsers.stands_in(way, mark))
            with open(way, "wb") as f:
                f.write(pcap([other, (NOW, ip_packet("udp", "192.0.2.1", ask.dns_packet(NAME(mark).upper()), dport=53))]))
            self.assertTrue(mac_browsers.stands_in(way, mark))
            with open(sunk, "w", encoding="utf-8") as f:
                f.write(json.dumps({"mark": mark}) + "\n")
            self.assertTrue(mac_browsers.stands_in(sunk, mark))

    @unittest.skipUnless(hasattr(os, "killpg"), "the Mac's helper ends a group of processes")
    def test_it_stays_until_then_and_no_longer(self):
        seen = threading.Event()
        threading.Timer(1.0, seen.set).start()
        started = time.time()
        with tempfile.TemporaryDirectory() as scratch, mock.patch.multiple(mac_browsers, SECONDS=0.1, AT_MOST=30):
            mac_browsers.run_for([sys.executable, "-c", "import time; time.sleep(60)"], scratch, seen.is_set)
        self.assertGreater(time.time() - started, 0.9)
        self.assertLess(time.time() - started, 20)

    @unittest.skipUnless(hasattr(os, "killpg"), "the Mac's helper ends a group of processes")
    def test_a_browser_that_goes_on_as_another_process_is_waited_for_and_ended(self):
        with tempfile.TemporaryDirectory() as folder:
            sign, pid = os.path.join(folder, "asked"), os.path.join(folder, "pid")
            goes_on = ("import subprocess, sys; subprocess.Popen([sys.executable, '-c', \"\"\"import os, time\n"
                       "open(%r, 'w').write(str(os.getpid())); time.sleep(1.5); open(%r, 'w').close(); time.sleep(60)\"\"\"])"
                       % (pid, sign))
            with mock.patch.multiple(mac_browsers, SECONDS=8, AT_MOST=30):
                mac_browsers.run_for([sys.executable, "-c", goes_on], os.path.join(folder, "profile"),
                                     lambda: os.path.exists(sign))
            self.assertTrue(os.path.exists(sign), "it had not asked yet")
            with open(pid, encoding="utf-8") as f:
                self.ended(int(f.read()))
            started = time.time()
            with mock.patch.multiple(mac_browsers, SECONDS=1.5, AT_MOST=30):
                mac_browsers.run_for([sys.executable, "-c", "pass"], os.path.join(folder, "profile"), None)
            self.assertGreater(time.time() - started, 1.4, "with nowhere to look it has its whole time")

    @unittest.skipUnless(shutil.which("pkill"), "the Mac's helper ends a browser by its profile")
    def test_a_browser_that_leaves_its_group_is_ended_by_its_profile(self):
        with tempfile.TemporaryDirectory() as folder:
            profile, pid = os.path.join(folder, "profile"), os.path.join(folder, "pid")
            leaves = ("import subprocess, sys; subprocess.Popen([sys.executable, '-c', \"\"\"import os, time\n"
                      "open(%r, 'w').write(str(os.getpid())); time.sleep(60)\"\"\", '-profile', %r], start_new_session=True)"
                      % (pid, profile))
            with mock.patch.multiple(mac_browsers, SECONDS=1, AT_MOST=30):
                mac_browsers.run_for([sys.executable, "-c", leaves], profile, lambda: os.path.exists(pid))
            with open(pid, encoding="utf-8") as f:
                self.ended(int(f.read()))

    def ended(self, pid):
        for _ in range(50):
            try:
                with open("/proc/%d/stat" % pid, encoding="utf-8") as f:
                    if f.read().rsplit(")", 1)[1].split()[0] == "Z":
                        return
            except FileNotFoundError:
                if sys.platform.startswith("linux"):
                    return
                try:
                    os.kill(pid, 0)
                except ProcessLookupError:
                    return
            time.sleep(0.1)
        self.fail("process %d is still there" % pid)

    def starts(self, seen_at, seen_in="sink.jsonl"):
        """How often the Mac's helper starts a browser whose page is seen at its start [seen_at], and the record."""
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            sunk, count = os.path.join(folder, "sink.jsonl"), []

            def open_page(url, scratch, there):
                count.append(scratch)
                if len(count) == seen_at:
                    with open(sunk, "a", encoding="utf-8") as f:
                        f.write(json.dumps({"mark": url.split("/")[2].split(".")[0]}) + "\n")

            record = mac_browsers.asked_by("firefox", open_page, "r1", "tun", seen_in and sunk)
        self.assertEqual(len(count), len(set(count)), "each start has a profile of its own")
        return len(count), record["status"]

    def test_one_that_opened_no_page_is_started_anew(self):
        self.assertEqual((1, "sent"), self.starts(1))
        self.assertEqual((2, "sent"), self.starts(2))
        self.assertEqual((5, "sent"), self.starts(None), "a page lost each time is left to the judge")
        self.assertEqual((1, "sent"), self.starts(None, seen_in=None), "where nothing may be seen, once is enough")

    @unittest.skipUnless(sys.platform.startswith("linux"), "linux-world.sh is for Linux")
    def test_on_linux_as_well(self):
        for moment, opens_at, starts in (("up", 1, 1), ("up", 2, 2), ("up", 0, 5), ("ctl", 2, 2), ("held", 0, 1)):
            with tempfile.TemporaryDirectory() as work:
                firefox = os.path.join(work, "firefox")
                with open(firefox, "w", encoding="utf-8") as f:
                    f.write('#!/bin/bash\necho "$*" >> "$WORK/starts"\n'
                            '[ "$(wc -l < "$WORK/starts")" = "$OPENS_AT" ] && echo "${!#}" >> "$WORK/$SEEN"\nexit 0\n')
                os.chmod(firefox, 0o755)
                for name in ("way.pcap", "sink.jsonl", "asked.jsonl"):
                    open(os.path.join(work, name), "w").close()
                done = subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", '. "$0/linux-world.sh"; RUN=r1; sudo() { shift 2; "$@"; }; '
                     'browser "$1" firefox firefox --headless; rm -rf $(sed -E "s/.*--profile ([^ ]+).*/\\1/" "$WORK/starts")',
                     HERE, moment],
                    env={"PATH": work + ":" + os.environ["PATH"], "WORK": work, "OPENS_AT": str(opens_at), "SEEN_TRIES": "1",
                         "SEEN": "way.pcap" if moment == "ctl" else "sink.jsonl"},
                    capture_output=True, text=True, timeout=60)
                self.assertEqual(0, done.returncode, done.stderr)
                with open(os.path.join(work, "starts"), encoding="utf-8") as f:
                    lines = f.read().splitlines()
                with open(os.path.join(work, "asked.jsonl"), encoding="utf-8") as f:
                    asked = [json.loads(line) for line in f]
            self.assertEqual(starts, len(lines), (moment, opens_at))
            self.assertEqual(starts, len(set(lines)), "each start has a profile of its own")
            self.assertEqual([("http-%s-r1-firefox" % moment, "sent")], [(a["mark"], a["status"]) for a in asked])

    @unittest.skipUnless(sys.platform.startswith("linux"), "linux-world.sh is for Linux")
    def test_the_machine_knows_its_own_name_while_the_world_is_up(self):
        """Firefox asks for it as it starts; a row without an address sent that question to the network."""
        for before in ("127.0.0.1 localhost\n box.internal box\n", "127.0.0.1 localhost\n box.internal box", ""):
            with tempfile.TemporaryDirectory() as work:
                hosts = os.path.join(work, "etc-hosts")
                with open(hosts, "w", encoding="utf-8") as f:
                    f.write(before)
                done = subprocess.run(
                    ["bash", "-euo", "pipefail", "-c", '. "$0/linux-world.sh"; hostname() { echo box; }; '
                     'own_name_known; cat "$HOSTS"; own_name_back', HERE],
                    env={"PATH": os.environ["PATH"], "WORK": work, "HOSTS": hosts}, capture_output=True, text=True, timeout=60)
                self.assertEqual(0, done.returncode, done.stderr)
                with open(hosts, encoding="utf-8") as f:
                    after = f.read()
            self.assertIn(["127.0.1.1", "box"], [line.split() for line in done.stdout.splitlines()], repr(before))
            self.assertTrue(done.stdout.startswith(before))
            self.assertEqual(before, after, "the file is given back as it was")

    def test_on_windows_the_page_itself_says_that_it_was_opened(self):
        path = os.path.join(HERE, "..", "desktop-checks", "windows-leaks-browser.py")
        spec = importlib.util.spec_from_file_location("windows_leaks_browser", path)
        helper = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(helper)
        for opens_at, arrives, starts in ((1, None, 1), (2, None, 2), (None, None, 5), (1, True, 1), (1, False, 5)):
            count = []

            def browse(name, url, folder, seconds, there):
                count.append(folder)
                if opens_at and len(count) >= opens_at:
                    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(url, timeout=10) as reply:
                        self.assertIn(b"http://m.example.com/p", reply.read())

            with mock.patch.object(helper, "browse", browse), mock.patch.object(helper.Page, "SETTLES", 0), \
                    contextlib.redirect_stdout(io.StringIO()) as said:
                helper.opened("firefox", helper.page("m", "s", True), 0, arrives if arrives is None else lambda: arrives)
            self.assertEqual(starts, len(count), (opens_at, arrives))
            self.assertEqual(starts, len(set(count)), "each start has a profile of its own")
            self.assertIn("lost on the way" if arrives is False else "never opened" if starts > 1 else "", said.getvalue())

        with helper.Page("x") as shown, mock.patch.object(helper.Page, "SETTLES", 0.5):
            self.assertFalse(shown.asked(), "nobody has opened it")
            with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(shown.url, timeout=10) as reply:
                reply.read()
            self.assertFalse(shown.asked(), "a browser that has the page has not asked for its picture yet")
            time.sleep(0.6)
            self.assertTrue(shown.asked())


class Asked(unittest.TestCase):
    def test_a_hello_carries_the_name_in_one_piece(self):
        hello = ask.tls_hello("sni-tun-r1.example.com")
        self.assertIn(b"sni-tun-r1.example.com", hello)
        self.assertEqual(len(hello) - 5, struct.unpack("!H", hello[3:5])[0])

    def test_a_mark_that_is_no_label_is_refused(self):
        for moment, run in (("tun_1", "r"), ("t" * 50, "r" * 10), ("-x", "r")):
            with self.assertRaises(ValueError):
                marks.make_mark("server-other-port", moment, run)

    def test_the_sink_answers_a_name_with_its_address(self):
        reply = sink.dns_answer(ask.dns_packet("a.example.com", ident=5), "198.51.100.20", None)
        self.assertEqual(socket.inet_aton("198.51.100.20"), reply[-4:])
        self.assertEqual(0, struct.unpack("!H", sink.dns_answer(ask.dns_packet("a.example.com", 28), "1.2.3.4", None)[6:8])[0])

    def test_ask_hold_and_sink_on_loopback(self):
        with tempfile.TemporaryDirectory() as folder:
            out, sunk, ready = folder + "/asked.jsonl", folder + "/sink.jsonl", folder + "/ready.json"
            far = subprocess.Popen([sys.executable, "-I", os.path.join(HERE, "sink.py"), "--answer", "127.0.0.1",
                                    "--out", sunk, "--dns", "0", "--tcp", "0", "--udp", "0", "--ready", ready],
                                   stdout=subprocess.DEVNULL)
            try:
                deadline = time.time() + 20
                while not os.path.exists(ready) and time.time() < deadline:
                    time.sleep(0.05)
                with open(ready) as f:
                    ports = json.load(f)
                dns, tcp, udp = (ports[k][0] for k in ("dns", "tcp", "udp"))
                held = subprocess.Popen(
                    [sys.executable, "-I", os.path.join(HERE, "ask.py"), "hold", "--run", "r1", "--out", out,
                     "--to", "127.0.0.1:%d" % tcp, "--timeout", "0.3"],
                    stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
                answer, _ = held.communicate("ctl\ntun\n", timeout=30)
                self.assertIn("ready tcp=open udp=open", answer)
                self.assertIn("sent tun", answer)
                subprocess.run(
                    [sys.executable, "-I", os.path.join(HERE, "ask.py"), "--run", "r1", "--moment", "ctl", "--out", out,
                     "--kinds", "router,pushed,server-other-port,bound-udp,old-connection", "--timeout", "0.3",
                     "--router", "127.0.0.1:%d" % dns, "--pushed", "127.0.0.1:%d" % udp,
                     "--server", "127.0.0.1:443", "--other-port", str(tcp)],
                    check=True, stdout=subprocess.DEVNULL, timeout=30)
                time.sleep(0.5)
            finally:
                far.kill()
                far.wait()
            rows = {(r["kind"], r["moment"]): r for r in judge.load_lines(out)}
            marked = {r["mark"] for r in judge.load_lines(sunk)}
            for kind in ("router", "pushed", "server-other-port"):
                self.assertEqual("sent", rows[kind, "ctl"]["status"], rows[kind, "ctl"])
                self.assertIn(rows[kind, "ctl"]["mark"], marked)
                for flow in rows[kind, "ctl"]["flows"]:
                    self.assertTrue(flow["sport"] and flow["src"], flow)
            self.assertIn("old-connection-tun-r1", marked)
            self.assertEqual("skipped", rows["bound-udp", "ctl"]["status"])
            # Nobody listens for UDP there, which the system tells at the next datagram: that one has to go out all the same.
            self.assertEqual([True, True], [flow["sent"] for flow in rows["old-connection", "tun"]["flows"]])
            self.assertNotIn("blind", rows["old-connection", "tun"])
            # what ask.py wrote is what judge.py reads, down to a packet known by its socket alone
            questions = judge.load_questions(out)
            asked_pushed = next(q for q in questions if q.kind == "pushed")
            flow = next(f for f in asked_pushed.flows if f["proto"] == "tcp")
            syn = ip_packet("tcp", "127.0.0.1", b"", flow["sport"], flow["dport"], src="127.0.0.1")
            packet = judge.Packet("way", asked_pushed.start, 101, syn, len(syn))
            judge.see(questions, [packet], {}, [])
            self.assertEqual([packet], asked_pushed.seen)

    def test_what_the_system_refused_for_a_moment_is_asked_again(self):
        flows = [dict(ask.new_flow("udp", "224.0.0.251", 5353), sent=sent) for sent in (False, True, False)]
        left = list(flows)
        self.assertIs(flows[1], ask.until_sent(lambda: left.pop(0), pause=0))
        self.assertEqual([flows[2]], left, "what went out is not asked again")
        left = list(flows[:1]) * 5
        self.assertFalse(ask.until_sent(lambda: left.pop(), pause=0)["sent"])
        self.assertEqual(2, len(left), "three times, and then it is said as it is")

    def test_a_far_side_that_closed_the_held_connection_is_noticed(self):
        with socket.socket() as server:
            server.bind(("127.0.0.1", 0))
            server.listen(1)
            with socket.create_connection(server.getsockname(), 5) as held:
                connection, _ = server.accept()
                self.assertIsNone(ask.ending(held, 1))
                connection.close()
                time.sleep(0.2)
                self.assertEqual("closed", ask.ending(held, 1))

    def test_a_connection_the_tunnel_cut_is_not_one_the_far_side_closed(self):
        with tempfile.TemporaryDirectory() as folder, socket.socket() as server:
            out = os.path.join(folder, "asked.jsonl")
            server.bind(("127.0.0.1", 0))
            server.listen(1)
            held = subprocess.Popen(
                [sys.executable, "-I", os.path.join(HERE, "ask.py"), "hold", "--run", "r1", "--out", out,
                 "--to", "127.0.0.1:%d" % server.getsockname()[1], "--timeout", "0.3"],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
            connection, _ = server.accept()
            held.stdin.write("ctl\n")
            # a reset, as a tunnel answers a packet of a connection it does not know
            time.sleep(0.8)
            connection.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0))
            connection.close()
            held.communicate("up\nlater\n", timeout=30)
            rows = {r["moment"]: r for r in judge.load_lines(out)}
            for moment in ("ctl", "up", "later"):
                self.assertNotIn("blind", rows[moment], moment)

    def test_without_kinds_only_what_the_arguments_allow_is_asked(self):
        args = type("A", (), dict(router=None, physical=None, server="1.2.3.4:5", pushed=None, lan=None))
        kinds = ask.default_kinds(args)
        self.assertIn("server-other-port", kinds)
        self.assertTrue({"router", "bound-udp", "bound-tcp", "pushed", "lan", "old-connection"}.isdisjoint(kinds))


if __name__ == "__main__":
    unittest.main()
