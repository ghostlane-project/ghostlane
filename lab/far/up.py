#!/usr/bin/env python3
"""up.py <provider> <seconds to go on> <pair>...: a server and a client of this machine in the room, pairs by turns: four uploads at once for
SECS seconds, then one download. A pair is <server>/<client>, each a binary of ./bin (olcrtc-<name>).
Prints numbers only: never the room, a key, a guest or an address."""
import http.server, json, os, re, secrets, shutil, signal, socket, subprocess, sys, tempfile, threading, time
provider, lasting, pairs = sys.argv[1], float(sys.argv[2]), sys.argv[3:]
here = os.path.dirname(os.path.abspath(__file__)); BIN = here + "/bin/olcrtc-"
room = re.split(r"[,\s]+", os.environ["ROOMS"].strip())[int(os.environ.get("ROOM_NO", "1")) - 1]
if provider == "dion" and not room.startswith("http"): room = "https://dion.vc/event/" + room.removeprefix("dion://")
mine = {k: v for k, v in os.environ.items() if k != "ROOMS"}
SECS = float(os.environ.get("SECS", "12")); os.umask(0o077)
BLOCK = os.urandom(1 << 20); came = [0] * 4000; zero = time.time()
class Origin(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def do_GET(self):
        left = int(self.path.rsplit("/", 1)[1])
        self.send_response(200); self.send_header("Content-Length", str(left)); self.end_headers()
        try:
            while left:
                part = BLOCK[:min(left, len(BLOCK))]; self.wfile.write(part); left -= len(part)
        except OSError: self.close_connection = True
    def do_POST(self):
        left = int(self.headers["Content-Length"])
        while left:
            part = self.rfile.read1(min(left, 1 << 16))
            if not part: return
            left -= len(part); came[int(time.time() - zero)] += len(part)
        self.send_response(200); self.send_header("Content-Length", "0"); self.end_headers()
    def log_message(self, *a): pass
    def handle(self):
        try: super().handle()
        except OSError: pass
origin = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Origin); origin.daemon_threads = True
threading.Thread(target=origin.serve_forever, daemon=True).start()
HERE = "http://127.0.0.1:%d/" % origin.server_address[1]
blob = tempfile.mkdtemp(prefix="blob.") + "/up.bin"; open(blob, "wb").write(os.urandom(60_000_000))
q = json.dumps; began = time.time(); n = 0; all_ = {}
while time.time() - began < lasting:
    pair = pairs[n % len(pairs)]; n += 1; s, c = pair.split("/")
    work = tempfile.mkdtemp(prefix="up."); procs = []
    with socket.socket() as k: k.bind(("127.0.0.1", 0)); port = k.getsockname()[1]
    key = secrets.token_hex(32)
    head = ["auth: { provider: %s }" % provider, "room: { id: %s }" % q(room), "net: { transport: vp8channel, dns: '8.8.8.8:53' }", "crypto: { key: %s }" % q(key), "debug: false"]
    open(work + "/srv.yaml", "w").write("\n".join(["mode: srv"] + head) + "\n")
    open(work + "/cnc.yaml", "w").write("\n".join(["mode: cnc"] + head + ["socks: { host: 127.0.0.1, port: %d }" % port, "vp8: { fps: 60, batch_size: 64 }"]) + "\n")
    read = lambda f: open(os.path.join(work, f), errors="replace").read() if os.path.exists(os.path.join(work, f)) else ""
    def curl(url, limit, *extra): return subprocess.run(["curl", "-s", "-o", "/dev/null", "--max-time", str(limit), "--socks5-hostname", "127.0.0.1:%d" % port, "-w", "%{http_code} %{size_download} %{time_total}", *extra, url], capture_output=True, text=True).stdout.split()
    try:
        env = {**mine, "OLCRTC_TEST_ALLOW_PRIVATE_TARGETS": "1"}
        procs.append(subprocess.Popen([BIN + s, work + "/srv.yaml"], stdout=open(work + "/srv.log", "w"), stderr=subprocess.STDOUT, cwd=work, env=env))
        t0 = time.time()
        while "Link connected" not in read("srv.log"):
            if time.time() - t0 > 40 or procs[0].poll() is not None: raise AssertionError("the server did not join")
            time.sleep(0.1)
        procs.append(subprocess.Popen([BIN + c, work + "/cnc.yaml"], stdout=open(work + "/cli.log", "w"), stderr=subprocess.STDOUT, cwd=work, env={**env, "OLC_LAB_PHONE": "1"}))
        t0 = time.time()
        while time.time() - t0 < 40 and curl(HERE + "2000", 4)[:1] != ["200"]: time.sleep(0.2)
        first = time.time() - t0
        waits = []
        def pages(until):
            while time.time() < until:
                r = curl(HERE + "2000", 15)
                waits.append(float(r[2]) if r[:1] == ["200"] else 99.0); time.sleep(0.5)
        t1 = time.time(); a = int(t1 - zero); until = t1 + SECS
        crowd = [threading.Thread(target=curl, args=(HERE + "up", SECS, "-X", "POST", "-H", "Expect:", "-H", "Content-Type: application/octet-stream", "--data-binary", "@" + blob)) for _ in range(4)] + [threading.Thread(target=pages, args=(until,))]
        for x in crowd: x.start()
        for x in crowd: x.join()
        per = came[a:a + int(SECS)]; up = sum(per) * 8 / SECS / 1e6
        r = curl(HERE + "90000000", 6); down = int(r[1]) * 8 / float(r[2]) / 1e6
        waits.sort(); dark = [read(f).count("nothing acknowledged") for f in ("srv.log", "cli.log")]
        all_.setdefault(pair, []).append(up)
        print("%-15s up %5.1f | %s | a page beside it: median %.2f s, worst %.2f s | down %5.1f | first %.1f s | dark %d, %d%s" % (
            pair, up, " ".join("%2.0f" % (x * 8 / 1e6) for x in per), waits[len(waits) // 2] if waits else 0, waits[-1] if waits else 0, down, first, dark[0], dark[1],
            " | a call was lost" if len(re.findall(r"(?i)rejoin|reconnect", read("cli.log") + read("srv.log"))) else ""), flush=True)
    except (AssertionError, ValueError, IndexError) as e: print("%s: %s" % (pair, e), flush=True)
    finally:
        for p in reversed(procs): p.send_signal(signal.SIGTERM)
        for p in procs:
            try: p.wait(8)
            except subprocess.TimeoutExpired: p.kill()
        shutil.rmtree(work, ignore_errors=True)
for pair, v in all_.items(): print("%s: %d sessions, up sorted: %s" % (pair, len(v), " ".join("%.1f" % x for x in sorted(v))))
