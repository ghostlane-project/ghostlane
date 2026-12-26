# What the engine says beside a program that takes its connections over: held to the network card, free, and let through.
import json, os, re, shutil, socket, subprocess, sys, tempfile, threading, time

MARK = "another program on this computer takes over the connections of ghostlane-engine"
engine, socks_log, before, other_program, to_ourselves = os.path.abspath(sys.argv[1]), sys.argv[2], os.path.abspath(sys.argv[3]), sys.argv[4], sys.argv[5]
room = tempfile.mkdtemp()
taken = shutil.copy(engine, os.path.join(room, "ghostlane-engine.exe"))
through = shutil.copy(engine, os.path.join(room, "let-through.exe"))
os.mkdir(os.path.join(room, "before"))
taken_before = shutil.copy(before, os.path.join(room, "before", "ghostlane-engine.exe"))
card = subprocess.run(["powershell", "-NoProfile", "-Command", "(Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1).ifIndex"], capture_output=True, text=True).stdout.strip()
print("the card's index:", card)


def line(port):
    return {"inbounds": [{"tag": "socks", "listen": "127.0.0.1", "port": port, "protocol": "socks", "settings": {}}], "outbounds": [{"protocol": "freedom"}]}


def connections(pid):
    rows = subprocess.run(["netstat", "-ano", "-p", "TCP"], capture_output=True, text=True).stdout.splitlines()
    return sum(1 for row in rows if row.split()[-1:] == [str(pid)])


def session(name, program, half, held, asks=(), wait=0.0):
    body = {"version": 1, **half}
    if held:
        body["bind"] = {"interface": card}
    path = os.path.join(room, name.replace(" ", "-") + ".json")
    with open(path, "w") as f:
        json.dump(body, f)
    before = len(open(socks_log).read())
    p = subprocess.Popen([program, "run", "--session", path], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8")
    said = []
    reader = threading.Thread(target=lambda: said.extend(x.rstrip() for x in p.stdout))
    reader.start()
    time.sleep(2)
    codes, begun = [], time.time()
    for url in asks:
        port = half["core"]["inbounds"][0]["port"]
        c = subprocess.run(["curl.exe", "-sS", "-o", "NUL", "-w", "%{http_code}", "--max-time", "15", "--socks5", f"127.0.0.1:{port}", url], capture_output=True, text=True)
        codes.append(c.stdout.strip())
    took = time.time() - begun
    at_most = connections(p.pid) if asks else 0
    end = time.time() + wait
    while time.time() < end and p.poll() is None:
        time.sleep(0.2)
    if p.poll() is None:
        p.stdin.close()
    p.wait(20)
    reader.join(5)
    asked = open(socks_log).read()[before:].split("\n")
    print(f"---- {name}: answers {codes} in {took:.1f} s, {at_most} TCP connections of the engine then, exit {p.returncode}, the other program was asked: {[a for a in asked if a]}")
    for x in said:
        print("   ", x)
    return codes, said, [a for a in asked if a.startswith("asked")]


def events(said, kind):
    out = []
    for x in said:
        try:
            e = json.loads(x)
        except ValueError:
            continue
        if e.get("event") == kind:
            out.append(e)
    return out


wrong = []


def expect(what, holds):
    print("ok  " if holds else "NOT ", what)
    if not holds:
        wrong.append(what)


def powershell(command):
    p = subprocess.run(["powershell", "-NoProfile", "-Command", command], capture_output=True, text=True)
    if p.stderr.strip():
        print("    powershell:", p.stderr.strip().splitlines()[0])
    return p.stdout.strip()


def source(peer):
    """The address a free datagram to the peer leaves from."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect((peer, 443))
            return s.getsockname()[0]
        except OSError as error:
            return str(error)


def lead_back(peers):
    for peer in peers:
        powershell(f"Remove-NetRoute -DestinationPrefix {peer}/32 -Confirm:$false -ErrorAction SilentlyContinue; Remove-NetNeighbor -IPAddress {peer} -Confirm:$false -ErrorAction SilentlyContinue")


def lead_away(peers):
    """Routes to the peers by another interface, as a tunnel lays them."""
    straight = {peer: source(peer) for peer in peers}
    others = powershell(f"(Get-NetIPInterface -AddressFamily IPv4 | Where-Object ifIndex -ne {card}).ifIndex").split()
    for other in others:
        for peer in peers:
            powershell(f"New-NetRoute -DestinationPrefix {peer}/32 -InterfaceIndex {other} -NextHop 0.0.0.0 -RouteMetric 1 -PolicyStore ActiveStore | Out-Null")
            # A neighbour that is always there: without one Windows gives the route up after a few seconds.
            powershell(f"New-NetNeighbor -InterfaceIndex {other} -IPAddress {peer} -LinkLayerAddress 00-11-22-33-44-55 -State Permanent -PolicyStore ActiveStore | Out-Null")
        now = {peer: source(peer) for peer in peers}
        print(f"the routes by interface {other}: {straight} -> {now}")
        if all(now[peer] != straight[peer] for peer in peers):
            return
        lead_back(peers)
    sys.exit("no other interface takes the routes")


def told(said, level):
    return [e for e in events(said, "log") if MARK in e.get("line", "") and e["level"] == level and e["source"] == "engine"]


site, peer = "https://1.1.1.1/", ["1.1.1.1"]
codes, said, asked = session("held and taken over", taken, {"core": line(10801)}, True, [site] * 3)
expect("a held one goes out through the other program", all(c not in ("000", "") for c in codes) and any("1.1.1.1:443" in a for a in asked))
expect("it is said once, and not as a warning", len(told(said, "info")) == 1 and not told(said, "warning"))

lead_away(peer)
codes, said, asked = session("held and taken over, the routes lead into a tunnel", taken, {"core": line(10804)}, True, [site] * 3)
lead_back(peer)
expect("nothing comes through", codes == ["000"] * 3)
warned = told(said, "warning")
expect("it is said once, as a warning", len(warned) == 1 and not told(said, "info"))
expect("with the file to except", bool(warned) and "ghostlane-engine.exe" in warned[0]["line"])

codes, said, asked = session("free and taken over", taken, {"core": line(10802)}, False, [site])
expect("a free one goes through the other program", codes[0] not in ("000", "") and any("1.1.1.1:443" in a for a in asked))
expect("and nothing is said", not any(MARK in x for x in said))

codes, said, asked = session("held and let through", through, {"core": line(10803)}, True, [site, "https://[2606:4700:4700::1111]/"])
expect("a held one that is let through goes straight", codes[0] not in ("000", "") and not asked)
expect("and nothing is said, not even of a peer there is no way to", not any(MARK in x for x in said))

quic = "New-NetFirewallRule -DisplayName lab-quic -Direction Outbound -Protocol UDP -RemotePort 443 -Action Block | Out-Null"
powershell(quic)
print("a datagram socket to 443 now:", source("1.1.1.1"))
for name, program, comes in [("as it was", taken_before, False), ("as it is", taken, True)]:
    codes, said, asked = session(f"held and taken over where no datagram may go to 443, {name}", program, {"core": line(10805 if comes else 10806)}, True, [site])
    expect(f"{name}: it goes out through the other program: {comes}", (codes[0] not in ("000", "")) == comes)
powershell("Remove-NetFirewallRule -DisplayName lab-quic")

host = "meet.jit.si"
hosts = sorted({a[4][0] for a in socket.getaddrinfo(host, 443, socket.AF_INET)})
carrier = {"room": {"provider": "jitsi", "rooms": [f"https://{host}/ghostlane-lab-nobody"], "key": "11" * 32}}
codes, said, asked = session("a room, held and taken over", taken, carrier, True, wait=40)
expect("the room's connections go out through the other program", any(a.split()[-1].rsplit(":", 1)[0] in hosts for a in asked))
expect("it is said once, and not as a warning", len(told(said, "info")) == 1 and not told(said, "warning"))
expect("the room does not end with these words", MARK not in json.dumps(events(said, "ended")))

lead_away(hosts)
codes, said, asked = session("a room, held and taken over, the routes lead into a tunnel", taken, carrier, True, wait=40)
lead_back(hosts)
ended = events(said, "ended")
expect("the room ends with these words", bool(ended) and MARK in json.dumps(ended[-1]))
subprocess.run([other_program, to_ourselves, "silent-load"], timeout=30)
time.sleep(5)
# The old one last: it may leave the machine short of sockets.
for name, program, ends in [("as it is", taken, True), ("as it was", taken_before, False)]:
    codes, said, asked = session(f"held, taken over and sent to the engine's own port, {name}", program, {"core": line(10807)}, True, [site])
    warned = told(said, "warning")
    expect(f"{name}: it ends with the words: {ends}", (len(warned) == 1) == ends)
    expect(f"{name}: and nothing comes through", codes == ["000"])
print("NOT AS EXPECTED: " + "; ".join(wrong) if wrong else "all as expected")
sys.exit(1 if wrong else 0)
