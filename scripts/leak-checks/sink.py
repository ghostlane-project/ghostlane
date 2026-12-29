#!/usr/bin/env python3
"""The far side of a leak check: answers like a server and writes down every mark that reaches it.

    sink.py --answer 198.51.100.20 --out sink.jsonl [--bind 127.0.0.1] [--dns 53] [--tcp 80,443] [--udp 3478]

DNS (UDP and TCP on --dns) answers every name with --answer (and --answer6 for AAAA). Every TCP port of
--tcp takes what comes: an HTTP request gets a 200, a TLS hello is read for its server name and closed,
anything else is read for as long as it comes. Every UDP port of --udp reads and says nothing.

Each mark seen is one JSON line in --out: mark, proto, port, peer, time. judge.py --sink reads it to
prove that a question went through the tunnel and did not merely die. Port 0 picks a free one; --ready
is written, when everything listens, with the ports taken. Runs until it is stopped.
Standard library only; python -I on Linux, macOS and Windows.
"""
import argparse
import json
import os
import socket
import struct
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import marks  # noqa: E402


def dns_answer(query, answer, answer6):
    """The reply to a query of one name, or None for what is not one."""
    if len(query) < 17 or query[2] & 0x80 or struct.unpack("!H", query[4:6])[0] < 1:
        return None
    end = 12
    while end < len(query) and query[end]:
        end += query[end] + 1
    end += 5
    if end > len(query):
        return None
    qtype = struct.unpack("!H", query[end - 4:end - 2])[0]
    data = None
    if qtype == 1 and answer:
        data = socket.inet_pton(socket.AF_INET, answer)
    elif qtype == 28 and answer6:
        data = socket.inet_pton(socket.AF_INET6, answer6)
    record = b"" if data is None else b"\xc0\x0c" + struct.pack("!HHIH", qtype, 1, 1, len(data)) + data
    return query[:2] + struct.pack("!HHHHH", 0x8180, 1, 1 if record else 0, 0, 0) + query[12:end] + record


class Sink:
    def __init__(self, out, answer, answer6=None):
        self.out, self.answer, self.answer6 = out, answer, answer6
        self.lock = threading.Lock()
        self.sockets = []
        self.ports = {"dns": [], "tcp": [], "udp": []}
        open(out, "a").close()

    def see(self, data, proto, port, peer, seen):
        for found in marks.TOKEN.findall(data.lower()):
            mark = found.decode()
            if mark in seen:
                continue
            seen.add(mark)
            line = json.dumps({"mark": mark, "proto": proto, "port": port, "peer": peer, "time": time.time()})
            with self.lock, open(self.out, "a", encoding="utf-8") as out:
                out.write(line + "\n")

    def start(self, target, *args):
        threading.Thread(target=target, args=args, daemon=True).start()

    def bind(self, host, port, kind):
        s = socket.socket(socket.AF_INET6 if ":" in host else socket.AF_INET, kind)
        if kind == socket.SOCK_STREAM and os.name != "nt":
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind((host, port))
        if kind == socket.SOCK_STREAM:
            s.listen(64)
        self.sockets.append(s)
        return s

    def listen(self, host, dns=(), tcp=(), udp=()):
        for port in dns:
            stream = self.bind(host, port, socket.SOCK_STREAM)
            taken = stream.getsockname()[1]
            self.start(self.accept, stream, taken, True)
            self.start(self.datagrams, self.bind(host, taken, socket.SOCK_DGRAM), taken, True)
            self.ports["dns"].append(taken)
        for port in tcp:
            stream = self.bind(host, port, socket.SOCK_STREAM)
            self.ports["tcp"].append(stream.getsockname()[1])
            self.start(self.accept, stream, stream.getsockname()[1], False)
        for port in udp:
            datagram = self.bind(host, port, socket.SOCK_DGRAM)
            self.ports["udp"].append(datagram.getsockname()[1])
            self.start(self.datagrams, datagram, datagram.getsockname()[1], False)

    def datagrams(self, sock, port, dns):
        while True:
            try:
                data, peer = sock.recvfrom(65535)
            except ConnectionError:
                continue  # Windows says so after an earlier reply met a closed port
            except OSError:
                return
            self.see(data, "udp", port, peer[0], set())
            reply = dns_answer(data, self.answer, self.answer6) if dns else None
            if reply:
                try:
                    sock.sendto(reply, peer)
                except OSError:
                    pass

    def accept(self, sock, port, dns):
        while True:
            try:
                connection, peer = sock.accept()
            except OSError:
                return
            self.start(self.serve, connection, port, peer[0], dns)

    def serve(self, connection, port, peer, dns):
        data, seen = b"", set()
        with connection:
            connection.settimeout(3600)  # a connection held since before the tunnel says little
            try:
                while len(data) < 1 << 20:
                    more = connection.recv(65535)
                    if not more:
                        return
                    data += more
                    if dns:
                        while len(data) >= 2 and len(data) - 2 >= struct.unpack("!H", data[:2])[0]:
                            size = 2 + struct.unpack("!H", data[:2])[0]
                            query, data = data[2:size], data[size:]
                            self.see(query, "tcp", port, peer, seen)
                            reply = dns_answer(query, self.answer, self.answer6)
                            if reply:
                                connection.sendall(struct.pack("!H", len(reply)) + reply)
                        continue
                    # A mark at the very end may still be arriving: whole only once a byte follows it.
                    last = max((m.end() for m in marks.TOKEN.finditer(data.lower())), default=0)
                    if data[:1] == b"\x16":
                        if len(data) >= 5 and len(data) >= 5 + struct.unpack("!H", data[3:5])[0]:
                            return
                    elif data.startswith((b"GET ", b"HEAD ", b"POST ")):
                        if b"\r\n\r\n" in data:
                            connection.sendall(b"HTTP/1.1 200 OK\r\nContent-Length: 3\r\nConnection: close\r\n\r\nok\n")
                            return
                    elif last < len(data):
                        self.see(data, "tcp", port, peer, seen)
            except OSError:
                pass
            finally:
                if not dns:
                    self.see(data, "tcp", port, peer, seen)

    def close(self):
        for s in self.sockets:
            s.close()


def ports(text):
    return [int(p) for p in text.split(",") if p != ""]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--answer", required=True, help="IPv4 address every name is answered with")
    parser.add_argument("--answer6", help="IPv6 address for AAAA (without it, no AAAA)")
    parser.add_argument("--out", required=True, help="the marks seen, one JSON line each, appended")
    parser.add_argument("--bind", action="append", help="address to listen on; repeatable (default 127.0.0.1)")
    parser.add_argument("--dns", type=ports, default=[53], help="DNS ports, comma list (default 53)")
    parser.add_argument("--tcp", type=ports, default=[80, 443, 853, 8080], help="default 80,443,853,8080")
    parser.add_argument("--udp", type=ports, default=[443, 3478, 8080], help="default 443,3478,8080")
    parser.add_argument("--ready", help="file written with the ports once everything listens")
    args = parser.parse_args(argv)
    sink = Sink(args.out, args.answer, args.answer6)
    for host in args.bind or ["127.0.0.1"]:
        sink.listen(host, args.dns, args.tcp, args.udp)
    if args.ready:
        with open(args.ready + ".part", "w", encoding="utf-8") as ready:
            json.dump(sink.ports, ready)
        os.replace(args.ready + ".part", args.ready)
    print("listening " + json.dumps(sink.ports), flush=True)
    try:
        while True:
            time.sleep(3600)
    except KeyboardInterrupt:
        return 0


if __name__ == "__main__":
    sys.exit(main())
