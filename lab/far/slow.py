#!/usr/bin/env python3
"""slow.py <provider> <seconds to go on> <pair>...: a server and a client of this machine in the room, pairs by turns, one download each.
A pair is <server>/<client>, each "as" (as it is), "no" (joined without the relay's bandwidth feedback) or, for the server, "tcp"
(joined over ICE-TCP). Prints numbers only:
never the room, a key, a guest or an address."""
import glob, gzip, http.server, json, os, re, secrets, shutil, signal, socket, statistics, subprocess, sys, tempfile, threading, time
provider, lasting, pairs = sys.argv[1], float(sys.argv[2]), sys.argv[3:]
here = os.path.dirname(os.path.abspath(__file__)); BIN = here + "/bin/olcrtc-trace"; OUT = here + "/out"
room = re.split(r"[,\s]+", os.environ["ROOMS"].strip())[int(os.environ.get("ROOM_NO", "1")) - 1]
if provider == "dion" and not room.startswith("http"): room = "https://dion.vc/event/" + room.removeprefix("dion://")
mine = {k: v for k, v in os.environ.items() if k != "ROOMS"}
SECS = float(os.environ.get("SECS", "8")); os.umask(0o077); os.makedirs(OUT, exist_ok=True)
BLOCK = os.urandom(1 << 20)
class Origin(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def do_GET(self):
        left = int(self.path.rsplit("/", 1)[1])
        self.send_response(200); self.send_header("Content-Length", str(left)); self.end_headers()
        try:
            while left:
                part = BLOCK[:min(left, len(BLOCK))]; self.wfile.write(part); left -= len(part)
        except OSError: self.close_connection = True
    def log_message(self, *a): pass
    def handle(self):
        try: super().handle()
        except OSError: pass
origin = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Origin); origin.daemon_threads = True
threading.Thread(target=origin.serve_forever, daemon=True).start()
q = json.dumps; began = time.time(); n = 0; good = set()
def med(v): return statistics.median(v) if v else 0
while time.time() - began < lasting:
    pair = pairs[n % len(pairs)]; n += 1; s, c = pair.split("/")
    work = tempfile.mkdtemp(prefix="slow."); procs = []
    with socket.socket() as k: k.bind(("127.0.0.1", 0)); port = k.getsockname()[1]
    key = secrets.token_hex(32)
    head = ["auth: { provider: %s }" % provider, "room: { id: %s }" % q(room), "net: { transport: vp8channel, dns: '8.8.8.8:53' }", "crypto: { key: %s }" % q(key), "debug: true"]
    shead = [h.replace(q(room), q(room + "?ice=tcp")) if s == "tcp" and h.startswith("room:") else h for h in head]
    open(work + "/srv.yaml", "w").write("\n".join(["mode: srv"] + shead) + "\n")
    open(work + "/cnc.yaml", "w").write("\n".join(["mode: cnc"] + head + ["socks: { host: 127.0.0.1, port: %d }" % port, "vp8: { fps: 60, batch_size: 64 }"]) + "\n")
    read = lambda f: open(os.path.join(work, f), errors="replace").read() if os.path.exists(os.path.join(work, f)) else ""
    curl = lambda size, limit: subprocess.run(["curl", "-s", "-o", "/dev/null", "--max-time", str(limit), "--socks5-hostname", "127.0.0.1:%d" % port, "-w", "%{http_code}", "http://127.0.0.1:%d/%d" % (origin.server_address[1], size)], capture_output=True, text=True).stdout
    try:
        def env(who, how): return {**mine, "OLCRTC_TEST_ALLOW_PRIVATE_TARGETS": "1", "OLC_LAB_STILL": "1", **{"OLC_LAB_" + x.upper(): "%s/%s.%s" % (work, who, x) for x in ("trace", "rtcp", "ear", "wire")}, **({"OLC_LAB_NOTWCC": "1"} if how == "no" else {}), **({"OLC_LAB_PHONE": "1"} if who == "cli" else {})}
        procs.append(subprocess.Popen([BIN, work + "/srv.yaml"], stdout=open(work + "/srv.log", "w"), stderr=subprocess.STDOUT, cwd=work, env=env("srv", s)))
        t0 = time.time()
        while "Link connected" not in read("srv.log"):
            if time.time() - t0 > 40 or procs[0].poll() is not None: raise AssertionError("the server did not join")
            time.sleep(0.1)
        procs.append(subprocess.Popen([BIN, work + "/cnc.yaml"], stdout=open(work + "/cli.log", "w"), stderr=subprocess.STDOUT, cwd=work, env=env("cli", c)))
        t0 = time.time()
        while time.time() - t0 < 40 and curl(2000, 4) != "200": time.sleep(0.2)
        first = time.time() - t0
        p = subprocess.Popen(["curl", "-s", "--max-time", str(SECS), "--socks5-hostname", "127.0.0.1:%d" % port, "http://127.0.0.1:%d/900000000" % origin.server_address[1]], stdout=subprocess.PIPE)
        t1 = time.time(); per = [0] * int(SECS + 2); total = 0
        while True:
            part = p.stdout.read1(1 << 16)
            if not part: break
            total += len(part); per[min(int(time.time() - t1), len(per) - 1)] += len(part)
        took = max(time.time() - t1, 0.1); p.wait()
        rate = total * 8 / took / 1e6
        tcp = ""
        out = subprocess.run(["ss", "-Htinp"], capture_output=True, text=True).stdout.split("\n")
        for a, b in zip(out, out[1:]):
            if "pid=%d," % procs[-1].pid in a and "127.0.0.1" not in a:
                f = dict(re.findall(r"(\w+):([\d.]+)", b))
                if int(f.get("bytes_received", 0)) > 1 << 20: tcp = "client's tcp: %s of %s in out of order, rtt %s, least %s" % (f.get("rcv_ooopack", 0), f.get("segs_in", 0), f.get("rtt", "?"), f.get("minrtt", "?"))
        ear = read("cli.ear"); num = lambda rx, text: [int(x) for x in re.findall(rx, text)]
        way = [tuple(map(int, m)) for m in re.findall(r"data: +\d+, behind the quickest: least (\d+), median (\d+), most (\d+) ms", ear)][2:]
        rt = read("srv.rtcp")
        print("%-6s %-5s %5.1f Mbit/s | %s | first %.1f s | at the client missing %d, later %d, never %d; data late by least %.0f median %.0f most %.0f ms | the relay asked %d again, feedback %.0f a second | %s%s" % (
            time.strftime("%M:%S", time.gmtime(t1)), pair, rate, " ".join("%.0f" % (x * 8 / 1e6) for x in per[:int(SECS)]), first,
            sum(num(r"missing +(\d+)", ear)), sum(num(r"came later +(\d+)", ear)), sum(num(r"never +(\d+)", ear)), med([w[0] for w in way]), med([w[1] for w in way]), max([w[2] for w in way] or [0]),
            sum(num(r"nacked +(\d+)", rt)), med(num(r"TransportLayerCC:(\d+)", rt)), tcp, " | a call was lost" if len(re.findall(r"(?i)rejoin|reconnect", read("cli.log") + read("srv.log"))) else ""), flush=True)
        if rate < 0.6 * float(os.environ.get("USUAL", "25")) or pair not in good:
            if rate >= 0.6 * float(os.environ.get("USUAL", "25")): good.add(pair)
            for f in glob.glob(work + "/*.wire"):
                with open(f, "rb") as a, gzip.open("%s/%02d-%s-%.0f-%s.gz" % (OUT, n, pair.replace("/", "+"), rate, os.path.basename(f)), "wb") as b: shutil.copyfileobj(a, b)
        for f in glob.glob(work + "/*.trace") + glob.glob(work + "/*.rtcp") + glob.glob(work + "/*.ear"):
            shutil.copy(f, "%s/%02d-%s-%.0f-%s" % (OUT, n, pair.replace("/", "+"), rate, os.path.basename(f)))
    except AssertionError as e: print("%s: %s" % (pair, e), flush=True)
    finally:
        for p in reversed(procs): p.send_signal(signal.SIGTERM)
        for p in procs:
            try: p.wait(8)
            except subprocess.TimeoutExpired: p.kill()
        shutil.rmtree(work, ignore_errors=True)
