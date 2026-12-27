#!/usr/bin/env python3
"""One server and one client in a real room, both on this machine: what a person gets.
usage: roomlive.py <provider> <server binary> <client engine> <room file>[:line] <label> [server frames a second, 0 = its default]
Prints speeds, waits and counts only: never the room, a key, a guest or an address."""
import http.server, json, os, re, secrets, shutil, signal, socket, subprocess, sys, tempfile, threading, time, statistics
provider, srv, cli, _, label = sys.argv[1:6]
fps = int(sys.argv[6]) if len(sys.argv) > 6 else 0
room = re.split(r"[,\s]+", os.environ["ROOMS"].strip())[int(os.environ.get("ROOM_NO", "1")) - 1]
if provider == "dion" and not room.startswith("http"): room = "https://dion.vc/event/" + room.removeprefix("dion://")
mine = {**os.environ}; mine.pop("ROOMS")
extra = dict(x.split("=", 1) for x in os.environ.get("CLIENT_ENV", "").split())
os.umask(0o077)
work = tempfile.mkdtemp(prefix="roomlive-")
key = secrets.token_hex(32)
q = json.dumps
def free():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p
port = free()
lines = ["mode: srv", "auth: { provider: %s }" % provider, "room: { id: %s }" % q(room),
         "net: { transport: vp8channel, dns: %s }" % q("8.8.8.8:53"), "crypto: { key: %s }" % q(key), "debug: false"]
if fps:
    lines.append("vp8: { fps: %d, batch_size: 64 }" % fps)
open(os.path.join(work, "srv.yaml"), "w").write("\n".join(lines) + "\n")
session = {"version": 1, "room": {"provider": provider, "transport": "vp8channel", "rooms": [room], "key": key,
           "socks": {"port": port}, "vp8": {"fps": 60, "batch": 64}}}
if os.environ.get("DEBUG"):
    session["room"]["debug"] = True
open(os.path.join(work, "session.json"), "w").write(json.dumps(session))
procs = []
def stop():
    for p in procs[::-1]:
        if p.poll() is None: p.send_signal(signal.SIGTERM)
    for p in procs[::-1]:
        try: p.wait(12)
        except subprocess.TimeoutExpired: p.kill(); p.wait()
def mark(what):
    if os.environ.get("KEEP"):
        with open(os.path.join(work, "marks.txt"), "a") as f: f.write("%.3f %s\n" % (time.time(), what))
def curl(url, limit, extra=()):
    r = subprocess.run(["curl", "-s", "-o", "/dev/null", "--max-time", str(limit), "--socks5-hostname", "127.0.0.1:%d" % port,
                        "-w", "%{http_code} %{size_download} %{size_upload} %{time_total}", *extra, url], capture_output=True, text=True)
    code, down, up, secs = r.stdout.split()
    return int(code), int(down), int(up), max(float(secs), 0.001)
BLOCK = os.urandom(1 << 20)
class Origin(http.server.BaseHTTPRequestHandler):
    """The source of the bytes, on this machine: a public one refuses who asks as often as this does."""
    protocol_version = "HTTP/1.1"
    def do_GET(self):
        left = int(self.path.rsplit("/", 1)[1])
        self.send_response(200); self.send_header("Content-Length", str(left)); self.end_headers()
        try:
            while left:
                part = BLOCK[:min(left, len(BLOCK))]; self.wfile.write(part); left -= len(part)
        except OSError:
            self.close_connection = True
    def do_POST(self):
        left = int(self.headers["Content-Length"])
        if self.headers.get("Expect", "").lower() == "100-continue": pass
        while left:
            part = self.rfile.read(min(left, 1 << 16))
            if not part: return
            left -= len(part)
        self.send_response(200); self.send_header("Content-Length", "0"); self.end_headers()
    def log_message(self, *a): pass
    def handle(self):
        try: super().handle()
        except OSError: pass
origin = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Origin)
origin.daemon_threads = True
threading.Thread(target=origin.serve_forever, daemon=True).start()
HERE = "http://127.0.0.1:%d/" % origin.server_address[1]
DOWN, UP, PAGE = HERE + "%d", HERE + "up", HERE + "65536"
def pages(stop_at, out):
    while time.time() < stop_at:
        code, size, _, secs = curl(PAGE, 20)
        out.append(secs if code == 200 and size == 65536 else None)
        time.sleep(0.3)
def show(v):
    good = [x for x in v if x is not None]
    return "%d of %d, median %.2f s, worst %.2f s" % (len(good), len(v), statistics.median(good) if good else 0, max(good) if good else 0)
def read(name):
    try: return open(os.path.join(work, name)).read()
    except OSError: return ""
out = {}
try:
    log = open(os.path.join(work, "srv.log"), "w")
    t0 = time.time()
    procs.append(subprocess.Popen([srv, os.path.join(work, "srv.yaml")], stdout=log, stderr=log, cwd=work,
                                  env={**mine, "OLCRTC_TEST_ALLOW_PRIVATE_TARGETS": "1", "OLC_LAB_STILL": "1", **{"OLC_LAB_" + x.upper(): os.path.join(work, "srv." + x) for x in ("trace", "ear", "rtcp", "wire")}}))
    while "Link connected" not in read("srv.log"):
        assert time.time() - t0 < 60 and procs[0].poll() is None, "the server did not join"
        time.sleep(0.2)
    clog = open(os.path.join(work, "cli.log"), "w")
    t0 = time.time()
    if "olcrtc" in os.path.basename(cli):
        # The Go client, as the engine's own live check runs it.
        y = ["mode: cnc"] + lines[1:4] + ["crypto: { key: %s }" % q(key), "socks: { host: 127.0.0.1, port: %d }" % port, "vp8: { fps: 60, batch_size: 64 }", "debug: false"]
        open(os.path.join(work, "cnc.yaml"), "w").write("\n".join(y) + "\n")
        command = [cli, os.path.join(work, "cnc.yaml")]
    else:
        command = [cli, "run", "--session", os.path.join(work, "session.json")]
    procs.append(subprocess.Popen(command, stdin=subprocess.PIPE, stdout=clog, stderr=clog, cwd=work,
                                  env={**mine, **extra, "OLC_LAB_STILL": "1", **{"OLC_LAB_" + x.upper(): os.path.join(work, "cli." + x) for x in ("trace", "ear", "rtcp", "wire")}}))
    ok = False
    while time.time() - t0 < 60 and procs[1].poll() is None:
        try:
            if curl(PAGE, 8)[0] == 200: ok = True; break
        except ValueError: pass
        time.sleep(0.3)
    assert ok, "the client moved nothing"
    first = time.time() - t0
    idle = []; pages(time.time() + 3, idle)
    rates = []
    mark("down"); 
    for _ in range(2):
        code, size, _, secs = curl(DOWN % 10_000_000, 30)
        rates.append(size * 8 / secs / 1e6)
    mark("both"); seen = []; end = time.time() + 12
    t = threading.Thread(target=pages, args=(end, seen)); t.start()
    code, size, _, secs = curl(DOWN % 90_000_000, 12)
    t.join()
    both = size * 8 / secs / 1e6
    mark("six"); wide = []; got = []; end = time.time() + 12
    def pull(): got.append(curl(DOWN % 90_000_000, 12)[1])
    crowd = [threading.Thread(target=pull) for _ in range(6)] + [threading.Thread(target=pages, args=(end, wide))]
    t1 = time.time()
    for x in crowd: x.start()
    for x in crowd[:6]: x.join()
    six = sum(got) * 8 / (time.time() - t1) / 1e6
    crowd[6].join()
    blob = os.path.join(work, "up.bin"); open(blob, "wb").write(os.urandom(8_000_000))
    ups = []; mark("up")
    for _ in range(2):
        code, _, sent, secs = curl(UP, 30, ("-X", "POST", "-H", "Content-Type: application/octet-stream", "--data-binary", "@" + blob))
        ups.append(sent * 8 / secs / 1e6)
    mark("end")
    bad = len(re.findall(r"(?i)reconnect|rejoin|panic|torn down|tearing down", read("srv.log") + read("cli.log")))
    print("%-9s %-24s down %s | with pages %5.1f, pages %s | six at once %5.1f, pages %s | up %s | alone %.2f s | rejoins %d | dark: server %d, client %d" % (
        provider, label, " ".join("%5.1f" % r for r in rates), both, show(seen), six, show(wide), " ".join("%5.1f" % r for r in ups),
        statistics.median([x for x in idle if x] or [0]), bad,
        read("srv.log").count("nothing acknowledged"), read("cli.log").count("nothing acknowledged")), flush=True)
except AssertionError as e:
    print("%-9s %-28s FAILED: %s" % (provider, label, e), flush=True)
finally:
    stop()
    if os.environ.get("KEEP"): shutil.copytree(work, os.environ["KEEP"], dirs_exist_ok=True)
    shutil.rmtree(work, ignore_errors=True)
