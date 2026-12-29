#!/usr/bin/env python3
"""The questions of scripts/rust-core-android-leak.sh, for a phone that has no Python.

    plan   --run r1 --moment up --out batch.txt [--no-ipv6] --router 10.0.2.3 --server 10.0.2.2:443
           the lines of one moment for ShellNet's `batch`
    record --run r1 --moment up --batch batch.txt --output device.txt --start <time> --out asked.jsonl
           what the phone said of them, as scripts/leak-checks/ask.py writes it, for judge.py

The questions, their marks and their bytes are ask.py's. Standard library only; python -I.
"""
import argparse
import os
import struct
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "leak-checks"))
import ask  # noqa: E402
import marks  # noqa: E402

# Not asked of a phone: icmp (the script pings the test network beside these), mdns and lan
# (the local network is not the tunnel's), the bound sockets (an app may not bind past a VPN),
# pushed and old-connection (no network to push from, no socket that outlives the shell).
KINDS = ("system", "router", "own-dns", "dot", "sni", "http", "udp", "quic", "tcp", "ipv6", "server-other-port")


def lines(kind, mark, router, server):
    name = "%s.%s" % (mark, marks.SUFFIX)
    line = mark.encode() + b"\n"

    def udp(host, port, data):
        return "udp %s %d %s" % (host, port, data.hex())

    def tcp(host, port, data):
        return "tcp %s %d %s" % (host, port, data.hex())

    def dns(host):
        packet = ask.dns_packet(name)
        return [udp(host, 53, packet), tcp(host, 53, struct.pack("!H", len(packet)) + packet)]

    if kind == "system":
        return ["lookup %s" % name]
    if kind == "router":
        return dns(router)
    if kind == "own-dns":
        return dns("8.8.8.8")
    if kind == "dot":
        hello = ask.tls_hello(name)
        return [tcp("198.51.100.8", 853, hello), tcp("9.9.9.9", 853, hello)]
    if kind == "sni":
        return [tcp("198.51.100.9", 443, ask.tls_hello(name))]
    if kind == "http":
        return ["http %s 198.51.100.12" % name]
    if kind == "udp":
        return [udp("198.51.100.10", 3478, ask.stun_packet(mark))]
    if kind == "quic":
        return [udp("198.51.100.10", 443, ask.quic_packet(mark))]
    if kind == "tcp":
        return [tcp("198.51.100.11", 8080, line)]
    if kind == "ipv6":
        return [udp("2001:db8::7", 8080, line), tcp("2001:db8::7", 8080, line)]
    host, port = ask.address(server, 443)
    other = 8081 if port == 8080 else 8080
    return [udp(host, other, line), tcp(host, other, line)]


def plan(args):
    with open(args.out, "w", encoding="utf-8") as out:
        for kind in KINDS:
            if kind == "ipv6" and args.no_ipv6:
                continue
            mark = marks.make_mark(kind, args.moment, args.run)
            for number, text in enumerate(lines(kind, mark, args.router, args.server)):
                out.write("%s.%d %s\n" % (kind, number, text))


def record(args):
    with open(args.batch, encoding="utf-8") as batch:
        asked = [line.split()[0] for line in batch if line.strip()]
    said = {}
    with open(args.output, encoding="utf-8", errors="replace") as output:
        for line in output:
            part = line.split()
            if len(part) >= 2 and part[1] in ("FLOW", "DONE"):
                said[part[0]] = part[1:]
    for kind in dict.fromkeys(name.rsplit(".", 1)[0] for name in asked):
        mine = [name for name in asked if name.rsplit(".", 1)[0] == kind]
        flows, silent = [], []
        for name in mine:
            got = said.get(name)
            if got is None:
                silent.append(name)
            elif got[0] == "FLOW" and len(got) == 8:
                proto, src, sport, dst, dport, sent, error = got[1:]
                flows.append({"proto": proto, "src": None if src == "-" else src, "sport": int(sport),
                              "dst": dst, "dport": int(dport), "sent": sent == "1",
                              "error": None if error == "-" else error})
        status = reason = None
        if len(silent) == len(mine):
            status, reason = "skipped", "the phone said nothing of it"
        ask.write(args.out, ask.record_of(args.run, args.moment, kind, None, args.start, flows, reason, status))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("plan", "record"):
        one = sub.add_parser(name)
        one.add_argument("--run", required=True)
        one.add_argument("--moment", required=True)
        one.add_argument("--out", required=True)
        if name == "plan":
            one.add_argument("--router", required=True)
            one.add_argument("--server", required=True)
            one.add_argument("--no-ipv6", action="store_true")
        else:
            one.add_argument("--batch", required=True)
            one.add_argument("--output", required=True)
            one.add_argument("--start", type=float, required=True)
    args = parser.parse_args()
    (plan if args.cmd == "plan" else record)(args)


if __name__ == "__main__":
    main()
