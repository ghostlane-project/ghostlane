"""How often does a fresh Firefox under Windows' proxy script never ask for its page? The leak check's own way of
starting it (scripts/desktop-checks/windows-leaks-browser.py), many times: as the check leaves the starts before it
behind, and with every Firefox ended in between."""
import http.server, importlib.util, json, os, shutil, subprocess, sys, tempfile, threading, time, winreg, ctypes
work, port, rounds = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("browser", os.path.join(here, "..", "scripts", "desktop-checks", "windows-leaks-browser.py"))
browser = importlib.util.module_from_spec(spec); spec.loader.exec_module(browser)
PAC = """function FindProxyForURL(url, host) {
  if (isPlainHostName(host)) return "DIRECT";
  if (host == "localhost" || host == "127.0.0.1" || host == "::1") return "DIRECT";
  if (shExpMatch(host, "127.*")) return "DIRECT";
  return "SOCKS5 127.0.0.1:%d; PROXY 127.0.0.1:%d; SOCKS 127.0.0.1:%d";
}""" % (port, port, port)
fetched = []
class Pac(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        fetched.append(time.time()); body = PAC.encode()
        self.send_response(200); self.send_header("Content-Type", "application/x-ns-proxy-autoconfig; charset=utf-8")
        self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def log_message(self, *a): pass
server = http.server.HTTPServer(("127.0.0.1", 10809), Pac)
threading.Thread(target=server.serve_forever, daemon=True).start()
with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Internet Settings", 0, winreg.KEY_SET_VALUE) as k:
    winreg.SetValueEx(k, "AutoConfigURL", 0, winreg.REG_SZ, "http://127.0.0.1:10809/proxy.pac")
for option in (39, 37): ctypes.windll.wininet.InternetSetOptionW(None, option, None, 0)
asked = os.path.join(work, "asked.jsonl")

def arrival(mark):
    try:
        for line in open(asked, encoding="utf-8"):
            r = json.loads(line)
            if r["name"].startswith(mark + "."): return r["t"]
    except (OSError, ValueError): pass
    return None

def left(): return subprocess.run(["tasklist", "/FI", "IMAGENAME eq firefox.exe", "/NH"], capture_output=True, text=True).stdout.count("firefox.exe")

print("Firefox", subprocess.run([browser.program("firefox"), "--version"], capture_output=True, text=True).stdout.strip())
for part in ("left", "ended"):
    slow = []; times = []
    for i in range(rounds):
        mark = "http-%s-%d" % (part, i); log = os.path.join(work, "log-" + mark)
        os.environ["MOZ_LOG"] = "timestamp,nsHttp:5,proxy:5,nsHostResolver:5,DocumentChannel:5"; os.environ["MOZ_LOG_FILE"] = log
        before = left(); pacs = len(fetched); start = time.time()
        with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
            browser.browse("firefox", browser.page(folder, mark, mark + "-stun", False), folder, 0.3, lambda: arrival(mark) is not None, 45.0)
        there = arrival(mark)
        took = None if there is None else round(there - start, 2); times.append(took)
        if took is None or took > 15: slow.append((i, took, before, len(fetched) - pacs)); print(part, "start", i, "came after", took, "firefox left before", before, "script fetched", len(fetched) - pacs, flush=True)
        else:
            for f in os.listdir(work):
                if f.startswith("log-" + mark + ".") or f == "log-" + mark:
                    try: os.remove(os.path.join(work, f))
                    except OSError: pass
        if part == "ended": subprocess.run(["taskkill", "/F", "/T", "/IM", "firefox.exe"], capture_output=True); time.sleep(0.5)
    good = sorted(t for t in times if t is not None)
    print("%-6s starts %d, never %d, median %s, slowest %s, left at the end %d" % (part, len(times), times.count(None), good[len(good) // 2] if good else None, good[-3:], left()), flush=True)
    subprocess.run(["taskkill", "/F", "/T", "/IM", "firefox.exe"], capture_output=True); time.sleep(2)
