# What the engine says beside a program that takes its connections over: held to the network card, free, and let through.
import json, os, re, shutil, subprocess, sys, tempfile, threading, time

MARK = "another program on this computer takes over the connections of ghostlane-engine"
engine, socks_log = os.path.abspath(sys.argv[1]), sys.argv[2]
room = tempfile.mkdtemp()
taken = shutil.copy(engine, os.path.join(room, "ghostlane-engine.exe"))
through = shutil.copy(engine, os.path.join(room, "let-through.exe"))
card = subprocess.run(["powershell", "-NoProfile", "-Command", "(Get-NetRoute -DestinationPrefix '0.0.0.0/0' | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1).ifIndex"], capture_output=True, text=True).stdout.strip()
print("the card's index:", card)


def line(port):
    return {"inbounds": [{"tag": "socks", "listen": "127.0.0.1", "port": port, "protocol": "socks", "settings": {}}], "outbounds": [{"protocol": "freedom"}]}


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
    codes = []
    for url in asks:
        port = half["core"]["inbounds"][0]["port"]
        c = subprocess.run(["curl.exe", "-sS", "-o", "NUL", "-w", "%{http_code}", "--max-time", "15", "--socks5", f"127.0.0.1:{port}", url], capture_output=True, text=True)
        codes.append(c.stdout.strip())
    end = time.time() + wait
    while time.time() < end and p.poll() is None:
        time.sleep(0.2)
    if p.poll() is None:
        p.stdin.close()
    p.wait(20)
    reader.join(5)
    asked = open(socks_log).read()[before:].split("\n")
    print(f"---- {name}: answers {codes}, exit {p.returncode}, the other program was asked: {[a for a in asked if a]}")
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


site = "https://1.1.1.1/"
codes, said, asked = session("held and taken over", taken, {"core": line(10801)}, True, [site] * 3)
warned = [e for e in events(said, "log") if MARK in e.get("line", "")]
expect("nothing comes through", codes == ["000"] * 3)
expect("it is said once, as a warning of the engine", len(warned) == 1 and warned[0]["level"] == "warning" and warned[0]["source"] == "engine")
expect("with the file to except", bool(warned) and "ghostlane-engine.exe" in warned[0]["line"])

codes, said, asked = session("free and taken over", taken, {"core": line(10802)}, False, [site])
expect("a free one goes through the other program", codes[0] not in ("000", "") and any("1.1.1.1:443" in a for a in asked))
expect("and nothing is said", not any(MARK in x for x in said))

codes, said, asked = session("held and let through", through, {"core": line(10803)}, True, [site, "https://[2606:4700:4700::1111]/"])
expect("a held one that is let through goes straight", codes[0] not in ("000", "") and not asked)
expect("and nothing is said, not even of a peer there is no way to", not any(MARK in x for x in said))

carrier = {"room": {"provider": "jitsi", "rooms": ["https://meet.jit.si/ghostlane-lab-nobody"], "key": "11" * 32}}
codes, said, asked = session("a room, held and taken over", taken, carrier, True, wait=60)
ended = events(said, "ended")
expect("the room ends with these words", bool(ended) and MARK in json.dumps(ended[-1]))
print("NOT AS EXPECTED: " + "; ".join(wrong) if wrong else "all as expected")
sys.exit(1 if wrong else 0)
