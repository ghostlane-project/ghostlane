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
real = browser.browse
for name, count, waits in (("firefox", rounds, True), ("firefox", rounds // 2, False), ("chrome", 5, True), ("edge", 5, True)):
    again = lost = 0; times = []
    for i in range(count):
        mark = "http-%s-%s-%d" % (name, "sink" if waits else "ctl", i); starts = []
        def browse(*args): starts.append(time.time()); real(*args)
        browser.browse = browse; start = time.time()
        browser.opened(name, browser.page(mark, mark + "-stun", False), 0.5, (lambda: arrival(mark) is not None) if waits else (lambda: True))
        time.sleep(1); there = arrival(mark)
        if len(starts) > 1: again += 1; print(name, i, "starts", len(starts), "arrived", there is not None, flush=True)
        if there is None: lost += 1
        else: times.append(there - start)
    times.sort()
    print("%-8s %-10s pages %d, started anew %d, never arrived %d, median %.1f s, slowest %.1f s" % (name, "to the sink" if waits else "a control", count, again, lost, times[len(times) // 2], times[-1]), flush=True)
