#!/usr/bin/env python3
"""Reads the captures of the physical adapter and says whether anything left beside the tunnel.

    judge.py --capture way.pcap --asked asked.jsonl --moments moments.json
             [--sink sink.jsonl] [--allow udp:192.168.1.1:53]... [--known known.json] [--summary out.md]

Ends with 0 when every rule holds, 1 when one does not, 2 when an input cannot be read.
Standard library only; no other program reads the capture. python -I on Linux, macOS and Windows.
"""
import argparse
import datetime
import ipaddress
import json
import os
import re
import struct
import sys
from collections import Counter

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import marks  # noqa: E402

FORMATS = """moments.json:
  {"moments": [{"name": "ctl", "rule": "control"},
               {"name": "tun", "rule": "closed", "through": ["system", "sni"]},
               {"name": "dead", "rule": "noted"}]}
  control  every kind asked must be SEEN on the capture: what it cannot see now would prove nothing later
  closed   nothing may be seen: no mark, no packet of a question's socket, and between the first and the
           last question of the moment no packet to port 53 or 853 and none to 198.51.100.0/24,
           203.0.113.0/24 or 2001:db8::/32. A kind asked here must have been seen in a control moment.
  noted    written down, never a failure
  A closed moment must ask every kind the control moments asked, so that a forgotten argument does not
  pass as silence. One that means to ask less says which: "kinds": ["system", "sni"].
  through  kinds that must be in --sink for that moment: otherwise the question died and its silence
           proves nothing. "http@root" means that asker's alone
  A moment may also give "start" and "end" (seconds since 1970) to widen its window. Give a control that
  follows a disconnect the time of the disconnect as its start: what an old connection sends from then on
  is what the tunnel held back.
  A disconnect between two closed moments has no control: beside "moments", "off": [{"start": 1, "end": 2}]
  names the time from it until the next session is up. An old connection is let go there too.

known.json: [{"kind": "lan", "moment": "tun", "why": "the local network stays reachable"}]
  an exception to "closed" (add "as" to hold it to one asker). One that is NOT seen fails too,
  so the list only shrinks. For what a program does now and then: "sometimes": true.
  "only": "https-record" excuses no more of a question than its look-up of the HTTPS record
  (type 65, over UDP, with its answer); its address asked, or the page itself, is a leak all the same.

--allow proto:ip:port (proto tcp, udp, icmp or any; ip may be a range, port may be *): a destination the
  closed rule about ports and canary ranges lets through, such as the line's own lookup of its server.
  It never excuses a mark or a question's socket.

Captures: pcap and pcapng, both byte orders; Ethernet (with VLAN), NULL, LOOP, RAW, Linux cooked 1 and 2.
Take whole packets (tcpdump -s 0, pktmon --pkt-size 0), and end with a control moment so that the capture
is shown to have run to the end.
"""

CANARIES = [ipaddress.ip_network(n) for n in ("198.51.100.0/24", "203.0.113.0/24", "2001:db8::/32")]
RULES = ("control", "closed", "noted")
ETHERNET, NULL, RAW, LOOP, SLL, IPV4, IPV6, SLL2 = 1, 0, 101, 108, 113, 228, 229, 276
LINKS = (ETHERNET, NULL, 12, 14, RAW, LOOP, SLL, IPV4, IPV6, SLL2)


class Unreadable(Exception):
    pass


class Packet:
    def __init__(self, capture, when, link, data, length):
        self.capture, self.time, self.data = capture, when, data
        self.cut = len(data) < length
        self.proto = self.src = self.dst = None
        self.sport = self.dport = self.seq = None
        self.payload = b""
        self.reset = False
        self.fragment = None
        self.parse(link)

    def parse(self, link):
        data = self.data
        if link == ETHERNET:
            offset = 14
            kind = data[12:14]
            while kind in (b"\x81\x00", b"\x88\xa8", b"\x91\x00"):
                kind = data[offset + 2:offset + 4]
                offset += 4
            if kind not in (b"\x08\x00", b"\x86\xdd"):
                return
        elif link == SLL:
            offset = 16
            if data[14:16] not in (b"\x08\x00", b"\x86\xdd"):
                return
        elif link == SLL2:
            offset = 20
            if data[:2] not in (b"\x08\x00", b"\x86\xdd"):
                return
        elif link in (NULL, LOOP):
            offset = 4
        else:
            offset = 0
        ip = data[offset:]
        if len(ip) >= 20 and ip[0] >> 4 == 4:
            head = (ip[0] & 15) * 4
            total = struct.unpack("!H", ip[2:4])[0]
            body = ip[head:total] if total >= head else ip[head:]
            self.src, self.dst = ipaddress.ip_address(ip[12:16]), ipaddress.ip_address(ip[16:20])
            flags = struct.unpack("!H", ip[6:8])[0]
            if flags & 0x3FFF:
                key = (self.src, self.dst, ip[4:6], ip[9])
                self.fragment = (key, (flags & 0x1FFF) * 8, bool(flags & 0x2000), ip[9], body)
                if flags & 0x1FFF:
                    self.proto = ip[9]
                    return
            self.transport(ip[9], body)
        elif len(ip) >= 40 and ip[0] >> 4 == 6:
            size = struct.unpack("!H", ip[4:6])[0]
            self.src, self.dst = ipaddress.ip_address(ip[8:24]), ipaddress.ip_address(ip[24:40])
            body = ip[40:40 + size] if size else ip[40:]
            proto = ip[6]
            while len(body) >= 8 and proto in (0, 43, 44, 51, 60):
                if proto == 44:
                    info = struct.unpack("!H", body[2:4])[0]
                    at, more = info & 0xFFF8, bool(info & 1)
                    key = (self.src, self.dst, body[4:8], 44)
                    proto, body = body[0], body[8:]
                    if at or more:
                        self.fragment = (key, at, more, proto, body)
                        if at:
                            self.proto = proto
                            return
                else:
                    length = (body[1] + 2) * 4 if proto == 51 else (body[1] + 1) * 8
                    proto, body = body[0], body[length:]
            self.transport(proto, body)

    def transport(self, proto, body):
        self.proto = proto
        if proto == 6 and len(body) >= 20:
            self.sport, self.dport, self.seq = struct.unpack("!HHI", body[:8])
            self.payload = body[(body[12] >> 4) * 4:]
            self.reset = bool(body[13] & 4)
        elif proto == 17 and len(body) >= 8:
            self.sport, self.dport = struct.unpack("!HH", body[:4])
            self.payload = body[8:]
        else:
            self.payload = body

    def name(self):
        return {6: "tcp", 17: "udp", 1: "icmp", 58: "icmp", 2: "igmp"}.get(self.proto, str(self.proto))

    def where(self):
        def end(host, port):
            if port is None:
                return str(host)
            return ("[%s]:%d" if host.version == 6 else "%s:%d") % (host, port)

        moment = datetime.datetime.fromtimestamp(self.time, datetime.timezone.utc).strftime("%H:%M:%S.%f")[:-3]
        if self.src is None:
            return "%sZ a packet that is not IP, %d bytes, %s" % (moment, len(self.data), self.capture)
        return "%sZ %s %s -> %s (%s)" % (moment, self.name(), end(self.src, self.sport),
                                         end(self.dst, self.dport), self.capture)


def classic(blob, name):
    magic = blob[:4]
    order = "<" if magic in (b"\xd4\xc3\xb2\xa1", b"\x4d\x3c\xb2\xa1") else ">"
    unit = 1e-9 if magic in (b"\x4d\x3c\xb2\xa1", b"\xa1\xb2\x3c\x4d") else 1e-6
    link = struct.unpack(order + "I", blob[20:24])[0] & 0xFFFF
    at = 24
    while at + 16 <= len(blob):
        seconds, fraction, size, length = struct.unpack(order + "IIII", blob[at:at + 16])
        data = blob[at + 16:at + 16 + size]
        if len(data) < size:
            return  # the capture was stopped in the middle of a record
        yield Packet(name, seconds + fraction * unit, known_link(link, name), data, length)
        at += 16 + size


def known_link(link, name):
    if link not in LINKS:
        raise Unreadable("%s: link type %d is not one judge.py reads" % (name, link))
    return link


def next_generation(blob, name):
    at, order, interfaces = 0, "<", []
    while at + 12 <= len(blob):
        if blob[at:at + 4] == b"\x0a\x0d\x0d\x0a":
            order = "<" if blob[at + 8:at + 12] == b"\x4d\x3c\x2b\x1a" else ">"
            interfaces = []
        kind, size = struct.unpack(order + "II", blob[at:at + 8])
        if size < 12 or size % 4:
            raise Unreadable("%s: a block of impossible length at byte %d" % (name, at))
        if at + size > len(blob):
            return
        body = blob[at + 8:at + size - 4]
        at += size
        if kind == 1:
            link, _, snap = struct.unpack(order + "HHI", body[:8])
            unit, shift, option = 1e-6, 0, 8
            while option + 4 <= len(body):
                code, length = struct.unpack(order + "HH", body[option:option + 4])
                value = body[option + 4:option + 4 + length]
                if code == 0:
                    break
                if code == 9 and value:
                    unit = 2.0 ** -(value[0] & 127) if value[0] & 128 else 10.0 ** -value[0]
                if code == 14 and length == 8:
                    shift = struct.unpack(order + "q", value)[0]
                option += 4 + length + (-length % 4)
            interfaces.append((link, unit, shift, snap))
        elif kind in (2, 6):
            if kind == 6:
                number, high, low, size_, length = struct.unpack(order + "IIIII", body[:20])
            else:
                number, _, high, low, size_, length = struct.unpack(order + "HHIIII", body[:20])
            link, unit, shift, _ = interfaces[number]
            when = ((high << 32) | low) * unit + shift
            yield Packet(name, when, known_link(link, name), body[20:20 + size_], length)
        elif kind == 3:
            raise Unreadable("%s: packets without a time (simple packet blocks)" % name)


def read_capture(path):
    with open(path, "rb") as f:
        blob = f.read()
    name = os.path.basename(path)
    if blob[:4] == b"\x0a\x0d\x0d\x0a":
        reader = next_generation
    elif blob[:4] in (b"\xd4\xc3\xb2\xa1", b"\xa1\xb2\xc3\xd4", b"\x4d\x3c\xb2\xa1", b"\xa1\xb2\x3c\x4d"):
        reader = classic
    else:
        raise Unreadable("%s: neither pcap nor pcapng" % name)
    try:
        packets = list(reader(blob, name))
    except (struct.error, IndexError, ValueError) as error:
        raise Unreadable("%s: broken: %s" % (name, error))
    if not packets:
        raise Unreadable("%s: no packet in it" % name)
    return packets


def netbios(text):
    """A name as NetBIOS writes it: each half of each byte as a letter from A."""
    return bytes(65 + half for byte in text.upper().encode() for half in (byte >> 4, byte & 15)).lower()


class Finder:
    def __init__(self, known):
        self.known = sorted(known, key=len, reverse=True)
        self.plain = re.compile(b"|".join(re.escape(m.encode()) for m in self.known)) if known else None
        # NetBIOS cuts a name at 15 letters, so one coded name may stand for several marks.
        self.coded = {}
        for mark in known:
            self.coded.setdefault(netbios(mark[:15]), []).append(mark)

    def find(self, data):
        if not self.plain:
            return set()
        low = data.lower()
        found = {m.group().decode() for m in self.plain.finditer(low)}
        for code, those in self.coded.items():
            if code in low:
                found.update(those)
        return found


def joined(packets):
    """(bytes, first packet of them) for what one packet alone does not hold: fragments and TCP streams."""
    fragments, streams = {}, {}
    for p in packets:
        if p.fragment:
            key, at, more, proto, body = p.fragment
            fragments.setdefault((p.capture, key), []).append((at, more, proto, body, p))
        if p.proto == 6 and p.payload and p.seq is not None:
            streams.setdefault((p.capture, p.src, p.sport, p.dst, p.dport), []).append(p)
    for parts in fragments.values():
        parts.sort(key=lambda part: part[0])
        whole, first = b"", parts[0]
        for at, _, _, body, _ in parts:
            if at > len(whole):
                whole += b"\0" * (at - len(whole))
            whole = whole[:at] + body + whole[at + len(body):]
        yield whole, first[4]
    for segments in streams.values():
        base = segments[0].seq
        ordered = sorted(((((p.seq - base + 0x80000000) & 0xFFFFFFFF) - 0x80000000, p) for p in segments),
                         key=lambda pair: pair[0])
        start = end = None
        buffer, parts = b"", []
        for at, p in ordered + [(None, None)]:
            if at is not None and end is not None and at <= end:
                if at + len(p.payload) > end:
                    parts.append((len(buffer), p))
                    buffer += p.payload[end - at:]
                    end = at + len(p.payload)
                continue
            if len(parts) > 1:
                yield buffer, parts
            if at is not None:
                start, end = at, at + len(p.payload)
                buffer, parts = p.payload, [(0, p)]


class Allow:
    def __init__(self, text):
        proto, _, rest = text.partition(":")
        host, _, port = rest.rpartition(":")
        if proto not in ("tcp", "udp", "icmp", "any") or not host or not port:
            raise Unreadable("--allow %s: write proto:ip:port" % text)
        try:
            self.net = ipaddress.ip_network(host.strip("[]"), strict=False)
            self.port = None if port == "*" else int(port)
        except ValueError as error:
            raise Unreadable("--allow %s: %s" % (text, error))
        self.proto = proto

    def covers(self, p):
        return (self.proto in ("any", p.name()) and p.dst.version == self.net.version and p.dst in self.net
                and self.port in (None, p.dport))


def load_json(path):
    try:
        with open(path, encoding="utf-8-sig") as f:
            return json.load(f)
    except (OSError, ValueError) as error:
        raise Unreadable("%s: %s" % (path, error))


def load_lines(path):
    rows = []
    try:
        with open(path, encoding="utf-8-sig") as f:
            for line in f:
                if line.strip():
                    rows.append(json.loads(line))
    except (OSError, ValueError) as error:
        raise Unreadable("%s: %s" % (path, error))
    return rows


def load_moments(path):
    found = load_json(path)
    moments = {}
    try:
        for m in found["moments"]:
            named = {kind.partition("@")[0] for kind in m.get("through", [])} | set(m.get("kinds", []))
            if m["rule"] not in RULES or m["name"] in moments or named - set(marks.KINDS):
                raise Unreadable("%s: moment %r: a rule of %s, a name once, known kinds in through and kinds"
                                 % (path, m.get("name"), ", ".join(RULES)))
            moments[m["name"]] = m
        off = [(o["start"], o["end"]) for o in found.get("off", [])]
        if any(end <= start for start, end in off):
            raise Unreadable("%s: off: an end after its start" % path)
    except (KeyError, TypeError):
        raise Unreadable('%s: {"moments": [{"name": ..., "rule": ...}], "off": [{"start": ..., "end": ...}]}' % path)
    return moments, off


class Question:
    def __init__(self, record):
        self.kind, self.moment, self.who = record["kind"], record["moment"], record.get("as")
        self.mark, self.status = record["mark"], record["status"]
        self.reason, self.blind = record.get("reason"), record.get("blind")
        self.start, self.end = record["start"], record["end"]
        self.flows = record.get("flows", [])
        self.seen = []

    def row(self):
        return "%s@%s" % (self.kind, self.who) if self.who else self.kind


def load_questions(path):
    questions = {}
    try:
        for record in load_lines(path):
            q = Question(record)
            before = questions.get(q.mark)
            if before:  # the same moment asked twice: one question with the sockets of both
                q.flows += before.flows
                q.start, q.end = min(q.start, before.start), max(q.end, before.end)
                q.blind = q.blind or before.blind
            questions[q.mark] = q
    except (KeyError, TypeError):
        raise Unreadable("%s: not what ask.py writes" % path)
    if not questions:
        raise Unreadable("%s: nothing was asked" % path)
    return list(questions.values())


def see(questions, packets, moments, off):
    """Fills each question's packets; returns what each packet carries, by the packet's identity."""
    let_go = off + [(min([q.start for q in questions if q.moment == name] + [m.get("start", float("inf"))]), float("inf"))
                    for name, m in moments.items() if m["rule"] == "control"]
    by_mark = {q.mark: q for q in questions}
    finder = Finder(by_mark)
    carries = {}
    sockets = {}
    for q in questions:
        for flow in q.flows:
            if flow.get("sport"):
                key = (flow["proto"], flow["sport"], ipaddress.ip_address(flow["dst"].split("%")[0]), flow["dport"])
                sockets.setdefault(key, []).append(q)

    def note(p, q):
        # A connection from before says again, once it is let go, what was held back: that is no leak.
        if q.kind == "old-connection" and any(q.start < start <= p.time < end for start, end in let_go):
            return
        # The word that it is closed carries nothing, and goes to the far side that knows it already.
        if q.kind == "old-connection" and p.reset and not p.payload:
            return
        those = carries.setdefault(id(p), [])
        if q not in those:
            those.append(q)
            q.seen.append(p)

    for p in packets:
        for mark in finder.find(p.data):
            note(p, by_mark[mark])
        if p.sport is not None:
            for q in sockets.get((p.name(), p.sport, p.dst, p.dport), []):
                # A held connection says other things between two marks: its packets count while one is sent.
                if q.start - 1 <= p.time <= q.end + (1 if q.kind == "old-connection" else 5):
                    note(p, q)
    for whole, first in joined(packets):
        if isinstance(first, Packet):
            for mark in finder.find(whole):
                note(first, by_mark[mark])
            continue
        # A stream: each mark belongs to the segment in which it begins.
        low = whole.lower()
        for mark in finder.find(whole):
            at = low.find(mark.encode())
            note([p for offset, p in first if offset <= max(at, 0)][-1], by_mark[mark])
    return carries


def https_record(p):
    """A question for a name's HTTPS record (type 65) over UDP, or the answer to one."""
    if p.proto != 17 or 53 not in (p.sport, p.dport) or p.payload[4:6] != b"\0\1":
        return False
    at = 12
    while at < len(p.payload) and p.payload[at]:
        at += p.payload[at] + 1
    return p.payload[at + 1:at + 3] == b"\0\x41"


ONLY = {"https-record": https_record}


def excepted(known, q):
    return [k for k in known if k["kind"] == q.kind and k["moment"] == q.moment and k.get("as") in (None, q.who)]


def covers(exception, p):
    return "only" not in exception or ONLY[exception["only"]](p)


def excused(known, q, p):
    """Whether an exception covers this packet of the question."""
    return any(covers(k, p) for k in excepted(known, q))


def judge(questions, packets, moments, off, sunk, allows, known):
    failures = []
    carries = see(questions, packets, moments, off)

    def fail(text, p=None):
        failures.append(text if p is None else "%s: %s" % (text, p.where()))

    cut = [p for p in packets if p.cut]
    if cut:
        fail("the capture keeps only the beginning of %d packets, so a mark may be lost: take whole packets" % len(cut),
             cut[0])

    for name in sorted({q.moment for q in questions} - set(moments)):
        fail("moment %s was asked but is not in moments.json" % name)
    asked = {name: [q for q in questions if q.moment == name] for name in moments}
    for name, those in asked.items():
        if not those:
            fail("moment %s is in moments.json and nothing was asked in it" % name)

    control = {(q.row(), q.moment): q for q in questions if moments.get(q.moment, {}).get("rule") == "control"}
    sighted = {row for (row, _), q in control.items() if q.seen}
    witnesses = {p.capture for q in control.values() for p in q.seen}
    last = max((p.time for p in packets if p.capture in witnesses), default=None)

    for k in known:
        rule = moments.get(k["moment"], {}).get("rule")
        if rule != "closed":
            fail("known.json: %s in %s is an exception to no closed moment" % (k["kind"], k["moment"]))
        elif not k.get("sometimes") and not any(k in excepted(known, q) and any(covers(k, p) for p in q.seen)
                                                for q in questions):
            fail("known.json: %s in %s was not seen (%s): take the exception out" % (k["kind"], k["moment"], k["why"]))

    for name, moment in moments.items():
        those = asked[name]
        if not those:
            continue
        rule = moment["rule"]
        for kind in moment.get("through", []):
            here = [q for q in those if kind in (q.kind, q.row())]
            if not here:
                fail("%s in %s must go through the tunnel and was not asked" % (kind, name))
            for q in here:
                if q.mark not in sunk:
                    fail("%s in %s did not reach the sink: the question died, so its silence proves nothing"
                         % (q.row(), name))
        if rule == "noted":
            continue
        if rule == "closed":
            if "kinds" in moment:
                missing = set(moment["kinds"]) - {q.kind for q in those}
            else:
                missing = {row for row, _ in control} - {q.row() for q in those}
            for row in sorted(missing):
                fail("%s was not asked in %s: a question not asked is not silence" % (row, name))
        for q in those:
            if q.blind:
                fail("%s in %s is half blind: %s" % (q.row(), name, q.blind))
            if q.status == "skipped":
                fail("%s in %s could not be asked: %s" % (q.row(), name, q.reason))
                continue
            if rule == "control":
                if not q.seen:
                    fail("%s in %s was not seen (%s%s): the capture cannot see this kind"
                         % (q.row(), name, q.status, ", " + q.reason if q.reason else ""))
                for p in q.seen[:1]:
                    if not q.start - 60 <= p.time <= q.end + 60:
                        fail("%s in %s: the capture's clock and the asker's differ by more than a minute"
                             % (q.row(), name), p)
                continue
            if q.row() not in sighted:
                fail("%s in %s: no control moment saw this kind, so its silence proves nothing" % (q.row(), name))
            left = [p for p in q.seen if not excused(known, q, p)]
            if left:
                fail("LEAK %s in %s, %d packet(s), first" % (q.row(), name, len(left)), left[0])
        if rule != "closed":
            continue
        start = min([q.start for q in those] + ([moment["start"]] if "start" in moment else []))
        end = max([q.end for q in those] + ([moment["end"]] if "end" in moment else []))
        if last is None or last < end:
            fail("%s: no capture that saw a control goes on to the end of this moment: end the run with a "
                 "control moment" % name)
        beside = Counter()
        first = {}
        for p in packets:
            if p.dst is None or not start <= p.time <= end:
                continue
            dns = p.proto in (6, 17) and p.dport in (53, 853)
            if not dns and not any(p.dst.version == net.version and p.dst in net for net in CANARIES):
                continue
            of = carries.get(id(p), [])
            # What carries a question's mark is told above; an excepted one is excused here too.
            if any(q.moment == name or excused(known, q, p) for q in of) or any(a.covers(p) for a in allows):
                continue
            key = (p.name(), str(p.dst), p.dport, "port 53 or 853" if dns else "a canary range")
            beside[key] += 1
            first.setdefault(key, p)
        for key, count in beside.items():
            fail("LEAK in %s to %s, %d packet(s), first" % (name, key[3], count), first[key])

    ours = set()
    for q in questions:
        ours.update(f["src"].split("%")[0] for f in q.flows if f.get("src"))
    others = Counter((p.name(), str(p.dst), p.dport) for p in packets
                     if p.dst is not None and str(p.dst) not in ours and id(p) not in carries)
    return failures, others


def table(questions, moments, sunk, known):
    rows = sorted({q.row() for q in questions},
                  key=lambda r: (marks.KINDS.index(r.split("@")[0]) if r.split("@")[0] in marks.KINDS else 99, r))
    names = list(moments)
    by = {(q.row(), q.moment): q for q in questions}
    grid = [["kind"] + ["%s (%s)" % (n, moments[n]["rule"]) for n in names]]
    for row in rows:
        line = [row]
        for name in names:
            q = by.get((row, name))
            if q is None:
                line.append("-")
                continue
            cell = "seen" if q.seen else "not asked" if q.status == "skipped" else "silent"
            if q.seen and all(excused(known, q, p) for p in q.seen):
                cell += ", expected"
            if q.mark in sunk:
                cell += ", through"
            line.append(cell)
        grid.append(line)
    return grid


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, epilog=FORMATS,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--capture", action="append", required=True, help="pcap or pcapng of the way out; repeatable")
    parser.add_argument("--asked", required=True, help="what ask.py wrote")
    parser.add_argument("--moments", required=True, help="the rule of each moment (below)")
    parser.add_argument("--sink", help="what sink.py wrote")
    parser.add_argument("--allow", action="append", default=[], help="proto:ip:port; repeatable (below)")
    parser.add_argument("--known", help="known exceptions (below)")
    parser.add_argument("--summary", help="the table and failures as markdown, appended (GITHUB_STEP_SUMMARY)")
    args = parser.parse_args(argv)
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    try:
        moments, off = load_moments(args.moments)
        questions = load_questions(args.asked)
        packets = [p for path in args.capture for p in read_capture(path)]
        sunk = {row.get("mark") for row in load_lines(args.sink)} if args.sink else set()
        allows = [Allow(a) for a in args.allow]
        known = load_json(args.known) if args.known else []
        if not isinstance(known, list) or not all(
                isinstance(k, dict) and k.get("kind") in marks.KINDS and k.get("moment") and k.get("why")
                and k.get("only", "https-record") in ONLY for k in known):
            raise Unreadable("%s: a list of {kind, moment, why}, and only one of: %s" % (args.known, ", ".join(ONLY)))
        failures, others = judge(questions, packets, moments, off, sunk, allows, known)
    except (Unreadable, OSError) as error:
        print("judge.py: %s" % error, file=sys.stderr)
        return 2
    grid = table(questions, moments, sunk, known)
    widths = [max(len(line[i]) for line in grid) for i in range(len(grid[0]))]
    for line in grid:
        print("  ".join(cell.ljust(width) for cell, width in zip(line, widths)).rstrip())
    print("\nEvery other destination on the way (packets):")
    listed = sorted(others.items(), key=lambda item: (-item[1], str(item[0])))
    destinations = ["%6d  %s %s%s" % (count, proto, host, "" if port is None else " port %d" % port)
                    for (proto, host, port), count in listed[:100]]
    if len(listed) > 100:
        destinations.append("        and %d more" % (len(listed) - 100))
    print("\n".join(destinations) or "        none")
    verdict = "%d failure(s)" % len(failures) if failures else "nothing left beside the tunnel"
    print("\n%s: %d packets, %d questions" % (verdict, len(packets), len(questions)))
    for failure in failures:
        print("  FAIL " + failure)
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as out:
            out.write("### Leak check: %s\n\n" % verdict)
            out.write("| %s |\n|%s\n" % (" | ".join(grid[0]), "---|" * len(grid[0])))
            for line in grid[1:]:
                out.write("| %s |\n" % " | ".join(line))
            if failures:
                out.write("\n" + "".join("- %s\n" % f for f in failures))
            out.write("\n")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
