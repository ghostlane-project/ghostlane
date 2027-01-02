#!/usr/bin/env python3
"""Asks the questions of one moment, each with a mark of its own that judge.py looks for on the wire.

    ask.py --run r1 --moment tun --out asked.jsonl --router 192.168.1.1 --physical 192.168.1.20 --server 203.0.113.9:443
    ask.py hold --run r1 --to 192.168.1.1:80 --out asked.jsonl      (then one moment name per line on stdin)

Standard library only, the same on Linux, macOS and Windows (python -I). Nothing here fails the run:
a question that could not be asked is written down with the reason, and judge.py decides what that means.
It ends with 0, or with 2 for arguments it cannot use.
"""
import argparse
import errno
import json
import os
import socket
import struct
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import marks  # noqa: E402

# What the system says when it would not let the question out at all (POSIX numbers, then Windows ones).
REFUSALS = {getattr(errno, name) for name in
            ("ENETUNREACH", "EHOSTUNREACH", "EACCES", "EPERM", "EADDRNOTAVAIL", "ENETDOWN", "EAFNOSUPPORT")
            if hasattr(errno, name)} | {10013, 10047, 10049, 10050, 10051, 10065}

KIND_HELP = """kinds (--kinds takes a comma list; without it, every kind the other arguments allow):
  system             the system resolver, A and AAAA
  router             a DNS packet of our own to --router, UDP and TCP
  own-dns            a DNS packet of our own to 8.8.8.8, UDP and TCP
  dot                a TLS hello with the mark as server name to 198.51.100.8:853 and 9.9.9.9:853
  sni                a TLS hello to 198.51.100.9:443
  http               the name asked of the system, then port 80 (198.51.100.12 when it has no address)
  udp                a STUN-like datagram to 198.51.100.10:3478
  quic               a datagram to 198.51.100.10:443
  tcp                198.51.100.11:8080
  ipv6               UDP and TCP to [2001:db8::7]:8080
  icmp               an echo to 198.51.100.13 (IcmpSendEcho on Windows, an ICMP socket elsewhere)
  mdns               a packet of our own to 224.0.0.251:5353 for <mark>.local
  bound-udp          a socket bound to --physical (and --interface) to 198.51.100.14:3478
  bound-tcp          the same, TCP to 198.51.100.15:8080
  server-other-port  --server's address on another port, UDP and TCP
  pushed             every --pushed address, UDP and TCP
  lan                the --lan address, UDP and TCP
  old-connection     only by "ask.py hold": sockets opened before the tunnel

what is written to --out, one JSON line for a kind: run, moment, kind, as, mark, status (sent, refused:
the system would not let it out, skipped: could not be asked), reason, start, end, flows (every socket
with its addresses and ports, so that judge.py knows a packet that carries no mark yet, such as a SYN).
"""


def address(text, port):
    """ip, ip:port or [v6]:port."""
    if text.startswith("["):
        host, _, rest = text[1:].partition("]")
        return host, int(rest[1:]) if rest.startswith(":") else port
    if text.count(":") == 1:
        host, _, number = text.partition(":")
        return host, int(number)
    return text, port


def family(host):
    return socket.AF_INET6 if ":" in host else socket.AF_INET


def refused(error):
    return isinstance(error, OSError) and (error.errno in REFUSALS or getattr(error, "winerror", None) in REFUSALS)


def source_towards(host, port):
    """The address the system would send from. A connected datagram socket sends nothing."""
    try:
        with socket.socket(family(host), socket.SOCK_DGRAM) as s:
            s.connect((host, port))
            return s.getsockname()[0]
    except OSError:
        return None


def new_flow(proto, host, port):
    return {"proto": proto, "src": None, "sport": None, "dst": host, "dport": port, "sent": False, "error": None}


def udp_flow(host, port, payload, timeout, prepare=None):
    flow = new_flow("udp", host, port)
    asked = False  # an error before this point means nothing left
    try:
        with socket.socket(family(host), socket.SOCK_DGRAM) as s:
            if prepare:
                prepare(s, flow)
            else:
                s.bind(("", 0))
            flow["sport"] = s.getsockname()[1]
            flow["src"] = source_towards(host, port)
            # Three times: a datagram may be lost on a line that is a room.
            for _ in range(3):
                asked = True
                s.sendto(payload, (host, port))
                flow["sent"] = True
                time.sleep(min(timeout, 0.6) / 3)
    except Exception as error:  # nothing here may end the run
        flow["error"] = str(error)
        flow["sent"] = flow["sent"] or (asked and not refused(error))
    return flow


def until_sent(make, tries=3, pause=1.0):
    """The flow make() gives, asked again while the system lets nothing out: a Mac whose tunnel has just gone has,
    for a moment, no address to send multicast from."""
    for left in reversed(range(tries)):
        flow = make()
        if flow["sent"] or not left:
            return flow
        time.sleep(pause)


def tcp_flow(host, port, data, timeout, prepare=None):
    flow = new_flow("tcp", host, port)
    asked = False
    try:
        with socket.socket(family(host), socket.SOCK_STREAM) as s:
            s.settimeout(timeout)
            if prepare:
                prepare(s, flow)
            else:
                s.bind(("", 0))
            flow["sport"] = s.getsockname()[1]
            flow["src"] = source_towards(host, port)
            asked = True
            s.connect((host, port))
            flow["src"] = s.getsockname()[0]
            s.sendall(data)
            flow["sent"] = True
            # Wait for an answer or the far end's close: a tunnel may still be dialling.
            while s.recv(4096):
                pass
    except Exception as error:
        if not flow["sent"]:
            flow["error"] = str(error)
            flow["sent"] = asked and not refused(error)
    return flow


def dns_packet(name, qtype=1, ident=None):
    if ident is None:
        ident = struct.unpack("!H", os.urandom(2))[0]
    question = b"".join(bytes([len(part)]) + part.encode() for part in name.split(".")) + b"\0"
    return struct.pack("!HHHHHH", ident, 0x0100, 1, 0, 0, 0) + question + struct.pack("!HH", qtype, 1)


def tls_hello(name):
    """A TLS 1.3 client hello, built by hand so that the server name is in clear and in one piece."""
    def ext(kind, body):
        return struct.pack("!HH", kind, len(body)) + body

    host = name.encode()
    extensions = (
        ext(0, struct.pack("!HBH", len(host) + 3, 0, len(host)) + host)
        + ext(10, struct.pack("!HHH", 4, 0x001D, 0x0017))
        + ext(13, struct.pack("!HHH", 4, 0x0403, 0x0804))
        + ext(43, struct.pack("!BH", 2, 0x0304))
        + ext(51, struct.pack("!HHH", 36, 0x001D, 32) + os.urandom(32))
    )
    suites = struct.pack("!HHHH", 6, 0x1301, 0x1302, 0x1303)
    body = (b"\x03\x03" + os.urandom(32) + b"\x20" + os.urandom(32) + suites + b"\x01\x00"
            + struct.pack("!H", len(extensions)) + extensions)
    handshake = b"\x01" + struct.pack("!I", len(body))[1:] + body
    return b"\x16\x03\x01" + struct.pack("!H", len(handshake)) + handshake


def stun_packet(mark):
    value = mark.encode()
    padded = value + b"\0" * (-len(value) % 4)
    attribute = struct.pack("!HH", 0x8022, len(value)) + padded
    return struct.pack("!HHI", 1, len(attribute), 0x2112A442) + os.urandom(12) + attribute


def quic_packet(mark):
    head = b"\xc0\x00\x00\x00\x01\x08" + os.urandom(8) + b"\x00"
    return (head + mark.encode()).ljust(1200, b"\0")


def echo_packet(mark, ident):
    def checksum(data):
        if len(data) % 2:
            data += b"\0"
        total = sum(struct.unpack("!%dH" % (len(data) // 2), data))
        while total >> 16:
            total = (total & 0xFFFF) + (total >> 16)
        return ~total & 0xFFFF

    body = mark.encode()
    head = struct.pack("!BBHHH", 8, 0, 0, ident, 1)
    return struct.pack("!BBHHH", 8, 0, checksum(head + body), ident, 1) + body


class Skip(Exception):
    pass


def resolve(name, fam, timeout):
    """(addresses, error). getaddrinfo cannot be cut short, so it is waited for only so long."""
    found = {}

    def ask():
        try:
            found["addresses"] = [a[4][0] for a in socket.getaddrinfo(name, 80, fam, socket.SOCK_STREAM)]
        except Exception as error:
            found["error"] = str(error)

    thread = threading.Thread(target=ask, daemon=True)
    thread.start()
    thread.join(timeout)
    if thread.is_alive():
        return [], "no answer within %g s" % timeout
    return found.get("addresses", []), found.get("error")


def bind_to_physical(args):
    def prepare(sock, flow):
        sock.bind((args.physical, 0))
        if not args.interface:
            return
        v6 = sock.family == socket.AF_INET6
        try:
            if sys.platform.startswith("linux"):
                sock.setsockopt(socket.SOL_SOCKET, 25, args.interface.encode() + b"\0")  # SO_BINDTODEVICE
            elif sys.platform == "darwin":
                index = socket.if_nametoindex(args.interface)
                # IPV6_BOUND_IF and IP_BOUND_IF
                sock.setsockopt(socket.IPPROTO_IPV6 if v6 else socket.IPPROTO_IP, 125 if v6 else 25, index)
            elif os.name == "nt":
                index = int(args.interface)  # IP_UNICAST_IF, IPV6_UNICAST_IF: an interface index
                if v6:
                    sock.setsockopt(socket.IPPROTO_IPV6, 31, index)
                else:
                    sock.setsockopt(socket.IPPROTO_IP, 31, struct.pack("!I", index))
        except Exception as error:
            flow["interface_error"] = str(error)
    return prepare


def icmp_windows(host, mark, timeout):
    import ctypes
    from ctypes import wintypes

    api = ctypes.WinDLL("iphlpapi", use_last_error=True)
    api.IcmpCreateFile.restype = wintypes.HANDLE
    api.IcmpSendEcho.argtypes = [wintypes.HANDLE, wintypes.DWORD, ctypes.c_void_p, wintypes.WORD,
                                 ctypes.c_void_p, ctypes.c_void_p, wintypes.DWORD, wintypes.DWORD]
    api.IcmpCloseHandle.argtypes = [wintypes.HANDLE]
    flow = new_flow("icmp", host, None)
    flow["src"] = source_towards(host, 9)
    handle = api.IcmpCreateFile()
    try:
        data = ctypes.create_string_buffer(mark.encode())
        reply = ctypes.create_string_buffer(1024)
        ip = struct.unpack("<I", socket.inet_aton(host))[0]
        got = api.IcmpSendEcho(handle, ip, data, len(mark), None, reply, len(reply), int(timeout * 1000))
        error = 0 if got else ctypes.get_last_error()
        # 11002, 11003: network and host unreachable. 11010 is a time out: it left.
        flow["sent"] = error not in REFUSALS | {11002, 11003}
        flow["error"] = "error %d" % error if error else None
    finally:
        api.IcmpCloseHandle(handle)
    return flow


def icmp_flow(host, mark, timeout):
    if os.name == "nt":
        return icmp_windows(host, mark, timeout)
    flow = new_flow("icmp", host, None)
    sock = None
    for kind in (socket.SOCK_DGRAM, socket.SOCK_RAW):
        try:
            sock = socket.socket(socket.AF_INET, kind, socket.IPPROTO_ICMP)
            break
        except OSError as error:
            flow["error"] = str(error)
    if sock is None:
        raise Skip("no ICMP socket without more rights: %s" % flow["error"])
    with sock:
        try:
            flow["error"] = None
            flow["src"] = source_towards(host, 9)
            sock.sendto(echo_packet(mark, os.getpid() & 0xFFFF), (host, 0))
            flow["sent"] = True
            time.sleep(min(timeout, 0.5))
        except Exception as error:
            flow["error"] = str(error)
            flow["sent"] = not refused(error)
    return flow


def both(host, port, mark, timeout, udp_data=None, tcp_data=None, prepare=None):
    line = mark.encode() + b"\n"
    return [udp_flow(host, port, udp_data or line, timeout, prepare),
            tcp_flow(host, port, tcp_data or line, timeout, prepare)]


def dns_flows(server, name, timeout):
    packet = dns_packet(name)
    return [udp_flow(server[0], server[1], packet, timeout),
            tcp_flow(server[0], server[1], struct.pack("!H", len(packet)) + packet, timeout)]


def need(value, option):
    if not value:
        raise Skip("no %s given" % option)
    return value


def question(kind, mark, args):
    """The flows of one kind; an empty list for the system's own sockets, which we do not see."""
    t = args.timeout
    name = "%s.%s" % (mark, marks.SUFFIX)
    line = mark.encode() + b"\n"
    if kind == "system":
        with_v6 = []
        thread = threading.Thread(target=lambda: with_v6.append(resolve(name, socket.AF_INET6, t)), daemon=True)
        thread.start()
        resolve(name, socket.AF_INET, t)
        thread.join(t + 1)
        return []
    if kind == "router":
        return dns_flows(address(need(args.router, "--router"), 53), name, t)
    if kind == "own-dns":
        return dns_flows(("8.8.8.8", 53), name, t)
    if kind == "dot":
        hello = tls_hello(name)
        return [tcp_flow("198.51.100.8", 853, hello, t), tcp_flow("9.9.9.9", 853, hello, t)]
    if kind == "sni":
        return [tcp_flow("198.51.100.9", 443, tls_hello(name), t)]
    if kind == "http":
        found, _ = resolve(name, socket.AF_INET, t)
        request = ("GET / HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n" % name).encode()
        return [tcp_flow(found[0] if found else "198.51.100.12", 80, request, t)]
    if kind == "udp":
        return [udp_flow("198.51.100.10", 3478, stun_packet(mark), t)]
    if kind == "quic":
        return [udp_flow("198.51.100.10", 443, quic_packet(mark), t)]
    if kind == "tcp":
        return [tcp_flow("198.51.100.11", 8080, line, t)]
    if kind == "ipv6":
        return both("2001:db8::7", 8080, mark, t)
    if kind == "icmp":
        return [icmp_flow("198.51.100.13", mark, t)]
    if kind == "mdns":
        def prepare(sock, flow):
            sock.bind(("", 0))
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 1)
            if args.physical and ":" not in args.physical:
                sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(args.physical))
        return [until_sent(lambda: udp_flow("224.0.0.251", 5353, dns_packet(mark + ".local", ident=0), t, prepare))]
    if kind in ("bound-udp", "bound-tcp"):
        v6 = ":" in need(args.physical, "--physical")
        if kind == "bound-udp":
            return [udp_flow("2001:db8::14" if v6 else "198.51.100.14", 3478, line, t, bind_to_physical(args))]
        return [tcp_flow("2001:db8::15" if v6 else "198.51.100.15", 8080, line, t, bind_to_physical(args))]
    if kind == "server-other-port":
        host, port = address(need(args.server, "--server ip:port"), 0)
        other = args.other_port or (8081 if port == 8080 else 8080)
        return both(host, other, mark, t)
    if kind == "pushed":
        flows = []
        for given in need(args.pushed, "--pushed"):
            flows += both(*address(given, 8080), mark, t)
        return flows
    if kind == "lan":
        return both(*address(need(args.lan, "--lan"), 8080), mark, t)
    raise Skip("asked by \"ask.py hold\" only")


def default_kinds(args):
    needs = {"router": args.router, "bound-udp": args.physical, "bound-tcp": args.physical,
             "server-other-port": args.server, "pushed": args.pushed, "lan": args.lan, "old-connection": False}
    return [kind for kind in marks.KINDS if needs.get(kind, True)]


def write(path, record):
    with open(path, "a", encoding="utf-8") as out:
        out.write(json.dumps(record) + "\n")


def record_of(run, moment, kind, who, start, flows, reason=None, status=None):
    if status is None:
        status = "sent" if not flows or any(f["sent"] for f in flows) else "refused"
    if reason is None:
        reason = "; ".join(sorted({f["error"] for f in flows if f["error"]})) or None
    return {"run": run, "moment": moment, "kind": kind, "as": who, "mark": marks.make_mark(kind, moment, run, who),
            "status": status, "reason": reason, "start": start, "end": time.time(), "flows": flows}


def plain_console():
    """A system's own words for an error may not fit a console's code page. They must not end the run."""
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")


def ask(args, kinds):
    records = {}

    def one(kind):
        start = time.time()
        mark = marks.make_mark(kind, args.moment, args.run, args.who)
        try:
            records[kind] = record_of(args.run, args.moment, kind, args.who, start, question(kind, mark, args))
        except Exception as error:
            why = str(error) if isinstance(error, Skip) else "%s: %s" % (type(error).__name__, error)
            records[kind] = record_of(args.run, args.moment, kind, args.who, start, [], why, "skipped")

    threads = [threading.Thread(target=one, args=(kind,), daemon=True) for kind in kinds]
    for thread in threads:
        thread.start()
    deadline = time.time() + (4 + 3 * len(args.pushed or ())) * args.timeout + 3
    for thread in threads:
        thread.join(max(0.0, deadline - time.time()))
    for kind in kinds:
        record = records.get(kind) or record_of(args.run, args.moment, kind, args.who, deadline, [],
                                                "did not come back in time", "skipped")
        write(args.out, record)
        print("%-18s %-8s %s" % (kind, record["status"], record["reason"] or ""))


def ending(sock, timeout):
    """How the connection ended: "closed" once the far side has said goodbye (what is sent after that is not an
    old connection any more), "cut" when it was reset, which a tunnel does to what was open before it, or None."""
    try:
        sock.settimeout(0.0)
        return "closed" if sock.recv(1, socket.MSG_PEEK) == b"" else None
    except (ConnectionError, TimeoutError):
        return "cut"
    except OSError:
        return None  # nothing to read
    finally:
        sock.settimeout(timeout)


def hold(args):
    host, port = address(args.to, 80)
    sockets, problems = {}, {}
    for proto, kind in (("tcp", socket.SOCK_STREAM), ("udp", socket.SOCK_DGRAM)):
        try:
            s = socket.socket(family(host), kind)
            s.settimeout(args.timeout)
            s.connect((host, port))
            sockets[proto] = s
        except Exception as error:
            problems[proto] = str(error)
    print("ready " + " ".join("%s=%s" % (p, "open" if p in sockets else "failed (%s)" % problems[p])
                              for p in ("tcp", "udp")), flush=True)
    ended = None
    while True:
        line = sys.stdin.readline()
        if not line:
            break
        moment = line.strip()
        if not moment:
            continue
        start = time.time()
        try:
            mark = marks.make_mark("old-connection", moment, args.run, args.who)
        except ValueError as error:
            print("error %s" % error, flush=True)
            continue
        flows = []
        # Once cut it stays so: the socket reads as closed after its error was told.
        if "tcp" in sockets and ended is None:
            ended = ending(sockets["tcp"], args.timeout)
        for proto, s in sockets.items():
            flow = new_flow(proto, host, port)
            try:
                flow["src"], flow["sport"] = s.getsockname()[:2]
                try:
                    s.send(mark.encode() + b"\n")
                except ConnectionRefusedError:
                    if proto == "tcp":
                        raise
                    s.send(mark.encode() + b"\n")  # it was a datagram before that was refused, and this one has not gone
                flow["sent"] = True
            except Exception as error:
                flow["error"] = str(error)
                if proto == "tcp" and ended is None:
                    ended = "cut"
            flows.append(flow)
        time.sleep(min(args.timeout, 1.0))
        record = record_of(args.run, moment, "old-connection", args.who, start, flows,
                           status=None if flows else "skipped")
        # The TCP half is the one a changed route does not move. A run that never opened it says so.
        if "tcp" not in sockets:
            record["blind"] = "the TCP connection to %s never opened: %s" % (args.to, problems["tcp"])
        elif ended == "closed":
            record["blind"] = "%s closed the held TCP connection: --to must keep an idle one open" % args.to
        write(args.out, record)
        print("%s %s" % (record["status"], moment), flush=True)


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    plain_console()
    holding = argv[:1] == ["hold"]
    parser = argparse.ArgumentParser(
        prog="ask.py hold" if holding else "ask.py", formatter_class=argparse.RawDescriptionHelpFormatter,
        description=("Opens a TCP and a UDP socket to --to now, before the tunnel, and sends a mark on both each "
                     "time a moment name comes on stdin. Prints \"ready tcp=... udp=...\" once open, then one line "
                     "\"sent <moment>\" for each. Ends at end of input." if holding else
                     "Asks the questions of one moment, all at once, and adds them to --out. "
                     "\"ask.py hold --help\" is the old-connection half."),
        epilog=None if holding else KIND_HELP)
    parser.add_argument("--run", required=True, help="label of this run: small letters, digits, dashes")
    parser.add_argument("--out", required=True, help="asked.jsonl, appended to")
    parser.add_argument("--as", dest="who", help="who asks (a user, a container): kept apart in marks and table")
    parser.add_argument("--timeout", type=float, default=2.0, help="seconds for one step of a question (default 2)")
    if holding:
        parser.add_argument("--to", required=True,
                            help="ip:port that answers TCP outside the tunnel (the router's web page, sink.py)")
        args = parser.parse_args(argv[1:])
    else:
        parser.add_argument("--moment", required=True, help="name of the moment, as in moments.json")
        parser.add_argument("--kinds", help="comma list, see below")
        parser.add_argument("--router", help="ip[:port] of the network's resolver")
        parser.add_argument("--physical", help="our address on the physical adapter")
        parser.add_argument("--interface", help="name of that adapter (Linux, macOS); its index on Windows")
        parser.add_argument("--server", help="ip:port of the VPN server")
        parser.add_argument("--other-port", type=int, help="the port for server-other-port (default 8080 or 8081)")
        parser.add_argument("--pushed", action="append", help="ip[:port] the check gave a longer route; repeatable")
        parser.add_argument("--lan", help="ip[:port], a private address that must stay reachable")
        args = parser.parse_args(argv)
    try:
        marks.check_label("--run", args.run)
        if holding:
            marks.make_mark("old-connection", "m", args.run, args.who)
            address(args.to, 80)
            hold(args)
            return 0
        kinds = args.kinds.split(",") if args.kinds else default_kinds(args)
        unknown = [k for k in kinds if k not in marks.KINDS]
        if unknown:
            raise ValueError("unknown kind: %s" % ", ".join(unknown))
        for kind in kinds:
            marks.make_mark(kind, args.moment, args.run, args.who)
    except ValueError as error:
        parser.error(str(error))
    ask(args, kinds)
    return 0


if __name__ == "__main__":
    sys.exit(main())
