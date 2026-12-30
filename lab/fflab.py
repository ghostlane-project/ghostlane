"""Does Firefox ask the network for a page's name although the system's proxy is set? Fresh starts as in the leak
check, and one long session of many pages, with the app's present setting (SOCKS alone) and with the web proxies too."""
import http.client, json, os, shutil, struct, subprocess, sys, tempfile, time, urllib.request
work, port = sys.argv[1], sys.argv[2]
FIREFOX = "/Applications/Firefox.app/Contents/MacOS/firefox"
LOG = "timestamp,nsHttp:5,proxy:5,nsHostResolver:5"
services = [s for s in subprocess.check_output(["networksetup", "-listallnetworkservices"], text=True).splitlines()[1:] if not s.startswith("*")]

def net(*a): subprocess.run(["sudo", "networksetup", *a], check=True, stdout=subprocess.DEVNULL)

def setting(kind):
    for s in services:
        if kind == "none":
            for v in ("-setsocksfirewallproxystate", "-setwebproxystate", "-setsecurewebproxystate"): net(v, s, "off")
            continue
        net("-setsocksfirewallproxy", s, "127.0.0.1", port, "off"); net("-setsocksfirewallproxystate", s, "on")
        for a, b in (("-setwebproxy", "-setwebproxystate"), ("-setsecurewebproxy", "-setsecurewebproxystate")):
            if kind == "web": net(a, s, "127.0.0.1", port, "off")
            net(b, s, "on" if kind == "web" else "off")
    time.sleep(3)

def fresh(kind, i, scheme):
    mark = "fresh-%s-%s-%d" % (kind, scheme, i)
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as profile:
        open(os.path.join(profile, "user.js"), "w").write('user_pref("network.trr.mode", 5);\n')
        env = dict(os.environ, MOZ_LOG=LOG, MOZ_LOG_FILE=os.path.join(work, "log-" + mark))
        p = subprocess.Popen([FIREFOX, "--headless", "--no-remote", "-profile", profile, "--screenshot", os.path.join(profile, "p.png"),
                              "%s://%s.example.com/" % (scheme, mark)], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try: p.wait(25)
        except subprocess.TimeoutExpired: p.kill(); p.wait()
    return mark

def long(kind, pages):
    driver = subprocess.Popen(["geckodriver", "--port", "4444"], env=dict(os.environ, MOZ_LOG=LOG, MOZ_LOG_FILE=os.path.join(work, "log-long-" + kind)),
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(2)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    def call(method, path, body=None):
        r = urllib.request.Request("http://127.0.0.1:4444" + path, method=method, data=None if body is None else json.dumps(body).encode(), headers={"Content-Type": "application/json"})
        with opener.open(r, timeout=60) as f: return json.load(f)
    marks = []
    try:
        s = call("POST", "/session", {"capabilities": {"alwaysMatch": {"browserName": "firefox", "acceptInsecureCerts": True, "proxy": {"proxyType": "system"},
             "moz:firefoxOptions": {"args": ["-headless"], "prefs": {"network.trr.mode": 5}}}}})["value"]
        print("Firefox", s["capabilities"]["browserVersion"]); sid = s["sessionId"]
        for i in range(pages):
            mark = "long-%s-%s-%d" % (kind, "https" if i % 3 else "http", i); marks.append(mark)
            try: call("POST", "/session/%s/url" % sid, {"url": "%s://%s.example.com/" % ("https" if i % 3 else "http", mark)})
            except OSError as e: print(mark, e)
            time.sleep(3)
        call("DELETE", "/session/" + sid)
    finally:
        driver.kill(); driver.wait()
    return marks

def asked(file):
    b = open(file, "rb").read(); o = 24; rows = []
    while o + 16 <= len(b):
        s, u, n, _ = struct.unpack("<IIII", b[o:o + 16]); p = b[o + 16:o + 16 + n]; o += 16 + n
        if n < 14 + 28: continue
        ip = p[14:]
        if ip[0] >> 4 == 4: at = (ip[0] & 15) * 4; proto = ip[9]
        elif ip[0] >> 4 == 6: at = 40; proto = ip[6]
        else: continue
        if proto != 17 or struct.unpack(">H", ip[at + 2:at + 4])[0] != 53: continue
        q = ip[at + 8:]; i = 12; name = []
        try:
            while q[i]: name.append(q[i + 1:i + 1 + q[i]].decode("latin1")); i += 1 + q[i]
            rows.append((s + u / 1e6, ".".join(name), struct.unpack(">H", q[i + 1:i + 3])[0]))
        except (IndexError, struct.error): pass
    return rows

marks = {}
try:
    setting("none"); marks["control"] = [fresh("none", 0, "http")]
    for kind in ("socks", "web"):
        setting(kind)
        marks[kind + ", first page of a fresh start"] = [fresh(kind, i, "http" if i % 2 else "https") for i in range(14)]
        marks[kind + ", a long session"] = long(kind, 15)
finally:
    setting("none")
time.sleep(2)
rows = asked(os.path.join(work, "names.pcap")); through = [json.loads(l) for l in open(os.path.join(work, "asked.jsonl"))] if os.path.exists(os.path.join(work, "asked.jsonl")) else []
keep = set()
for what, ms in marks.items():
    bad = {m: sorted({t for _, n, t in rows if n.startswith(m + ".")}) for m in ms}
    bad = {m: t for m, t in bad.items() if t}; keep |= set(bad)
    ways = {w: sum(1 for r in through if r["way"] == w and any(r["name"].startswith(m + ".") for m in ms)) for w in ("socks", "connect", "plain")}
    print("%-42s pages %2d, asked of the network %2d %s, through the proxy %s" % (what, len(ms), len(bad), dict(list(bad.items())[:6]), ways))
# The logs that say why: of a fresh start that asked and of one that did not, and the long ones.
logs = sorted(f for f in os.listdir(work) if f.startswith("log-"))
for kind in ("socks", "web"):
    some = [f for f in logs if f.startswith("log-fresh-" + kind)]
    yes = [f for f in some if any(f.startswith("log-" + m + ".") or f == "log-" + m for m in keep)]; no = [f for f in some if f not in yes]
    for f in yes[6:] + no[6:]: os.remove(os.path.join(work, f))
